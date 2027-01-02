package com.spybot.core.service

import com.spybot.core.security.MergedUserPrincipal
import org.springframework.stereotype.Service

sealed interface LoginCodeResult {
    data class Success(
        val principal: MergedUserPrincipal,
    ) : LoginCodeResult

    /** The code was issued once but can no longer be used: too old, already used, or merged away. */
    data object Expired : LoginCodeResult

    data object Invalid : LoginCodeResult
}

@Service
class AuthenticationService(
    private val mergedUserQueries: MergedUserQueries,
) {
    /** The principal of an account that may log in; null for unknown and merged-away accounts. */
    fun loadPrincipal(userId: Long): MergedUserPrincipal? =
        mergedUserQueries
            .findMergedUserById(userId)
            ?.takeUnless { it.obsolete }
            ?.let(::MergedUserPrincipal)

    fun redeemLoginCode(code: String?): LoginCodeResult {
        if (code.isNullOrBlank()) {
            return LoginCodeResult.Invalid
        }
        val userId =
            mergedUserQueries.redeemLoginLink(code)
                ?: return if (mergedUserQueries.loginLinkExists(code)) LoginCodeResult.Expired else LoginCodeResult.Invalid
        return loadPrincipal(userId)?.let(LoginCodeResult::Success) ?: LoginCodeResult.Invalid
    }
}
