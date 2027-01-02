package com.spybot.web.security

import com.spybot.core.service.MergedUserQueries
import com.spybot.core.service.PasskeyQueries
import com.spybot.core.service.RecorderQueries
import com.spybot.core.service.SteamIdQueries
import org.jooq.DSLContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Login links, sessions, cookies and passkey logins over real HTTP against a real database. */
@Testcontainers
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["spybot.public-base-url=https://spybot.bensge.com", "spybot.fido-server-name=Spybot"],
)
class LoginSecurityIntegrationTest {
    @LocalServerPort
    private var port = 0

    @Autowired
    private lateinit var mergedUserQueries: MergedUserQueries

    @Autowired
    private lateinit var recorderQueries: RecorderQueries

    @Autowired
    private lateinit var passkeyQueries: PasskeyQueries

    @Autowired
    private lateinit var userEntities: WebauthnUserEntityRepository

    @Autowired
    private lateinit var credentials: WebauthnCredentialRepository

    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var steamIdQueries: SteamIdQueries

    private val rpId = "spybot.bensge.com"
    private val origin = "https://spybot.bensge.com"

    private fun newUser(): Long {
        val name = "user-" + UUID.randomUUID().toString().take(8)
        return recorderQueries.createTeamSpeakIdentity(name, name.hashCode() and 0xfffff, "uid-$name").mergedUserId
    }

    private fun newLink(userId: Long): String {
        val code = UUID.randomUUID().toString().replace("-", "")
        mergedUserQueries.createLoginLink(userId, code)
        return code
    }

    private fun loggedIn(userId: Long) = Browser().apply { get("/link_auth?code=${newLink(userId)}") }

    private fun sessionCount(userId: Long) =
        dsl.fetchOne("select count(*) from spring_session where principal_name = ?", userId.toString())!!.get(0, Int::class.java)

    @Test
    fun `a login link works once, sets a secure session cookie and stores the session in the database`() {
        val userId = newUser()
        val code = newLink(userId)
        val browser = Browser()

        val first = browser.get("/link_auth?code=$code")

        assertEquals("/profile?passkey-prompt", first.location())
        val cookie = first.setCookie("JSESSIONID")
        assertTrue("Secure" in cookie && "HttpOnly" in cookie && "SameSite=Lax" in cookie, cookie)
        assertEquals(200, browser.get("/profile").statusCode())
        assertEquals(1, sessionCount(userId))
        assertEquals(0, dsl.fetchCount(dsl.select().from("spybot_loginlink").where("code_hash = ?", code)), "only the hash is stored")

        val second = Browser().get("/link_auth?code=$code")

        assertEquals("/link_expired", second.location())
        assertEquals(1, sessionCount(userId))
        assertTrue("reconnect to the TeamSpeak server" in Browser().get("/link_expired").body())
    }

    @Test
    fun `an expired link says so, and an unknown code still goes home`() {
        val userId = newUser()
        val code = newLink(userId)
        dsl.execute("update spybot_loginlink set expires_at = now() - interval '1 second' where user_id = ?", userId)

        assertEquals("/link_expired", Browser().get("/link_auth?code=$code").location())
        assertEquals("/", Browser().get("/link_auth?code=never-issued").location())
        assertEquals(0, sessionCount(userId))
    }

    @Test
    fun `logging in changes a session id that already existed`() {
        val userId = newUser()
        val browser = Browser()
        browser.get("/profile")
        val anonymous = browser.cookies.getValue("JSESSIONID")

        browser.get("/link_auth?code=${newLink(userId)}")

        assertNotEquals(anonymous, browser.cookies.getValue("JSESSIONID"))
    }

    @Test
    fun `logout needs a POST with the CSRF token`() {
        val userId = newUser()
        val browser = loggedIn(userId)
        browser.get("/profile")

        browser.get("/logout")
        assertEquals(1, sessionCount(userId), "a GET must not log out")
        assertEquals(403, browser.send("POST", "/logout", csrf = false).statusCode())
        assertEquals(1, sessionCount(userId))

        assertEquals(302, browser.send("POST", "/logout").statusCode())
        assertEquals(0, sessionCount(userId))
    }

    @Test
    fun `CSRF and visitor cookies are secure and HSTS is sent, even over plain HTTP`() {
        val response = Browser().get("/namegen")

        assertTrue("Secure" in response.setCookie("XSRF-TOKEN"))
        assertTrue("Secure" in response.setCookie("spybot_visitor"))
        val hsts = response.headers().firstValue("Strict-Transport-Security").orElse("")
        assertTrue(hsts.startsWith("max-age=") && "includeSubDomains" !in hsts, hsts)
    }

