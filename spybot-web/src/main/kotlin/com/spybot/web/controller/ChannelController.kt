package com.spybot.web.controller

import com.spybot.core.security.MergedUserPrincipal
import com.spybot.core.service.ChannelQueries
import com.spybot.web.jte.PageChromeFactory
import com.spybot.web.jte.renderJte
import gg.jte.generated.pages.JteChannelsGenerated
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.server.ResponseStatusException

/** The channel page: the ranking of all channels, with the one named by `?channel=<id>` highlighted and detailed. */
@Controller
class ChannelController(
    private val channelQueries: ChannelQueries,
    private val chrome: PageChromeFactory,
) {
    @GetMapping("/channels")
    fun channels(
        @RequestParam(name = "channel", required = false) channelId: Int?,
        @AuthenticationPrincipal principal: MergedUserPrincipal?,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ) {
        val detail =
            channelId?.let { channelQueries.detail(it) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND) }
        response.renderJte { out ->
            JteChannelsGenerated.render(
                out,
                null,
                chrome = chrome.of(principal, request),
                ranking = channelQueries.ranking(),
                detail = detail,
            )
        }
    }
}
