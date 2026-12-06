package com.spybot.core.service

import com.spybot.core.jooq.double
import com.spybot.core.jooq.int
import com.spybot.core.jooq.long
import com.spybot.core.jooq.offsetDateTime
import com.spybot.core.jooq.string
import com.spybot.core.model.ChannelDetailView
import com.spybot.core.model.ChannelHeatCell
import com.spybot.core.model.ChannelMonthPoint
import com.spybot.core.model.ChannelOccupant
import com.spybot.core.model.ChannelPeak
import com.spybot.core.model.ChannelRankEntry
import com.spybot.core.model.ChannelTopUser
import com.spybot.core.model.InactiveChannels
import com.spybot.core.model.RelatedChannel
import com.spybot.core.teamspeak.unescapeTeamSpeak
import org.jooq.DSLContext
import org.springframework.stereotype.Service
import java.time.YearMonth

/**
 * Per-channel statistics for the channel page. "Last year" is the rolling 12 months before
 * now, like the channel popularity chart on the home page; an open session counts up to now.
 * Layout-only channels (names containing "spacer") are not real channels and never listed.
 */
@Service
class ChannelQueries(
    private val dsl: DSLContext,
) {
    /** All channels people spent time in over the last year, most popular first. */
    fun ranking(): List<ChannelRankEntry> {
        val rows =
            dsl.fetch(
                """
                SELECT c.id, c.name,
                    SUM(EXTRACT(EPOCH FROM (COALESCE(a.endtime, NOW()) - a.starttime))) / 3600 AS hours
                FROM tsuseractivity a
                JOIN tschannel c ON a.cid = c.id
                WHERE a.starttime > NOW() - INTERVAL '1 YEAR' AND c.name NOT LIKE '%spacer%'
                GROUP BY c.id, c.name
                ORDER BY hours DESC, c.id
                """.trimIndent(),
            )
        val total = rows.sumOf { it.double("hours") }
        return rows.mapIndexed { index, row ->
            val name = unescapeTeamSpeak(row.string("name"))
            ChannelRankEntry(
                id = row.int("id"),
                name = name,
                rank = index + 1,
                hours = row.double("hours"),
                sharePercent = if (total > 0) 100 * row.double("hours") / total else 0.0,
                inactive = InactiveChannels.isInactive(name),
            )
        }
    }

    /** Everything on the channel page for one channel, or null when the channel doesn't exist. */
    fun detail(channelId: Int): ChannelDetailView? {
        val channel =
            dsl.fetchOne("SELECT id, name FROM tschannel WHERE id = ? AND name NOT LIKE '%spacer%'", channelId)
                ?: return null
        val name = unescapeTeamSpeak(channel.string("name"))
        val ranking = ranking()
        val entry = ranking.firstOrNull { it.id == channelId }

        val totals =
            dsl.fetchOne(
                """
                SELECT
                    COALESCE(SUM(EXTRACT(EPOCH FROM (COALESCE(endtime, NOW()) - starttime))) / 3600, 0) AS hours_all,
                    COUNT(DISTINCT CASE WHEN starttime > NOW() - INTERVAL '1 YEAR' THEN tsuserid END) AS users_year,
                    MIN(starttime) AS first_activity
                FROM tsuseractivity
                WHERE cid = ?
                """.trimIndent(),
                channelId,
            )!!

        val buckets = hourBuckets(channelId)

        return ChannelDetailView(
            id = channelId,
            name = name,
            inactive = InactiveChannels.isInactive(name),
            rank = entry?.rank,
            channelCount = ranking.size,
            hoursLastYear = entry?.hours ?: 0.0,
            hoursAllTime = totals.double("hours_all"),
            sharePercent = entry?.sharePercent ?: 0.0,
            uniqueUsersLastYear = totals.int("users_year"),
            firstActivity = totals.offsetDateTime("first_activity"),
            peak = peak(channelId),
            occupants = occupants(channelId),
            topUsers = topUsers(channelId),
            months = months(buckets),
            heat = heat(buckets),
            related = related(channelId),
        )
    }

    /** The most users in the channel at once over the last year: a sweep line over starts (+1) and ends (-1). */
    private fun peak(channelId: Int): ChannelPeak? =
        dsl
            .fetchOne(
                """
                WITH sessions AS (
                    SELECT starttime, COALESCE(endtime, NOW()) AS endtime
                    FROM tsuseractivity
                    WHERE cid = ? AND starttime > NOW() - INTERVAL '1 YEAR'
                ),
                events AS (
                    SELECT starttime AS at, 1 AS delta FROM sessions
                    UNION ALL
                    SELECT endtime AS at, -1 AS delta FROM sessions
                ),
                running AS (
                    SELECT at, SUM(delta) OVER (ORDER BY at, delta) AS online FROM events
                )
                SELECT at, online FROM running ORDER BY online DESC, at ASC LIMIT 1
                """.trimIndent(),
                channelId,
            )?.let { row ->
                val at = row.offsetDateTime("at")
                if (at == null || row.int("online") <= 0) null else ChannelPeak(row.int("online"), at)
            }

    private fun occupants(channelId: Int): List<ChannelOccupant> =
        dsl
            .fetch(
                """
                SELECT u.name, u.merged_user_id
                FROM tsuseractivity a
                JOIN tsuser u ON u.id = a.tsuserid
                WHERE a.cid = ? AND a.endtime IS NULL
                ORDER BY u.name
                """.trimIndent(),
                channelId,
            ).map {
                ChannelOccupant(
                    name = unescapeTeamSpeak(it.string("name")),
                    mergedUserId = it.get("merged_user_id", Long::class.javaObjectType),
                )
            }

    /** The people who spent the most time in the channel over the last year, merged accounts only. */
    private fun topUsers(channelId: Int): List<ChannelTopUser> =
        dsl
            .fetch(
                """
                SELECT mu.id AS user_id, mu.name AS user_name,
                    SUM(EXTRACT(EPOCH FROM (COALESCE(a.endtime, NOW()) - a.starttime))) / 3600 AS hours,
                    COUNT(DISTINCT a.starttime::date) AS visit_days
                FROM tsuseractivity a
                JOIN tsuser tu ON tu.id = a.tsuserid
                JOIN spybot_mergeduser mu ON mu.id = tu.merged_user_id
                WHERE a.cid = ? AND a.starttime > NOW() - INTERVAL '1 YEAR'
                GROUP BY mu.id, mu.name
                ORDER BY hours DESC, mu.id
                LIMIT $TOP_USERS
                """.trimIndent(),
                channelId,
            ).map {
                ChannelTopUser(
                    userId = it.long("user_id"),
                    userName = unescapeTeamSpeak(it.string("user_name")),
                    hours = it.double("hours"),
                    visitDays = it.int("visit_days"),
                )
            }

    /**
     * Hours per hour-of-day bucket and calendar month, cut at hour borders so a session
     * spanning midnight lands in both days. Both the monthly chart and the weekday/hour heatmap
     * are folded from this one scan.
     */
    private fun hourBuckets(channelId: Int): List<HourBucket> =
        dsl
            .fetch(
                """
                WITH sessions AS (
                    SELECT starttime, COALESCE(endtime, NOW()) AS endtime
                    FROM tsuseractivity
                    WHERE cid = ? AND starttime > NOW() - INTERVAL '1 YEAR'
                        AND COALESCE(endtime, NOW()) > starttime
                ),
                buckets AS (
                    SELECT g AS bucket,
                        EXTRACT(EPOCH FROM (LEAST(s.endtime, g + INTERVAL '1 HOUR') - GREATEST(s.starttime, g))) / 3600 AS hours
                    FROM sessions s, generate_series(date_trunc('hour', s.starttime), s.endtime, INTERVAL '1 HOUR') AS g
                )
                SELECT to_char(bucket, 'YYYY-MM') AS month,
                    EXTRACT(ISODOW FROM bucket)::int AS weekday,
                    EXTRACT(HOUR FROM bucket)::int AS hour,
                    SUM(hours) AS hours
                FROM buckets
                WHERE hours > 0
                GROUP BY 1, 2, 3
                """.trimIndent(),
                channelId,
            ).map { HourBucket(YearMonth.parse(it.string("month")), it.int("weekday"), it.int("hour"), it.double("hours")) }

    private fun months(buckets: List<HourBucket>): List<ChannelMonthPoint> {
        val byMonth = buckets.groupBy({ it.month }, { it.hours }).mapValues { it.value.sum() }
        val now = YearMonth.now()
        return (11 downTo 0).map { back ->
            val month = now.minusMonths(back.toLong())
            ChannelMonthPoint(month.toString(), byMonth[month] ?: 0.0)
        }
    }

    private fun heat(buckets: List<HourBucket>): List<ChannelHeatCell> =
        buckets
            .groupBy({ it.weekday to it.hour }, { it.hours })
            .map { (cell, hours) -> ChannelHeatCell(cell.first, cell.second, hours.sum()) }

    /** The channels that the channel's regulars also spend time in, by the number of users they share (last year). */
    private fun related(channelId: Int): List<RelatedChannel> =
        dsl
            .fetch(
                """
                WITH members AS (
                    SELECT DISTINCT tu.merged_user_id AS user_id
                    FROM tsuseractivity a
                    JOIN tsuser tu ON tu.id = a.tsuserid
                    WHERE a.cid = ? AND a.starttime > NOW() - INTERVAL '1 YEAR' AND tu.merged_user_id IS NOT NULL
                )
                SELECT c.id, c.name, COUNT(DISTINCT m.user_id) AS shared
                FROM tsuseractivity a
                JOIN tsuser tu ON tu.id = a.tsuserid
                JOIN members m ON m.user_id = tu.merged_user_id
                JOIN tschannel c ON c.id = a.cid
                WHERE a.cid <> ? AND a.starttime > NOW() - INTERVAL '1 YEAR' AND c.name NOT LIKE '%spacer%'
                GROUP BY c.id, c.name
                ORDER BY shared DESC, c.id
                LIMIT $RELATED
                """.trimIndent(),
                channelId,
                channelId,
            ).map { RelatedChannel(it.int("id"), unescapeTeamSpeak(it.string("name")), it.int("shared")) }

    private data class HourBucket(
        val month: YearMonth,
        val weekday: Int,
        val hour: Int,
        val hours: Double,
    )

    private companion object {
        const val TOP_USERS = 15
        const val RELATED = 5
    }
}
