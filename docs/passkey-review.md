# Passkey review (December 2026)

Scope: `frontend/passkeys.js`, the WebAuthn part of `SecurityConfig`, `PasskeyQueries`/`WebauthnCredentialRepository`,
the profile page and the login page. Browser-feature claims come from Chrome's developer docs (linked) and a few
secondary articles; where sources disagreed, that is said.

## What is already good

- Login and registration run on Spring Security's WebAuthn endpoints, CSRF-protected, with a session-bound challenge.
- Discoverable credentials, so login needs no username; `excludeCredentials` stops duplicate registrations (the
  `InvalidStateError` path is handled).
- The WebAuthn Signal API is used: `allAcceptedCredentials` and `currentUserDetails` after the profile list renders,
  and `unknownCredential` after a rejected login with a credential the server has deleted.
- The provider (via AAGUID), backup state ("Synced"/"Device-bound"), last-used and created timestamps are shown; passkeys can be renamed and deleted.
- TeamSpeak login stays as the recovery path, so a lost passkey never locks anyone out.

## Implemented on this branch (low risk)

1. Cancelling the browser's "create passkey" prompt is no longer reported as a failure (`NotAllowedError`/`AbortError`
   used to end in an `alert("Could not add the passkey: The operation either timed out or was not allowed...")`).
2. Deleting the **only** passkey now says so in the confirmation: after that, only TeamSpeak login remains.

## Recommendations, not implemented (your call)

| # | Idea | Value | Risk / cost | Recommendation |
|---|------|-------|-------------|----------------|
| 1 | **Conditional UI (autofill)** on the login page: `startAuthentication({useBrowserAutofill: true})` with an `<input autocomplete="username webauthn">`; passkeys are offered in the browser's autofill dropdown without clicking anything | High on desktop: returning users log in with one click on the suggestion | Needs an input on the page (the redesigned login deliberately dropped the old text field), so it is a design decision | Worth doing if you accept a small input/"Use passkey" field. Keep the button as the fallback |
| 2 | **Immediate mediation** (`mediation: 'immediate'`): try local passkeys on page load and fall back to the TeamSpeak link if none exist, no empty modal | Medium: removes the "nothing found" dead end for visitors without a passkey | Chrome origin trial (Chrome 139-141 in the post I found); I could not confirm a stable release, other browsers lag | Wait until it ships stable in Chrome and Safari |
| 3 | **Conditional create / automatic passkey upgrade** | None here | Chrome and Safari only trigger it after a successful *saved-password* sign-in; Spybot has no passwords (TeamSpeak magic link), and "passwordless upgrade" is not supported | Not applicable. The existing post-login "add a passkey" banner is the right mechanism |
| 4 | **Hints** (`hints: ['client-device' \| 'hybrid' \| 'security-key']`) | Low: steers the browser UI toward the platform authenticator or phone. Spring's options JSON carries no hints, so they would be added client-side before `startRegistration` | Low; ignored on platforms like Windows where the browser does not own the UI | Optional. Add `client-device` to registration if people report being offered security keys first |
| 5 | **Related Origin Requests** | None | Only needed when the same passkey must work on several domains | Not applicable (single domain). Revisit only if Spybot gets a second hostname |
| 6 | **PRF extension** | None | Only for deriving encryption keys from a passkey; Spybot encrypts nothing client-side | Not applicable |
| 7 | **`getClientCapabilities()` feature detection** (`conditionalGet`, `userVerifyingPlatformAuthenticator`, `signalAllAcceptedCredentials`) | Low: replaces user-agent-free guesses in `isSupported`/`canOfferPasskey`/`signalsSupported` with the browser's own answer | Low | Nice cleanup, bundle with #1 |
| 8 | **Sign-in notification / activity**: show passkey sign-ins (device label, time) on the profile and warn after a new passkey was added | Medium for security awareness | Needs a small table or the last-used column plus a message | Optional |
| 9 | **Rate limiting** on `/webauthn/authenticate/options` and `/login/webauthn` | Defence in depth; the endpoints are anonymous | Needs a filter or a gateway rule (Caddy) | Worth considering at the proxy |
| 10 | **Upgrade `@simplewebauthn/browser`** (frontend uses 10.x; newer majors add `useAutoRegister` for conditional create and capability helpers) | Prerequisite for #1/#7 conveniences | Minor API changes; Dependabot may already propose it | Do with #1 |
| 11 | Passkey **recovery** UX: tell users on the login page how to get back in if their passkey is gone ("log in with TeamSpeak, then add a new passkey") | Medium | None | Cheap copy change; the TeamSpeak button is already there |

## Sources

- Conditional create: <https://developer.chrome.com/docs/identity/webauthn-conditional-create> (Chrome desktop and Safari; Android status differed between sources)
- Immediate mediation: <https://developer.chrome.com/blog/webauthn-immediate-mediation-ot>
- Hints / Related Origin Requests / JSON serialization: <https://developer.chrome.com/blog/passkeys-updates-chrome-129>
