package com.spybot.web.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DeviceNameTest {
    @Test
    fun `browsers that claim to be other browsers are still told apart`() {
        val webKit = "AppleWebKit/605.1.15 (KHTML, like Gecko)"
        mapOf(
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) $webKit Version/18.0 Mobile Safari/604.1" to "Safari on iPhone",
            "Mozilla/5.0 (Windows NT 10.0) $webKit Chrome/140.0 Safari/537.36 Edg/140.0" to "Edge on Windows",
            "Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0" to "Firefox on Linux",
            "" to "Unknown device",
        ).forEach { (userAgent, expected) -> assertEquals(expected, deviceName(userAgent)) }
    }
}
