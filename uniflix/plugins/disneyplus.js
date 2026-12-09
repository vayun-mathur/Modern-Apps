// @uniflix-plugin id=com.vayunmathur.uniflix.disneyplus name="Disney+" version=0.3.13
//
// Disney+ for UniFlix. Sign in with only your Disney+ email + password in
// the addon settings. Flow (reverse-engineered from com.disney.disneyplus
// 26.22.0; bootstrap + DSS device flow verified live anonymously):
// BAM bootstrap config -> MyDisney site-config/device-registration/password
// login -> edge token-service exchange of the login oneIDToken (the
// federated oidcTokenExchange GraphQL operation is not present on the
// login GraphQL schema, probed live) -> DSS device-grant registration/
// exchange (device assertion + fallback token only; it never overwrites
// the edge account token) -> config-templated content/media calls ->
// DASH + Widevine licence for the platform CDM (DRM honoured, not bypassed).
//
// The app's authorize->code->token PKCE leg cannot be driven here: the host
// HTTP client follows redirects, so the authorize Location (which carries
// the code) never surfaces to a plugin. The login mutation's oneIDToken is
// therefore exchanged directly (see doLogin). Server-triggered reCAPTCHA /
// email-code / consent flows cannot be completed inside a plugin; the
// server's error text is surfaced verbatim in that case.

var LOGIN_BASE = "https://login.disney.com";
var CONFIG_BASE = "https://client-sdk-configs.bamgrid.com";
var IDENTITY_CLIENT_ID = "DTCI-DPLUS-PHONE-G.AND";
var DSS_CLIENT_ID = "disney-svod-3d9324fc";
// Public client credentials shipped in the official app (SdkApplicationCredentials).
var DSS_API_KEY = "ZGlzbmV5JmFuZHJvaWQmMS4wLjA.bkeb0m230uUhv8qrAXuNu39tbE_mD5EEhM_NAcohjyA";
var SDK_VERSION = "v27.0.0";
// Bootstrap template /bam-sdk/{configVersion}/{clientId}/{deviceFamily}/{sdkVersion}/{applicationRuntime}/{deviceProfile}/{environment}.json
// with the official phone values (configSpecVersion v7.0, runtime google, profile handset, prod).
var BOOTSTRAP_URL = CONFIG_BASE + "/bam-sdk/v7.0/" + DSS_CLIENT_ID + "/android/" + SDK_VERSION + "/google/handset/prod.json";

function cfg(args) {
    var raw = {};
    try { raw = JSON.parse(args.config || "{}"); } catch (e) { raw = {}; }
    if (!raw || typeof raw !== "object" || Array.isArray(raw)) raw = {};
    function s(v) { return typeof v === "string" ? v : ""; }
    // expiresAt arrives as a JSON number from login() and as a string
    // after a config round-trip; anything else (bool/object/garbage
    // string) means "unknown expiry", not a far-future date.
    var expNum = (typeof raw.expiresAt === "number" || typeof raw.expiresAt === "string") ?
        Number(raw.expiresAt) : NaN;
    return {
        username: s(raw.username), password: s(raw.password),
        accessToken: s(raw.accessToken), refreshToken: s(raw.refreshToken),
        profileId: s(raw.profileId),
        deviceId: s(raw.deviceId), deviceAssertion: s(raw.deviceAssertion),
        apiKey: s(raw.apiKey) || DSS_API_KEY, configJson: s(raw.configJson),
        configUrl: s(raw.configUrl), region: s(raw.region),
        expiresAt: (isFinite(expNum) && expNum > 0) ? String(Math.floor(expNum)) : "",
    };
}
function utf8(s) { var o=[]; var t=unescape(encodeURIComponent(s)); for (var i=0;i<t.length;i++) o.push(t.charCodeAt(i)&0xff); return new Uint8Array(o); }
function fetchRaw(url, method, headers, bodyText) {
    var body = bodyText == null ? null : utf8(bodyText);
    return JSON.parse(__ufetch(url, method, JSON.stringify(headers || {}), body));
}
function fetchJson(url, headers, method, bodyText) {
    var r = fetchRaw(url, method || "GET", headers, bodyText == null ? null : bodyText);
    if (!r.ok) throw new Error("Disney+ request failed (" + r.status + ") for " + url.split("?")[0] + ": " + String(r.text || "").slice(0, 300));
    try { return JSON.parse(r.text); } catch (e) { throw new Error("Disney+ returned non-JSON for " + url.split("?")[0] + ": " + String(r.text || "").slice(0, 200)); }
}
function guid() { var b=__urand(16); function h(n){return ("0"+n.toString(16)).slice(-2);} var s=""; for (var i=0;i<b.length;i++) s+=h(b[i]); return s.slice(0,8)+"-"+s.slice(8,12)+"-"+s.slice(12,16)+"-"+s.slice(16,20)+"-"+s.slice(20); }
function enc(s) { return encodeURIComponent(String(s)); }

