package com.spybot.web.controller

import com.spybot.core.security.MergedUserPrincipal
import com.spybot.core.service.PasskeyQueries
import com.spybot.core.service.SteamIdQueries
import com.spybot.core.service.SteamService
import com.spybot.web.security.UserSessions
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@Validated
@RequestMapping("/profile")
class ProfileController(
    private val passkeyQueries: PasskeyQueries,
    private val steamIdQueries: SteamIdQueries,
    private val steamService: SteamService,
    private val userSessions: UserSessions,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @DeleteMapping("/passkey/{id}")
    fun deletePasskey(
        @AuthenticationPrincipal principal: MergedUserPrincipal,
        @PathVariable id: Long,
        request: HttpServletRequest,
    ): ResponseEntity<Void> {
        val deleted = passkeyQueries.deletePasskey(principal.id, id)
        // A lost or stolen device may still be signed in: end every other session. Also when nothing
        // was deleted, so that trying again finishes a sign-out that failed the first time.
        userSessions.endSessions(principal.id, keepSessionId = request.getSession(false)?.id)
        return if (deleted) {
            ResponseEntity.noContent().header("HX-Trigger", "passkeys_changed").build()
        } else {
            ResponseEntity.status(HttpStatus.FORBIDDEN).build()
        }
    }

    @PostMapping("/passkey/{id}/name")
    fun renamePasskey(
        @AuthenticationPrincipal principal: MergedUserPrincipal,
        @PathVariable id: Long,
        @RequestParam("name") @NotBlank @Size(max = 255) name: String,
    ): ResponseEntity<Void> =
        if (passkeyQueries.renamePasskey(principal.id, id, name.trim())) {
            ResponseEntity.noContent().header("HX-Trigger", "passkeys_changed").build()
        } else {
            ResponseEntity.status(HttpStatus.FORBIDDEN).build()
        }

    @DeleteMapping("/session/{handle}")
    fun endSession(
        @AuthenticationPrincipal principal: MergedUserPrincipal,
        @PathVariable handle: String,
        request: HttpServletRequest,
    ): ResponseEntity<Void> {
        // The current session ends through Logout, which also clears its cookie.
        if (request.getSession(false)?.let { UserSessions.handleOf(it.id) } == handle) {
            return ResponseEntity.badRequest().build()
        }
        return if (userSessions.end(principal.id, handle)) {
            ResponseEntity.noContent().header("HX-Trigger", "sessions_changed").build()
        } else {
            ResponseEntity.notFound().header("HX-Trigger", "sessions_changed").build()
        }
    }

    @DeleteMapping("/session")
    fun endOtherSessions(
        @AuthenticationPrincipal principal: MergedUserPrincipal,
        request: HttpServletRequest,
    ): ResponseEntity<Void> {
        userSessions.endSessions(principal.id, keepSessionId = request.getSession(false)?.id)
        return ResponseEntity.noContent().header("HX-Trigger", "sessions_changed").build()
    }

    @PostMapping("/steamid")
    fun addSteamId(
        @AuthenticationPrincipal principal: MergedUserPrincipal,
        @RequestParam("steamid", defaultValue = "") rawSteamId: String,
        @RequestParam("name", defaultValue = "") rawAccountName: String,
    ): ResponseEntity<String> {
        // Validated by hand rather than with constraint annotations: the add-account dialog shows
        // the response body as-is, so every failure needs a plain-text message written for people.
        val steamId = rawSteamId.trim()
        val accountName = rawAccountName.trim()
        val steamId64 = steamId.takeIf { STEAM_ID_PATTERN.matches(it) }?.toLongOrNull()
        val validationError =
            when {
                steamId.isEmpty() -> {
                    "Please enter the Steam account ID."
                }

                steamId64 == null -> {
                    INVALID_STEAM_ID_MESSAGE
                }

                accountName.isEmpty() -> {
                    "Please enter an account name."
                }

                accountName.length > MAX_ACCOUNT_NAME_LENGTH -> {
                    "The account name can be at most $MAX_ACCOUNT_NAME_LENGTH characters long."
                }

                else -> {
                    null
                }
            }
        if (validationError != null) {
            return ResponseEntity.badRequest().body(validationError)
        }

        // Spares Steam a lookup; the limit itself is enforced together with the insert.
        if (steamIdQueries.steamIdsForUser(principal.id).size >= MAX_STEAM_IDS_PER_USER) {
            return tooManySteamIds()
        }

        val steamAccounts =
            try {
                steamService.getSteamUsersPlayingInfo(listOf(steamId))
            } catch (e: RuntimeException) {
                log.warn("Steam lookup failed while linking Steam ID {}", steamId, e)
                return ResponseEntity
                    .status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body("Steam could not be reached to verify this ID. Please try again in a moment.")
            }
        if (steamAccounts.isEmpty()) {
            return ResponseEntity
                .badRequest()
                .body("Could not verify this Steam ID. Please double check that it's correct.")
        }
        if (!steamIdQueries.addSteamId(principal.id, steamId64!!, accountName, MAX_STEAM_IDS_PER_USER)) {
            return tooManySteamIds()
        }
        return ResponseEntity
            .noContent()
            .header("HX-Trigger", "steamids_changed")
            .build()
    }

    private fun tooManySteamIds(): ResponseEntity<String> =
        ResponseEntity
            .badRequest()
            .body("You can link at most $MAX_STEAM_IDS_PER_USER Steam accounts. Remove one first.")

    @DeleteMapping("/steamid/{id}")
    fun deleteSteamId(
        @AuthenticationPrincipal principal: MergedUserPrincipal,
        @PathVariable id: Long,
    ): ResponseEntity<Void> =
        if (steamIdQueries.deleteSteamId(principal.id, id)) {
            ResponseEntity
                .status(HttpStatus.OK)
                .header("HX-Trigger", "steamids_changed")
                .build()
        } else {
            ResponseEntity.status(HttpStatus.FORBIDDEN).build()
        }

    private companion object {
        val STEAM_ID_PATTERN = Regex("\\d{5,20}")
        const val MAX_ACCOUNT_NAME_LENGTH = 128
        const val MAX_STEAM_IDS_PER_USER = 5
        const val INVALID_STEAM_ID_MESSAGE =
            "That doesn't look like a valid Steam ID. It should be a number of 5 to 20 digits " +
                "(a Steam ID64 has 17 digits, for example 76561198012345678)."
    }
}
