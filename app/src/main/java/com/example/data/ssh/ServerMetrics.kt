package com.example.data.ssh

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.Session
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class Capacity(val usedKiB: Long, val totalKiB: Long) {
    val fraction get() = usedKiB.toFloat() / totalKiB
}

internal data class ServerMetrics(
    val cpu: Float?, val memory: Capacity?, val root: Capacity?, val uptimeSeconds: Long?
)

// Static Linux probe. No user input, shell history, PTY output or elevated privileges.
internal const val METRICS_COMMAND = """export LC_ALL=C
head -n 1 /proc/stat
awk '/^MemTotal:|^MemAvailable:/ {print ${'$'}1, ${'$'}2}' /proc/meminfo
awk '{print "uptime", ${'$'}1}' /proc/uptime
df -Pk / | awk 'END {print "disk", ${'$'}2, ${'$'}3}'
sleep 1
head -n 1 /proc/stat"""

internal fun parseMetrics(output: String): ServerMetrics {
    val rows = output.lineSequence().map { it.trim().split(Regex("\\s+")) }.toList()
    fun number(name: String, index: Int = 1) = rows.firstOrNull { it.first() == name }?.getOrNull(index)
    fun capacity(total: Long?, used: Long?) = if (total != null && total > 0 && used != null && used in 0..total)
        Capacity(used, total) else null
    val total = number("MemTotal:")?.toLongOrNull()
    val available = number("MemAvailable:")?.toLongOrNull()
    val cpuTicks = rows.filter { it.first() == "cpu" }.mapNotNull { row ->
        // The guest counters are already included in user/nice. Idle includes iowait.
        val ticks = row.drop(1).take(8).map { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: return@mapNotNull null }
        if (ticks.size < 4) null else ticks.sum() to (ticks[3] + ticks.getOrElse(4) { 0L })
    }
    val cpu = if (cpuTicks.size == 2) {
        val elapsed = cpuTicks.last().first - cpuTicks.first().first
        val idle = cpuTicks.last().second - cpuTicks.first().second
        if (elapsed > 0 && idle in 0..elapsed) 1f - idle.toFloat() / elapsed else null
    } else null
    val memory = capacity(total, if (total != null && available != null) total - available else null)
    val disk = capacity(number("disk")?.toLongOrNull(), number("disk", 2)?.toLongOrNull())
    val uptime = number("uptime")?.substringBefore('.')?.toLongOrNull()?.takeIf { it >= 0 }
    if (cpu == null && memory == null && disk == null && uptime == null) throw IOException("No Linux metrics")
    return ServerMetrics(cpu, memory, disk, uptime)
}

internal data class DockerContainer(val name: String, val image: String, val state: String)

internal const val DOCKER_COMMAND = "docker ps --all --format '{{.Names}}|{{.Image}}|{{.State}}'"

internal fun parseContainers(output: String): List<DockerContainer> = output.lineSequence()
    .filter { it.isNotBlank() }
    .map { line ->
        val fields = line.split('|')
        if (fields.size != 3 || fields.any { it.isBlank() || it.any(Char::isISOControl) }) {
            throw IOException("Invalid container listing")
        }
        DockerContainer(fields[0], fields[1], fields[2])
    }.sortedBy { it.name.lowercase() }.toList()

internal enum class DockerAction(val verb: String) { START("start"), STOP("stop"), RESTART("restart") }

internal data class ContainerDetail(
    val status: String, val startedAt: String, val exitCode: Int?, val restarts: Int?, val policy: String, val ports: List<String>
)

// Container names come from `docker ps`, but only conservative names reach a shell command.
private val DOCKER_NAME = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")
internal fun isControllableContainer(name: String) = DOCKER_NAME.matches(name)

internal fun dockerDetailCommand(name: String): String {
    require(isControllableContainer(name)) { "Invalid container name" }
    return "docker inspect --format '{{.State.Status}}|{{.State.StartedAt}}|{{.State.ExitCode}}|{{.RestartCount}}|" +
        "{{.HostConfig.RestartPolicy.Name}}|{{range ${'$'}p, ${'$'}_ := .NetworkSettings.Ports}}{{${'$'}p}} {{end}}' $name 2>&1"
}

// The last 200 lines, bounded again by size. Logs are displayed on this phone only.
internal fun dockerLogsCommand(name: String): String {
    require(isControllableContainer(name)) { "Invalid container name" }
    return "docker logs --tail 200 --timestamps $name 2>&1 | tail -c 65536"
}

internal fun dockerActionCommand(name: String, action: DockerAction): String {
    require(isControllableContainer(name)) { "Invalid container name" }
    return "docker ${action.verb} $name 2>&1"
}

internal fun parseContainerDetail(output: String): ContainerDetail {
    val fields = output.trim().lineSequence().firstOrNull().orEmpty().split('|', limit = 6)
    if (fields.size != 6 || fields[0].isBlank() || fields.any { it.any(Char::isISOControl) }) throw IOException("Invalid container detail")
    return ContainerDetail(fields[0], fields[1].takeUnless { it.startsWith("0001-") }.orEmpty(),
        fields[2].toIntOrNull(), fields[3].toIntOrNull(), fields[4], fields[5].split(' ').filter { it.isNotBlank() })
}