    @Test
    fun `a merged-away account is signed out and loses its links and admin rights`() {
        val admin = newUser()
        val source = newUser()
        val target = newUser()
        dsl.execute("update spybot_mergeduser set is_superuser = true where id in (?, ?)", admin, source)
        val sourceBrowser = loggedIn(source)
        val unusedSourceLink = newLink(source)
        val adminBrowser = loggedIn(admin)
        adminBrowser.get("/admin/merge-users")

        val response = adminBrowser.send("POST", "/admin/merge-users", form = "targetId=$target&sourceIds=$source")

        assertEquals("/admin/merge-users", response.location())
        assertEquals(0, sessionCount(source))
        assertTrue("/login" in sourceBrowser.get("/profile").location())
        assertEquals("/link_expired", Browser().get("/link_auth?code=$unusedSourceLink").location())
        assertFalse(mergedUserQueries.findMergedUserById(source)!!.isSuperuser)
        assertTrue(mergedUserQueries.findMergedUserById(target)!!.isSuperuser)
    }

    @Test
    fun `an obsolete account cannot log in`() {
        val userId = newUser()
        val code = newLink(userId)
        dsl.execute("update spybot_mergeduser set obsolete = true where id = ?", userId)

        assertEquals("/", Browser().get("/link_auth?code=$code").location())
        assertEquals(0, sessionCount(userId))
        assertNull(userEntities.findByUsername(userId.toString()))
    }

    @Test
    fun `a passkey login is stored in the database, and deleting the passkey ends the other sessions`() {
        val userId = newUser()
        val authenticator = SyntheticAuthenticator(rpId, origin)
        val handle = userEntities.findByUsername(userId.toString())!!.id
        credentials.save(authenticator.credentialRecord(handle))
        val passkeyBrowser = Browser()
        assertEquals(200, passkeyBrowser.passkeyLogin(authenticator, handle).statusCode())
        assertEquals(1, sessionCount(userId))
        val current = loggedIn(userId)
        current.get("/profile")
        // Spring stores its registration options in the session, so they must serialize.
        assertEquals(200, current.send("POST", "/webauthn/register/options").statusCode())
        assertEquals(200, current.get("/profile").statusCode())

        val passkeyId = passkeyQueries.passkeysForUser(userId).single().id
        assertEquals(204, current.send("DELETE", "/profile/passkey/$passkeyId").statusCode())

        assertEquals(1, sessionCount(userId))
        assertEquals(200, current.get("/profile").statusCode())
        assertTrue("/login" in passkeyBrowser.get("/profile").location())
    }

    @Test
    fun `only the owner can delete a passkey through Spring's endpoint`() {
        val owner = newUser()
        val authenticator = SyntheticAuthenticator(rpId, origin)
        credentials.save(authenticator.credentialRecord(userEntities.findByUsername(owner.toString())!!.id))
        val path = "/webauthn/register/" + authenticator.credentialId.toBase64UrlString()
        val stranger = loggedIn(newUser())
        stranger.get("/profile")

        assertEquals(403, stranger.send("DELETE", path).statusCode())
        assertEquals(1, passkeyQueries.passkeysForUser(owner).size)

        val ownerBrowser = loggedIn(owner)
        ownerBrowser.get("/profile")
        assertEquals(204, ownerBrowser.send("DELETE", path).statusCode())
        assertEquals(0, passkeyQueries.passkeysForUser(owner).size)
    }

    @Test
    fun `a passkey stays when the other sessions cannot be ended, so that deleting can be retried`() {
        val userId = newUser()
        val authenticator = SyntheticAuthenticator(rpId, origin)
        credentials.save(authenticator.credentialRecord(userEntities.findByUsername(userId.toString())!!.id))
        val path = "/webauthn/register/" + authenticator.credentialId.toBase64UrlString()
        loggedIn(userId)
        val current = loggedIn(userId)
        current.get("/profile")
        dsl.execute("create function fail_sweep() returns trigger language plpgsql as 'begin raise exception ''no''; end'")
        dsl.execute(
            "create trigger fail_sweep before delete on spring_session " +
                "for each row when (old.principal_name = '$userId') execute function fail_sweep()",
        )

        try {
            assertEquals(500, current.send("DELETE", path).statusCode())
            assertEquals(1, passkeyQueries.passkeysForUser(userId).size)
        } finally {
            dsl.execute("drop function fail_sweep() cascade")
        }

        assertEquals(204, current.send("DELETE", path).statusCode())
        assertEquals(0, passkeyQueries.passkeysForUser(userId).size)
        assertEquals(1, sessionCount(userId))
    }

