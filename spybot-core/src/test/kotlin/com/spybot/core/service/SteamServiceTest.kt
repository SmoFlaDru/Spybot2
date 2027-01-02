package com.spybot.core.service

import com.spybot.core.config.SpybotProperties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito
import org.springframework.http.HttpStatus
import org.springframework.web.reactive.function.client.ClientResponse
import org.springframework.web.reactive.function.client.WebClient
import reactor.core.publisher.Mono

class SteamServiceTest {
    @Test
    fun `an unset or blank Steam API key resolves nothing instead of calling Steam`() {
        // application.yml defaults STEAM_API_KEY to an empty string, which used to be sent to Steam
        // as a real key and come back as a 403 exception.
        for (key in listOf(null, "", "  ")) {
            val builder = Mockito.mock(WebClient.Builder::class.java)
            val service = SteamService(builder, SpybotProperties(steamApiKey = key))

            assertTrue(service.getSteamUsersPlayingInfo(listOf("76561198012345678")).isEmpty(), "key=$key")
            Mockito.verifyNoInteractions(builder)
        }
    }

    @Test
    fun `a failing lookup never carries the API key, and pages just show no game`() {
        val service = steamService(HttpStatus.FORBIDDEN, "")

        val error = assertThrows<SteamLookupException> { service.getSteamUsersPlayingInfo(listOf("76561198012345678")) }

        assertEquals("Steam lookup failed: Forbidden (HTTP 403)", error.message)
        assertNull(error.cause)
        assertTrue(service.playingInfoForDisplay(listOf("76561198012345678")).isEmpty())
        // The failure remembered for pages must not look like "no such account" to a strict lookup.
        assertThrows<SteamLookupException> { service.getSteamUsersPlayingInfo(listOf("76561198012345678")) }
    }

    @Test
    fun `a game id that does not fit an Int is tolerated`() {
        val body = """{"response":{"players":[{"steamid":"1","gameid":"17221038915584","gameextrainfo":"Mod","personastate":1}]}}"""

        val account = steamService(HttpStatus.OK, body).getSteamUsersPlayingInfo(listOf("1")).single()

        assertEquals(0, account.gameId)
        assertEquals("Mod", account.gameName)
    }

    private fun steamService(
        status: HttpStatus,
        body: String,
    ) = SteamService(
        WebClient.builder().exchangeFunction {
            Mono.just(
                ClientResponse
                    .create(status)
                    .header("Content-Type", "application/json")
                    .body(body)
                    .build(),
            )
        },
        SpybotProperties(steamApiKey = "secret-key"),
    )
}
