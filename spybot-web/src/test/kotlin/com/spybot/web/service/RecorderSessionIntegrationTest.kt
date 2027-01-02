package com.spybot.web.service

import com.spybot.core.service.RecorderQueries
import org.jooq.DSLContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers
@SpringBootTest
class RecorderSessionIntegrationTest {
    @Autowired
    lateinit var recorderQueries: RecorderQueries

    @Autowired
    lateinit var dsl: DSLContext

    @Test
    fun `starting a session closes the user's open one and takes over a reused client id`() {
        val alice = recorderQueries.createTeamSpeakIdentity("alice", 5, "uid-a").tsUserId
        val bob = recorderQueries.createTeamSpeakIdentity("bob", 6, "uid-b").tsUserId
        dsl.execute("insert into tschannel (id, name, \"order\", pid) values (1, 'Lobby', 0, 0)")
        recorderQueries.markClientSessionStarted(alice, 1, 5, joined = true)
        recorderQueries.markClientSessionStarted(alice, 1, 5, joined = true)

        assertEquals(1, recorderQueries.openSessions().count { it.tsUserId == alice })

        recorderQueries.markClientSessionStarted(bob, 1, 5, joined = true)

        assertEquals(bob, recorderQueries.findIdentityByClientId(5)!!.tsUserId)
        assertEquals(1, dsl.fetchOne("select count(*) from tsuser where clientid = 5")!!.get(0, Int::class.java))
        assertEquals(listOf(bob), recorderQueries.openSessions().map { it.tsUserId }, "alice's session is closed")
        assertEquals(false, dsl.fetchOne("select iscurrentlyonline from tsuser where id = ?", alice)!!.get(0, Boolean::class.java))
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
