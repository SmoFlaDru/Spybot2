package com.spybot.web.controller

import com.spybot.core.model.PasskeyView
import com.spybot.web.jte.renderJte
import gg.jte.generated.fragments.JteProfilePasskeysGenerated
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletResponse

class ProfilePasskeysFragmentTest {
    private fun passkey(id: Long) = PasskeyView(id, "Key $id", "iCloud Keychain", null, null, synced = true)

    private fun render(keys: List<PasskeyView>): String {
        val response = MockHttpServletResponse()
        response.renderJte { out -> JteProfilePasskeysGenerated.render(out, null, passkeys = keys) }
        return response.contentAsString
    }

    @Test
    fun `deleting the only passkey warns that TeamSpeak login is what remains`() {
        val html = render(listOf(passkey(1)))
        assertTrue("This is your only passkey" in html, html)
    }

    @Test
    fun `deleting one of several passkeys uses the plain confirmation`() {
        val html = render(listOf(passkey(1), passkey(2)))
        assertFalse("only passkey" in html)
        assertTrue("Are you sure you want to delete the passkey?" in html)
    }
}
