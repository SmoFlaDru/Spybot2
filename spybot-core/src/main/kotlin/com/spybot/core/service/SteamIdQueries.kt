package com.spybot.core.service

import com.spybot.core.jooq.notNull
import com.spybot.core.model.SteamIdView
import com.spybot.jooq.tables.references.SPYBOT_MERGEDUSER
import com.spybot.jooq.tables.references.SPYBOT_STEAMID
import org.jooq.DSLContext
import org.jooq.Records.mapping
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Steam accounts linked to a merged user. */
@Service
class SteamIdQueries(
    private val dsl: DSLContext,
) {
    fun steamIdsForUser(userId: Long): List<SteamIdView> =
        dsl
            .select(SPYBOT_STEAMID.ID.notNull(), SPYBOT_STEAMID.STEAM_ID.notNull(), SPYBOT_STEAMID.ACCOUNT_NAME)
            .from(SPYBOT_STEAMID)
            .where(SPYBOT_STEAMID.MERGED_USER_ID.eq(userId))
            .orderBy(SPYBOT_STEAMID.ID.desc())
            .fetch(mapping(::SteamIdView))

    /** Links the account unless the user already has [limit] of them; says whether it did. */
    @Transactional
    fun addSteamId(
        userId: Long,
        steamId: Long,
        accountName: String?,
        limit: Int,
    ): Boolean {
        // Locking the user row makes concurrent requests count one after the other.
        dsl
            .select(SPYBOT_MERGEDUSER.ID)
            .from(SPYBOT_MERGEDUSER)
            .where(SPYBOT_MERGEDUSER.ID.eq(userId))
            .forUpdate()
            .fetch()
        if (dsl.fetchCount(SPYBOT_STEAMID, SPYBOT_STEAMID.MERGED_USER_ID.eq(userId)) >= limit) {
            return false
        }
        dsl
            .insertInto(SPYBOT_STEAMID)
            .set(SPYBOT_STEAMID.STEAM_ID, steamId)
            .set(SPYBOT_STEAMID.ACCOUNT_NAME, accountName)
            .set(SPYBOT_STEAMID.MERGED_USER_ID, userId)
            .execute()
        return true
    }

    fun deleteSteamId(
        userId: Long,
        steamIdId: Long,
    ): Boolean =
        dsl
            .deleteFrom(SPYBOT_STEAMID)
            .where(SPYBOT_STEAMID.ID.eq(steamIdId))
            .and(SPYBOT_STEAMID.MERGED_USER_ID.eq(userId))
            .execute() > 0
}
