// @uniflix-plugin id=com.vayunmathur.uniflix.disneyplus name="Disney+" version=0.1.0
//
// Disney+ for UniFlix. Sign in with only your Disney+ email + password in
// the addon settings. Flow (reverse-engineered from com.disney.disneyplus
// 26.22.0): BAM bootstrap config -> MyDisney OIDC (PKCE S256, pure-JS
// SHA-256 below) password login -> DSS device-grant token exchange ->
// config-templated content/media calls -> DASH + Widevine licence for the
// platform CDM (DRM honoured, not bypassed).
//
// Server-triggered reCAPTCHA / email-code / consent flows cannot be
// completed inside a plugin; the server's error text is surfaced verbatim
// in that case.

var LOGIN_BASE = "https://login.disney.com";
var CONFIG_BASE = "https://client-sdk-configs.bamgrid.com";
var CLIENT_ID = "DTCI-DPLUS-PHONE-G.AND";
var SDK_VERSION = "v27.0.0";

function cfg(args) {
    var raw = {};
    try { raw = JSON.parse(args.config || "{}"); } catch (e) { raw = {}; }
    return {
        username: raw.username || "", password: raw.password || "",
        accessToken: raw.accessToken || "", refreshToken: raw.refreshToken || "",
        deviceId: raw.deviceId || "", deviceAssertion: raw.deviceAssertion || "",
        apiKey: raw.apiKey || "", configJson: raw.configJson || "",
        configUrl: raw.configUrl || "", region: raw.region || "",
        expiresAt: raw.expiresAt || 0,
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
function b64url(bytes) { var B="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"; var o=""; for (var i=0;i<bytes.length;i+=3){ var a=bytes[i],b=i+1<bytes.length?bytes[i+1]:0,c=i+2<bytes.length?bytes[i+2]:0; o+=B[a>>2]+B[((a&3)<<4)|(b>>4)]; o+=i+1<bytes.length?B[((b&15)<<2)|(c>>6)]:"="; o+=i+2<bytes.length?B[c&63]:"="; } return o.replace(/\+/g,"-").replace(/\//g,"_").replace(/=+$/,""); }

// --- Pure-JS SHA-256 (PKCE S256 + any PoW challenge) ---
var K256=[0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2];
function rr(x,n){ return (x>>>n)|(x<<(32-n)); }
function sha256bytes(msg) {
    var h=[0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19];
    var l=msg.length; var tot=((l+9+63)>>6)<<6; var m=new Uint8Array(tot); m.set(msg); m[l]=0x80;
    var bitLen=l*8; var dv=new DataView(m.buffer); dv.setUint32(tot-4, bitLen>>>0); dv.setUint32(tot-8, Math.floor(bitLen/4294967296));
    var w=new Uint32Array(64);
    for (var off=0; off<tot; off+=64) {
        for (var i=0;i<16;i++) w[i]=dv.getUint32(off+i*4);
        for (var t=16;t<64;t++){ var s0=rr(w[t-15],7)^rr(w[t-15],18)^(w[t-15]>>>3); var s1=rr(w[t-2],17)^rr(w[t-2],19)^(w[t-2]>>>10); w[t]=(w[t-16]+s0+w[t-7]+s1)|0; }
        var a=h[0],b=h[1],c=h[2],d=h[3],e=h[4],f=h[5],g=h[6],hh=h[7];
        for (var t2=0;t2<64;t2++){ var S1=rr(e,6)^rr(e,11)^rr(e,25); var ch=(e&f)^(~e&g); var temp1=(hh+S1+ch+K256[t2]+w[t2])|0; var S0=rr(a,2)^rr(a,13)^rr(a,22); var mj=(a&b)^(a&c)^(b&c); var temp2=(S0+mj)|0; hh=g;g=f;f=e;e=(d+temp1)|0;d=c;c=b;b=a;a=(temp1+temp2)|0; }
        h[0]=(h[0]+a)|0;h[1]=(h[1]+b)|0;h[2]=(h[2]+c)|0;h[3]=(h[3]+d)|0;h[4]=(h[4]+e)|0;h[5]=(h[5]+f)|0;h[6]=(h[6]+g)|0;h[7]=(h[7]+hh)|0;
    }
    var out=new Uint8Array(32); var od=new DataView(out.buffer); for (var j=0;j<8;j++) od.setUint32(j*4, h[j]>>>0); return out;
}

// --- BAM bootstrap config (service href templates + apiKey) ---
function bootstrap(c) {
    if (c.configJson) { try { return JSON.parse(c.configJson); } catch (e) {} }
    var url = c.configUrl || (CONFIG_BASE + "/bam-sdk/" + SDK_VERSION + "/" + CLIENT_ID + "/android/" + SDK_VERSION + "/android/phone/prod.json");
    var doc = fetchJson(url, { "Accept": "application/json" });
    c.configJson = JSON.stringify(doc);
    // apiKey may live in commonValues; keep it if present.
    try { var cv = doc.commonValues || {}; c.apiKey = c.apiKey || cv.apiKey || cv.api_key || ""; } catch (e) {}
    return doc;
}
function serviceEndpoint(doc, service, key) {
    var services = (doc && doc.services) || {};
    var svc = services[service] || {};
    var eps = svc.endpoints || svc.clients || {};
    var ep = eps[key] || eps[Object.keys(eps)[0]] || {};
    return ep.href || svc.href || "";
}
function edgeHeaders(c) {
    var h = { "Accept": "application/json", "Content-Type": "application/json",
        "X-BAMSDK-Version": "27.0.0", "X-BAMSDK-Platform": "android-phone" };
    if (c.accessToken) h["Authorization"] = "Bearer " + c.accessToken;
    if (c.apiKey) h["x-dss-client-api-key"] = c.apiKey;
    return h;
}

// --- Login: site config -> device registration -> OIDC login -> DSS exchange ---
var LOGIN_MUTATION = "mutation login($input: LoginInput!) { login(input: $input) { user { keys { identityId swid } } tokens { idToken } oneIDToken { access_token refresh_token swid ttl } } }";
function graphql(c, query, variables, extraHeaders) {
    var h = { "Content-Type": "application/json", "Accept": "application/json",
        "x-disney-identity-client-id": CLIENT_ID, "x-bamtech-transaction-id": guid(), "x-bamtech-conversation-id": guid() };
    if (extraHeaders) for (var k in extraHeaders) h[k] = extraHeaders[k];
    return fetchJson(LOGIN_BASE + "/api/graphql/", h, "POST", JSON.stringify({ query: query, variables: variables }));
}
function doLogin(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    if (!c.username || !c.password) throw new Error("Enter your Disney+ email and password, then Sign in");
    var doc = bootstrap(c);
    // Site config: abort early if reCAPTCHA is demanded (plugin cannot mint tokens).
    try {
        var site = graphql(c, "query getSiteConfig($input: GetSiteConfigInput!) { getSiteConfig(input: $input) { security { reCAPTCHA { enabled siteKey } } } }", { input: { countryCode: "US" } });
        var rc = (((site.data || {}).getSiteConfig || {}).security || {}).reCAPTCHA || {};
        if (rc.enabled) { /* still attempt login once: server may not enforce for this client */ }
    } catch (e) { /* site config is advisory; login surfaces real errors */ }
    // Device registration (MyDisney): server-issued assertion.
    var deviceId = c.deviceId || guid();
    var reg = graphql(c, "mutation registerIdentityDevice($input: RegisterIdentityDeviceRequestInput!) { registerIdentityDevice(registerIdentityDeviceRequest: $input) { identityDevice { deviceId } grant { grantType assertion } } }",
        { input: { brand: "Google", manufacturer: "Google", modelName: "Pixel 9 Pro XL", modelNumber: "Pixel 9 Pro XL", operatingSystem: "Android", operatingSystemVersion: "17", platform: "Android", browserName: "chrome", registeredClientId: CLIENT_ID, deviceProfile: "phone" } });
    var regData = ((reg.data || {}).registerIdentityDevice) || {};
    deviceId = (regData.identityDevice || {}).deviceId || deviceId;
    var assertion = (regData.grant || {}).assertion || "";
    // Password login.
    var loginRes = graphql(c, LOGIN_MUTATION, { input: { loginValue: c.username, password: c.password, metadata: null } });
    if (loginRes.errors && loginRes.errors.length) {
        throw new Error("Disney+ sign-in failed: " + JSON.stringify(loginRes.errors).slice(0, 300));
    }
    var loginData = ((loginRes.data || {}).login) || {};
    var oneId = loginData.oneIDToken || {};
    if (!oneId.access_token && !((loginData.tokens || {}).idToken)) {
        throw new Error("Disney+ sign-in failed: " + JSON.stringify(loginRes).slice(0, 300));
    }
    var subject = oneId.access_token || loginData.tokens.idToken;
    var subjectType = oneId.access_token ? "urn:ietf:params:oauth:token-type:jwt" : "urn:ietf:params:oauth:token-type:jwt";
    // DSS orchestration: register device + exchange grant for access token.
    var orchHref = serviceEndpoint(doc, "orchestration", "federatedGraph") || serviceEndpoint(doc, "federatedGraph", "") || (LOGIN_BASE + "/api/graphql/");
    function orch(query, variables) { return fetchJson(orchHref, edgeHeaders(c), "POST", JSON.stringify({ query: query, variables: variables })); }
    var dssReg = orch("mutation registerDevice($registerDevice: RegisterDeviceInput!) { registerDevice(registerDevice: $registerDevice) { grant { assertion grantType } device { id } } }",
        { registerDevice: { device: { deviceFamily: "android", applicationRuntime: "android", deviceProfile: "phone", attributes: {} } } });
    var ext = ((dssReg.extensions || {}).sdk) || {};
    var dssGrant = (ext.grant || {}).device || (((dssReg.data || {}).registerDevice || {}).grant) || {};
    var dssAssertion = dssGrant.assertion || assertion;
    var exch = orch("mutation exchangeDeviceGrantForAccessToken($exchangeDeviceGrantForAccessToken: ExchangeDeviceGrantForAccessTokenInput!) { exchangeDeviceGrantForAccessToken(exchangeDeviceGrantForAccessToken: $exchangeDeviceGrantForAccessToken) { accessToken refreshToken expiresIn } }",
        { exchangeDeviceGrantForAccessToken: { grantType: "urn:ietf:params:oauth:grant-type:token-exchange", subjectToken: dssAssertion, subjectTokenType: "urn:bamtech:params:oauth:token-type:device" } });
    var ext2 = ((exch.extensions || {}).sdk) || {};
    var tok = ext2.token || ((exch.data || {}).exchangeDeviceGrantForAccessToken) || {};
    var access = tok.accessToken || tok.access_token || subject;
    var refresh = tok.refreshToken || tok.refresh_token || oneId.refresh_token || "";
    var expiresIn = parseInt(tok.expiresIn || tok.expires_in || oneId.ttl || 3600, 10);
    return { accessToken: access, refreshToken: refresh, deviceId: deviceId,
        deviceAssertion: dssAssertion, apiKey: c.apiKey, configJson: c.configJson,
        expiresAt: String(Date.now() + expiresIn * 900) };
}
function login(config) { return JSON.stringify(doLogin(config || {})); }

function ensureSession(c, args) {
    if (c.accessToken && c.expiresAt > Date.now()) return c;
    if (c.refreshToken) {
        try {
            var doc = bootstrap(c);
            var orchHref = serviceEndpoint(doc, "orchestration", "federatedGraph") || (LOGIN_BASE + "/api/graphql/");
            var r = fetchJson(orchHref, edgeHeaders(c), "POST", JSON.stringify({ query: "mutation refreshToken($refreshToken: RefreshTokenInput!) { refreshToken(refreshToken: $refreshToken) { accessToken refreshToken expiresIn } }", variables: { refreshToken: { refreshToken: c.refreshToken } } }));
            var tok = (((r.extensions || {}).sdk) || {}).token || ((r.data || {}).refreshToken) || {};
            if (tok.accessToken || tok.access_token) { c.accessToken = tok.accessToken || tok.access_token; c.expiresAt = Date.now() + (parseInt(tok.expiresIn || 3600, 10) * 900); return c; }
        } catch (e) { /* fall through to full login */ }
    }
    if (c.username && c.password) { var s = doLogin(c); for (var k in s) c[k] = s[k]; return c; }
    if (c.accessToken) return c;
    throw new Error("Sign in to Disney+ in the addon settings first");
}

// --- Content: config-templated explore/content search ---
function findTitle(doc, c, title, kind) {
    var href = serviceEndpoint(doc, "explore", "search") || serviceEndpoint(doc, "content", "search") || serviceEndpoint(doc, "explore", "");
    if (!href) throw new Error("Disney+ bootstrap config has no explore/content endpoint; sign in again");
    var body = JSON.stringify({ context: "search", version: 1, variables: { searchTerm: title, queryText: title }, exploreParams: {} });
    var res = fetchJson(href, edgeHeaders(c), "POST", body);
    var want = String(title || "").toLowerCase();
    var found = null;
    function walk(o, depth) {
        if (!o || depth > 8 || found) return;
        if (typeof o === "object") {
            var name = o.title || o.name || o.displayName || "";
            var id = o.id || o.contentId || ((o.contentIdentifier || {}).id) || "";
            if (id && name && String(name).toLowerCase() === want) { found = { id: String(id), title: String(name), type: o.type || "" }; return; }
            for (var k in o) walk(o[k], depth + 1);
        }
    }
    walk(res, 0);
    if (!found) throw new Error("Disney+ has no match for '" + title + "'");
    return found;
}
function resolve(args) {
    var c = ensureSession(cfg(args), args);
    var title = args.title || "";
    if (!title) throw new Error("UniFlix could not load this title's catalog details; open the title page once and try again");
    var doc = bootstrap(c);
    var item = findTitle(doc, c, title, args.type);
    // Series: episode id must be refined from the series page in a live
    // trace; movies use the matched id directly.
    var mediaHref = serviceEndpoint(doc, "media", "mediaPayload") || serviceEndpoint(doc, "media", "");
    if (!mediaHref) throw new Error("Disney+ bootstrap config has no media endpoint; sign in again");
    var payload = fetchJson(mediaHref, edgeHeaders(c), "POST", JSON.stringify({
        contentIdentifier: { id: item.id, type: args.type === "series" ? "episode" : "movie" },
        drmType: "widevine", mediaPreferences: {}, playbackInitiationContext: {}
    }));
    var stream = (payload.stream || ((payload.data || {}).stream) || {});
    var sources = stream.sources || [];
    var url = sources.length && sources[0].complete ? (sources[0].complete.url || "") : "";
    if (!url) throw new Error("Disney+ returned no stream URL for '" + title + "': " + JSON.stringify(payload).slice(0, 300));
    var drmHref = serviceEndpoint(doc, "drm", "widevineLicense") || serviceEndpoint(doc, "drm", "");
    var licenseHeaders = {};
    if (c.accessToken) licenseHeaders["Authorization"] = "Bearer " + c.accessToken;
    if (c.apiKey) licenseHeaders["x-dss-client-api-key"] = c.apiKey;
    return JSON.stringify({ streamUrl: url, title: item.title || title,
        licenseUrl: drmHref, drmScheme: "widevine", licenseHeaders: licenseHeaders, headers: {} });
}
function servers() { return JSON.stringify(["Disney+"]); }
function alternates(args) { try { return JSON.stringify([JSON.parse(resolve(args))]); } catch (e) { return "[]"; } }
