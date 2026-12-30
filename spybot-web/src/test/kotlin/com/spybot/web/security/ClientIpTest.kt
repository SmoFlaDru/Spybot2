package com.spybot.web.security

import com.spybot.core.config.SpybotProperties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest

class ClientIpTest {
    private fun request(
        peer: String,
        forwarded: String? = null,
    ) = MockHttpServletRequest().apply {
        remoteAddr = peer
        forwarded?.let { addHeader("X-Forwarded-For", it) }
    }

    @Test
    fun `behind the proxy only the last forwarded entry counts`() {
        assertEquals("203.0.113.7", clientIp(request("172.18.0.2", "198.51.100.1, 203.0.113.7")))
        assertEquals("172.18.0.2", clientIp(request("172.18.0.2", "not-an-address")))
        assertEquals("172.18.0.2", clientIp(request("172.18.0.2")))
    }

    @Test
    fun `a direct public visitor cannot claim another address`() {
        assertEquals("198.51.100.1", clientIp(request("198.51.100.1", "203.0.113.7")))
    }

    @Test
    fun `without a database there is no location`() {
        assertNull(GeoLocator(SpybotProperties()).locate("8.8.8.8"))
        assertNull(GeoLocator(SpybotProperties(geoipDatabase = "/does/not/exist")).locate("8.8.8.8"))
    }
}
