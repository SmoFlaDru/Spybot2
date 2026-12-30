package com.spybot.web.security

import org.springframework.beans.factory.ObjectProvider
import org.springframework.session.FindByIndexNameSessionRepository
import org.springframework.session.Session
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat

/**
 * The login sessions of one account, which Spring Session indexes by the merged-user id. The
 * repository is looked up on use: a context without a web server has none.
 */
@Component
class UserSessions(
    private val repository: ObjectProvider<FindByIndexNameSessionRepository<out Session>>,
    private val geoLocator: GeoLocator,
) {
    /** Signs the user out everywhere, except in the session [keepSessionId] if given. */
    fun endSessions(
        userId: Long,
        keepSessionId: String? = null,
    ) {
        val sessions = repository.getObject()
        sessions
            .findByPrincipalName(userId.toString())
            .keys
            .filter { it != keepSessionId }
            .forEach(sessions::deleteById)
    }

    fun endSessions(userId: Long) = endSessions(userId, keepSessionId = null)

    /** The user's live sessions, the current one first, then the most recently used. */
    fun list(
        userId: Long,
        currentSessionId: String?,
    ): List<LoginSession> =
        repository
            .getObject()
            .findByPrincipalName(userId.toString())
            .filterValues { !it.isExpired }
            .map { (sessionId, session) ->
                val details = session.getAttribute<LoginDetails>(LoginDetails.SESSION_ATTRIBUTE)
                LoginSession(
                    handle = handleOf(sessionId),
                    device = deviceName(details?.userAgent.orEmpty()),
                    method = details?.method?.label,
                    signedInAt = details?.signedInAt ?: session.creationTime,
                    lastActiveAt = session.lastAccessedTime,
                    current = sessionId == currentSessionId,
                    ipAddress = details?.ipAddress,
                    location = details?.ipAddress?.let(geoLocator::locate),
                )
            }.sortedWith(compareByDescending<LoginSession> { it.current }.thenByDescending { it.lastActiveAt })

    /** Ends one of the user's own sessions; false if they have none with this handle. */
    fun end(
        userId: Long,
        handle: String,
    ): Boolean {
        val sessions = repository.getObject()
        val sessionId = sessions.findByPrincipalName(userId.toString()).keys.firstOrNull { handleOf(it) == handle } ?: return false
        sessions.deleteById(sessionId)
        return true
    }

    companion object {
        /** What pages use to name a session. The session id itself is the login cookie and stays out of them. */
        fun handleOf(sessionId: String): String =
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(sessionId.toByteArray()))
    }
}

data class LoginSession(
    val handle: String,
    val device: String,
    val method: String?,
    val signedInAt: Instant,
    val lastActiveAt: Instant,
    val current: Boolean,
    val ipAddress: String?,
    val location: String?,
)
