package com.spybot.web.security

/**
 * Marks the current thread as verifying a login. Spring calls `UserCredentialRepository.save` both
 * for a registration and after a login, and only the former may create a row.
 */
object LoginScope {
    private val flag = ThreadLocal.withInitial { false }

    val active: Boolean
        get() = flag.get()

    fun <T> run(block: () -> T): T {
        flag.set(true)
        try {
            return block()
        } finally {
            flag.remove()
        }
    }
}
