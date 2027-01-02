package com.spybot.web

import com.spybot.core.model.TopUserWeek
import com.spybot.core.service.AwardService
import com.spybot.core.service.RecorderQueries
import com.spybot.core.service.StatisticsQueries
import com.spybot.jooq.tables.references.SPYBOT_NEWSEVENT
import org.jooq.DSLContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.OffsetDateTime

/** The home page lists news newest first and must show a week's awards as gold, silver, bronze. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WeeklyAwardNewsOrderTest {
    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var awardService: AwardService

    @Autowired
    private lateinit var recorderQueries: RecorderQueries

    @MockitoSpyBean
    private lateinit var statisticsQueries: StatisticsQueries

    @BeforeEach
    fun clearNews() {
        dsl.deleteFrom(SPYBOT_NEWSEVENT).execute()
    }

    @Test
    fun `weekly award news is listed gold, silver, bronze`() {
        val candidates =
            listOf("Alice", "Bob", "Cara").mapIndexed { index, name ->
                val identity = recorderQueries.createTeamSpeakIdentity(name, 100 + index, "uid-$name")
                TopUserWeek(12.0 - index, name, identity.mergedUserId)
            }
        doReturn(candidates).`when`(statisticsQueries).weeklyAwardCandidates()

        awardService.runEndOfWeekAwards()

        val events = statisticsQueries.recentEvents(0).events
        assertEquals(listOf("gold", "silver", "bronze"), events.map { metal(it.text) })
        // Distinct dates: the order comes from the data, not from how a tie happens to be broken.
        assertEquals(3, events.map { it.date }.distinct().size)
    }

    @Test
    fun `older award news sharing one date is listed gold, silver, bronze`() {
        // Many weeks, because Postgres happens to keep tied rows in insertion order on a tiny table.
        val firstWeek = OffsetDateTime.parse("2026-01-04T23:59:00Z")
        repeat(30) { week ->
            listOf("gold", "silver", "bronze").forEach { metal ->
                dsl
                    .insertInto(SPYBOT_NEWSEVENT)
                    .set(SPYBOT_NEWSEVENT.TEXT, "earned the $metal award")
                    .set(SPYBOT_NEWSEVENT.DATE, firstWeek.plusWeeks(week.toLong()))
                    .execute()
            }
        }

        val events = statisticsQueries.recentEvents(0).events

        val expected = List(4) { listOf("gold", "silver", "bronze") }.flatten().take(events.size)
        assertEquals(expected, events.map { metal(it.text) })
    }

    private fun metal(text: String): String? = Regex("earned the (\\w+) award").find(text)?.groupValues?.get(1)

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17.2")

        @DynamicPropertySource
        @JvmStatic
        fun registerProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgres::getJdbcUrl)
            registry.add("spring.datasource.username", postgres::getUsername)
            registry.add("spring.datasource.password", postgres::getPassword)
        }
    }
}