// --- BAM bootstrap config (service href templates under services.<svc>.client.endpoints) ---
function bootstrap(c) {
    // Cache the parsed document on the call's config object: the bootstrap
    // JSON is ~100 KB, and ensureSession()/resolve() ask for it repeatedly
    // within one call. The fetch itself already happened only once (the
    // raw text is kept in c.configJson); this avoids re-parsing it.
    if (c._bootstrapDoc) return c._bootstrapDoc;
    var doc = null;
    if (c.configJson) { try { doc = JSON.parse(c.configJson); } catch (e) { doc = null; } }
    if (!doc) {
        doc = fetchJson(c.configUrl || BOOTSTRAP_URL, { "Accept": "application/json" });
        c.configJson = JSON.stringify(doc);
        // A fresh fetch must reach the persisted config, or every
        // resolve refetches the ~100 KB document: flag the session
        // dirty so resolve returns it via its session field (login
        // already returns configJson explicitly).
        c._dirty = true;
    }
    if (!doc || typeof doc !== "object" || Array.isArray(doc)) {
        throw new Error("Disney+ bootstrap config is not a JSON object; sign in again");
    }
    if (!doc.services || typeof doc.services !== "object" || Array.isArray(doc.services)) {
        throw new Error("Disney+ bootstrap config has no services object; sign in again");
    }
    c._bootstrapDoc = doc;
    return doc;
}
function endpoint(doc, service, key) {
    var svc = ((doc && doc.services) || {})[service] || {};
    var eps = ((svc.client || {}).endpoints) || {};
    var ep = eps[key];
    // Mirror the app's ServiceClientDefinition.getEndpoint: a missing
    // or renamed bootstrap key is a configuration error
    // (missing.url.from.config), never a reason to silently substitute
    // some other endpoint — for the Widevine licence href that would
    // have sent the CDM challenge to the wrong service entirely.
    if (!ep) {
        throw new Error("Disney+ bootstrap config has no " + service + "." + key +
            " endpoint (missing.url.from.config); sign in again");
    }
    return ep;
}
// A present endpoint with an empty href is the same configuration
// failure as a missing key: never substitute a hardcoded URL, skip
// the stage, or emit an empty href (an empty widevineLicense would
// reach the host as licenseUrl:"", which it maps to NO DRM and hands
// the encrypted stream to the player in the clear).
function requireHref(ep, service, key) {
    if (!ep || !ep.href) {
        throw new Error("Disney+ bootstrap config has no " + service + "." + key +
            " endpoint href (missing.url.from.config); sign in again");
    }
    return ep.href;
}
function isConfigError(e) {
    return /missing\.url\.from\.config/.test(String((e && e.message) || e));
}
function fillTemplate(href, map) {
    var out = String(href || "");
    for (var k in map) out = out.split("{" + k + "}").join(enc(map[k]));
    var unknown = out.match(/\{[^{}]+\}/g);
    if (unknown && unknown.length) {
        throw new Error("Disney+ bootstrap href has unknown placeholder(s) " +
            unknown.join(", ") + " in " + String(href || "").split("?")[0]);
    }
    return out;
}
function edgeHeaders(c, ep) {
    var h = { "Accept": "application/json", "Content-Type": "application/json",
        // Common edge header from the live bootstrap commonHeaders
        // (every DSS edge call carries it; the endpoint templates only
        // override Accept/Authorization on top of it).
        "X-DSS-Edge-Accept": "vnd.dss.edge+json; version=2",
        "X-BAMSDK-Version": "27.0.0", "X-BAMSDK-Platform": "android/google/handset",
        "X-BAMSDK-Platform-Id": "android", "X-BAMSDK-Client-ID": DSS_CLIENT_ID };
    var tpl = (ep && ep.headers) || {};
    for (var k in tpl) {
        var v = String(tpl[k]).split("{accessToken}").join(c.accessToken || "").split("{apiKey}").join(c.apiKey || "");
        h[k] = v;
    }
    if (c.accessToken && !h["Authorization"]) h["Authorization"] = "Bearer " + c.accessToken;
    if (c.apiKey) h["x-dss-client-api-key"] = c.apiKey;
    // Region stored at login (session location / token response
    // x-bamtech-region, as the app stores it on its Token) is sent back
    // on edge calls so region-pinned hrefs and content agree.
    if (c.region && !h["x-bamtech-region"]) h["x-bamtech-region"] = c.region;
    return h;
}
function adoptRegion(c, rh) {
    if (!c || !rh) return;
    for (var hk in rh) {
        if (String(hk).toLowerCase() === "x-bamtech-region" && rh[hk]) c.region = String(rh[hk]);
    }
}
// fetchJson variant that also adopts a bridge region header into c:
// token/GraphQL responses carry x-bamtech-region, and the region a
// refresh answers with replaces the stored one for later edge calls.
function fetchJsonTracked(c, url, headers, method, bodyText) {
    var r = fetchRaw(url, method || "GET", headers, bodyText == null ? null : bodyText);
    adoptRegion(c, r.headers || {});
    if (!r.ok) throw new Error("Disney+ request failed (" + r.status + ") for " + url.split("?")[0] + ": " + String(r.text || "").slice(0, 300));
    try { return JSON.parse(r.text); } catch (e) { throw new Error("Disney+ returned non-JSON for " + url.split("?")[0] + ": " + String(r.text || "").slice(0, 200)); }
}
function sdkToken(res) { return (((res || {}).extensions || {}).sdk || {}).token || null; }
function sdkGrantAssertion(res) {
    var g = (((res || {}).extensions || {}).sdk || {}).grant || {};
    return ((g.device || {}).assertion) || "";
}

