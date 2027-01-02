package com.spybot.web.service

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.security.MessageDigest
import java.sql.DriverManager
import java.util.HexFormat

/** V10 runs against data as production has it: plaintext login codes and a unique channel order. */
@Testcontainers
class SecurityMigrationTest {
    @Test
    fun `existing login codes are hashed and expired, and the unique channel order is dropped`() {
        fun flyway(target: String) =
            Flyway
                .configure()
                .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
                .target(target)
                .load()
                .migrate()
        flyway("9")
        val code = "0123456789abcdef0123456789abcdef"
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
            val sql = connection.createStatement()
            sql.execute("insert into spybot_mergeduser (id, password, name) values (1, '', 'a')")
            sql.execute("insert into spybot_loginlink (code, user_id) values ('$code', 1)")
            sql.execute("create unique index idx_17643_order on tschannel (\"order\")")

            flyway("latest")

            val row = sql.executeQuery("select code_hash, expires_at <= now(), used_at from spybot_loginlink")
            assertTrue(row.next())
            val expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.toByteArray()))
            assertEquals(expected, row.getString(1))
            assertTrue(row.getBoolean(2))
            assertEquals(null, row.getObject(3))
            sql.execute("insert into tschannel (id, name, \"order\", pid) values (1, '${"a".repeat(80)}', 0, 0), (2, 'b', 0, 0)")
        }
    }

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17.2")
    }
}
