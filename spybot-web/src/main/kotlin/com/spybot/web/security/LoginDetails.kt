package com.spybot.web.security

import jakarta.servlet.http.HttpServletRequest
import java.io.Serializable
import java.time.Duration
import java.time.Instant

enum class LoginMethod(
    val label: String,
) {
    TEAMSPEAK_LINK("TeamSpeak link"),
    PASSKEY("Passkey"),
}

/** How a login session began, kept in the session so that its owner can tell their sessions apart. */
data class LoginDetails(
    val method: LoginMethod,
    val userAgent: String,
    val signedInAt: Instant,
    /** Where the login came from. Null in sessions that began before this was recorded. */
    val ipAddress: String?,
) : Serializable {
    companion object {
        const val SESSION_ATTRIBUTE = "spybot.loginDetails"
        private const val MAX_USER_AGENT_LENGTH = 512
        private const val serialVersionUID = 1L

        /** How long a login lasts. The cookie's max-age in application.yml says the same. */
        val LIFETIME: Duration = Duration.ofDays(180)

        fun record(
            request: HttpServletRequest,
            method: LoginMethod,
        ) {
            val userAgent = request.getHeader("User-Agent").orEmpty().take(MAX_USER_AGENT_LENGTH)
            val session = request.session
            session.setAttribute(SESSION_ATTRIBUTE, LoginDetails(method, userAgent, Instant.now(), clientIp(request)))
            // Only logged-in sessions live this long; anonymous ones keep the short default.
            session.maxInactiveInterval = LIFETIME.toSeconds().toInt()
        }
    }
}
