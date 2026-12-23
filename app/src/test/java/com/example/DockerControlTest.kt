package com.example

import com.example.data.ssh.ContainerDetail
import com.example.data.ssh.DockerAction
import com.example.data.ssh.dockerActionCommand
import com.example.data.ssh.dockerDetailCommand
import com.example.data.ssh.dockerLogsCommand
import com.example.data.ssh.isControllableContainer
import com.example.data.ssh.parseContainerDetail
import org.junit.Assert.*
import org.junit.Test

class DockerControlTest {
    @Test fun onlyConservativeContainerNamesReachACommand() {
        listOf("web", "app-1", "db_primary", "9router", "a.b-c_d").forEach { assertTrue(it, isControllableContainer(it)) }
        listOf("", "-rf", "a b", "web;reboot", "\$(id)", "a\nb", "web,alias/web", "x".repeat(129), "../x", "`id`", "a|b", "a&b").forEach {
            assertFalse(it, isControllableContainer(it))
            assertTrue(runCatching { dockerActionCommand(it, DockerAction.RESTART) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { dockerLogsCommand(it) }.isFailure)
            assertTrue(runCatching { dockerDetailCommand(it) }.isFailure)
        }
    }

    @Test fun commandsAreFixedTemplatesWithBoundedOutput() {
        assertEquals("docker start web 2>&1", dockerActionCommand("web", DockerAction.START))
        assertEquals("docker stop web 2>&1", dockerActionCommand("web", DockerAction.STOP))
        assertEquals("docker restart web 2>&1", dockerActionCommand("web", DockerAction.RESTART))
        assertEquals("docker logs --tail 200 --timestamps web 2>&1 | tail -c 65536", dockerLogsCommand("web"))
        assertTrue(dockerDetailCommand("web").startsWith("docker inspect --format '"))
        assertTrue(dockerDetailCommand("web").endsWith(" web 2>&1"))
    }

    @Test fun detailParsingKeepsMissingValuesHonest() {
        val running = parseContainerDetail("running|2026-12-19T01:02:03.5Z|0|2|unless-stopped|80/tcp 443/tcp \n")
        assertEquals(ContainerDetail("running", "2026-12-19T01:02:03.5Z", 0, 2, "unless-stopped", listOf("80/tcp", "443/tcp")), running)
        val never = parseContainerDetail("created|0001-01-01T00:00:00Z|0|0||")
        assertEquals("", never.startedAt)
        assertEquals(emptyList<String>(), never.ports)
        assertTrue(runCatching { parseContainerDetail("Error: No such container: web") }.isFailure)
        assertTrue(runCatching { parseContainerDetail("") }.isFailure)
        assertTrue(runCatching { parseContainerDetail("running|x|0|0|no|\u0007") }.isFailure)
    }
}
