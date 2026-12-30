package com.spybot.web.security

import jakarta.servlet.http.HttpServletRequest
import java.io.Serializable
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
) : Serializable {
    companion object {
        const val SESSION_ATTRIBUTE = "spybot.loginDetails"
        private const val MAX_USER_AGENT_LENGTH = 512
        private const val serialVersionUID = 1L

        fun record(
            request: HttpServletRequest,
            method: LoginMethod,
        ) {
            val userAgent = request.getHeader("User-Agent").orEmpty().take(MAX_USER_AGENT_LENGTH)
            request.session.setAttribute(SESSION_ATTRIBUTE, LoginDetails(method, userAgent, Instant.now()))
        }
    }
}