// --- MyDisney identity (login.disney.com/api/graphql/) ---
function identityHeaders() {
    return { "Content-Type": "application/json", "Accept": "application/json",
        "correlation-id": guid(), "conversation-id": guid(),
        "x-disney-identity-client-id": IDENTITY_CLIENT_ID,
        "x-disney-identity-language-preference": "en-US",
        "User-Agent": "IdentitySDK/5.5.4 (Build 2024; Android 17; Google Pixel 9 Pro XL)" };
}
function identityGraphql(query, variables) {
    return fetchJson(LOGIN_BASE + "/api/graphql/", identityHeaders(), "POST",
        JSON.stringify({ query: query, variables: variables }));
}
var SITE_CONFIG_QUERY = "query getSiteConfig($input: GetSiteConfigInput!) { getSiteConfig(input: $input) { security { reCAPTCHA { enabled siteKey } } } }";
var REGISTER_IDENTITY_MUTATION = "mutation registerIdentityDevice($input: RegisterIdentityDeviceRequestInput!) {\n          registerIdentityDevice(registerIdentityDeviceRequest: $input) {\n            identityDevice {\n              archived\n              brand\n              browserName\n              browserVersion\n              buildNumber\n              category\n              createdAt\n              deviceId\n              family\n              formFactor\n              friendlyDeviceName\n              manufacturer\n              modelName\n              modelNumber\n              modifiedAt\n              operatingSystem\n              operatingSystemVersion\n              platform\n              registeredClientId\n              registeredUserAgent\n              metadata {\n                isTest\n                ttlInDays\n              }\n              expiresAt\n              fingerprintId\n              profileIds\n              applicationRuntime\n              deviceProfile\n            }\n            grant {\n              grantType\n              assertion\n            }\n          }\n        }";
var LOGIN_MUTATION = "mutation login($input: LoginInput!) {\n  login(input: $input) {\n    user {\n      keys {\n        identityId\n        swid\n      }\n      identity {\n        id\n        swid\n        email\n        username\n        mobilePhoneNumber {\n          internationalPrefix\n          countryCode\n          number\n          verified\n          created\n          lastModified\n          source\n        }\n      }\n      oneIDGuest {\n        profile {\n          swid\n          username\n          countryCodeDetected\n          region\n          ageBand\n          emailVerified\n          firstName\n        }\n        displayName {\n          namespace\n          displayName\n          proposedDisplayName\n          proposedStatus\n          moderationStatusDate\n        }\n        marketing {\n          code\n          subscribed\n          textID\n        }\n        entitlements {\n          digitalAssetName\n          digitalAssetSourceName\n          productId\n          assetId\n          effectiveDate\n          expirationDate\n          policyType\n        }\n        s2\n        etag\n        payload\n      }\n      assignments {\n        featureId\n        variantId\n        version\n        type\n      }\n    }\n    tokens {\n      idToken\n    }\n    oneIDToken {\n      access_token\n      refresh_token\n      swid\n      ttl\n      refresh_ttl\n      scope\n      sso\n      id_token\n      authenticator\n      loginValue\n      high_trust_expires_in\n      initial_grant_in_chain_time\n      client_id\n      sessionTransferKey\n      exp\n      iat\n      refresh_exp\n      high_trust_exp\n    }\n  }\n}";
// --- DSS orchestration (device GraphQL; tokens arrive via extensions.sdk) ---
var DSS_REGISTER = "mutation registerDevice($registerDevice: RegisterDeviceInput!) { registerDevice(registerDevice: $registerDevice) { __typename } }";
var DSS_EXCHANGE = "mutation exchangeDeviceGrantForAccessToken($exchangeDeviceGrantForAccessToken: ExchangeDeviceGrantForAccessTokenInput!) { exchangeDeviceGrantForAccessToken(exchangeDeviceGrantForAccessToken: $exchangeDeviceGrantForAccessToken) { accepted } }";
var DSS_REFRESH = "mutation refreshToken($refreshToken: RefreshTokenInput!) { refreshToken(refreshToken: $refreshToken) { activeSession { sessionId } } }";
function dssGraphql(c, doc, epKey, query, opName, variables) {
    var ep = endpoint(doc, "orchestration", epKey);
    var href = requireHref(ep, "orchestration", epKey);
    return fetchJsonTracked(c, href, edgeHeaders(c, ep), "POST",
        JSON.stringify({ query: query, operationName: opName, variables: variables }));
}
// --- Profile selection (orchestration GraphQL, post-login) ---
// The app picks a profile after sign-in: its session subject is
// sessionId={sdkSessionIdSubject}{profileIdSubject}, and media calls
// with an account token that has no active profile fail with 403
// "Profile not present" (probed anonymously at shape level). The
// selection step proven from the app strings is the orchestration
// switchProfile mutation (SwitchProfileInput{profileId, entryPin?})
// against the orchestration "query" endpoint, after a `me` account
// query that exposes activeProfile/profiles with isDefault flags.
// With only a device token this fails at auth, which is expected;
// the login session is still usable for the calls that accept it.
var ME_QUERY = "query me { me { account { activeProfile { id } profiles { id attributes { isDefault } } } } }";
// Every declared $include* variable must be used in the selection or
// the server rejects the operation outright (400 "Variable '$x' is
// not used in operation switchProfile", probed anonymously): the
// include directives sit on the accountConsentToken / identity /
// subscriber fields exactly as in the app's Apollo document. The
// previous bare selection therefore never switched a profile live —
// it only ever passed against stubs.
var SWITCH_PROFILE_MUTATION = "mutation switchProfile($input: SwitchProfileInput!, $includeIdentity: Boolean!, $includeAccountConsentToken: Boolean!, $includeSubscriber: Boolean!) { switchProfile(switchProfile: $input) { account { accountConsentToken @include(if: $includeAccountConsentToken) activeProfile { id } } activeSession { sessionId } identity @include(if: $includeIdentity) { id subscriber @include(if: $includeSubscriber) { subscriberStatus } } } }";
// First-run accounts have no profiles at all (me returns
// activeProfile=null and profiles=[]), so there is nothing to switch
// to: the app creates the first profile with this mutation
// (CreateProfileInput{createProfile{profileName, attributes?,
// metadata?}}; only profileName is required). Its minimal shape was
// probed anonymously and reaches the same identity-auth error class
// as `me`, i.e. the shape is accepted and an account token is the
// only missing piece.
var CREATE_PROFILE_MUTATION = "mutation createProfile($input: CreateProfileInput!, $includeAccountConsentToken: Boolean!) { createProfile(createProfile: $input) { account { accountConsentToken @include(if: $includeAccountConsentToken) activeProfile { id } profiles { id } } activeSession { sessionId } } }";
function orchGraphql(c, doc, query, opName, variables) {
    var ep = endpoint(doc, "orchestration", "query");
    var href = requireHref(ep, "orchestration", "query");
    return fetchJsonTracked(c, href, edgeHeaders(c, ep), "POST",
        JSON.stringify({ query: query, operationName: opName, variables: variables }));
}
function switchToProfile(c, doc, profileId) {
    var sw = orchGraphql(c, doc, SWITCH_PROFILE_MUTATION, "switchProfile", {
        input: { profileId: String(profileId) },
        includeIdentity: false, includeAccountConsentToken: false, includeSubscriber: false });
    var tok = sdkToken(sw);
    if (tok && tok.accessToken) { c.accessToken = tok.accessToken; c.refreshToken = tok.refreshToken || tok.refresh_token || c.refreshToken; c.expiresAt = expiryFrom(tok); }
    // Only a switch the server confirms counts: an error envelope with
    // no activeProfile must not masquerade as the chosen profile, or
    // later media calls fail with an unexplained profile-missing 403.
    var nowActive = ((((sw.data || {}).switchProfile || {}).account || {}).activeProfile || {}).id || "";
    if (!nowActive) return false;
    c.profileId = String(nowActive);
    return true;
}
function createFirstProfile(c, doc) {
    var res = orchGraphql(c, doc, CREATE_PROFILE_MUTATION, "createProfile", {
        input: { createProfile: { profileName: "Profile 1" } },
        includeAccountConsentToken: false });
    var tok = sdkToken(res);
    if (tok && tok.accessToken) { c.accessToken = tok.accessToken; c.refreshToken = tok.refreshToken || tok.refresh_token || c.refreshToken; c.expiresAt = expiryFrom(tok); }
    var account = (((res.data || {}).createProfile || {}).account) || {};
    var nowActive = (account.activeProfile || {}).id || "";
    if (nowActive) { c.profileId = String(nowActive); return; }
    // Creation does not always activate the new profile: switch to
    // the first returned profile explicitly, as with an existing one.
    var profiles = account.profiles || [];
    if (profiles.length && profiles[0].id) switchToProfile(c, doc, profiles[0].id);
}
function selectProfile(c, doc) {
    if (c.profileId) return;
    var me = orchGraphql(c, doc, ME_QUERY, "me", {});
    var account = (((me.data || {}).me || {}).account) || {};
    var active = (account.activeProfile || {}).id || "";
    if (active) { c.profileId = String(active); return; }
    var profiles = account.profiles || [];
    var chosen = null;
    for (var i = 0; i < profiles.length; i++) {
        if ((profiles[i].attributes || {}).isDefault) { chosen = profiles[i]; break; }
        if (!chosen) chosen = profiles[i];
    }
    if (!chosen || !chosen.id) {
        // Brand-new account (no profiles yet): create the first
        // profile instead of leaving the session profile-less, which
        // otherwise surfaces only as a media 403 "Profile not present".
        if (!profiles.length) createFirstProfile(c, doc);
        return;
    }
    switchToProfile(c, doc, chosen.id);
}
function expiryFrom(tok, fallbackSec) {
    var sec = parseInt((tok && (tok.expiresIn || tok.expires_in)) || fallbackSec || 3600, 10);
    // Token is "needs refresh" in the last 10% of its life (app Token rule):
    // store the refresh deadline, not the hard expiry.
    var usable = sec - Math.max(60, Math.floor(sec * 0.1));
    return String(Date.now() + Math.max(60, usable) * 1000);
}
function formEncode(map) {
    var parts = [];
    for (var k in map) parts.push(enc(k) + "=" + enc(map[k]));
    return parts.join("&");
}
// Edge token service (bootstrap services.token.exchange): the verified
// token-exchange path. GraphQL oidcTokenExchange is not on the login schema.
function tokenServiceExchange(c, doc, subject, subjectType) {
    var ep = endpoint(doc, "token", "exchange");
    var href = requireHref(ep, "token", "exchange");
    var headers = { "Content-Type": "application/x-www-form-urlencoded", "Accept": "application/json",
        "Authorization": "Bearer " + c.apiKey };
    if (c.region) headers["x-bamtech-region"] = c.region;
    var r = fetchRaw(href, "POST", headers, formEncode({
        grant_type: "urn:ietf:params:oauth:grant-type:token-exchange",
        subject_token: subject, subject_token_type: subjectType, scope: "openid streaming" }));
    if (!r.ok) throw new Error("Disney+ token exchange failed (" + r.status + "): " + String(r.text || "").slice(0, 200));
    adoptRegion(c, r.headers || {});
    try { return JSON.parse(r.text); } catch (e) {
        throw new Error("Disney+ token exchange returned non-JSON: " + String(r.text || "").slice(0, 200));
    }
}
// MyDisney GraphQL errors carry extensions{code, category,
// underlyingServiceCode, inputName} (ErrorExtensions in the app) with
// IdentitySDKErrorCode/ErrorCode names. Map known codes to named
// user-facing text; only dump the raw error when no code/message exists.
function loginErrorMessage(res) {
    var errs = (res && res.errors) || [];
    var e = errs[0] || {};
    var ext = e.extensions || {};
    var code = String(ext.code || ext.category || ext.underlyingServiceCode || "");
    var msg = String(e.message || "");
    var hay = (code + " " + msg + " " + String(ext.inputName || "")).toLowerCase();
    var detail = msg || code;
    if (/recaptcha|captcha/.test(hay)) return "Disney+ asked for a reCAPTCHA check — this plugin cannot complete that sign-in" + (detail ? ": " + detail : "");
    if (/pendingoidc|interactiontoken|one-time|onetime|\botp\b|passcode|verification code/.test(hay)) return "Disney+ sign-in needs a one-time verification code — this plugin cannot complete that step" + (detail ? ": " + detail : "");
    if (/identity_blocked|requestblocked|blocked|locked|low_trust|age_gated/.test(hay)) return "Disney+ account is blocked or locked; sign in on disneyplus.com to resolve it" + (detail ? ": " + detail : "");
    if (/invalid credential|incorrect password|authorization_credentials|identity_not_found/.test(hay) ||
        (/invalid_value/.test(hay) && /password/.test(hay))) return "Disney+ email or password is incorrect" + (msg && msg.toLowerCase().indexOf("incorrect") < 0 ? ": " + msg : "");
    if (/invalid_email|email_mismatch/.test(hay)) return "Disney+ does not accept that email address" + (detail ? ": " + detail : "");
    if (/throttl|slow_down|temporarilyblocked/.test(hay)) return "Disney+ sign-in is temporarily throttled; wait a few minutes and try again" + (detail ? ": " + detail : "");
    if (/authenticationexpired/.test(hay)) return "Disney+ sign-in session expired; try signing in again";
    if (/temporarilyunavailable|servicecapacity|service_failure/.test(hay)) return "Disney+ sign-in service is temporarily unavailable; try again later" + (detail ? ": " + detail : "");
    if (msg) return "Disney+ sign-in failed: " + msg + (code ? " (" + code + ")" : "");
    if (code) return "Disney+ sign-in failed: " + code;
    return "Disney+ sign-in failed: " + JSON.stringify(errs).slice(0, 300);
}
function doLogin(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    if (!c.username || !c.password) throw new Error("Enter your Disney+ email and password, then Sign in");
    var doc = bootstrap(c);
    // Site config (GET, as in the app); attempt login regardless.
    try {
        var q = enc(SITE_CONFIG_QUERY), v = enc(JSON.stringify({ input: { countryCode: "US" } }));
        fetchJson(LOGIN_BASE + "/api/graphql/?query=" + q + "&variables=" + v,
            { "Content-Type": "application/json", "x-apollo-operation-name": "getSiteConfig",
              "correlation-id": guid(), "conversation-id": guid(),
              "x-disney-identity-client-id": IDENTITY_CLIENT_ID,
              "x-disney-identity-language-preference": "en-US" });
        // Advisory only: a reCAPTCHA-enabled site config does not by
        // itself fail sign-in; the login call below surfaces the real
        // server verdict (mapped by loginErrorMessage).
    } catch (e) { /* advisory only */ }
    // MyDisney device registration: server-issued assertion.
    var reg = identityGraphql(REGISTER_IDENTITY_MUTATION, { input: {
        brand: "google", browserName: "chrome", browserVersion: "126", buildNumber: "126",
        family: "android", legacyOneIdDeviceId: null, manufacturer: "Google",
        metadata: { isTest: false }, modelName: "Pixel 9 Pro XL", modelNumber: "Pixel 9 Pro XL",
        operatingSystem: "Android", operatingSystemVersion: "17", osDeviceIds: [],
        platform: "Android", profileId: null, registeredClientId: IDENTITY_CLIENT_ID,
        registeredUserAgent: "IdentitySDK/5.5.4 (Build 2024; Android 17; Google Pixel 9 Pro XL)",
        applicationRuntime: "android", deviceProfile: "phone" } });
    var regData = ((reg.data || {}).registerIdentityDevice) || {};
    var deviceId = (regData.identityDevice || {}).deviceId || guid();
    // Password login (verbatim mutation).
    var loginRes = identityGraphql(LOGIN_MUTATION, { input: { loginValue: c.username, password: c.password, metadata: null } });
    var loginData = ((loginRes.data || {}).login) || {};
    var oneId = loginData.oneIDToken || {};
    var idToken = (loginData.tokens || {}).idToken || oneId.id_token || "";
    // Partial GraphQL result: usable token wins over non-fatal errors;
    // errors with no token are mapped by code, never dumped raw.
    if (loginRes.errors && loginRes.errors.length && !oneId.access_token && !idToken) {
        throw new Error(loginErrorMessage(loginRes));
    }
    if (!oneId.access_token && !idToken) {
        // PendingOIDCCompletion-style partials (OTP / interaction token
        // outstanding) carry no usable token and cannot finish here.
        var loginKeys = JSON.stringify(loginData);
        if (/pending|interactionToken|oneTime|\botp\b|passcode/i.test(loginKeys)) {
            throw new Error("Disney+ sign-in needs a one-time verification code — this plugin cannot complete that step");
        }
        throw new Error("Disney+ sign-in did not return a token (login fields: " +
            Object.keys(loginData).join(", ") + "); sign in again");
    }
    // Edge token-service exchange first: upgrade the login oneIDToken (a
    // JWT) to a streaming account token when accepted (shape probed live
    // anonymously). It is the preferred token, so the DSS steps below
    // only fill in when it yields nothing — precedence is explicit here
    // rather than relying on later calls overwriting earlier ones.
    var subject = oneId.access_token || idToken;
    var access = "", refresh = "", expiresAt = "", exchangeDetail = "";
    if (subject) {
        try {
            var ot = tokenServiceExchange(c, doc, subject, "urn:ietf:params:oauth:token-type:jwt");
            if (ot && (ot.access_token || ot.accessToken)) {
                access = ot.access_token || ot.accessToken;
                refresh = ot.refresh_token || ot.refreshToken || refresh;
                expiresAt = expiryFrom(ot);
            } else if (ot) {
                exchangeDetail = "token service returned no access_token";
            }
        } catch (e) { exchangeDetail = String((e && e.message) || e).slice(0, 200); /* fall back to the DSS device token */ }
    }
    // DSS device grant (verified anonymously, live): registers the device
    // assertion persisted for refresh recovery and yields a fallback
    // device token, adopted only when the edge exchange gave none.
    var dssReg = dssGraphql(c, doc, "registerDevice", DSS_REGISTER, "registerDevice", { registerDevice: {
        applicationRuntime: "android", deviceFamily: "android", deviceProfile: "phone",
        deviceLanguage: "en", devicePlatformId: "android", metadata: null,
        attributes: { manufacturer: "Google", model: "Pixel 9 Pro XL", operatingSystem: "Android",
            operatingSystemVersion: "17", brand: "google", browserName: "chrome", osDeviceIds: [] } } });
    var dssAssertion = sdkGrantAssertion(dssReg) || (regData.grant || {}).assertion || "";
    var regTok = sdkToken(dssReg);
    if (!access && regTok && regTok.accessToken) { access = regTok.accessToken; refresh = regTok.refreshToken || ""; expiresAt = expiryFrom(regTok); }
    if (dssAssertion) {
        try {
            var exch = dssGraphql(c, doc, "exchangeDeviceGrantForAccessToken", DSS_EXCHANGE, "exchangeDeviceGrantForAccessToken",
                { exchangeDeviceGrantForAccessToken: { deviceGrant: dssAssertion } });
            var et = sdkToken(exch);
            if (!access && et && et.accessToken) { access = et.accessToken; refresh = et.refreshToken || refresh; expiresAt = expiryFrom(et); }
        } catch (e) { /* device token from registration still usable */ }
    }
    // Device-grant exchange via the same token service as a fallback when
    // the GraphQL exchange above did not yield a token.
    if (!access && dssAssertion) {
        try {
            var dt = tokenServiceExchange(c, doc, dssAssertion, "urn:bamtech:params:oauth:token-type:device");
            if (dt && dt.access_token) { access = dt.access_token; refresh = dt.refresh_token || refresh; expiresAt = expiryFrom(dt); }
        } catch (e) { /* device token from registration still usable */ }
    }
    // Never fall back to the subject itself: it is a MyDisney identity
    // token, not a streaming token, and storing it as accessToken made
    // the host report Signed in for a session whose playback calls all
    // fail. The DSS device-grant tokens above stay: anonymously probed,
    // they are genuine edge streaming tokens (content and media calls
    // accept them as streaming auth and fail later, at the profile
    // check, not at authentication). With no streaming token at all,
    // sign-in has failed and must say so at the exchange stage.
    if (!access) {
        throw new Error("Disney+ sign-in failed: token exchange returned no streaming access token (identity token only)" +
            (exchangeDetail ? " — " + exchangeDetail : "") + "; sign in again");
    }
    // Profile selection: with an account token, activate the default
    // profile so later media calls carry a profile subject. Anonymous
    // or device-only sessions fail here at auth and continue without
    // one (their media calls surface the server error verbatim).
    c.accessToken = access; c.refreshToken = refresh || oneId.refresh_token || ""; c.expiresAt = expiresAt;
    try { selectProfile(c, doc); access = c.accessToken; refresh = c.refreshToken; expiresAt = c.expiresAt; } catch (e) { /* no active profile available */ }
    var sess = (((dssReg.extensions || {}).sdk || {}).session) || {};
    return { accessToken: access, refreshToken: refresh || oneId.refresh_token || "",
        profileId: c.profileId || "",
        deviceId: ((sess.device || {}).id) || deviceId, deviceAssertion: dssAssertion,
        apiKey: c.apiKey, configJson: c.configJson,
        region: ((sess.location || {}).countryCode) || c.region || "",
        expiresAt: expiresAt || expiryFrom(null, oneId.ttl) };
}
function login(config) { return JSON.stringify(doLogin(config || {})); }

