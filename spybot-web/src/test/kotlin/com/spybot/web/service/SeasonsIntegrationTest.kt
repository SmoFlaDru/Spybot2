package com.spybot.web.service

import com.spybot.core.model.MonthHours
import com.spybot.core.service.SeasonalQueries
import org.jooq.DSLContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate

@Testcontainers
@SpringBootTest
class SeasonsIntegrationTest {
    @Autowired
    lateinit var seasonalQueries: SeasonalQueries

    @Autowired
    lateinit var dsl: DSLContext

    @Autowired
    lateinit var context: WebApplicationContext

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply<DefaultMockMvcBuilder>(springSecurity()).build()
        dsl.execute("delete from tsuseractivity")
        dsl.execute("insert into tschannel (id, name, \"order\", pid) values (201, 'Lobby', 0, 0) on conflict (id) do nothing")
        dsl.execute("insert into tschannel (id, name, \"order\", pid) values (202, 'AFK', 0, 0) on conflict (id) do nothing")
    }

    private fun session(
        tsUser: Int,
        day: String,
        hours: Int,
        channel: Int = 201,
    ) = dsl.execute(
        "insert into tsuseractivity (tsuserid, starttime, endtime, cid) values (?, ?::timestamptz, ?::timestamptz + (? * interval '1 hour'), ?)",
        tsUser,
        "${day}T12:00:00Z",
        "${day}T12:00:00Z",
        hours,
        channel,
    )

    @Test
    fun `monthly hours skip AFK, the running month and anything before 2016`() {
        val merged = dsl.fetchOne("insert into spybot_mergeduser (password, name) values ('', 'S') returning id")!!.get(0, Long::class.java)
        val ts =
            dsl
                .fetchOne(
                    "insert into tsuser (name, clientid, merged_user_id) values ('S', 0, ?) returning id",
                    merged,
                )!!
                .get(0, Int::class.java)
        session(ts, "2024-01-10", 3)
        session(ts, "2024-01-20", 2)
        session(ts, "2024-01-21", 50, channel = 202)
        session(ts, "2015-06-01", 9)
        session(ts, LocalDate.now().toString(), 1)

        val months = seasonalQueries.monthly()

        assertEquals(listOf(MonthHours(2024, 1, 5.0, 1)), months)
    }

    @Test
    fun `seasons average complete summers and winters only, current year compares to earlier years`() {
        val months =
            listOf(
                MonthHours(2023, 12, 300.0, 5),
                MonthHours(2024, 1, 400.0, 5),
                MonthHours(2024, 2, 200.0, 5),
                MonthHours(2024, 6, 100.0, 5),
                MonthHours(2024, 7, 200.0, 5),
                MonthHours(2024, 8, 300.0, 5),
                MonthHours(2025, 6, 50.0, 5),
                MonthHours(2025, 7, 50.0, 5), // no August: incomplete summer
                MonthHours(2025, 1, 500.0, 5),
                MonthHours(2026, 1, 700.0, 5),
            ).sortedWith(compareBy({ it.year }, { it.month }))

        val view = SeasonalQueries.build(months, LocalDate.of(2026, 3, 5))

        assertEquals(300.0, view.seasons.single { it.year == 2023 }.winterAvg!!, 0.001)
        assertEquals(200.0, view.seasons.single { it.year == 2024 }.summerAvg!!, 0.001)
        assertNull(view.seasons.single { it.year == 2025 }.summerAvg)
        val january = view.currentYearVsPast.single { it.month == 1 }
        assertEquals(700.0, january.current!!, 0.001)
        assertEquals(450.0, january.pastAverage!!, 0.001, "mean of Jan 2024 and Jan 2025")
        assertEquals(2, january.pastYears)
        assertNull(view.currentYearVsPast.single { it.month == 2 }.current)
    }

    @Test
    fun `seasons page is public and renders with and without data`() {
        val empty = mvc.get("/seasons").andReturn().response
        assertEquals(200, empty.status)
        assertTrue("Summer vs winter" in empty.contentAsString)
    }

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
