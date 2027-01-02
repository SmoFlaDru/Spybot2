package com.spybot.core.service

import com.spybot.core.config.SpybotProperties
import com.spybot.core.model.OnlineStatus
import com.spybot.core.model.SteamAccountInfo
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

@Service
class SteamService(
    private val webClientBuilder: WebClient.Builder,
    private val properties: SpybotProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val cache = ConcurrentHashMap<String, CachedSteamResponse>()

    /** Lookups that just failed, and until when pages do not repeat them. */
    private val displayFailures = ConcurrentHashMap<String, Instant>()

    /**
     * For pages that only decorate accounts with game information: a failed lookup shows none,
     * and is remembered briefly so that page views do not repeat it while Steam is down.
     */
    fun playingInfoForDisplay(steamIds: List<String>): List<SteamAccountInfo> {
        val key = cacheKey(steamIds.distinct())
        if (displayFailures[key]?.isAfter(Instant.now()) == true) {
            return emptyList()
        }
        return try {
            getSteamUsersPlayingInfo(steamIds)
        } catch (e: SteamLookupException) {
            log.warn(e.message)
            if (displayFailures.size >= MAX_CACHE_ENTRIES) {
                displayFailures.clear()
            }
            displayFailures[key] = Instant.now().plusSeconds(CACHE_SECONDS)
            emptyList()
        }
    }

    /** Throws [SteamLookupException] when Steam cannot answer. */
    fun getSteamUsersPlayingInfo(steamIds: List<String>): List<SteamAccountInfo> {
        if (steamIds.isEmpty()) {
            return emptyList()
        }

        val normalizedIds = steamIds.distinct()
        val cacheKey = cacheKey(normalizedIds)
        val cached = cache[cacheKey]
        if (cached != null && cached.expiresAt.isAfter(Instant.now())) {
            return cached.value
        }

        val apiKey = properties.steamApiKey?.takeIf { it.isNotBlank() } ?: return emptyList()
        // Steam takes at most 100 ids for each request.
        val response = normalizedIds.chunked(MAX_IDS_PER_REQUEST).flatMap { fetch(apiKey, it) }
        remember(cacheKey, response)
        return response
    }

    private fun fetch(
        apiKey: String,
        steamIds: List<String>,
    ): List<SteamAccountInfo> =
        try {
            webClientBuilder
                .baseUrl("https://api.steampowered.com")
                .build()
                .get()
                .uri { builder ->
                    builder
                        .path("/ISteamUser/GetPlayerSummaries/v0002/")
                        .queryParam("key", apiKey)
                        .queryParam("steamids", steamIds.joinToString(","))
                        .build()
                }.retrieve()
                .bodyToMono(SteamPlayersResponse::class.java)
                .block(Duration.ofSeconds(10))
                ?.response
                ?.players
                .orEmpty()
                .map {
                    SteamAccountInfo(
                        steamId = it.steamid.orEmpty(),
                        // Non-Steam shortcuts and mods have ids far beyond an Int.
                        gameId = it.gameid?.toIntOrNull() ?: 0,
                        gameName = it.gameextrainfo.orEmpty(),
                        avatarUrl = it.avatar.orEmpty(),
                        onlineStatus = OnlineStatus.fromCode(it.personastate ?: 0),
                    )
                }
        } catch (e: RuntimeException) {
            // Deliberately without the cause: its message holds the request URL with the API key.
            val status = (e as? WebClientResponseException)?.let { " (HTTP ${it.statusCode.value()})" }.orEmpty()
            throw SteamLookupException("Steam lookup failed: ${e.javaClass.simpleName}$status")
        }

    private fun cacheKey(steamIds: List<String>) = steamIds.sorted().joinToString(",")

    private fun remember(
        key: String,
        value: List<SteamAccountInfo>,
    ) {
        val now = Instant.now()
        cache.values.removeIf { it.expiresAt.isBefore(now) }
        if (cache.size >= MAX_CACHE_ENTRIES) {
            cache.clear()
        }
        cache[key] = CachedSteamResponse(value, now.plusSeconds(CACHE_SECONDS))
    }

    private data class CachedSteamResponse(
        val value: List<SteamAccountInfo>,
        val expiresAt: Instant,
    )

    private data class SteamPlayersResponse(
        val response: PlayersEnvelope? = null,
    )

    private data class PlayersEnvelope(
        val players: List<PlayerSummary> = emptyList(),
    )

    private data class PlayerSummary(
        val steamid: String? = null,
        val gameid: String? = null,
        val gameextrainfo: String? = null,
        val avatar: String? = null,
        val personastate: Int? = null,
    )

    private companion object {
        const val MAX_IDS_PER_REQUEST = 100
        const val MAX_CACHE_ENTRIES = 500
        const val CACHE_SECONDS = 10L
    }
}

class SteamLookupException(
    message: String,
) : RuntimeException(message)
