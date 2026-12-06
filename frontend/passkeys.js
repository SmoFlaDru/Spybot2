// Passkey registration and login against Spring Security's WebAuthn endpoints.
//
//   POST /webauthn/register/options      -> PublicKeyCredentialCreationOptions (must be logged in)
//   POST /webauthn/register              -> {publicKey: {credential, label}}
//   POST /webauthn/authenticate/options  -> PublicKeyCredentialRequestOptions
//   POST /login/webauthn                 -> the assertion; replies {redirectUrl, authenticated}
//
// All of them are CSRF-protected like the rest of the site. Spring masks the CSRF token per
// request, so the raw XSRF-TOKEN cookie is not accepted in a header; the page renders the masked
// token into a meta tag (layout/base.kte) and that is what gets sent.
import {platformAuthenticatorIsAvailable, sendSignal, startAuthentication, startRegistration} from '@simplewebauthn/browser'

const csrfToken = () => document.querySelector('meta[name="csrf-token"]')?.content ?? '';

class HttpError extends Error {
    constructor(url, status) {
        super(`${url} failed with HTTP ${status}`);
        this.status = status;
    }
}

const postJson = async (url, body) => {
    const response = await fetch(url, {
        method: 'POST',
        headers: {
            'Content-Type': 'application/json',
            'X-XSRF-TOKEN': csrfToken(),
        },
        body: JSON.stringify(body ?? {}),
    });
    if (!response.ok) {
        throw new HttpError(url, response.status);
    }
    return response.json();
}

const getJson = async (url) => {
    const response = await fetch(url, {headers: {'Accept': 'application/json'}});
    if (!response.ok) {
        throw new HttpError(url, response.status);
    }
    return response.json();
}

// ---- WebAuthn Signal API: keep the browser's passkey manager in sync with the server ----
// Every call is best-effort: unsupported browsers (sendSignal throws there) and failures are
// silently ignored, since the signals only ever remove or relabel stale entries the manager would
// otherwise keep showing. Browsers ship all three signals together, so one check is enough to
// skip the server round trip where none of them would work.

const signalsSupported = () => typeof PublicKeyCredential !== 'undefined' && typeof PublicKeyCredential.signalAllAcceptedCredentials === 'function';

/**
 * Tells the passkey manager exactly which passkeys the logged-in user still has, per user
 * handle, and the current account name - so passkeys deleted on the profile page disappear from
 * the manager too, and a renamed or merged account shows its current name. Called whenever the
 * profile's passkey list renders.
 */
export const signalAccepted = async () => {
    if (!signalsSupported()) return;
    try {
        const accepted = await getJson('/passkeys/accepted');
        for (const handle of accepted.handles) {
            await sendSignal({
                signalName: 'allAcceptedCredentials',
                rpID: accepted.rpId,
                userID: handle.userId,
                allAcceptedCredentialIDs: handle.credentialIds,
            });
            await sendSignal({
                signalName: 'currentUserDetails',
                rpID: accepted.rpId,
                userID: handle.userId,
                userName: accepted.name,
                userDisplayName: accepted.displayName,
            });
        }
    } catch (e) {
        console.log('Passkey signalling skipped:', e);
    }
};

/** After a rejected login: if the server has never heard of the credential, let the manager drop it. */
const signalUnknownIfGone = async (rpId, credentialId) => {
    if (!signalsSupported()) return;
    try {
        const {known} = await getJson(`/passkeys/known?credentialId=${encodeURIComponent(credentialId)}`);
        if (!known) {
            await sendSignal({signalName: 'unknownCredential', rpID: rpId, credentialID: credentialId});
            console.log('Told the browser to forget a passkey the server no longer knows');
        }
    } catch (e) {
        console.log('Passkey signalling skipped:', e);
    }
};

// The server answers a successful login with where to go next: the protected page that sent
// the visitor to /login if there was one, otherwise the profile page. Only a site-relative path
// is followed, so a bad value can never send the browser off-site.
const isAllowedRedirectUrl = url => typeof url === 'string' && url.startsWith('/') && !url.startsWith('//');

const redirectAfterLogin = result => {
    window.location.href = isAllowedRedirectUrl(result.redirectUrl) ? result.redirectUrl : '/profile';
}

// A label for the new passkey as it will appear on the profile page. The provider (iCloud
// Keychain, Windows Hello, ...) is derived server-side from the authenticator's AAGUID.
const describeThisDevice = () => {
    const ua = navigator.userAgent;
    const device =
        /iPhone/.test(ua) ? 'iPhone' :
        /iPad/.test(ua) ? 'iPad' :
        /Android/.test(ua) ? 'Android device' :
        /Macintosh/.test(ua) ? 'Mac' :
        /Windows/.test(ua) ? 'Windows PC' :
        /Linux/.test(ua) ? 'Linux device' : 'This device';
    const browser =
        /Edg\//.test(ua) ? 'Edge' :
        /Firefox\//.test(ua) ? 'Firefox' :
        /Chrome\//.test(ua) ? 'Chrome' :
        /Safari\//.test(ua) ? 'Safari' : 'browser';
    return `${device} (${browser})`;
}

/** Whether this browser can do WebAuthn at all (the login button is disabled otherwise). */
export const isSupported = () => typeof PublicKeyCredential !== 'undefined';

/**
 * Signs in with a passkey: shows the browser's passkey picker, then completes the login. Resolves
 * to null after redirecting on success, or to a message for the user when the attempt did not
 * log them in (a cancelled prompt is not an error worth showing).
 */
export const signIn = async () => {
    let optionsJSON;
    let assertion;
    try {
        optionsJSON = await postJson('/webauthn/authenticate/options');
        assertion = await startAuthentication({optionsJSON});
    } catch (e) {
        console.log('Passkey prompt ended:', e);
        if (e?.name === 'NotAllowedError' || e?.name === 'AbortError') {
            return null;
        }
        return 'Could not start the passkey sign-in. Please try again.';
    }
    try {
        const result = await postJson('/login/webauthn', assertion);
        if (result && result.authenticated) {
            redirectAfterLogin(result);
            return null;
        }
        console.log('Passkey login was not accepted', result);
    } catch (e) {
        console.log('Passkey login failed:', e);
        if (e instanceof HttpError && e.status === 401) {
            // The most common reason: the passkey was deleted on the profile page (or the
            // account was removed) but the browser's manager still offers it.
            await signalUnknownIfGone(optionsJSON.rpId, assertion.id);
            return 'That passkey is not registered here any more. Pick another one or log in with Teamspeak.';
        }
    }
    return 'Passkey sign-in failed. Please try again.';
};

/** Registers a new passkey for the logged-in user. Resolves to true on success and to false when the user dismissed the prompt; throws otherwise. */
export const create = async () => {
    const optionsJSON = await postJson('/webauthn/register/options');

    let credential;
    try {
        credential = await startRegistration({optionsJSON});
    } catch (error) {
        if (error.name === 'InvalidStateError') {
            throw new Error('This authenticator is already registered for your account');
        }
        // Closing or cancelling the browser's prompt is a choice, not a failure.
        if (error.name === 'NotAllowedError' || error.name === 'AbortError') {
            return false;
        }
        throw error;
    }

    await postJson('/webauthn/register', {publicKey: {credential, label: describeThisDevice()}});
    return true;
}

/** Whether this browser can create a passkey on this device at all (drives the post-login prompt). */
export const canOfferPasskey = async () => {
    try {
        return await platformAuthenticatorIsAvailable();
    } catch (e) {
        return false;
    }
}