internal suspend fun readContainerDetail(session: Session, name: String): ContainerDetail = withContext(Dispatchers.IO) {
    parseContainerDetail(readProbe(session, dockerDetailCommand(name), 16 * 1024, requireSuccess = true))
}

internal suspend fun readContainerLogs(session: Session, name: String): String = withContext(Dispatchers.IO) {
    readProbe(session, dockerLogsCommand(name), 96 * 1024).trimEnd('\n', '\r')
}

internal suspend fun runContainerAction(session: Session, name: String, action: DockerAction) = withContext(Dispatchers.IO) {
    // stop and restart wait for the container's grace period. A timeout leaves the result unknown.
    readProbe(session, dockerActionCommand(name, action), 4 * 1024, requireSuccess = true, timeoutMs = 45_000)
    Unit
}

internal suspend fun readServerMetrics(session: Session): ServerMetrics =
    parseMetrics(readProbe(session, METRICS_COMMAND, 8192))

internal suspend fun readBackupStatus(session: Session, path: String): String =
    readProbe(session, com.example.data.monitor.backupStatusCommand(path), 8 * 1024, requireSuccess = true)

internal suspend fun readSecurityAudit(session: Session): List<com.example.data.monitor.AuditFinding> =
    com.example.data.monitor.parseAudit(readProbe(session, com.example.data.monitor.AUDIT_COMMAND, 64 * 1024, timeoutMs = 45_000))

internal suspend fun readServices(session: Session): List<com.example.data.monitor.ServiceUnit> =
    com.example.data.monitor.parseServices(readProbe(session, com.example.data.monitor.SERVICES_COMMAND, 256 * 1024, requireSuccess = true))

internal suspend fun readServiceStates(session: Session, names: List<String>): Map<String, Boolean?> =
    com.example.data.monitor.parseServiceStates(names,
        readProbe(session, com.example.data.monitor.serviceStatesCommand(names), 16 * 1024, requireSuccess = true))

internal suspend fun readServiceDetail(session: Session, name: String): com.example.data.monitor.ServiceDetail =
    com.example.data.monitor.parseServiceDetail(readProbe(session, com.example.data.monitor.serviceDetailCommand(name), 16 * 1024, requireSuccess = true))

internal suspend fun readServiceLogs(session: Session, name: String): String =
    readProbe(session, com.example.data.monitor.serviceLogsCommand(name), 96 * 1024).trimEnd('\n', '\r')

internal suspend fun readGuard(session: Session): com.example.data.guard.GuardReport =
    com.example.data.guard.parseGuard(readProbe(session, com.example.data.guard.GUARD_COMMAND, 768 * 1024, timeoutMs = 45_000))

internal suspend fun readWeb(session: Session): com.example.data.web.WebReport =
    com.example.data.web.parseWeb(readProbe(session, com.example.data.web.WEB_COMMAND, 768 * 1024, timeoutMs = 45_000))

internal suspend fun readContainers(session: Session): List<DockerContainer> = withContext(Dispatchers.IO) {
    parseContainers(readProbe(session, DOCKER_COMMAND, 128 * 1024))
}

internal const val TMUX_VERSION_COMMAND = "tmux -V"

internal suspend fun supportsTmux(session: Session): Boolean =
    readProbe(session, TMUX_VERSION_COMMAND, 1024).lineSequence().any { it.startsWith("tmux ") }

internal suspend fun readTmuxHistory(session: Session, target: TmuxTarget): List<String> = withContext(Dispatchers.IO) {
    // Exact session, current window and active pane. No shell input, mouse setting or paste buffer.
    val command = "tmux capture-pane -p -S -1000 -t '=${target.name}:'"
    readProbe(session, command, 512 * 1024, requireSuccess = true).trimEnd('\n', '\r')
        .lineSequence().take(2048).map { it.take(4096) }.toList().asReversed()
}

private suspend fun readProbe(session: Session, command: String, limit: Int, requireSuccess: Boolean = false,
    timeoutMs: Long = 8_000): String = withContext(Dispatchers.IO) {
    val channel = session.openChannel("exec") as ChannelExec
    try {
        channel.setCommand(command)
        val input = channel.inputStream
        channel.connect(5_000)
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        withTimeoutOrNull(timeoutMs) {
            while (true) {
                if (input.available() > 0) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (bytes.size() + n > limit) throw IOException("Probe response too large")
                    bytes.write(buffer, 0, n)
                } else if (channel.isClosed) break else delay(50)
            }
            // An empty successful list is different from a missing CLI or denied socket.
            val text = bytes.toString("UTF-8")
            if (requireSuccess && channel.exitStatus != 0) {
                // Docker's own message (for example permission denied) helps; it never contains our credentials.
                throw IOException(text.trim().lineSequence().firstOrNull().orEmpty().take(200).ifBlank { "Command failed" })
            }
            if (command == DOCKER_COMMAND && channel.exitStatus != 0) throw IOException("Docker unavailable")
            if (command == TMUX_VERSION_COMMAND) {
                if (channel.exitStatus < 0) throw IOException("SSH closed before tmux returned a status")
                if (channel.exitStatus != 0) return@withTimeoutOrNull ""
            }
            text
        } ?: throw IOException("Probe timed out")
    } finally {
        channel.disconnect()
    }
}
