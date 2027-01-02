package com.spybot.web.config

import com.spybot.core.config.SpybotProperties
import com.spybot.core.service.AuthenticationService
import com.spybot.core.service.PasskeyQueries
import com.spybot.web.filter.LastSeenFilter
import com.spybot.web.security.MergedUserWebAuthnAuthenticationProvider
import com.spybot.web.security.PasskeyLoginSuccessHandler
import com.spybot.web.security.PostLoginRedirect
import com.spybot.web.security.WebauthnCredentialRepository
import com.spybot.web.security.WebauthnUserEntityRepository
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.authentication.ProviderManager
import org.springframework.security.config.ObjectPostProcessor
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.crypto.factory.PasswordEncoderFactories
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.HttpStatusEntryPoint
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy
import org.springframework.security.web.csrf.CookieCsrfTokenRepository
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern
import org.springframework.security.web.util.matcher.AnyRequestMatcher
import org.springframework.security.web.util.matcher.OrRequestMatcher
import org.springframework.security.web.webauthn.api.PublicKeyCredentialRpEntity
import org.springframework.security.web.webauthn.authentication.WebAuthnAuthenticationFilter
import org.springframework.security.web.webauthn.management.WebAuthnRelyingPartyOperations
import org.springframework.security.web.webauthn.management.Webauthn4JRelyingPartyOperations
import java.net.URI

@Configuration
@EnableWebSecurity
class SecurityConfig(
    private val authenticationService: AuthenticationService,
    private val passkeyQueries: PasskeyQueries,
    private val lastSeenFilter: LastSeenFilter,
    private val properties: SpybotProperties,
) {
    @Bean
    fun userDetailsService(): UserDetailsService =
        UserDetailsService { username ->
            authenticationService.loadPrincipal(username.toLong())
                ?: throw IllegalArgumentException("Unknown user: $username")
        }

    @Bean
    fun passwordEncoder(): PasswordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder()

    /**
     * Passkeys (Spring Security WebAuthn). The RP id and the allowed origin both come from the
     * configured public URL, so they can't disagree - and the origin is not reconstructed from
     * proxy headers, which lie behind the production proxy chain (TLS ends before Caddy).
     */
    @Bean
    fun webAuthnRelyingPartyOperations(
        userEntities: WebauthnUserEntityRepository,
        credentials: WebauthnCredentialRepository,
    ): WebAuthnRelyingPartyOperations {
        val publicBaseUrl = URI(properties.publicBaseUrl)
        val relyingParty =
            PublicKeyCredentialRpEntity
                .builder()
                .id(publicBaseUrl.host)
                .name(properties.fidoServerName)
                .build()
        return Webauthn4JRelyingPartyOperations(userEntities, credentials, relyingParty, setOf(originOf(publicBaseUrl)))
    }

    @Bean
    fun securityFilterChain(
        http: HttpSecurity,
        relyingParty: WebAuthnRelyingPartyOperations,
        postLoginRedirect: PostLoginRedirect,
    ): SecurityFilterChain {
        http
            .authorizeHttpRequests {
                it
                    .requestMatchers(
                        "/",
                        "/live/",
                        "/timeline",
                        "/halloffame",
                        "/channels",
                        "/seasons",
                        "/changelog",
                        "/login",
                        "/login_teamspeak",
                        "/link_auth",
                        "/link_expired",
                        "/logout",
                        "/live_fragment",
                        "/activity_fragment",
                        "/recent_events_fragment",
                        "/api/v1/live",
                        "/api/v1/widget",
                        "/widget_legacy",
                        "/css/**",
                        "/js/**",
                        "/images/**",
                        "/favicon*",
                        "/main.css",
                        "/main.js",
                        "/styles.css",
                        "/theme.js",
                        "/loading_oval.svg",
                        "/quitting_time.svg",
                        "/spybot_ai_icon.png",
                        "/tabler-sprite.svg",
                    ).permitAll()
                    .requestMatchers("/admin/**")
                    .hasRole("ADMIN")
                    // Passkey login (Spring Security WebAuthn): options + assertion are anonymous.
                    .requestMatchers("/webauthn/authenticate/options", "/login/webauthn")
                    .permitAll()
                    .requestMatchers(
                        "/u/*",
                        "/profile",
                        "/profile/**",
                        "/passkeys/accepted",
                        // Registering a passkey attaches it to the logged-in account.
                        "/webauthn/register/options",
                        "/webauthn/register",
                        "/webauthn/register/*",
                    ).authenticated()
                    .anyRequest()
                    .permitAll()
            }.csrf {
                // The WebAuthn endpoints are CSRF-protected like everything else; the browser code
                // sends the token from the XSRF-TOKEN cookie.
                it.csrfTokenRepository(
                    CookieCsrfTokenRepository.withHttpOnlyFalse().apply { setCookieCustomizer { cookie -> cookie.secure(true) } },
                )
            }.webAuthn {
                // Endpoints and session-bound challenges come from Spring; the relying party is
                // the webAuthnRelyingPartyOperations bean. The login filter gets a provider that
                // turns Spring's WebAuthnAuthentication into the app's MergedUserPrincipal, and a
                // success handler that sends the browser back to the page the login started from.
                it
                    .disableDefaultRegistrationPage(true)
                    .withObjectPostProcessor(
                        object : ObjectPostProcessor<WebAuthnAuthenticationFilter> {
                            override fun <O : WebAuthnAuthenticationFilter> postProcess(filter: O): O {
                                val provider = MergedUserWebAuthnAuthenticationProvider(relyingParty, passkeyQueries, authenticationService)
                                filter.setAuthenticationManager(ProviderManager(provider))
                                filter.setAuthenticationSuccessHandler(PasskeyLoginSuccessHandler(postLoginRedirect))
                                filter.setSessionAuthenticationStrategy(ChangeSessionIdAuthenticationStrategy())
                                return filter
                            }
                        },
                    )
            }.logout {
                it
                    // POST with the CSRF token only (Spring's default), so no other site can log a user out.
                    .logoutSuccessUrl("/")
                    .invalidateHttpSession(true)
            }.headers {
                // TLS ends before the app, so it cannot tell that a request came over HTTPS; browsers
                // ignore the header on plain HTTP. Subdomains are not this application's to decide.
                it.httpStrictTransportSecurity { hsts ->
                    hsts.requestMatcher(AnyRequestMatcher.INSTANCE).includeSubDomains(false)
                }
            }.exceptionHandling {
                val jsonEndpoints =
                    OrRequestMatcher(
                        pathPattern("/webauthn/**"),
                        pathPattern("/login/webauthn"),
                        pathPattern("/passkeys/**"),
                    )
                it
                    .defaultAuthenticationEntryPointFor(HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED), jsonEndpoints)
                    .defaultAuthenticationEntryPointFor(LoginUrlAuthenticationEntryPoint("/login"), pathPattern("/**"))
            }.addFilterAfter(lastSeenFilter, org.springframework.security.web.authentication.AnonymousAuthenticationFilter::class.java)

        return http.build()
    }

    private fun originOf(url: URI): String =
        buildString {
            append(url.scheme).append("://").append(url.host)
            if (url.port != -1) append(':').append(url.port)
        }
}
