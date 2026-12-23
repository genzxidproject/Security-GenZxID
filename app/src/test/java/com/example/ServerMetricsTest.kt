package com.example

import com.example.data.model.ServiceLink
import com.example.data.ssh.Capacity
import com.example.data.ssh.parseMetrics
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class ServerMetricsTest {
    @Test fun linuxCountersUseDeltasNotBootAverages() {
        val snapshot = parseMetrics("""
            cpu  100 0 50 850 0 0 0 0 90 0
            MemTotal: 4096000
            MemAvailable: 1024000
            uptime 86403.23
            disk 10000 8000
            cpu  120 0 55 920 5 0 0 0 110 0
        """.trimIndent())
        assertEquals(.25f, snapshot.cpu!!, .001f)
        assertEquals(Capacity(3072000, 4096000), snapshot.memory)
        assertEquals(.8f, snapshot.root!!.fraction, .001f)
        assertEquals(86403L, snapshot.uptimeSeconds)
    }

    @Test fun missingOrInvalidMetricsAreNotReportedAsZero() {
        val snapshot = parseMetrics("cpu 1 2 3 4\ncpu 1 2 3 4\nMemTotal: 32\ndisk 0 90\nuptime 0.3")
        assertNull(snapshot.cpu)
        assertNull(snapshot.memory)
        assertNull(snapshot.root)
        assertEquals(0L, snapshot.uptimeSeconds)
        assertThrows(IOException::class.java) { parseMetrics("permission denied") }
    }

    @Test fun shortcutsCannotOverrideTheHostOrInjectCredentials() {
        val link = ServiceLink("Status", 443, true)
        assertEquals("https://server.local:443/", link.address("server.local"))
        assertEquals("http://[::1]:80/", ServiceLink("Local", 80, false).address("::1"))
        for (host in listOf("", "localhost@other", "host:77", "host/path", "host?url=", "user:password@host")) assertNull(link.address(host))
        assertNull(link.copy(port = 65536).address("host"))
    }
}
