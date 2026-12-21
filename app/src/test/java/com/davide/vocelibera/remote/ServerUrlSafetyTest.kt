package com.davide.vocelibera.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerUrlSafetyTest {
    @Test
    fun classifyServerUrlSafety() {
        assertEquals(ServerUrlSafety.TAILSCALE,
            classifyServerUrl("http://100.120.158.52:8770"))
        assertEquals(ServerUrlSafety.TAILSCALE,
            classifyServerUrl("http://dav-pc.tail1234.ts.net:8770"))
        assertEquals(ServerUrlSafety.PUBLIC_HTTP,
            classifyServerUrl("http://100.200.1.1:8770"))
        assertEquals(ServerUrlSafety.LAN,
            classifyServerUrl("http://192.168.1.157:8770"))
        assertEquals(ServerUrlSafety.LAN,
            classifyServerUrl("http://10.0.0.5:8770"))
        assertEquals(ServerUrlSafety.LAN,
            classifyServerUrl("http://172.16.0.5:8770"))
        assertEquals(ServerUrlSafety.PUBLIC_HTTP,
            classifyServerUrl("http://8.8.8.8:8770"))
        assertEquals(ServerUrlSafety.PUBLIC_HTTP,
            classifyServerUrl("http://example.com:8770"))
        assertEquals(ServerUrlSafety.HTTPS,
            classifyServerUrl("https://example.com:8770"))
        assertNull(classifyServerUrl("  "))
    }
}