function saveSession(c) {
    try {
        if (typeof __usaveconfig === "function") {
            __usaveconfig(JSON.stringify({ accessToken: c.accessToken || "", refreshToken: c.refreshToken || "",
                profileId: c.profileId || "",
                deviceId: c.deviceId || "", deviceAssertion: c.deviceAssertion || "", apiKey: c.apiKey || "",
                configJson: c.configJson || "", region: c.region || "", expiresAt: c.expiresAt || "" }));
        }
    } catch (e) { /* host without persistence: resolve result session field still applies */ }
}
function ensureSession(c, args) {
    if (c.accessToken && Number(c.expiresAt) > Date.now()) return c;
    if (c.refreshToken) {
        try {
            var doc = bootstrap(c);
            var r = dssGraphql(c, doc, "refreshToken", DSS_REFRESH, "refreshToken", { refreshToken: { refreshToken: c.refreshToken } });
            var tok = sdkToken(r);
            if (tok && tok.accessToken) { c.accessToken = tok.accessToken; c.refreshToken = tok.refreshToken || tok.refresh_token || c.refreshToken; c.expiresAt = expiryFrom(tok); c._dirty = true; saveSession(c); return c; }
        } catch (e) { /* fall through */ }
        // Recoverable invalid-grant: re-exchange the stored device grant.
        if (c.deviceAssertion) {
            try {
                var doc2 = bootstrap(c);
                var exch = dssGraphql(c, doc2, "exchangeDeviceGrantForAccessToken", DSS_EXCHANGE, "exchangeDeviceGrantForAccessToken",
                    { exchangeDeviceGrantForAccessToken: { deviceGrant: c.deviceAssertion } });
                var et = sdkToken(exch);
                if (et && et.accessToken) { c.accessToken = et.accessToken; c.refreshToken = et.refreshToken || et.refresh_token || c.refreshToken; c.expiresAt = expiryFrom(et); c._dirty = true; saveSession(c); return c; }
            } catch (e) { /* fall through to full login */ }
        }
    }
    if (c.username && c.password) { var s = doLogin(c); for (var k in s) c[k] = s[k]; c._dirty = true; saveSession(c); return c; }
    if (c.accessToken) return c;
    throw new Error("Sign in to Disney+ in the addon settings first");
}

