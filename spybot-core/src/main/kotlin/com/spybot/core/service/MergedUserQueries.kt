package com.spybot.core.service

import com.spybot.core.model.MergedUserView
import com.spybot.jooq.tables.references.SPYBOT_LOGINLINK
import com.spybot.jooq.tables.references.SPYBOT_MERGEDUSER
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Service
import java.security.MessageDigest
import java.time.Duration
import java.time.OffsetDateTime
import java.util.HexFormat

/** Merged users (the site account a TeamSpeak identity belongs to): lookup, last-seen, login links. */
@Service
class MergedUserQueries(
    private val dsl: DSLContext,
) {
    fun findMergedUserById(id: Long): MergedUserView? =
        dsl
            .selectMergedUser()
            .from(SPYBOT_MERGEDUSER)
            .where(SPYBOT_MERGEDUSER.ID.eq(id))
            .fetchOne(toMergedUser)

    /**
     * Uses up a login link and returns its user, or null when the code is unknown, expired or
     * already used. One statement, so two requests cannot both redeem the same code.
     */
    fun redeemLoginLink(code: String): Long? =
        dsl
            .update(SPYBOT_LOGINLINK)
            .set(SPYBOT_LOGINLINK.USED_AT, DSL.currentOffsetDateTime())
            .where(SPYBOT_LOGINLINK.CODE_HASH.eq(hashLoginCode(code)))
            .and(SPYBOT_LOGINLINK.USED_AT.isNull)
            .and(SPYBOT_LOGINLINK.EXPIRES_AT.gt(DSL.currentOffsetDateTime()))
            .returning(SPYBOT_LOGINLINK.USER_ID)
            .fetchOne()
            ?.get(SPYBOT_LOGINLINK.USER_ID)

    /** Whether this code was ever issued, however long ago. */
    fun loginLinkExists(code: String): Boolean = dsl.fetchExists(SPYBOT_LOGINLINK, SPYBOT_LOGINLINK.CODE_HASH.eq(hashLoginCode(code)))

    /** Records the visit. False when the account is gone or has been merged into another one. */
    fun touchLastSeen(userId: Long): Boolean =
        dsl
            .update(SPYBOT_MERGEDUSER)
            .set(SPYBOT_MERGEDUSER.LAST_LOGIN, DSL.currentOffsetDateTime())
            .where(SPYBOT_MERGEDUSER.ID.eq(userId))
            .returning(SPYBOT_MERGEDUSER.OBSOLETE)
            .fetchOne()
            ?.let { it.get(SPYBOT_MERGEDUSER.OBSOLETE) != true } ?: false

    fun mergedUserName(userId: Long): String? =
        dsl
            .select(SPYBOT_MERGEDUSER.NAME)
            .from(SPYBOT_MERGEDUSER)
            .where(SPYBOT_MERGEDUSER.ID.eq(userId))
            .fetchOne(SPYBOT_MERGEDUSER.NAME)

    fun createLoginLink(
        userId: Long,
        code: String,
    ) {
        dsl
            .insertInto(SPYBOT_LOGINLINK)
            .set(SPYBOT_LOGINLINK.CODE_HASH, hashLoginCode(code))
            .set(SPYBOT_LOGINLINK.USER_ID, userId)
            .set(SPYBOT_LOGINLINK.EXPIRES_AT, OffsetDateTime.now().plus(LOGIN_LINK_LIFETIME))
            .execute()
    }

    /** Login codes are random 128-bit values, so a plain fast hash is enough to store them. */
    private fun hashLoginCode(code: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.toByteArray()))

    companion object {
        val LOGIN_LINK_LIFETIME: Duration = Duration.ofHours(1)
    }
}
