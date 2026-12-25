package com.example.data.monitor

/** ufw, firewalld and, as root, the packet filter rules. */
internal const val FIREWALL_COMMAND = """awk -F= '/^ENABLED=/{print "ufw", ${'$'}2}' /etc/ufw/ufw.conf 2>/dev/null
echo "unit firewalld ${'$'}(systemctl is-active firewalld 2>/dev/null)"
if [ "${'$'}(id -u)" = 0 ]; then
  if [ -d /sys/module/nf_tables ] && command -v nft >/dev/null; then
    rules=${'$'}(nft list ruleset 2>/dev/null) && printf '%s\n' "${'$'}rules" | awk '/hook input/ && /policy drop/{p=1} /(^|[ \t])(drop|reject)([ \t;]|${'$'})/{d=1} END{print "rules", p+0, d+0}'
  elif grep -qx filter /proc/net/ip_tables_names 2>/dev/null; then
    rules=${'$'}(iptables -S 2>/dev/null) && printf '%s\n' "${'$'}rules" | awk '/^-P INPUT DROP/{p=1} /^-A .*-j (DROP|REJECT)/{d=1} END{print "rules", p+0, d+0}'
  fi
fi"""

/**
 * Read-only facts about a Linux server, using only what the account may already read. No sudo, no
 * package list refresh, and apt runs as a simulation without writing its cache. A fact that could
 * not be read is left out, so it can never be mistaken for a good result.
 */
internal const val AUDIT_COMMAND = """export LC_ALL=C PATH="${'$'}PATH:/usr/sbin:/sbin"
echo "uid ${'$'}(id -u)"
sshd -T 2>/dev/null | awk '/^(permitrootlogin|passwordauthentication|kbdinteractiveauthentication|challengeresponseauthentication|usepam) /{print "sshd", ${'$'}1, ${'$'}2}'
$FIREWALL_COMMAND
for u in fail2ban crowdsec sshguard; do echo "unit ${'$'}u ${'$'}(systemctl is-active ${'$'}u 2>/dev/null)"; done
if command -v apt-get >/dev/null; then
  if sim=${'$'}(apt-get -s -o Debug::NoLocking=true -o Dir::Cache::pkgcache="" -o Dir::Cache::srcpkgcache="" dist-upgrade 2>/dev/null); then
    printf '%s\n' "${'$'}sim" | awk '/^Inst /{n++; if (tolower(${'$'}0) ~ /security/) s++} END{print "updates", n+0, s+0}'
  fi
  lists=${'$'}(stat -c %Y /var/lib/apt/periodic/update-success-stamp /var/lib/apt/lists/partial /var/cache/apt/pkgcache.bin 2>/dev/null | sort -n | tail -n 1)
  [ -n "${'$'}lists" ] && echo "lists ${'$'}(( (${'$'}(date +%s) - lists) / 86400 ))"
  every=${'$'}(apt-config dump APT::Periodic::Unattended-Upgrade 2>/dev/null | awk -F'"' '{v=${'$'}2} END{print v}')
  command -v unattended-upgrade >/dev/null || every=0
  echo "auto ${'$'}{every:-0} ${'$'}(systemctl is-enabled apt-daily-upgrade.timer 2>/dev/null)"
fi
if [ -e /run/reboot-required ]; then echo "reboot yes"; elif [ -d /usr/share/unattended-upgrades ] || [ -e /usr/share/update-notifier/notify-reboot-required ]; then echo "reboot no"; fi
awk -F: '${'$'}3 == 0 {print "root", ${'$'}1}' /etc/passwd
if command -v ss >/dev/null && ports=${'$'}(ss -tln 2>/dev/null); then echo "ports yes"; printf '%s\n' "${'$'}ports" | awk 'NR != 1 {print "listen", ${'$'}4}'; fi
echo audit done"""

internal enum class AuditLevel { WARNING, UNKNOWN, INFO, OK }
internal enum class AuditCheck { ROOT_LOGIN, PASSWORD_LOGIN, FIREWALL, PORTS, UPDATES, REBOOT, AUTO_UPDATES, BRUTE_FORCE, ACCOUNTS }