// --- Content: config-templated search + series enumeration ---
// Title text, pinned to adapter-proven keys: a PageVisualText entry is
// keyed by rendition (default/brief/medium/full — PageVisualTextJsonAdapter
// options), and PageSetItemVisuals/PageVisuals title, episodeTitle and
// fullEpisodeTitle are themselves PageVisualText objects, not strings.
// Site-search hit texts carry the same entry shape when populated (they
// are empty for anonymous tokens, probed live); the plain "text" key is
// kept for that legacy envelope.
function visualText(t) {
    if (!t) return "";
    if (typeof t === "string") return t;
    return String(t.default || t.brief || t.medium || t.full || t.text || "");
}
function textOf(o) {
    if (!o) return "";
    if (typeof o === "string") return o;
    var texts = o.texts || ((o.visuals || {}).texts) || [];
    for (var i = 0; i < texts.length; i++) {
        var s = visualText(texts[i]);
        if (s) return s;
        var tx = texts[i];
        var alt = (tx && (tx.title || tx.name || tx.value)) || "";
        if (alt) return visualText(alt) || String(alt);
    }
    var v = o.visuals || {};
    return visualText(o.title) || visualText(v.title) || visualText(v.episodeTitle) ||
        String(o.name || o.displayName || v.name || "");
}
function kindMatches(type, kind) {
    if (!kind || !type) return true;
    var ty = String(type).toLowerCase();
    if (kind === "series") return ty.indexOf("series") >= 0;
    return ty.indexOf("video") >= 0 || ty.indexOf("movie") >= 0 || ty.indexOf("program") >= 0;
}
var WALK_MAX_NODES = 5000;
function walkFind(o, want, depth, found, kind) {
    if (!o || depth > 9 || found.value || found.truncated) return;
    if (typeof o === "object") {
        found.nodes = (found.nodes || 0) + 1;
        if (found.nodes > WALK_MAX_NODES) { found.truncated = true; return; }
        var name = textOf(o);
        var id = o.id || o.contentId || o.encodedSeriesId || o.encodedFamilyId || ((o.contentIdentifier || {}).id) || "";
        if (id && name && String(name).toLowerCase() === want) {
            var hit = { id: String(id), playbackId: String(o.mediaId || o.contentId || id),
                title: String(name), type: o.type || "" };
            if (kindMatches(hit.type, kind)) found.value = hit; else if (!found.fallback) found.fallback = hit;
            if (found.value) return;
        }
        for (var k in o) walkFind(o[k], want, depth + 1, found, kind);
    }
}
// The only search errors that may fall through to the next stage are
// the anonymous-session shapes established by live probing, matched
// on the HTTP status parsed structurally from the fetch error (not
// on substrings anywhere in the message — a 5xx whose body happens
// to mention invalid-request must NOT fall through):
//   explore stage: 400 with an invalid-request body, or 404 with an
//     explore-not-supported body;
//   content stages (site / suggest): plain 404 (the DMC endpoints'
//     anonymous response).
// Anything else is a real failure for a signed-in session and
// surfaces verbatim instead of silently degrading to an
// anonymous-shaped search that can play the wrong title or region.
function isSearchFallthroughError(e, stage) {
    var m = String((e && e.message) || e);
    var mm = /request failed \((\d{3})\)/.exec(m);
    if (!mm) return false;
    var status = Number(mm[1]);
    if (stage === "explore") {
        if (status === 400) return m.indexOf("invalid-request", mm.index) >= 0;
        if (status === 404) return m.indexOf("explore-not-supported", mm.index) >= 0;
        return false;
    }
    return status === 404;
}
function findTitle(doc, c, title, kind) {
    var want = String(title || "").toLowerCase();
    var found = { value: null };
    // Explore search: the context ("search") selects the endpoint key in
    // the edge EndpointProvider, {version} fills the href, and the app's
    // ExploreManager serialises every variables/exploreParams entry as
    // its own flat query param (QueryParam(name, value.toString())) —
    // there is no nested-JSON "variables" param and no context param.
    // There is no persisted-query alternative: the live bootstrap
    // (re-downloaded, 100,806 B) has empty explore/content extras, so
    // ContentExtras.queryIdDefaults carries only the in-APK defaults
    // (core/Bookmarks, core/ClearWatchlist, core/DmcVideos), SearchApi
    // is an empty marker interface, and no search GraphQL document or
    // search queryId exists in the DEX string pool; the content
    // searchPersisted template is therefore unusable for search.
    // Anonymous device tokens still get 400 invalid-request for every
    // shape probed (loop4's 28 shapes plus round 8: X-DSS-Edge-Accept
    // common header, POST (405 — the endpoint is GET-only), and the
    // persisted-query controls, which 404 anonymously like the DMC
    // REST endpoints; even a parameterless globalNav call 400s while
    // getPage returns explore-not-supported, so the explore service
    // rejects the anonymous profile-less session itself, not the
    // search parameters); an account token with an active profile is
    // expected to accept the flat shape.
    var ep = endpoint(doc, "explore", "search");
    { requireHref(ep, "explore", "search");
        try {
            var href = fillTemplate(ep.href, { version: "v1.0" });
            var res = fetchJson(href + "?queryText=" + enc(title) + "&region=" + enc(c.region || "US") +
                "&locale=" + enc("en-US") + "&contentClass=" + enc("full"), edgeHeaders(c, ep));
            walkFind(res, want, 0, found, kind); if (!found.value && found.fallback) found.value = found.fallback;
            if (!found.value) {
                // Second shape kept for account tokens: nested-JSON
                // variables (the pre-loop4 guess), in case a deployment
                // still negotiates it. It carries the same session
                // region/locale/contentClass as the flat shape — this
                // was the one search stage that dropped the region and
                // silently searched the US catalog.
                var res2 = fetchJson(href + "?variables=" + enc(JSON.stringify({
                    queryText: title, region: c.region || "US", locale: "en-US", contentClass: "full" })), edgeHeaders(c, ep));
                walkFind(res2, want, 0, found, kind); if (!found.value && found.fallback) found.value = found.fallback;
            }
        } catch (e) { if (!isSearchFallthroughError(e, "explore")) throw e; /* try content search below */ }
    }
    if (found.value) return found.value;
    // Site search (verified live): hits carry encodedSeriesId /
    // encodedFamilyId / contentId but no title text for anonymous tokens, so
    // fall back to the top hit and keep the requested title.
    var sep = endpoint(doc, "content", "getSiteSearch");
    { requireHref(sep, "content", "getSiteSearch");
        try {
            var shref = fillTemplate(sep.href, { partner: "Disney", apiVersion: "v2", region: c.region || "US",
                kidsModeEnabled: "false", impliedMaturityRating: "185", appLanguage: "en-US", query: title });
            var sres = fetchJson(shref, edgeHeaders(c, sep));
            walkFind(sres, want, 0, found, kind);
            // No fallback promotion at this stage: walkFind's fallback
            // is an exact-title hit of the WRONG kind, and promoting it
            // would bypass the stand-in guard below and play a series
            // for a movie request (or vice versa).
            if (!found.value) {
                var hits = (((sres.data || {}).disneysearch || {}).hits) || [];
                // Anonymous hits carry no title text (texts is empty and
                // there is no title/name field, probed live), so title
                // matching is only possible with an account token, where
                // texts is populated. Only when NO hit carries title
                // text (the anonymous shape) may the first kind-matching
                // hit stand in for the requested title; when hits do
                // carry titles and none matched, taking the first would
                // silently play the wrong title for a signed-in viewer,
                // so leave the search unmatched instead.
                // Evaluate EVERY hit for title text before allowing
                // a stand-in: breaking on the first kind-matching hit
                // would let an untitled kind-match stand in even when
                // later hits carry titles (the signed-in shape).
                var chosen = null, firstHit = null, anyText = false;
                for (var hi = 0; hi < hits.length; hi++) {
                    var hh = hits[hi].hit || hits[hi];
                    if (textOf(hh)) anyText = true;
                    if (!firstHit) firstHit = hh;
                    if (!chosen && kindMatches(hh.type || "", kind)) chosen = hh;
                }
                chosen = anyText ? null : (chosen || firstHit);
                if (chosen) {
                    var hid2 = chosen.encodedSeriesId || ((chosen.family || {}).encodedFamilyId) || chosen.contentId || "";
                    if (hid2) found.value = { id: String(hid2), playbackId: String(chosen.contentId || hid2),
                        title: textOf(chosen) || title, type: chosen.type || "", standin: true };
                }
            }
        } catch (e) { if (!isSearchFallthroughError(e, "content")) throw e; /* try suggest search below */ }
    }
    if (found.value) return found.value;
    // Content REST search: context selects the endpoint key; variables fill the href template.
    var cep = endpoint(doc, "content", "getSearchResults");
    { requireHref(cep, "content", "getSearchResults");
        try {
            var chref = fillTemplate(cep.href, { partner: "Disney", apiVersion: "v2", region: c.region || "US",
                kidsModeEnabled: "false", impliedMaturityRating: "185", appLanguage: "en-US",
                queryType: "suggest", pageSize: "50", query: title });
            var cres = fetchJson(chref, edgeHeaders(c, cep));
            walkFind(cres, want, 0, found, kind); if (!found.value && found.fallback) found.value = found.fallback;
        } catch (e) { if (!isSearchFallthroughError(e, "content")) throw e; /* fall through to the no-match error below */ }
    }
    if (!found.value) throw new Error("Disney+ has no match for '" + title + "'" +
        (found.truncated ? " (search response exceeded the " + WALK_MAX_NODES + "-node scan cap)" : ""));
    return found.value;
}
function contentGet(doc, c, key, vars) {
    var ep = endpoint(doc, "content", key);
    var href = fillTemplate(requireHref(ep, "content", key), { apiVersion: "v2", region: c.region || "US",
        kidsModeEnabled: "false", impliedMaturityRating: "185", appLanguage: "en-US",
        pageSize: vars.pageSize || "100", page: vars.page || "1", seasonId: vars.seasonId || "", seasonNumber: vars.seasonNumber || "", encodedSeriesId: vars.encodedSeriesId || "",
        encodedFamilyId: vars.encodedFamilyId || "", contentId: vars.contentId || "" });
    return fetchJson(href, edgeHeaders(c, ep));
}
function pickEpisode(doc, c, series, seasonNum, episodeNum) {
    // Pinned from the app/bootstrap: getDmcSeasonByNumber takes
    // encodedSeriesId + seasonNumber directly, and explore item visuals
    // carry seasonNumber/episodeNumber/episodeTitle/title (PageSetItem
    // visuals) with seasonId on download/focus actions. No Moshi adapter
    // for the DmcSeasons/DmcEpisodes REST envelopes exists in the app
    // (proven by adapter scan: seasonNumber/episodeNumber appear only
    // flat in PageSetItemVisuals and SeriesDownloadMetadata, never
    // nested under ratings/images), and the DMC REST responses return
    // 404 with an anonymous device token (probed live with a real
    // series id), so the walk accepts the flat and visuals-nested
    // forms, coerces numeric strings, and mediaId remains the
    // playable id.
    var seasonId = "";
    try {
        var byNum = contentGet(doc, c, "getDmcSeasonByNumber", { encodedSeriesId: series.id, seasonNumber: String(seasonNum) });
        var byNumNodes = { n: 0 };
        (function walk(o, d) {
            if (!o || d > 8 || seasonId || byNumNodes.n > WALK_MAX_NODES) return;
            if (typeof o === "object") {
                byNumNodes.n++;
                if (o.seasonId || o.id) seasonId = String(o.seasonId || o.id);
                for (var k in o) walk(o[k], d + 1);
            }
        })(byNum, 0);
    } catch (e) { if (isConfigError(e)) throw e; /* fall back to enumerating seasons */ }
    if (!seasonId) {
        var seasonsRes = null;
        try {
            seasonsRes = contentGet(doc, c, "getDmcSeasons", { encodedSeriesId: series.id });
        } catch (e) {
            if (isConfigError(e)) throw e;
            // A movie typed as a series page has no seasons: play it
            // as the movie it is instead of surfacing the 404.
            return series;
        }
        var seasonIds = [];
        var seasonNodes = { n: 0 };
        (function walk(o, d) {
            if (!o || d > 8 || seasonNodes.n > WALK_MAX_NODES) return;
            if (typeof o === "object") {
                seasonNodes.n++;
                var sid = o.seasonId || o.id || "";
                var rawNum = o.seasonNumber !== undefined ? o.seasonNumber : (o.number !== undefined ? o.number :
                    ((o.visuals || {}).seasonNumber !== undefined ? o.visuals.seasonNumber : undefined));
                var num = rawNum === undefined ? undefined : Number(rawNum);
                if (sid && num !== undefined && !isNaN(num)) seasonIds.push({ id: String(sid), num: num });
                for (var k in o) walk(o[k], d + 1);
            }
        })(seasonsRes, 0);
        for (var si = 0; si < seasonIds.length; si++) if (seasonIds[si].num === seasonNum) { seasonId = seasonIds[si].id; break; }
        if (!seasonId && seasonIds.length) {
            throw new Error("Disney+ has no season " + seasonNum + " for '" + (series.title || "this series") + "'");
        }
    }
    // Page through the whole season using the DMC paging metadata
    // (DefaultPagingMetaData meta{hits, page_size, offset}, totalItems
    // where present): the page count is ceil(hits / page_size), and
    // only actual episode items are counted against hits — container
    // wrappers carrying an id+title are walked through, never counted.
    // Stop on a repeated page (href templates without page slots);
    // 20 pages is a safety bound and hitting it is named, not silent.
    var chosen = null, first = null, sawNumbered = false, prevFirstId = "";
    var totalItems = null, metaPageSize = null, pagesNeeded = null, seenEpisodes = 0;
    var MAX_EPISODE_PAGES = 20;
    for (var page = 1; page <= MAX_EPISODE_PAGES && !chosen; page++) {
        var epsRes = null;
        try {
            epsRes = contentGet(doc, c, "getDmcEpisodes", { seasonId: seasonId || series.id, encodedSeriesId: series.id, page: String(page) });
        } catch (e) {
            if (isConfigError(e)) throw e;
            if (page === 1) return series; // movie typed as a series page
            break;
        }
        var pageFirstId = "", pageCount = 0;
        var epNodes = { n: 0 };
        (function walk(o, d) {
            if (!o || d > 9 || chosen || epNodes.n > WALK_MAX_NODES) return;
            if (typeof o === "object") {
                epNodes.n++;
                if (typeof o.totalItems === "number" && isFinite(o.totalItems)) totalItems = o.totalItems;
                var meta = o.meta || (typeof o.hits === "number" && o.page_size !== undefined ? o : null);
                if (meta) {
                    if (typeof meta.hits === "number") totalItems = meta.hits;
                    if (typeof meta.page_size === "number" && meta.page_size > 0) metaPageSize = meta.page_size;
                    if (totalItems !== null && metaPageSize) pagesNeeded = Math.ceil(totalItems / metaPageSize);
                }
                var v = o.visuals || {};
                var id = o.id || o.contentId || o.mediaId || ((o.contentIdentifier || {}).id) || "";
                var nm = visualText(o.title) || o.name || visualText(v.title) || visualText(v.episodeTitle) || visualText(v.fullEpisodeTitle) || "";
                var epRaw = o.episodeNumber !== undefined ? o.episodeNumber : (o.number !== undefined ? o.number : v.episodeNumber);
                var snRaw = o.seasonNumber !== undefined ? o.seasonNumber : v.seasonNumber;
                var epNum = epRaw === undefined ? undefined : Number(epRaw);
                var snNum = snRaw === undefined ? undefined : Number(snRaw);
                if (id && nm && !Array.isArray(o.items) && !Array.isArray(o.containers)) {
                    pageCount++;
                    if (!pageFirstId) pageFirstId = String(id);
                    if (epNum !== undefined && !isNaN(epNum)) sawNumbered = true;
                    var entry = { id: String(id), playbackId: String(o.mediaId || o.contentId || id), title: String(nm) };
                    if (!first) first = entry;
                    if (epNum === episodeNum && (snNum === undefined || snNum === seasonNum)) chosen = entry;
                }
                for (var k in o) walk(o[k], d + 1);
            }
        })(epsRes, 0);
        seenEpisodes += pageCount;
        if (!pageCount) {
            // An empty-but-200 page is not a movie fallback: the
            // request succeeded and season simply has no listable
            // episodes here (the 404 exception path above remains
            // the movie-typed-as-series fallback).
            if (page === 1 && !chosen) {
                throw new Error("Disney+ returned no episodes for season " + seasonNum + " of '" +
                    (series.title || "this series") + "' (empty episode page)");
            }
            break;
        }
        if (page > 1 && pageFirstId && pageFirstId === prevFirstId) break;
        if (pagesNeeded !== null && page >= pagesNeeded) break;
        if (totalItems !== null && seenEpisodes >= totalItems) break;
        prevFirstId = pageFirstId;
    }
    if (!chosen && totalItems !== null && seenEpisodes < totalItems && page > MAX_EPISODE_PAGES) {
        throw new Error("Disney+ episode list for '" + (series.title || "this series") + "' exceeded the " +
            MAX_EPISODE_PAGES + "-page safety bound (saw " + seenEpisodes + " of " + totalItems +
            " episodes in season " + seasonNum + ")");
    }
    if (!chosen && first && sawNumbered) {
        throw new Error("Disney+ has no S" + seasonNum + "E" + episodeNum + " for '" + (series.title || "this series") + "'" +
            (totalItems !== null ? " (" + totalItems + " episode(s) in season " + seasonNum + ")" : ""));
    }
    if (!chosen && first && !sawNumbered) {
        // Episodes without numbers cannot be matched to the requested
        // S/E: silently playing the first would be a coin flip. A
        // single unnumbered entry requested as E1 is the only
        // unambiguous case.
        if (seenEpisodes === 1 && episodeNum === 1) return first;
        throw new Error("Disney+ episodes for '" + (series.title || "this series") + "' carry no episode numbers, " +
            "so S" + seasonNum + "E" + episodeNum + " cannot be picked unambiguously from " + seenEpisodes + " unnumbered episode(s)");
    }
    return chosen || series;
}
function resolve(args) {
    var c = ensureSession(cfg(args), args);
    var title = args.title || "";
    if (!title) throw new Error("UniFlix could not load this title's catalog details; open the title page once and try again");
    var doc = bootstrap(c);
    var item = findTitle(doc, c, title, args.type);
    if (args.type === "series") {
        // Season 0 is specials, not "unspecified": honour an explicit
        // 0. A page typed as a movie/video needs no episode hunt.
        var itemType = String(item.type || "").toLowerCase();
        if (itemType.indexOf("video") < 0 && itemType.indexOf("movie") < 0 && itemType.indexOf("program") < 0) {
            // The host serialises season/episode with 0 as the default
            // and omits default fields, so an explicit season-0
            // (specials) request arrives as a missing season with a
            // present episode; only a fully unspecified request
            // (both missing) defaults to S1.
            var sn = (args.season === undefined || args.season === null || args.season === "") ?
                ((args.episode === undefined || args.episode === null || args.episode === "") ? 1 : 0) : Number(args.season);
            var en = (args.episode === undefined || args.episode === null || args.episode === "") ? 1 : Number(args.episode);
            item = pickEpisode(doc, c, item, isNaN(sn) ? 1 : sn, isNaN(en) ? 1 : en);
        }
    }
    var mediaEp = endpoint(doc, "media", "mediaPayload");
    requireHref(mediaEp, "media", "mediaPayload");
    var extras = ((doc.services || {}).media || {}).extras || {};
    // Scenario pinned from the live bootstrap extras
    // (playbackEncryptionDefault=ctr, mediaQualityDefault=regular ->
    // ctr-regular, in the {scenario} slot of v7/playback/{scenario});
    // that payload shape was accepted live (403 parental-controls,
    // not a shape rejection) with an anonymous device token.
    var scenario = (extras.playbackEncryptionDefault || "ctr") + "-" + (extras.mediaQualityDefault || "regular");
    var mediaHref = fillTemplate(mediaEp.href, { scenario: scenario });
    // MediaPlaybackSelectionPayload has no contentIdentifier field: the
    // content enters as playbackId (the locator id). Serializer audit
    // against the app adapters: top level is playbackId/playback plus
    // nullable allowedCreatives/tveAuth/allowedInsertionVisuals (all
    // omitted); PlaybackSelectionProperties requires attributes and
    // tracking, with nullable adTracking ({tcString, additionalConsent,
    // limitAdTrackingEnabled, deviceAdId, privacyOptOut} — consent-SDK
    // values a plugin cannot know, so omitted rather than invented) and
    // nullable preferences; tracking is {standardWebId?, playbackSessionId}
    // with the session id a fresh UUID per attempt (the app Builder
    // field, set by its PbsGenerator); attributes carries the
    // {point,range} insertion-strategy object (AssetInsertionStrategies
    // NONE default in the Builder) and every other attribute including
    // protocol is nullable, so it is omitted and the server applies
    // its default.
    var payload;
    try {
        payload = fetchJson(mediaHref, edgeHeaders(c, mediaEp), "POST", JSON.stringify({
            playbackId: item.playbackId || item.id,
            playback: { attributes: { assetInsertionStrategies: { point: "NONE", range: "NONE" } },
                tracking: { playbackSessionId: guid() } }
        }));
    } catch (e) {
        var m = String((e && e.message) || e);
        if (/\(403\)/.test(m) && /profile/i.test(m)) {
            throw new Error("Disney+ playback needs an active profile (Profile not present); " +
                "sign in again to select a profile — server said: " + m.slice(0, 300));
        }
        throw e;
    }
    var stream = (payload.stream || ((payload.data || {}).stream) || {});
    var sources = stream.sources || [];
    // Stream URL, per the app (OnlineMediaItem.composeMediaSources +
    // OnlineMediaItemPlaylist + UrlInfo.toCompleteUrl): only the
    // complete variant is used for a COMPLETE playlist (slide is the
    // SSAI variant), the playlist's CDN priority is the MINIMUM
    // priority across the composed sources (a missing priority
    // defaults to 0, per SourceInfo), and the active source is the
    // first source at that minimum — not blindly sources[0], and not
    // merely the first priority-0 source. A split UrlInfo is rebuilt
    // as base+path+queryParams, because dropping queryParams loses
    // the playlist's signing query string.
    var url = "";
    var completes = [];
    for (var si2 = 0; si2 < sources.length; si2++) {
        var cand = sources[si2] || {};
        if (!cand.complete) continue;
        var prio = Number(cand.priority);
        completes.push({ src: cand, prio: isFinite(prio) ? prio : 0 });
    }
    var chosenSource = null;
    if (completes.length) {
        var minPrio = completes[0].prio;
        for (var ci = 1; ci < completes.length; ci++) if (completes[ci].prio < minPrio) minPrio = completes[ci].prio;
        for (var cj = 0; cj < completes.length; cj++) if (completes[cj].prio === minPrio) { chosenSource = completes[cj].src; break; }
    }
    if (chosenSource && chosenSource.complete) {
        var cm2 = chosenSource.complete;
        if (cm2.url) url = String(cm2.url);
        else if (cm2.base || cm2.path) {
            url = String(cm2.base || "") + String(cm2.path || "");
            var qp = cm2.queryParams ? String(cm2.queryParams) : "";
            if (qp) url += (qp.charAt(0) === "?" || qp.charAt(0) === "&" || url.indexOf("?") >= 0) ? qp : "?" + qp;
        }
    }
    if (!url) throw new Error("Disney+ returned no stream URL for '" + title + "': " + JSON.stringify(payload).slice(0, 300));
    // Licence: bootstrap drm.widevineLicense is POST
    // widevine/v1/obtain-license with only Authorization and
    // Content-Type endpoint headers. The app's own Widevine provider
    // sends the raw CDM challenge bytes (no JSON wrapping; the
    // signedRequest query form is only its provision path), which is
    // exactly what Media3's default licence POST sends, so the
    // player's own CDM session can query this URL directly with the
    // headers below and no licence proxy is needed.
    var drmEp = endpoint(doc, "drm", "widevineLicense");
    var licenseHeaders = {};
    if (c.accessToken) licenseHeaders["Authorization"] = "Bearer " + c.accessToken;
    if (c.apiKey) licenseHeaders["x-dss-client-api-key"] = c.apiKey;
    var out = { streamUrl: url, title: item.title || title,
        licenseUrl: requireHref(drmEp, "drm", "widevineLicense"), drmScheme: "widevine", licenseHeaders: licenseHeaders, headers: {} };
    if (c._dirty) out.session = sessionMap(c);
    return JSON.stringify(out);
}
function sessionMap(c) {
    return { accessToken: c.accessToken || "", refreshToken: c.refreshToken || "",
        profileId: c.profileId || "",
        expiresAt: String(c.expiresAt || ""), deviceAssertion: c.deviceAssertion || "",
        deviceId: c.deviceId || "", apiKey: c.apiKey || "", configJson: c.configJson || "",
        region: c.region || "" };
}
// Health probe (host Test button): stored session (refresh / device-grant
// / credential sign-in) then a catalog search only — no media/playback fetch.
function probe(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    ensureSession(c);
    var doc = bootstrap(c);
    var hit = findTitle(doc, c, "Moana", "movie");
    // A stand-in hit (anonymous site search with no title text) is
    // not proof of a working signed-in search: report not-ok rather
    // than a green probe for a session that resolved nothing real.
    if (hit.standin) {
        return JSON.stringify({ ok: false, stage: "search",
            detail: "search returned only an anonymous stand-in hit for 'Moana'; the session did not resolve a titled result — sign in again" });
    }
    var out = { ok: true, stage: "search",
        detail: "session ok; search resolved '" + (hit.title || "Moana") + "' (" + (hit.id || "") + ")" };
    // Persist a freshly fetched bootstrap / refreshed session the
    // same way resolve does, or the host throws the work away.
    if (c._dirty) out.session = sessionMap(c);
    return JSON.stringify(out);
}

function servers() { return JSON.stringify(["Disney+"]); }
function alternates(args) { try { return JSON.stringify([JSON.parse(resolve(args))]); } catch (e) { return "[]"; } }
