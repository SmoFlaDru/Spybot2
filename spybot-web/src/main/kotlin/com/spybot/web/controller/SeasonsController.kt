package com.spybot.web.controller

import com.spybot.core.security.MergedUserPrincipal
import com.spybot.core.service.SeasonalQueries
import com.spybot.web.jte.PageChromeFactory
import com.spybot.web.jte.renderJte
import gg.jte.generated.pages.JteSeasonsGenerated
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping

/** Prototype: summer vs winter and this year against earlier years. Not linked from the navigation yet. */
@Controller
class SeasonsController(
    private val seasonalQueries: SeasonalQueries,
    private val chrome: PageChromeFactory,
) {
    @GetMapping("/seasons")
    fun seasons(
        @AuthenticationPrincipal principal: MergedUserPrincipal?,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ) = response.renderJte { out ->
        JteSeasonsGenerated.render(out, null, chrome = chrome.of(principal, request), view = seasonalQueries.view())
    }
}