/** [id] and [en] say what was read, and for a warning what the user could do about it. */
internal data class AuditFinding(val check: AuditCheck, val level: AuditLevel, val id: String, val en: String)

private const val STALE_LIST_DAYS = 7
private const val PORTS_SHOWN = 12
// Services that normally should not face the internet: remote shells, databases, caches, desktops, Docker's open API.
private val SENSITIVE_PORTS = mapOf(21 to "FTP", 23 to "Telnet", 445 to "SMB", 1433 to "SQL Server", 2375 to "Docker API",
    3306 to "MySQL", 3389 to "RDP", 5432 to "PostgreSQL", 5900 to "VNC", 5984 to "CouchDB", 6379 to "Redis",
    9200 to "Elasticsearch", 11211 to "Memcached", 27017 to "MongoDB")

/** Throws when the answer is incomplete: a cut-off audit must not look like a finished one. */
internal fun parseAudit(output: String): List<AuditFinding> {
    val rows = output.lineSequence().map { it.trim().split(Regex("\\s+")) }.filter { it.first().isNotEmpty() }.toList()
    if (rows.lastOrNull() != listOf("audit", "done")) throw java.io.IOException("Incomplete audit")
    fun row(name: String) = rows.firstOrNull { it.first() == name }
    fun number(name: String, index: Int = 1) = row(name)?.getOrNull(index)?.toIntOrNull()
    val ssh = rows.filter { it.first() == "sshd" && it.size == 3 }.associate { it[1] to it[2] }
    val units = rows.filter { it.first() == "unit" && it.size >= 2 }.associate { it[1] to it.getOrNull(2) }
    val found = mutableListOf<AuditFinding>()
    fun add(check: AuditCheck, level: AuditLevel, id: String, en: String) { found += AuditFinding(check, level, id, en) }
    val needsRoot = "Tidak bisa dibaca dengan akun SSH ini; biasanya perlu root." to "Not readable with this SSH account; it usually needs root."

    when (val value = ssh["permitrootlogin"]) {
        null -> add(AuditCheck.ROOT_LOGIN, AuditLevel.UNKNOWN, needsRoot.first, needsRoot.second)
        "yes" -> add(AuditCheck.ROOT_LOGIN, AuditLevel.WARNING, "Root boleh login, termasuk dengan kata sandi bila kata sandi aktif. Pertimbangkan akun biasa atau hanya SSH key.",
            "Root may sign in, also with a password if passwords are on. Consider a regular account or SSH keys only.")
        else -> add(AuditCheck.ROOT_LOGIN, AuditLevel.OK, "Dibatasi (PermitRootLogin $value).", "Restricted (PermitRootLogin $value).")
    }
    val interactive = ssh["kbdinteractiveauthentication"] ?: ssh["challengeresponseauthentication"]
    val passwords = ssh["passwordauthentication"]?.let { it == "yes" || (interactive == "yes" && ssh["usepam"] == "yes") }
    when (passwords) {
        null -> add(AuditCheck.PASSWORD_LOGIN, AuditLevel.UNKNOWN, needsRoot.first, needsRoot.second)
        true -> add(AuditCheck.PASSWORD_LOGIN, AuditLevel.WARNING, "Login kata sandi aktif. Matikan hanya setelah login dengan SSH key terbukti berhasil.",
            "Password login is on. Turn it off only after signing in with an SSH key has worked.")
        false -> add(AuditCheck.PASSWORD_LOGIN, AuditLevel.OK, "Login kata sandi mati.", "Password login is off.")
    }

    val dropsByDefault = number("rules") == 1
    when {
        row("ufw")?.getOrNull(1).equals("yes", true) -> add(AuditCheck.FIREWALL, AuditLevel.OK, "ufw diaktifkan.", "ufw is enabled.")
        units["firewalld"] == "active" -> add(AuditCheck.FIREWALL, AuditLevel.OK, "firewalld aktif.", "firewalld is active.")
        dropsByDefault -> add(AuditCheck.FIREWALL, AuditLevel.OK, "Koneksi masuk ditolak secara bawaan.", "Incoming connections are dropped by default.")
        row("rules") == null -> add(AuditCheck.FIREWALL, AuditLevel.UNKNOWN, "ufw dan firewalld tidak aktif; aturan lain tidak bisa dibaca.",
            "ufw and firewalld are not active; other rules could not be read.")
        number("rules", 2) == 1 -> add(AuditCheck.FIREWALL, AuditLevel.INFO, "Ada aturan yang memblokir, tetapi bawaannya menerima. Periksa aturannya sendiri.",
            "Some rules block traffic, but the default is to accept. Review the rules yourself.")
        else -> add(AuditCheck.FIREWALL, AuditLevel.WARNING, "Tidak ada firewall di server ini. Penyedia VPS mungkin punya firewall sendiri yang tidak terlihat dari sini.",
            "No firewall on this server. Your VPS provider may have its own, which cannot be seen from here.")
    }

    if (row("ports") == null) add(AuditCheck.PORTS, AuditLevel.UNKNOWN, "Perintah ss tidak tersedia.", "The ss command is not available.")
    else {
        val open = rows.filter { it.first() == "listen" && it.size == 2 }.mapNotNull { listener(it[1]) }.filterNot { isLoopback(it.first) }
        val ports = open.map { it.second }.distinct().sorted()
        val exposed = open.filterNot { isPrivateAddress(it.first) }.map { it.second }.distinct().sorted()
            .mapNotNull { port -> SENSITIVE_PORTS[port]?.let { "$port ($it)" } }
        val list = ports.take(PORTS_SHOWN).joinToString(", ") + if (ports.size > PORTS_SHOWN) " +${ports.size - PORTS_SHOWN}" else ""
        when {
            exposed.isNotEmpty() -> add(AuditCheck.PORTS, AuditLevel.WARNING, "Layanan sensitif mendengarkan di luar localhost: ${exposed.joinToString(", ")}. Firewall mungkin tetap memblokirnya.",
                "Sensitive services listen beyond localhost: ${exposed.joinToString(", ")}. A firewall may still block them.")
            ports.isEmpty() -> add(AuditCheck.PORTS, AuditLevel.OK, "Tidak ada port TCP di luar localhost.", "No TCP ports beyond localhost.")
            else -> add(AuditCheck.PORTS, AuditLevel.INFO, "Port TCP di luar localhost: $list.", "TCP ports beyond localhost: $list.")
        }
    }

    val pending = number("updates")
    val security = number("updates", 2) ?: 0
    val age = number("lists")
    when {
        pending == null -> add(AuditCheck.UPDATES, AuditLevel.UNKNOWN, "Tidak bisa dibaca. Hanya sistem dengan apt yang didukung.", "Could not be read. Only systems with apt are supported.")
        security > 0 -> add(AuditCheck.UPDATES, AuditLevel.WARNING, "$security pembaruan keamanan menunggu, dari $pending paket.", "$security security updates pending, out of $pending packages.")
        age == null || age > STALE_LIST_DAYS -> add(AuditCheck.UPDATES, AuditLevel.UNKNOWN,
            if (age == null) "Umur daftar paket tidak diketahui." else "Daftar paket berumur $age hari, jadi pembaruan baru bisa terlewat.",
            if (age == null) "The age of the package lists is unknown." else "The package lists are $age days old, so newer updates may be missing.")
        pending > 0 -> add(AuditCheck.UPDATES, AuditLevel.INFO, "$pending paket bisa diperbarui; tidak ada yang bertanda keamanan.", "$pending packages can be updated; none is marked as security.")
        else -> add(AuditCheck.UPDATES, AuditLevel.OK, "Tidak ada pembaruan menunggu.", "No updates pending.")
    }
    when (row("reboot")?.getOrNull(1)) {
        "yes" -> add(AuditCheck.REBOOT, AuditLevel.WARNING, "Server perlu dinyalakan ulang agar pembaruan berlaku.", "A restart is needed for updates to take effect.")
        "no" -> add(AuditCheck.REBOOT, AuditLevel.OK, "Tidak ada permintaan nyalakan ulang.", "No restart requested.")
        else -> add(AuditCheck.REBOOT, AuditLevel.UNKNOWN, "Sistem ini tidak mencatatnya.", "This system does not record it.")
    }
    val auto = row("auto")
    when {
        auto == null -> add(AuditCheck.AUTO_UPDATES, AuditLevel.UNKNOWN, "Hanya sistem dengan apt yang didukung.", "Only systems with apt are supported.")
        auto.getOrNull(1) != "0" && auto.getOrNull(2) == "enabled" -> add(AuditCheck.AUTO_UPDATES, AuditLevel.OK, "unattended-upgrades aktif.", "unattended-upgrades is on.")
        else -> add(AuditCheck.AUTO_UPDATES, AuditLevel.INFO, "Pembaruan otomatis tidak aktif.", "Automatic updates are not on.")
    }

    val guards = listOf("fail2ban", "crowdsec", "sshguard")
    val guard = guards.firstOrNull { units[it] == "active" }
    when {
        guard != null -> add(AuditCheck.BRUTE_FORCE, AuditLevel.OK, "$guard aktif.", "$guard is active.")
        guards.any { units[it] == null } -> add(AuditCheck.BRUTE_FORCE, AuditLevel.UNKNOWN, "Status layanan tidak bisa dibaca.", "Service states could not be read.")
        passwords == true -> add(AuditCheck.BRUTE_FORCE, AuditLevel.WARNING, "fail2ban, crowdsec, atau sshguard tidak aktif, sedangkan login kata sandi aktif.",
            "fail2ban, crowdsec or sshguard is not active while password login is on.")
        else -> add(AuditCheck.BRUTE_FORCE, AuditLevel.INFO, "fail2ban, crowdsec, atau sshguard tidak aktif.", "fail2ban, crowdsec or sshguard is not active.")
    }
    val roots = rows.filter { it.first() == "root" && it.size == 2 }.map { it[1] }
    val extra = roots - "root"
    when {
        roots.isEmpty() -> add(AuditCheck.ACCOUNTS, AuditLevel.UNKNOWN, "Daftar akun tidak bisa dibaca.", "The account list could not be read.")
        extra.isNotEmpty() -> add(AuditCheck.ACCOUNTS, AuditLevel.WARNING, "Akun lain dengan hak root (UID 0): ${extra.joinToString(", ")}.", "Other accounts with root rights (UID 0): ${extra.joinToString(", ")}.")
        else -> add(AuditCheck.ACCOUNTS, AuditLevel.OK, "Hanya root yang memiliki UID 0.", "Only root has UID 0.")
    }
    return found.sortedBy { it.level }
}

/** "0.0.0.0:22", "*:80", "[::1]:631" and "127.0.0.53%lo:53" as address and port. */
private fun listener(value: String): Pair<String, Int>? {
    val port = value.substringAfterLast(':', "").toIntOrNull() ?: return null
    val address = value.substringBeforeLast(':').removePrefix("[").removeSuffix("]").substringBefore('%').lowercase()
    return address.removePrefix("::ffff:") to port
}

private fun isLoopback(address: String) = address == "::1" || address.startsWith("127.")

private fun isPrivateAddress(address: String): Boolean {
    if (':' in address) return listOf("fc", "fd", "fe80").any(address::startsWith)
    val parts = address.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4) return false
    return parts[0] == 10 || (parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && parts[1] in 16..31) ||
        (parts[0] == 100 && parts[1] in 64..127) || (parts[0] == 169 && parts[1] == 254)
}

/** The last audit of each server, for as long as the app process lives. Never written to storage. */
internal object AuditResults {
    data class Result(val time: Long, val findings: List<AuditFinding>)
    val byServer = androidx.compose.runtime.mutableStateMapOf<String, Result>()
}
