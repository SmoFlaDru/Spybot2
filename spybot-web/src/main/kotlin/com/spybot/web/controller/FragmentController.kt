package com.spybot.web.controller

import com.spybot.core.security.MergedUserPrincipal
import com.spybot.core.service.LikedNameService
import com.spybot.core.service.PasskeyQueries
import com.spybot.core.service.StatisticsQueries
import com.spybot.core.service.SteamIdQueries
import com.spybot.web.jte.renderJte
import com.spybot.web.security.UserSessions
import com.spybot.web.service.SpybotPageService
import com.spybot.web.service.namegen.Likers
import com.spybot.web.service.namegen.NameGenService
import gg.jte.generated.fragments.JteActivityFragmentGenerated
import gg.jte.generated.fragments.JteAddSteamIdModalGenerated
import gg.jte.generated.fragments.JteLiveFragmentGenerated
import gg.jte.generated.fragments.JteNameGenFragmentGenerated
import gg.jte.generated.fragments.JteProfilePasskeyRenameGenerated
import gg.jte.generated.fragments.JteProfilePasskeysGenerated
import gg.jte.generated.fragments.JteProfileSessionsGenerated
import gg.jte.generated.fragments.JteProfileSteamIdsGenerated
import gg.jte.generated.fragments.JteRecentEventsFragmentGenerated
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.server.ResponseStatusException

/** HTMX partials: each renders one fragment template, never the page layout. */
@Controller
class FragmentController(
    private val pageService: SpybotPageService,
    private val passkeyQueries: PasskeyQueries,
    private val statisticsQueries: StatisticsQueries,
    private val steamIdQueries: SteamIdQueries,
    private val nameGenService: NameGenService,
    private val likedNameService: LikedNameService,
    private val userSessions: UserSessions,
) {
    @GetMapping("/live_fragment")
    fun liveFragment(response: HttpServletResponse) =
        response.renderJte { out ->
            val (channels, clients) = pageService.live()
            JteLiveFragmentGenerated.render(out, null, channels = channels, clients = clients)
        }

    @GetMapping("/activity_fragment")
    fun activityFragment(
        @RequestParam(name = "timespan", defaultValue = "7") timeSpan: Int,
        response: HttpServletResponse,
    ) = response.renderJte { out ->
        JteActivityFragmentGenerated.render(out, null, activityChart = statisticsQueries.activityChart(timeSpan))
    }

    @GetMapping("/recent_events_fragment")
    fun recentEventsFragment(
        @RequestParam(name = "start", defaultValue = "0") start: Int,
        response: HttpServletResponse,
    ) = response.renderJte { out ->
        JteRecentEventsFragmentGenerated.render(out, null, recentEvents = statisticsQueries.recentEvents(start))
    }

    @GetMapping("/profile/steamid/all")
    fun profileSteamIdsFragment(
        @AuthenticationPrincipal principal: MergedUserPrincipal,
        response: HttpServletResponse,
    ) = response.renderJte { out ->
        JteProfileSteamIdsGenerated.render(out, null, steamIds = steamIdQueries.steamIdsForUser(principal.id))
    }

    @GetMapping("/profile/steamid")
    fun addSteamIdModal(response: HttpServletResponse) =
        response.renderJte { out ->
            JteAddSteamIdModalGenerated.render(out, null)
        }

    @GetMapping("/profile/passkey/all")
    fun profilePasskeysFragment(
        @AuthenticationPrincipal principal: MergedUserPrincipal,
        response: HttpServletResponse,
    ) = response.renderJte { out ->
        JteProfilePasskeysGenerated.render(out, null, passkeys = passkeyQueries.passkeysForUser(principal.id))
    }

    @GetMapping("/profile/session/all")
    fun profileSessionsFragment(
        @AuthenticationPrincipal principal: MergedUserPrincipal,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ) = response.renderJte { out ->
        JteProfileSessionsGenerated.render(out, null, sessions = userSessions.list(principal.id, request.getSession(false)?.id))
    }

    @GetMapping("/profile/passkey/{id}/rename")
    fun renamePasskeyForm(
        @AuthenticationPrincipal principal: MergedUserPrincipal,
        @PathVariable id: Long,
        response: HttpServletResponse,
    ) {
        val passkey =
            passkeyQueries.passkeysForUser(principal.id).firstOrNull { it.id == id }
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        response.renderJte { out ->
            JteProfilePasskeyRenameGenerated.render(out, null, passkey = passkey)
        }
    }

    @GetMapping("/namegen_fragment")
    fun nameGeneratorFragment(
        @AuthenticationPrincipal principal: MergedUserPrincipal?,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ) = response.renderJte { out ->
        val generatedName = nameGenService.generate()
        JteNameGenFragmentGenerated.render(
            out,
            null,
            generatedName = generatedName,
            likeStatus = likedNameService.status(generatedName.displayName, Likers.of(principal, request)),
        )
    }
}
