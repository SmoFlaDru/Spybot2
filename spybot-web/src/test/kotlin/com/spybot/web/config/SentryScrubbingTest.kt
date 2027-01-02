package com.spybot.web.config

import io.sentry.SentryEvent
import io.sentry.protocol.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SentryScrubbingTest {
    @Test
    fun `login codes and API keys are removed from request data`() {
        val event =
            SentryEvent().apply {
                request =
                    Request().apply {
                        url = "http://spybot/link_auth?code=secret"
                        queryString = "code=secret&x=1"
                    }
            }

        SentryScrubbing.scrub(event)

        assertEquals("http://spybot/link_auth?code=[redacted]", event.request!!.url)
        assertEquals("code=[redacted]&x=1", event.request!!.queryString)
        assertEquals(
            "GET https://api.steampowered.com/x?key=[redacted]&steamids=1",
            SentryScrubbing.redact("GET https://api.steampowered.com/x?key=ABC&steamids=1"),
        )
    }
}
