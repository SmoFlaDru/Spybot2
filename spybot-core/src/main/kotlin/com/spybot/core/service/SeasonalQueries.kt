package com.spybot.core.service

import com.spybot.core.jooq.double
import com.spybot.core.jooq.int
import com.spybot.core.model.InactiveChannels
import com.spybot.core.model.MonthComparison
import com.spybot.core.model.MonthHours
import com.spybot.core.model.SeasonYear
import com.spybot.core.model.SeasonalView
import org.jooq.DSLContext
import org.springframework.stereotype.Service
import java.time.LocalDate

/**
 * Month-by-month activity for the seasonal comparison prototype. The raw session table goes back
 * to 2016 (hourlyactivity only to late 2022), so this is computed from tsuseractivity. A session
 * counts for the month it started in, which is exact enough for months-long comparisons.
 */
@Service
class SeasonalQueries(
    private val dsl: DSLContext,
) {
    fun monthly(): List<MonthHours> =
        dsl
            .fetch(
                """
                SELECT EXTRACT(YEAR FROM a.starttime)::int AS year,
                    EXTRACT(MONTH FROM a.starttime)::int AS month,
                    SUM(EXTRACT(EPOCH FROM (COALESCE(a.endtime, NOW()) - a.starttime))) / 3600 AS hours,
                    COUNT(DISTINCT tu.merged_user_id) AS users
                FROM tsuseractivity a
                JOIN tschannel c ON a.cid = c.id
                JOIN tsuser tu ON tu.id = a.tsuserid
                WHERE a.starttime >= MAKE_DATE(2016, 1, 1)
                    AND c.name NOT IN (${InactiveChannels.sqlList})
                    AND a.starttime < DATE_TRUNC('month', NOW())
                GROUP BY 1, 2
                ORDER BY 1, 2
                """.trimIndent(),
            ).map { MonthHours(it.int("year"), it.int("month"), it.double("hours"), it.int("users")) }

    fun view(today: LocalDate = LocalDate.now()): SeasonalView = build(monthly(), today)

    companion object {
        private val WINTER = listOf(12, 1, 2)
        private val SUMMER = listOf(6, 7, 8)

        /** Pure so it can be tested without a database. */
        fun build(
            months: List<MonthHours>,
            today: LocalDate,
        ): SeasonalView {
            val byKey = months.associateBy { it.year to it.month }
            val years = months.map { it.year }.distinct().sorted()

            fun avg(keys: List<Pair<Int, Int>>): Double? {
                val present = keys.mapNotNull { byKey[it]?.hours }
                // A season only counts when all three months are complete.
                return if (present.size == keys.size) present.average() else null
            }
            val seasons =
                years.map { y ->
                    SeasonYear(
                        year = y,
                        winterAvg = avg(listOf(y to 12, (y + 1) to 1, (y + 1) to 2)),
                        summerAvg = avg(SUMMER.map { y to it }),
                    )
                }

            val currentYear = today.year
            val comparison =
                (1..12).map { m ->
                    val past = years.filter { it < currentYear }.mapNotNull { byKey[it to m]?.hours }
                    MonthComparison(
                        month = m,
                        current = byKey[currentYear to m]?.hours,
                        pastAverage = if (past.isEmpty()) null else past.average(),
                        pastYears = past.size,
                    )
                }
            return SeasonalView(months, years, seasons, currentYear, comparison)
        }
    }
}