    @Test
    fun `the save after a login cannot bring back a deleted passkey`() {
        val userId = newUser()
        val authenticator = SyntheticAuthenticator(rpId, origin)
        val record = authenticator.credentialRecord(userEntities.findByUsername(userId.toString())!!.id)

        assertThrows<IllegalStateException> { LoginScope.run { credentials.save(record) } }

        assertNull(credentials.findByCredentialId(authenticator.credentialId))
    }

    @Test
    fun `a session that outlives a merge is ended on its next request`() {
        val userId = newUser()
        val browser = loggedIn(userId)
        assertEquals(200, browser.get("/profile").statusCode())

        dsl.execute("update spybot_mergeduser set obsolete = true where id = ?", userId)

        assertTrue("/login" in browser.get("/profile").location())
        assertEquals(0, sessionCount(userId))
    }

    @Test
    fun `deleting an already deleted passkey still ends the other sessions`() {
        val userId = newUser()
        val other = loggedIn(userId)
        val current = loggedIn(userId)
        current.get("/profile")

        assertEquals(403, current.send("DELETE", "/profile/passkey/999999").statusCode())

        assertEquals(1, sessionCount(userId))
        assertTrue("/login" in other.get("/profile").location())
    }

    @Test
    fun `concurrent requests cannot link more Steam accounts than allowed`() {
        val userId = newUser()
        val pool = Executors.newFixedThreadPool(8)

        val linked =
            pool
                .invokeAll((1..16L).map { Callable { steamIdQueries.addSteamId(userId, 76561198000000000 + it, "a$it", 5) } })
                .count { it.get() }
        pool.shutdown()

        assertEquals(5, linked)
        assertEquals(5, steamIdQueries.steamIdsForUser(userId).size)
    }

    /** Just enough of a browser: a cookie jar that also sends Secure cookies to localhost, and no redirects. */
    private inner class Browser {
        val cookies = mutableMapOf<String, String>()
        private val client = HttpClient.newHttpClient()

        /** The token of the last page seen, which is where the frontend reads it from. */
        private var csrfToken: String? = null

        fun get(path: String) = send("GET", path)

        fun send(
            method: String,
            path: String,
            csrf: Boolean = true,
            form: String? = null,
            json: String? = null,
        ): HttpResponse<String> {
            val body = (form ?: json)?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody()
            val request = HttpRequest.newBuilder(URI("http://localhost:$port$path")).method(method, body)
            if (cookies.isNotEmpty()) request.header("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
            if (form != null) request.header("Content-Type", "application/x-www-form-urlencoded")
            if (json != null) request.header("Content-Type", "application/json")
            if (csrf && method != "GET") csrfToken?.let { request.header("X-XSRF-TOKEN", it) }
            val response = client.send(request.build(), HttpResponse.BodyHandlers.ofString())
            response.headers().allValues("Set-Cookie").forEach {
                val (name, value) = it.substringBefore(';').split('=', limit = 2)
                if (value.isEmpty()) cookies.remove(name) else cookies[name] = value
            }
            Regex("name=\"csrf-token\" content=\"([^\"]+)\"").find(response.body())?.let { csrfToken = it.groupValues[1] }
            return response
        }

        fun passkeyLogin(
            authenticator: SyntheticAuthenticator,
            handle: org.springframework.security.web.webauthn.api.Bytes,
        ): HttpResponse<String> {
            get("/login")
            val options = send("POST", "/webauthn/authenticate/options").body()
            val anonymous = cookies.getValue("JSESSIONID")
            val challenge = Regex("\"challenge\"\\s*:\\s*\"([^\"]+)\"").find(options)!!.groupValues[1]
            val response = send("POST", "/login/webauthn", json = authenticator.assertionJson(handle, challenge))
            assertNotEquals(anonymous, cookies.getValue("JSESSIONID"), "a passkey login changes the session id")
            return response
        }
    }

    private fun HttpResponse<String>.location() =
        headers()
            .firstValue("Location")
            .orElse("")
            .removePrefix("http://localhost:$port")

    private fun HttpResponse<String>.setCookie(name: String) = headers().allValues("Set-Cookie").first { it.startsWith("$name=") }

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
