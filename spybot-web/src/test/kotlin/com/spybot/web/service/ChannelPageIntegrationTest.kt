package com.spybot.web.service

import com.spybot.core.service.ChannelQueries
import org.jooq.DSLContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.OffsetDateTime

/**
 * The channel statistics are window functions, generate_series bucketing and a sweep line, so
 * they run against a real Postgres. The route tests go through the full security filter chain
 * with MockMvc: the page is public, unknown channels are 404.
 */
@Testcontainers
@SpringBootTest
class ChannelPageIntegrationTest {
    @Autowired
    lateinit var channelQueries: ChannelQueries

    @Autowired
    lateinit var dsl: DSLContext

    @Autowired
    lateinit var context: WebApplicationContext

    private lateinit var mvc: MockMvc

    private val lobby = 101
    private val raid = 102
    private val afk = 103
    private val spacer = 104

    @BeforeEach
    fun setUp() {
        mvc =
            MockMvcBuilders
                .webAppContextSetup(
                    context,
                ).apply<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(springSecurity())
                .build()
        dsl.execute("delete from tsuseractivity")
        for ((id, name) in listOf(lobby to "Lobby", raid to "Raid\\sRoom", afk to "AFK", spacer to "[spacer1]Fun")) {
            dsl.execute(
                "insert into tschannel (id, name, \"order\", pid) values (?, ?, 0, 0) on conflict (id) do update set name = excluded.name",
                id,
                name,
            )
        }
    }

    private fun newUser(name: String): Int {
        val mergedUserId =
            dsl
                .fetchOne("insert into spybot_mergeduser (password, name) values ('', ?) returning id", name)!!
                .get(0, Long::class.java)
        return dsl
            .fetchOne("insert into tsuser (name, clientid, merged_user_id) values (?, 0, ?) returning id", name, mergedUserId)!!
            .get(0, Int::class.java)
    }

    private fun session(
        tsUserId: Int,
        channel: Int,
        daysAgo: Long,
        hours: Double,
        startHour: Int = 20,
        open: Boolean = false,
    ) {
        val start =
            OffsetDateTime
                .now()
                .minusDays(daysAgo)
                .withHour(startHour)
                .withMinute(0)
                .withSecond(0)
                .withNano(0)
        dsl.execute(
            "insert into tsuseractivity (tsuserid, starttime, endtime, cid) values (?, ?::timestamptz, ?::timestamptz, ?)",
            tsUserId,
            start.toString(),
            if (open) null else start.plusSeconds((hours * 3600).toLong()).toString(),
            channel,
        )
    }

    @Test
    fun `ranking orders channels by hours of the last year and skips spacers`() {
        val alice = newUser("Alice")
        session(alice, lobby, 5, 2.0)
        session(alice, raid, 5, 6.0)
        session(alice, afk, 400, 50.0) // older than a year
        session(alice, spacer, 3, 9.0)

        val ranking = channelQueries.ranking()

        assertEquals(listOf(raid, lobby), ranking.map { it.id })
        assertEquals(listOf(1, 2), ranking.map { it.rank })
        assertEquals("Raid Room", ranking[0].name, "TeamSpeak escapes are undone")
        assertEquals(75.0, ranking[0].sharePercent, 0.01)
    }

    @Test
    fun `detail has the top users, occupants, peak, months, heat and related channels`() {
        val alice = newUser("Alice")
        val bob = newUser("Bob")
        val carol = newUser("Carol")
        session(alice, raid, 10, 3.0)
        session(alice, raid, 9, 2.0)
        session(bob, raid, 10, 1.0) // overlaps Alice's first session -> two at once
        session(carol, raid, 2, 3.5, open = false)
        session(alice, lobby, 8, 1.0)
        session(bob, lobby, 8, 1.0)
        session(carol, raid, 0, 0.0, startHour = OffsetDateTime.now().hour, open = true) // open: Carol is in the channel now
        session(carol, afk, 500, 100.0) // not this channel

        val detail = channelQueries.detail(raid)!!

        assertEquals("Raid Room", detail.name)
        assertEquals(1, detail.rank)
        // Alice 5 h, Carol 3.5 h (+ the open session), Bob 1 h.
        assertEquals(listOf("Alice", "Carol", "Bob"), detail.topUsers.map { it.userName })
        assertEquals(2, detail.topUsers.first { it.userName == "Alice" }.visitDays)
        assertEquals(listOf("Carol"), detail.occupants.map { it.name })
        assertNotNull(detail.occupants.single().mergedUserId)
        assertEquals(2, detail.peak!!.clients, "Alice and Bob overlapped")
        assertEquals(12, detail.months.size)
        assertEquals(detail.hoursLastYear, detail.months.sumOf { it.hours }, 1.0, "the monthly buckets add up to the channel's hours")
        assertEquals(detail.hoursLastYear, detail.heat.sumOf { it.hours }, 1.0, "so does the weekday/hour heatmap")
        assertEquals(listOf("Lobby"), detail.related.map { it.name })
        assertEquals(2, detail.related.single().sharedUsers)
        assertEquals(3, detail.uniqueUsersLastYear)
    }

    @Test
    fun `unknown and spacer channels have no detail, an unused channel has an empty one`() {
        assertNull(channelQueries.detail(999_999))
        assertNull(channelQueries.detail(spacer))
        val unused = channelQueries.detail(lobby)!!
        assertNull(unused.rank)
        assertNull(unused.peak)
        assertTrue(unused.topUsers.isEmpty())
    }

    @Test
    fun `channels page is public and highlights the requested channel`() {
        val alice = newUser("Alice")
        session(alice, raid, 3, 5.0)
        session(alice, lobby, 3, 1.0)

        val html =
            mvc
                .get("/channels?channel=$raid")
                .andReturn()
                .response
        assertEquals(200, html.status)
        val body = html.contentAsString
        assertTrue("Raid Room" in body)
        assertTrue("Most frequent users" in body)
        assertTrue("Alice" in body)
        assertTrue("/channels?channel=$lobby" in body, "the ranking links to the other channels")
        assertTrue("list-group-item-action d-flex active" in body, "the selected channel is highlighted in the ranking")
        assertFalse("spacer" in body)
    }

    @Test
    fun `channels page without a channel is the plain ranking`() {
        val alice = newUser("Alice")
        session(alice, lobby, 3, 1.0)
        val response = mvc.get("/channels").andReturn().response
        assertEquals(200, response.status)
        assertTrue("Pick a channel" in response.contentAsString)
        assertFalse("list-group-item-action d-flex active" in response.contentAsString)
    }

    @Test
    fun `unknown channel is 404 and a malformed id is 400`() {
        assertEquals(
            404,
            mvc
                .get("/channels?channel=424242")
                .andReturn()
                .response.status,
        )
        assertEquals(
            404,
            mvc
                .get("/channels?channel=$spacer")
                .andReturn()
                .response.status,
        )
        assertEquals(
            400,
            mvc
                .get("/channels?channel=abc")
                .andReturn()
                .response.status,
        )
    }

    @Test
    fun `home page and live page link channels to the channel page`() {
        val alice = newUser("Alice")
        session(alice, lobby, 3, 20.0)
        val home = mvc.get("/").andReturn().response
        assertEquals(200, home.status)
        assertTrue("/channels?channel=" in home.contentAsString, "treemap click handler: " + home.contentAsString.take(300))
        assertTrue(
            "/channels?channel=$lobby" in
                mvc
                    .get("/live/")
                    .andReturn()
                    .response.contentAsString,
            "live page lists channels as links",
        )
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
