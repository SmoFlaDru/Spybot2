package com.spybot.web.security

import org.springframework.beans.factory.ObjectProvider
import org.springframework.session.FindByIndexNameSessionRepository
import org.springframework.session.Session
import org.springframework.stereotype.Component

/**
 * The login sessions of one account, which Spring Session indexes by the merged-user id. The
 * repository is looked up on use: a context without a web server has none.
 */
@Component
class UserSessions(
    private val repository: ObjectProvider<FindByIndexNameSessionRepository<out Session>>,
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
}
