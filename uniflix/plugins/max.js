// @uniflix-plugin id=com.vayunmathur.uniflix.max name="Max" version=1.3.0
//
// Max (HBO Max) for UniFlix. Sign in with only your Max email + password
// in the addon settings. Flow (reverse-engineered from com.wbd.stream):
// anonymous Bolt token (GET /v2_token, no credential) -> headwaiter
// bootstrap (home-market routing) -> labs feature-flags -> HMAC key ->
// POST /login (Bolt IdP) -> GI token exchanged at /v2_token for a Bolt
// JWT pair -> CMS search/episodes ->
// playbackInfo -> DASH manifest + Widevine licence URL for the platform
// CDM (DRM honoured, not bypassed). If the server demands an Arkose
// challenge (arkoseRequired) this plugin emits an ARKOSE_CHALLENGE
// marker carrying the labs site key and API domain plus a fred
// data-exchange blob (POST /fred/dx, fetched only for the challenge);
// the host shows a
// WebView challenge, and the solved token returns as the arkoseToken /
// arkoseSiteKey config keys, sent on /login as X-disco-arkose-* headers.

var BOLT = "https://default.any-any.prd.api.discomax.com";
var LABS_PROJECT = "d8665e86-8706-415d-8d84-d55ceddccfb5";
var DECORATORS = "viewingHistory,articleBodyRichText.richTextHtml,isFavorite,contentAction,badges";

function cfg(args) {
    var raw = {};
    try { raw = JSON.parse(args.config || "{}"); } catch (e) { raw = {}; }
    if (!isObj(raw)) raw = {};
    // Only string values are usable session material: a migrated or
    // corrupt config carrying a number/bool/object for a field is
    // treated as if that field were absent, never coerced into a
    // bearer token, device id or signing key.
    function str(v) { return typeof v === "string" ? v : ""; }
    return {
        username: str(raw.username), password: str(raw.password),
        accessToken: str(raw.accessToken), refreshToken: str(raw.refreshToken),
        deviceId: str(raw.deviceId), applicationSessionId: str(raw.applicationSessionId),
        keyId: str(raw.keyId), hmacKey: str(raw.hmacKey), profileId: str(raw.profileId),
        anonToken: str(raw.anonToken), homeMarket: str(raw.homeMarket),
        tenant: str(raw.tenant), sessionState: str(raw.sessionState), fingerprintId: str(raw.fingerprintId),
        arkoseToken: str(raw.arkoseToken), arkoseSiteKey: str(raw.arkoseSiteKey),
        arkoseApiDomain: str(raw.arkoseApiDomain),
        arkoseDisabled: raw.arkoseDisabled === true || raw.arkoseDisabled === "true",
    };
}
function utf8(s) { var o=[]; var t=unescape(encodeURIComponent(s)); for (var i=0;i<t.length;i++) o.push(t.charCodeAt(i)&0xff); return new Uint8Array(o); }
function isObj(x) { return !!x && typeof x === "object" && !Array.isArray(x); }
function asArr(x) { return Array.isArray(x) ? x : []; }
function snippet(text) { return String(text == null ? "" : text).slice(0, 300); }
// Parse a Bolt/CMS body that must be a JSON object. Malformed or
// non-object bodies (a 200 carrying "null", an array, or an HTML error
// page) become a named diagnostic with the body verbatim, never a raw
// SyntaxError/TypeError from property access on null.
function parseObj(text, what) {
    var j = null;
    try { j = JSON.parse(text || "{}"); } catch (e) {
        throw new Error("Max " + what + " failed: invalid JSON response: " + snippet(text));
    }
    if (!isObj(j)) throw new Error("Max " + what + " failed: unexpected response shape: " + snippet(text));
    return j;
}
// Best-effort parse for error paths: {} when the body is not an object,
// so boltError can fall back to the verbatim body snippet.
function softObj(text) { try { var j = JSON.parse(text || "{}"); return isObj(j) ? j : {}; } catch (e) { return {}; } }
function fetchRaw(url, method, headers, bodyText) {
    var raw = __ufetch(url, method, JSON.stringify(headers || {}), bodyText == null ? null : utf8(bodyText));
    var r = null;
    try { r = JSON.parse(raw); } catch (e) {
        throw new Error("Max request failed: invalid host response for " + url + ": " + snippet(raw));
    }
    if (!isObj(r)) throw new Error("Max request failed: invalid host response for " + url + ": " + snippet(raw));
    return r;
}
function guid() { var b=__urand(16); function h(n){return ("0"+n.toString(16)).slice(-2);} var s=""; for (var i=0;i<b.length;i++) s+=h(b[i]); return s.slice(0,8)+"-"+s.slice(8,12)+"-"+s.slice(12,16)+"-"+s.slice(16,20)+"-"+s.slice(20); }
function b64decode(str) {
    var B="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"; var o=[];
    var clean=String(str).replace(/[^A-Za-z0-9+/=]/g,""); var acc=0,bits=0;
    for (var i=0;i<clean.length;i++){ var ch=clean[i]; if (ch==="=") break; var v=B.indexOf(ch); if (v<0) continue; acc=(acc<<6)|v; bits+=6; if (bits>=8){ bits-=8; o.push((acc>>bits)&0xff); } }
    return new Uint8Array(o);
}
// Decode UTF-8 bytes to a JS string (malformed sequences become U+FFFD,
// mirroring Java's String(bytes, UTF_8) used for the HMAC secret).
function utf8Decode(bytes) {
    var s="", i=0;
    while (i < bytes.length) {
        var b = bytes[i];
        if (b < 0x80) { s += String.fromCharCode(b); i++; continue; }
        var need = b >= 0xf0 ? 3 : (b >= 0xe0 ? 2 : (b >= 0xc0 ? 1 : 0));
        if (!need || i + need >= bytes.length) { s += "�"; i++; continue; }
        var cp = b & (need === 3 ? 0x07 : (need === 2 ? 0x0f : 0x1f)), ok = true;
        for (var j=1;j<=need;j++){ var cb = bytes[i+j]; if ((cb & 0xc0) !== 0x80) { ok = false; break; } cp = (cp<<6)|(cb&0x3f); }
        if (!ok) { s += "�"; i++; continue; }
        i += need + 1;
        if (cp > 0xffff) { cp -= 0x10000; s += String.fromCharCode(0xd800 + (cp>>10), 0xdc00 + (cp&0x3ff)); }
        else s += String.fromCharCode(cp);
    }
    return s;
}

// --- Pure-JS SHA-256 + HMAC (Bolt signing) ---
var K256=[0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2];
function rr(x,n){ return (x>>>n)|(x<<(32-n)); }
function sha256bytes(msg) {
    var h=[0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19];
    var l=msg.length; var tot=((l+9+63)>>6)<<6; var m=new Uint8Array(tot); m.set(msg); m[l]=0x80;
    var dv=new DataView(m.buffer); dv.setUint32(tot-4,(l*8)>>>0); dv.setUint32(tot-8,Math.floor(l/536870912));
    var w=new Uint32Array(64);
    for (var off=0; off<tot; off+=64) {
        for (var i=0;i<16;i++) w[i]=dv.getUint32(off+i*4);
        for (var t=16;t<64;t++){ var s0=rr(w[t-15],7)^rr(w[t-15],18)^(w[t-15]>>>3); var s1=rr(w[t-2],17)^rr(w[t-2],19)^(w[t-2]>>>10); w[t]=(w[t-16]+s0+w[t-7]+s1)|0; }
        var a=h[0],b=h[1],c=h[2],d=h[3],e=h[4],f=h[5],g=h[6],hh=h[7];
        for (var t2=0;t2<64;t2++){ var S1=rr(e,6)^rr(e,11)^rr(e,25); var ch=(e&f)^(~e&g); var temp1=(hh+S1+ch+K256[t2]+w[t2])|0; var S0=rr(a,2)^rr(a,13)^rr(a,22); var mj=(a&b)^(a&c)^(b&c); var temp2=(S0+mj)|0; hh=g;g=f;f=e;e=(d+temp1)|0;d=c;c=b;b=a;a=(temp1+temp2)|0; }
        h[0]=(h[0]+a)|0;h[1]=(h[1]+b)|0;h[2]=(h[2]+c)|0;h[3]=(h[3]+d)|0;h[4]=(h[4]+e)|0;h[5]=(h[5]+f)|0;h[6]=(h[6]+g)|0;h[7]=(h[7]+hh)|0;
    }
    var out=new Uint8Array(32); var od=new DataView(out.buffer); for (var j=0;j<8;j++) od.setUint32(j*4,h[j]>>>0); return out;
}
function hmacSha256(keyBytes, msgBytes) {
    var key = keyBytes.length > 64 ? sha256bytes(keyBytes) : keyBytes;
    var block = new Uint8Array(64); block.set(key);
    var inner = new Uint8Array(64 + msgBytes.length); var outerPad = new Uint8Array(64);
    for (var i=0;i<64;i++){ inner[i]=block[i]^0x36; outerPad[i]=block[i]^0x5c; }
    inner.set(msgBytes, 64);
    var innerHash = sha256bytes(inner);
    var outer = new Uint8Array(96); outer.set(outerPad); outer.set(innerHash, 64);
    return sha256bytes(outer);
}
// BigInteger(1, bytes).toString(16): hex with leading zeros stripped.
function hexNoPad(bytes) {
    var s=""; for (var i=0;i<bytes.length;i++){ var h=bytes[i].toString(16); s+=(h.length<2?"0":"")+h; }
    s = s.replace(/^0+/, ""); return s === "" ? "0" : s;
}
function signHeader(c, method, path, bodyStr) {
    var ts = String(Math.floor(Date.now()/1000));
    var p = path;
    // Java: String(Base64.decode(key), UTF_8), then that string's UTF-8
    // bytes are the HMAC key — decode-then-re-encode, no double-encoding.
    var secret = utf8(utf8Decode(b64decode(c.hmacKey)));
    var sig = hexNoPad(hmacSha256(secret, utf8(ts+":"+method.toUpperCase()+":"+p+":"+(bodyStr||""))));
    return { "x-disco-client-id": c.keyId+":"+ts+":"+sig };
}

function boltError(prefix, j, status, r) {
    var errs = isObj(j) ? j.errors : null;
    if (Array.isArray(errs) && errs.length) {
        var e = isObj(errs[0]) ? errs[0] : {};
        var detail = e.detail || e.title || (typeof errs[0] === "string" ? errs[0] : "") || e.code || e.status || status;
        return new Error(prefix + ": " + detail);
    }
    if (typeof errs === "string" && errs) return new Error(prefix + ": " + errs);
    if (isObj(errs) && (errs.detail || errs.code)) return new Error(prefix + ": " + (errs.detail || errs.code));
    var body = r ? snippet(r.text) : "";
    return new Error(prefix + " (" + status + ")" + (body ? ": " + body : ""));
}
function sessionExpiredError(prefix, j, status, r) {
    var base = boltError(prefix, j, status, r).message;
    return new Error("Max session expired; sign in again in the addon settings (" + base + ")");
}
function ensureDevice(c) { if (!c.deviceId) c.deviceId = guid(); return c.deviceId; }
// Headers the app's BoltHeadersInterceptor (o23/mn9) puts on every Beam
// request: the server rejects Bolt calls without them ("disco_client is
// missing" / "disco_device_info format is invalid"). x-device-info is
// the interceptor's detailed user-agent string: app/version, device,
// platform/os, android-id and the Beam device-group id (eqf).
function ensureFingerprint(c) {
    // x-fingerprint-id is the app's persisted INSTALLATION_ID (mtc store):
    // generated once (in the app as <base36-ts>.<uuid>.<hash-of-android-id>),
    // then sent on every Beam request. The plugin has no android-id, so it
    // persists its own GUID in the same role; the server treats it as opaque.
    if (!c.fingerprintId) { c.fingerprintId = guid(); saveSession(c); }
    return c.fingerprintId;
}
function discoHeaders(c, extra) {
    ensureDevice(c);
    var androidId = String(c.deviceId).replace(/[^0-9a-f]/gi, "").toLowerCase();
    while (androidId.length < 16) androidId += "0";
    var h = {
        "User-Agent": "BEAM-Android/22.1.0 (Google/Pixel 9 Pro XL)",
        "x-disco-client": "ANDROID:17:max:22.1.0",
        "x-disco-params": "realm=bolt,bid=beam,features=ar,rr",
        "x-wbd-time-zone": "UTC",
        "x-device-info": "BEAM-Android/22.1.0 (Google/Pixel 9 Pro XL; ANDROID/17; " +
            androidId.slice(0, 16) + "/b6746ddc-7bc7-471f-a16c-f6aaf0c34d26)",
        "x-fingerprint-id": ensureFingerprint(c)
    };
    if (c.sessionState) h["x-wbd-session-state"] = c.sessionState;
    if (extra) for (var k in extra) h[k] = extra[k];
    return h;
}
// Headwaiter routing (bootstrap endpoints table): /login, /logout,
// /cms, /content and /users/registration live on
// default.any-<homeMarket>, /users on
// default.<tenant>-<homeMarket> (tenant defaults to beam);
// everything else stays on any-any.
function boltHost(c, path) {
    if (c.homeMarket) {
        // Bootstrap routing table is longest-prefix: /users/registration/*
        // is bolt-any-homemarket while /users itself is
        // bolt-tenant-homemarket (default.{tenant}-{homeMarket}).
        if (path.indexOf("/users/registration") === 0)
            return "https://default.any-" + c.homeMarket + ".prd.api.discomax.com";
        if (path.indexOf("/users") === 0) return "https://default." + (c.tenant || "beam") + "-" + c.homeMarket + ".prd.api.discomax.com";
        if (path.indexOf("/cms") === 0 || path.indexOf("/content") === 0 ||
            path.indexOf("/login") === 0 || path.indexOf("/logout") === 0)
            return "https://default.any-" + c.homeMarket + ".prd.api.discomax.com";
    }
    return BOLT;
}
function boltUrl(c, path) { bootstrap(c, path); return boltHost(c, path) + path; }
// Service-configuration bootstrap; best-effort and attempted once, the
// any-any fallback keeps the pre-bootstrap behaviour when it fails.
function bootstrap(c, forPath) {
    if (c.homeMarket || c._bootstrapTried) return;
    if (forPath && forPath.indexOf("/users") !== 0 && forPath.indexOf("/cms") !== 0 &&
        forPath.indexOf("/content") !== 0 && forPath.indexOf("/login") !== 0) return;
    c._bootstrapTried = true;
    var tok = c.accessToken || c.anonToken || "";
    if (!tok) return;
    try {
        var br = boltFetch(c, BOLT + "/session-context/headwaiter/v1/bootstrap",
            "POST", discoHeaders(c, { "Authorization": "Bearer " + tok, "Content-Type": "application/json" }), "{}");
        if (!br.ok) return;
        var j = null; try { j = parseObj(br.text, "bootstrap"); } catch (e) { return; }
        var routing = isObj(j.routing) ? j.routing : {};
        if (routing.homeMarket) { c.homeMarket = String(routing.homeMarket); }
        if (routing.tenant) { c.tenant = String(routing.tenant); }
        if (routing.homeMarket || routing.tenant) saveSession(c);
    } catch (e) { /* routing falls back to any-any */ }
}
// The app's BoltJwtAuthorizationInterceptor fetches an anonymous Bolt
// pair (GET /v2_token?realm=bolt with no credential) before the first
// authorized request; labs without it fails invalid.token. Cached and
// reused until shortly before the JWT expires.
function ensureAnon(c) {
    ensureDevice(c);
    var exp = jwtExp(c.anonToken || "");
    if (c.anonToken && exp && exp - Math.floor(Date.now() / 1000) >= 60) return c.anonToken;
    var ar = boltFetch(c, BOLT + "/v2_token?realm=bolt", "GET", discoHeaders(c), null);
    if (!ar.ok) throw boltError("Max request failed for /v2_token", softObj(ar.text), ar.status, ar);
    var j = parseObj(ar.text, "sign-in");
    var tok = (((isObj(j.data) ? j.data : {}).attributes) || {}).token || "";
    if (!tok) throw new Error("Max sign-in failed: anonymous token missing: " + JSON.stringify(j).slice(0, 200));
    c.anonToken = tok;
    saveSession(c);
    return tok;
}
function labsKey(c, anonRetried) {
    var tok = c.accessToken || ensureAnon(c);
    bootstrap(c, "/login");
    var lr = boltFetch(c, BOLT + "/labs/api/v1/sessions/feature-flags/decisions",
        "POST", discoHeaders(c, { "Authorization": "Bearer " + tok, "Content-Type": "application/json" }),
        JSON.stringify({ projectId: LABS_PROJECT }));
    // An anon (or stale access) token can expire between ensureAnon and
    // labs mid-login: drop it, mint one fresh anonymous token, retry once.
    if (lr.status === 401 && !anonRetried) {
        c.anonToken = ""; if (tok === c.accessToken) c.accessToken = "";
        return labsKey(c, true);
    }
    if (!lr.ok) throw boltError("Max request failed for /labs", softObj(lr.text), lr.status, lr);
    var j = parseObj(lr.text, "sign-in");
    var flag = isObj(j["config-hmac"]) ? j["config-hmac"] : {};
    var conf = isObj(flag.config) ? flag.config : (flag.config || {});
    if (typeof conf === "string") { try { conf = JSON.parse(conf); } catch (e) { conf = {}; } }
    if (!isObj(conf)) conf = {};
    if (!conf.id || !conf.key) throw new Error("Max sign-in failed: labs config-hmac flag missing");
    c.keyId = conf.id; c.hmacKey = conf.key;
    // Arkose flag rides the same decisions reply (live shape:
    // {"config":{"apiDomain":"https://a4gds3vfh.hbomax.com/v2",
    // "disableArkose":false,"siteKeys":{"loginForm":"..."}}}); parse it
    // with the same tolerance as config-hmac. A missing flag/site key
    // leaves the config-supplied fallbacks in place.
    var aflag = isObj(j["arkose"]) ? j["arkose"] : {};
    var aconf = isObj(aflag.config) ? aflag.config : (aflag.config || {});
    if (typeof aconf === "string") { try { aconf = JSON.parse(aconf); } catch (e) { aconf = {}; } }
    if (isObj(aconf)) {
        if (typeof aconf.apiDomain === "string" && aconf.apiDomain) c.arkoseApiDomain = aconf.apiDomain;
        var siteKeys = isObj(aconf.siteKeys) ? aconf.siteKeys : {};
        if (typeof siteKeys.loginForm === "string" && siteKeys.loginForm) c.arkoseSiteKey = siteKeys.loginForm;
        c.arkoseDisabled = aconf.disableArkose === true;
    }
}
// Fred data-exchange for the Arkose challenge page (the official
// app's arkose.html passes it as data:{blob: ...}; without it the page
// loads but its Continue action does nothing). POST /fred/dx on the
// home-market host with the anonymous (or access) Bolt token and the
// disco headers; no HMAC signing. Best-effort: any failure returns an
// empty, enabled result so the exchange never blocks the challenge.
// The reply's data.da flag says Arkose is disabled for this exchange;
// callers treat that exactly like the labs arkoseDisabled flag.
function fredExchange(c) {
    var tok = "";
    try { tok = c.accessToken || ensureAnon(c); bootstrap(c, "/login"); } catch (e) { return { blob: "", disabled: false }; }
    var url = "https://default.any-" + (c.homeMarket || "amer") + ".prd.api.discomax.com/fred/dx";
    // One retry on failure, then give up with an empty, enabled result.
    for (var attempt = 0; attempt < 2; attempt++) {
        try {
            var r = boltFetch(c, url, "POST",
                discoHeaders(c, { "Authorization": "Bearer " + tok, "Content-Type": "application/json" }),
                JSON.stringify({ data: { type: "arkoseDataExchange", attributes: { relativePath: "/login", styleTheme: "dark", phoneNumber: null } } }));
            if (!r.ok) continue;
            var j = softObj(r.text);
            var data = isObj(j.data) ? j.data : {};
            var attrs = isObj(data.attributes) ? data.attributes : {};
            var blob = attrs.blob || "";
            var da = data.da !== undefined ? data.da : attrs.da;
            var disabled = da === true || da === "true";
            if (disabled || (typeof blob === "string" && blob)) {
                return { blob: typeof blob === "string" ? blob : "", disabled: disabled };
            }
        } catch (e) { /* retry once below */ }
    }
    return { blob: "", disabled: false };
}
// Extract the Bolt JWT pair from a /v2_token or refresh response:
// access = data.attributes.token; the refresh token lives in included[]
// (prefer the entity the refreshToken relationship points at, then any
// refresh-typed entity, then any other token value).
function tokenPair(j2) {
    if (!isObj(j2)) return { access: "", refresh: "" };
    var data = isObj(j2.data) ? j2.data : {};
    var access = ((data.attributes || {}).token) || "";
    // Token responses without included[] are valid: refresh stays empty
    // and callers must treat that as "no refresh available", not crash.
    var inc = asArr(j2.included);
    var refresh = "";
    var rel = (((data.relationships || {}).refreshToken || {}).data || {});
    var relId = rel.id || "";
    if (relId) for (var i=0;i<inc.length;i++){ if ((inc[i]||{}).id === relId) refresh = (((inc[i]||{}).attributes)||{}).token || ""; }
    if (!refresh) for (var i=0;i<inc.length;i++){ var ty=String((inc[i]||{}).type||"").toLowerCase(); var t=(((inc[i]||{}).attributes)||{}).token; if (t && t !== access && ty.indexOf("refresh") >= 0) refresh = t; }
    if (!refresh) for (var i=0;i<inc.length;i++){ var t2=(((inc[i]||{}).attributes)||{}).token; if (t2 && t2 !== access) refresh = t2; }
    return { access: access, refresh: refresh };
}
// One refresh exchange; mutates c with the new pair. Returns false when
// the refresh produced no access token (caller keeps its 401 to report).
// Host bridge merges response headers case-insensitively under the
// first-seen name, so never index them by exact case.
function hdrVal(r, name) {
    var h = (r && r.headers) || {}, want = name.toLowerCase();
    for (var k in h) if (String(k).toLowerCase() === want) return String(h[k] || "");
    return "";
}
// Beam's session-state interceptor (jo9) echoes the stored
// x-wbd-session-state on every Beam request and replaces it with the
// response's value; a second jo9 branch parses x-wbd-refresh on EVERY
// response (not only token refresh): revoke-user/revoke-anon drop the
// matching pair, bootstrap re-runs headwaiter, consents/ux only surface
// app flows this plugin cannot run. Live probe (anon chain): every
// response sets session-state and omitting it still succeeds, so echo is
// fidelity, not a hard requirement.
function noteResponse(c, r) {
    var ss = hdrVal(r, "x-wbd-session-state");
    if (ss && ss !== c.sessionState) { c.sessionState = ss; saveSession(c); }
    var rf = hdrVal(r, "x-wbd-refresh").toLowerCase();
    if (!rf) return;
    if (rf.indexOf("revoke-user") >= 0) { c.accessToken = ""; c.refreshToken = ""; c._revoked = true; saveSession(c); }
    // Persist the anon/market clears too: without a save the next
    // call reloads the revoked anonymous token and the stale
    // home market from the stored config, and the bootstrap
    // signal is lost across calls.
    if (rf.indexOf("revoke-anon") >= 0) { c.anonToken = ""; saveSession(c); }
    if (rf.indexOf("bootstrap") >= 0) { c.homeMarket = ""; c.tenant = ""; c._bootstrapTried = false; saveSession(c); }
}
function boltFetch(c, url, method, headers, bodyText) {
    // fetchRaw already guarantees an object host response.
    var r = fetchRaw(url, method, headers, bodyText == null ? null : bodyText);
    if (typeof r.status !== "number") r.status = parseInt(r.status, 10) || 0;
    if (typeof r.ok !== "boolean") r.ok = r.status >= 200 && r.status < 300;
    if (r.text == null) r.text = "";
    else if (typeof r.text !== "string") r.text = String(r.text);
    if (!isObj(r.headers)) r.headers = {};
    noteResponse(c, r);
    return r;
}
function throwIfRevoked(c) {
    if (c._revoked) throw new Error("Max session was revoked; sign in again in the addon settings");
}
function saveSession(c) {
    try {
        if (typeof __usaveconfig !== "function") return;
        var map = {
            accessToken: c.accessToken || "", refreshToken: c.refreshToken || "",
            deviceId: c.deviceId || "", applicationSessionId: c.applicationSessionId || "",
            keyId: c.keyId || "", hmacKey: c.hmacKey || "", profileId: c.profileId || "",
            anonToken: c.anonToken || "", homeMarket: c.homeMarket || "",
            tenant: c.tenant || "", sessionState: c.sessionState || "", fingerprintId: c.fingerprintId || "",
            arkoseSiteKey: c.arkoseSiteKey || "", arkoseApiDomain: c.arkoseApiDomain || "",
            arkoseDisabled: c.arkoseDisabled ? "true" : "false" };
        // During doLogin, mid-call saves (via noteResponse on every Bolt
        // reply) must not persist fresh tokens before the login has fully
        // succeeded — a fatal ensureProfile failure would otherwise flip
        // the addon to Signed in. Queue the latest map instead; doLogin
        // flushes one save with the final session before returning.
        if (c._holdSave) { c._heldSave = map; return; }
        __usaveconfig(JSON.stringify(map));
    } catch (e) { /* persistence is best-effort */ }
}
// Persist immediately, bypassing doLogin's held save: used on the
// Arkose-disabled throw paths, where the exception would otherwise
// discard the held save and lose the learned disabled flag.
function saveSessionNow(c) {
    var held = c._holdSave;
    c._holdSave = false;
    try { saveSession(c); } finally { c._holdSave = held; }
}
function refreshAccess(c) {
    // At most one refresh exchange per resolve/login call (c is rebuilt
    // from args on every call): a server that keeps 401-ing a freshly
    // refreshed token must end in the caller's named error, never in a
    // stale-token refresh loop.
    if (c._refreshAttempts >= 1) return false;
    if (!c.refreshToken) return false;
    c._refreshAttempts = (c._refreshAttempts || 0) + 1;
    var rr2 = boltFetch(c, boltUrl(c, "/refreshToken/exchange"), "POST",
        discoHeaders(c, { "Authorization": "Bearer " + c.refreshToken, "Content-Type": "application/json" }),
        JSON.stringify({ refreshToken: c.refreshToken }));
    var hdr = hdrVal(rr2, "x-wbd-refresh").toLowerCase();
    if (hdr.indexOf("revoke-user") >= 0) { c.accessToken = ""; c.refreshToken = ""; throw new Error("Max session was revoked; sign in again in the addon settings"); }
    var jj = softObj(rr2.text);
    var pair = tokenPair(jj);
    if (!pair.access) return false;
    c.accessToken = pair.access;
    if (pair.refresh) c.refreshToken = pair.refresh;
    saveSession(c);
    return true;
}
function doLogin(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    // One credential login per call (ensureSession caps re-login at one
    // per resolve): re-login is the fallback for a dead session, never a
    // retry loop inside resolve.
    c._loginAttempts = 1;
    c._holdSave = true;
    if (!c.username || !c.password) throw new Error("Enter your Max email and password, then Sign in");
    // Capture the host-supplied Arkose solution before labsKey can
    // overwrite arkoseSiteKey with the labs login-form key: the headers
    // must carry the site key the solved token was minted for.
    var suppliedArkoseToken = c.arkoseToken || "";
    var suppliedArkoseSiteKey = c.arkoseSiteKey || "";
    ensureDevice(c);
    // labsKey is also the only source of the Arkose fields, so cached
    // HMAC keys alone must not skip it: a re-sign-in with a saved
    // keyId/hmacKey but no Arkose fields would otherwise emit a
    // blank-siteKey challenge marker no host dialog can open.
    if (!c.keyId || !c.hmacKey || !c.arkoseSiteKey || !c.arkoseApiDomain) labsKey(c);
    var deviceId = c.deviceId;
    var body = JSON.stringify({ credentials: { username: c.username, password: c.password } });
    var j = null, r = null;
    // A stale Labs signing key surfaces as hmac.invalid.signature:
    // re-fetch the key and retry the signed login exactly once.
    for (var attempt=0; attempt<2; attempt++) {
        var headers = discoHeaders(c, { "Content-Type": "application/json", "x-gisdk-auth-token-req": "true" });
        if (suppliedArkoseToken && suppliedArkoseSiteKey) {
            headers["X-disco-arkose-token"] = suppliedArkoseToken;
            headers["X-disco-arkose-sitekey"] = suppliedArkoseSiteKey;
        }
        if (c.anonToken || c.accessToken) headers["Authorization"] = "Bearer " + (c.accessToken || c.anonToken);
        var sig = signHeader(c, "POST", "/login", body); headers["x-disco-client-id"] = sig["x-disco-client-id"];
        r = boltFetch(c, boltUrl(c, "/login"), "POST", headers, body);
        j = softObj(r.text);
        if (r.ok && !(Array.isArray(j.errors) && j.errors.length)) break;
        var code = ((Array.isArray(j.errors) ? j.errors : [])[0] || {}).code || "";
        if (code === "arkoseRequired" || code === "arkose.required") {
            if (c.arkoseDisabled) { saveSessionNow(c); throw new Error("Max sign-in failed: arkoseRequired — Max asked for a security challenge this plugin cannot complete; sign in once in the official Max app, then try again"); }
            if (suppliedArkoseToken) throw new Error("Max sign-in failed: arkose challenge token was rejected or expired — try Sign in again and complete the new challenge");
            var fred = fredExchange(c);
            if (fred.disabled) { c.arkoseDisabled = true; saveSessionNow(c); throw new Error("Max sign-in failed: arkoseRequired — Max asked for a security challenge this plugin cannot complete; sign in once in the official Max app, then try again"); }
            var challengeSiteKey = c.arkoseSiteKey || suppliedArkoseSiteKey || "";
            var challengeApiDomain = c.arkoseApiDomain || "";
            if (!challengeSiteKey || !challengeApiDomain) throw new Error("Max needs a security check but the labs config did not include the Arkose site key — try again");
            throw new Error("ARKOSE_CHALLENGE " + JSON.stringify({
                siteKey: challengeSiteKey,
                apiDomain: challengeApiDomain,
                blob: fred.blob,
                language: "en-US"
            }));
        }
        if (code === "invalidPassword") throw new Error("Max sign-in failed: invalidPassword — " + ((((Array.isArray(j.errors) ? j.errors : [])[0] || {}).detail) || "check your Max email and password in the addon settings"));
        if ((code === "hmac.invalid.signature" || code === "invalidHmacSignature") && attempt === 0) { labsKey(c); continue; }
        throw boltError("Max sign-in failed", j, r.status, r);
    }
    if (r.ok) j = parseObj(r.text, "sign-in");
    var giToken = (((isObj(j.data) ? j.data : {}).attributes) || {}).token || "";
    if (!giToken) throw new Error("Max sign-in failed: no token in response: " + snippet(r.text).slice(0, 200));
    // Exchange GI token for Bolt JWT pair.
    var r2 = boltFetch(c, BOLT + "/v2_token?realm=bolt", "GET", discoHeaders(c, { "Authorization": "Bearer " + giToken }), null);
    if (!r2.ok) throw boltError("Max token exchange failed", softObj(r2.text), r2.status, r2);
    var j2 = parseObj(r2.text, "token exchange");
    var pair = tokenPair(j2);
    if (!pair.access) throw new Error("Max token exchange failed: no access token: " + String(r2.text || "").slice(0, 200));
    c.accessToken = pair.access; c.refreshToken = pair.refresh;
    var session = { accessToken: pair.access, refreshToken: pair.refresh, deviceId: deviceId,
        applicationSessionId: c.applicationSessionId || guid(), keyId: c.keyId, hmacKey: c.hmacKey,
        anonToken: c.anonToken || "", homeMarket: c.homeMarket || "", tenant: c.tenant || "",
        sessionState: c.sessionState || "", fingerprintId: c.fingerprintId || "",
        arkoseSiteKey: c.arkoseSiteKey || "", arkoseApiDomain: c.arkoseApiDomain || "",
        arkoseDisabled: c.arkoseDisabled ? "true" : "false" };
    var pid = ensureProfile(c);
    if (pid) session.profileId = pid;
    // Login fully succeeded: release the hold and flush one save with
    // the final session (a held mid-call map is superseded by this).
    if (pid) c.profileId = pid;
    c.applicationSessionId = session.applicationSessionId;
    c._holdSave = false;
    c._heldSave = null;
    saveSession(c);
    return session;
}
function login(config) { return JSON.stringify(doLogin(config || {})); }

function authHeaders(c) { return discoHeaders(c, { "Authorization": "Bearer " + c.accessToken, "Accept": "application/json" }); }
function boltGet(c, path) {
    var r = boltFetch(c, boltUrl(c, path), "GET", authHeaders(c), null);
    throwIfRevoked(c);
    if (r.status === 401) {
        if (!refreshAccess(c)) throw sessionExpiredError("Max request failed", softObj(r.text), r.status, r);
        r = boltFetch(c, boltUrl(c, path), "GET", authHeaders(c), null);
        throwIfRevoked(c);
        if (r.status === 401) throw sessionExpiredError("Max request failed", softObj(r.text), r.status, r);
    }
    if (!r.ok) throw boltError("Max request failed", softObj(r.text), r.status, r);
    return parseObj(r.text, "request");
}
function isFatalSessionError(e) {
    var m = String((e && e.message) || "");
    return m.indexOf("PIN-locked") >= 0 || m.indexOf("revoked") >= 0 || m.indexOf("session expired") >= 0;
}
// Playback binds to the server-side selected profile (no profile id is
// sent to PIR), so after login make sure the default profile is the
// selected one. Best-effort: only a PIN-locked default is fatal, since
// guessing PINs is never acceptable. Returns the active profile id.
function jwtClaim(token, names) {
    try {
        var seg = String(token || "").split(".")[1] || "";
        var claims = JSON.parse(utf8Decode(b64decode(seg.replace(/-/g, "+").replace(/_/g, "/"))));
        for (var i=0;i<names.length;i++) if (claims[names[i]]) return String(claims[names[i]]);
    } catch (e) { /* opaque token: no claim available */ }
    return "";
}
function ensureProfile(c) {
    try {
        var sel = boltGet(c, "/users/me/profiles/selected");
        var prof = sel.profile || ((isObj(sel.data) ? sel.data : {}).profile) || sel.data || sel;
        if (isObj(prof) && prof.id) {
            if (prof.pinRestricted) throw new Error("Max sign-in failed: the selected profile is PIN-locked; unlock it in the official Max app, then try again");
            return String(prof.id);
        }
    } catch (e) { if (isFatalSessionError(e)) throw e; }
    try {
        var list = boltGet(c, "/users/me/profiles");
        var profiles = asArr(list.profiles || ((isObj(list.data) ? list.data : {}).profiles) || (Array.isArray(list.data) ? list.data : []));
        if (!profiles.length) return "";
        var def = null;
        for (var i=0;i<profiles.length;i++) if (isObj(profiles[i]) && profiles[i].isDefault) { def = profiles[i]; break; }
        if (!def) def = profiles[0];
        if (!isObj(def) || !def.id) return "";
        if (def.pinRestricted) throw new Error("Max sign-in failed: the default profile is PIN-locked; unlock it in the official Max app, then try again");
        // ProfilesNet carries no account id, so the only in-app source is
        // the access-token subject; keep response-field fallbacks for
        // server variants that do embed one.
        var userId = list.userId || list.accountId || list.user_id || def.userId || jwtClaim(c.accessToken, ["sub", "userId", "user_id", "accountId", "id"]);
        // Without a user id the switch cannot be issued at all, so the
        // server-side selection stays unknown, exactly as for a failed
        // switch: do not persist the default's id as if it were selected.
        // Playback still binds to whatever the server has selected.
        if (!userId) return "";
        try {
            var sr = boltFetch(c, boltUrl(c, "/users/me/profiles/switchProfile"), "POST",
                discoHeaders(c, { "Authorization": "Bearer " + c.accessToken, "Content-Type": "application/json" }),
                JSON.stringify({ userId: userId, selectedProfileId: String(def.id), profilePin: null }));
            throwIfRevoked(c);
            if (!sr.ok) return "";
        } catch (e) { if (isFatalSessionError(e)) throw e; return ""; }
        return String(def.id);
    } catch (e) { if (isFatalSessionError(e)) throw e; }
    return "";
}
function jwtExp(token) {
    try {
        var seg = String(token || "").split(".")[1] || "";
        var claims = JSON.parse(utf8Decode(b64decode(seg.replace(/-/g, "+").replace(/_/g, "/"))));
        return parseInt(claims.exp, 10) || 0;
    } catch (e) { return 0; }
}
function ensureSession(c) {
    if (c.accessToken) {
        var exp = jwtExp(c.accessToken);
        if (exp && exp - Math.floor(Date.now()/1000) < 60) {
            // Proactively refresh an expiring token once. On failure (or
            // with no refresh token) drop the stale access token so the
            // flow falls through to the single re-login / named error
            // below instead of sending a known-dead token downstream.
            var refreshed = false;
            if (c.refreshToken) {
                try { refreshed = refreshAccess(c); } catch (e) { if (String(e.message||"").indexOf("revoked") >= 0) throw e; }
            }
            if (!refreshed) c.accessToken = "";
        }
        if (c.accessToken) return c;
    }
    if (c.username && c.password) {
        if (c._loginAttempts >= 1) throw new Error("Max sign-in failed: login already attempted in this request; sign in again in the addon settings");
        c._loginAttempts = (c._loginAttempts || 0) + 1;
        var s = doLogin(c); for (var k in s) c[k]=s[k]; saveSession(c); return c;
    }
    if (c.refreshToken) throw new Error("Max session expired; sign in again in the addon settings");
    throw new Error("Sign in to Max in the addon settings first");
}
function norm(s){ return String(s||"").toLowerCase().replace(/[^a-z0-9]+/g," ").trim(); }
function typeNorm(v) { return String(v || "").toLowerCase().replace(/[^a-z]+/g, ""); }
// Discriminators from the Bolt serializers: VideoNet.videoType carries
// EPISODE/MOVIE/STANDALONE/STANDALONE_EVENT/VOD plus non-playable
// TRAILER/CLIP/EXTRA/PROMO/SHORT_PREVIEW/LISTING; ShowNet.showType
// carries series/miniseries/topical vs movie/standalone. A showType of
// series wins over a movie-labelled representative video (and vice
// versa), which is how mislabelled tiles still classify correctly.
var NON_PLAYABLE_TYPES = { trailer: 1, clip: 1, extra: 1, promo: 1, shortpreview: 1, listing: 1, podcast: 1, followup: 1 };
function classifyCandidate(o, wrappedShow) {
    var vt = typeNorm(o.videoType), st = typeNorm(o.showType);
    if (NON_PLAYABLE_TYPES[vt]) return "other";
    if (st === "series" || st === "miniseries" || st === "topical") return "show";
    if (st === "movie") return "movie";
    if (vt === "episode") return "episode";
    if (vt === "movie" || vt === "standalone" || vt === "standaloneevent" || vt === "vod") return "movie";
    if (wrappedShow || o.showType !== undefined || Array.isArray(o.seasons) || o.numberOfSeasons !== undefined) return "show";
    return "video";
}
function candidateYear(o) {
    var dates = [o.airDate, o.firstAvailableDate, o.premiereDate,
        (isObj(o.show) ? (o.show.premiereDate || o.show.firstAvailableDate) : null)];
    for (var i=0;i<dates.length;i++) {
        if (dates[i] == null) continue;
        var m = String(dates[i]).match(/(19|20)\d{2}/);
        if (m) return parseInt(m[0], 10);
    }
    return 0;
}
// Profile gating is the server's job: the CMS answers for the selected
// profile (ProfileNet.isDefaultKids/kidRating gate what it returns), so
// VideoNet.isKidsContent/isFamilyContent are descriptive only here and
// must never become a local filter — a kids profile still has to find
// its kids titles, and this plugin has no adult flag to gate on anyway.
function searchMax(c, title, mediaType, year) {
    var q = encodeURIComponent(title);
    var res = boltGet(c, "/cms/routes/search/result?contentFilter[query]=" + q + "&include=default&decorators=" + DECORATORS);
    // RouteNet serializes its PageNet under "data" (not "target"); either
    // may be missing or non-object in a malformed response.
    var target = isObj(res.target) ? res.target : ((isObj(res.data) ? res.data : {}).target);
    if (!isObj(target)) target = isObj(res.data) ? res.data : res;
    var items = asArr(target.items);
    if (!items.length && isObj(res.data)) items = asArr(res.data.items);
    var want = norm(title);
    var wantYear = parseInt(year, 10) || 0;
    var exact = [], fuzzy = [], seenCand = {};
    function consider(o, wrappedShow) {
        if (!isObj(o) || !o.id) return;
        var name = norm(o.name || o.originalName || "");
        if (!name) return;
        var kind = classifyCandidate(o, wrappedShow);
        if (kind === "other") return;
        var key = String(o.id) + "|" + kind;
        if (seenCand[key]) return;
        seenCand[key] = 1;
        var cand = { obj: o, kind: kind, year: candidateYear(o) };
        // An episode tile is only usable for a series via its show.
        if (kind === "episode" && isObj(o.show) && o.show.id) cand.obj = o.show;
        if (name === want) exact.push(cand);
        else if (name.indexOf(want) >= 0 || want.indexOf(name) >= 0) fuzzy.push(cand);
    }
    function walk(o, d) {
        if (!o || d > 6 || typeof o !== "object") return;
        if (isObj(o.video)) consider(o.video, false);
        if (isObj(o.show)) consider(o.show, true);
        if (isObj(o.activeVideoForShow)) consider(o.activeVideoForShow, false);
        consider(o, o.showType !== undefined || o.numberOfSeasons !== undefined);
        for (var k in o) {
            // Never descend into trailer/preview subtrees: their videos
            // share the programme title but are not playable programmes.
            if (k === "video" || k === "show" || k === "trailerVideo" || k === "shortPreviewVideo" || k === "trailer" || k === "preview") continue;
            walk(o[k], d+1);
        }
    }
    for (var i=0;i<items.length;i++) walk(items[i], 0);
    if (!exact.length && !fuzzy.length) { walk(res, 0); }
    function yearRank(cand) {
        if (!wantYear) return 1;
        if (cand.year === wantYear) return 0;
        return cand.year ? 2 : 1;
    }
    function kindMatches(cand) {
        if (mediaType === "series") return cand.kind === "show" || cand.kind === "episode";
        if (mediaType) return cand.kind === "movie";
        return true;
    }
    // Exact title beats partial; within a tier the requested kind beats a
    // mismatched one, and a year match (airDate/firstAvailableDate/
    // premiereDate) breaks ties between same-title remakes. A partial
    // match of the wrong kind is never played.
    var tiers = [
        exact.filter(kindMatches), fuzzy.filter(kindMatches),
        exact.filter(function (x) { return x.kind === "video"; }),
        fuzzy.filter(function (x) { return x.kind === "video"; })
    ];
    for (var t=0;t<tiers.length;t++) {
        if (!tiers[t].length) continue;
        var best = tiers[t][0];
        for (var j=1;j<tiers[t].length;j++) if (yearRank(tiers[t][j]) < yearRank(best)) best = tiers[t][j];
        return best.obj;
    }
    throw new Error("Max has no match for '" + title + "'");
}
// Explicit paging bounds so a lying or endless CMS pagination stays
// inside the host's 30s resolve budget: at most 12 collections, 10
// pages each, 40 collection pages in total per episode lookup.
var MAX_EPISODE_COLLECTIONS = 12;
var MAX_COLLECTION_PAGES = 10;
var MAX_EPISODE_PAGES_TOTAL = 40;
function numOrNull(v) {
    if (typeof v === "number" && isFinite(v)) return Math.floor(v);
    if (typeof v === "string") { var m = v.match(/-?\d+/); if (m) return parseInt(m[0], 10); }
    return null;
}
function episodeId(c, show, season, episode) {
    // Episodes are CMS collection items (CollectionItemNet wrappers around
    // a VideoNet). Discover collection ids from the show, page them, and
    // filter video.season.seasonNumber / video.episodeNumber.
    var collections = [];
    function addId(id) { if (id && collections.indexOf(String(id)) < 0) collections.push(String(id)); }
    function walk(o, d) {
        if (!o || d > 5 || typeof o !== "object") return;
        if (isObj(o.collection) && o.collection.id) addId(o.collection.id);
        if (o.id && (o.kind || Array.isArray(o.items) || Array.isArray(o.data))) addId(o.id);
        // SeasonNet entries carry their own id + seasonNumber and may be
        // directly addressable as the season's episode collection.
        if (o.id && o.seasonNumber !== undefined && o.seasonNumber !== null) addId(o.id);
        for (var k in o) walk(o[k], d+1);
    }
    walk(show, 0);
    // ShowNet.routes -> RouteNet.data (PageNet) items carry the episode
    // collection as PageItemNet.collection / CollectionNet entries.
    walk(asArr(show.routes), 0);
    walk(asArr(show.seasons), 0);
    // The show's own video record names its collections when the search
    // tile did not carry them.
    try {
        var vid = boltGet(c, "/content/videos/" + show.id + "?decorators=viewingHistory,isFavorite&include=edit,season,show");
        walk(isObj(vid.data) ? vid.data : vid, 0);
    } catch (e) { if (isFatalSessionError(e)) throw e; /* collection ids from the tile may suffice */ }
    addId(show.id);
    collections = collections.slice(0, MAX_EPISODE_COLLECTIONS);
    var pagesFetched = 0;
    var seasonOnly = [], seasonOnlySeen = {};
    var implicitEpisode = null;
    for (var ci=0; ci<collections.length; ci++) {
      try {
        var seen = {};
        var seasonOrdinal = 0;
        for (var page=1; page<=MAX_COLLECTION_PAGES; page++) {
            if (pagesFetched >= MAX_EPISODE_PAGES_TOTAL) break;
            pagesFetched++;
            var res = boltGet(c, "/cms/collections/" + collections[ci] + "?include=default&page[items.number]=" + page + "&page[items.size]=100&decorators=" + DECORATORS);
            var root = isObj(res.data) ? res.data : res;
            // CollectionNet items live under items or its data field.
            var items = asArr(root.items);
            if (!items.length) items = asArr(root.data);
            var fresh = 0;
            for (var i=0;i<items.length;i++) {
                var it = isObj(items[i]) ? items[i] : {};
                var v = isObj(it.video) ? it.video : it;
                if (!isObj(v) || !v.id) continue;
                if (seen[v.id]) continue;
                seen[v.id] = 1; fresh++;
                var vt = typeNorm(v.videoType);
                if (NON_PLAYABLE_TYPES[vt] || vt === "movie") continue;
                var sn = numOrNull((isObj(v.season) ? v.season.seasonNumber : null));
                if (sn === null) sn = numOrNull(v.seasonNumber);
                if (sn === null && isObj(it.season)) sn = numOrNull(it.season.seasonNumber);
                var en = numOrNull(v.episodeNumber);
                if (sn === season && en === episode) return { id: v.id, title: v.name || "", editId: ((isObj(v.edit) ? v.edit : {}).id) || "" };
                // Season-only items (episodeNumber null, e.g. specials
                // and some season-0 extras) are remembered, never
                // guessed at while a numbered match may still appear.
                if (sn === season && en === null && !seasonOnlySeen[v.id]) {
                    seasonOnlySeen[v.id] = 1;
                    var rec = { id: v.id, title: v.name || "", editId: ((isObj(v.edit) ? v.edit : {}).id) || "" };
                    seasonOnly.push(rec);
                    // Collection order is episodic order: the Nth
                    // unnumbered item of the season is episode N.
                    seasonOrdinal++;
                    if (seasonOrdinal === episode && !implicitEpisode) implicitEpisode = rec;
                } else if (sn === season && en !== null) {
                    seasonOrdinal++;
                }
            }
            // CollectionMetaNet carries itemsCurrentPage/itemsTotalPages
            // flat (under collectionMeta or meta), not nested under a
            // pagination object; accept both shapes.
            var pg = {};
            var pgSrc = [root.pagination, root.collectionMeta, root.meta,
                (isObj(root.collectionMeta) ? root.collectionMeta.pagination : null),
                (isObj(root.meta) ? root.meta.pagination : null)];
            for (var p=0;p<pgSrc.length;p++) if (isObj(pgSrc[p]) && (pgSrc[p].itemsCurrentPage !== undefined || pgSrc[p].itemsTotalPages !== undefined)) { pg = pgSrc[p]; break; }
            var cur = numOrNull(pg.itemsCurrentPage), tot = numOrNull(pg.itemsTotalPages);
            if (!items.length || !fresh) break;
            if (cur !== null && tot !== null && cur >= tot) break;
            if (tot !== null && page >= tot) break;
        }
      } catch (e) {
        if (isFatalSessionError(e)) throw e;
        /* a discovered id that is not a readable collection must not abort the others */
      }
      if (pagesFetched >= MAX_EPISODE_PAGES_TOTAL) break;
    }
    // Unnumbered season items matched by collection position are the
    // only season-only fallback; a bare count would be a guess.
    if (implicitEpisode) return implicitEpisode;
    if (seasonOnly.length > 0) throw new Error("Max has no match for S" + season + "E" + episode + ": " + seasonOnly.length + " unnumbered episodes in season " + season);
    throw new Error("Max has no match for S" + season + "E" + episode);
}
// The phone's Widevine level, read from the host CDM bridge: the key
// request reports the platform MediaDrm securityLevel (which is what
// the app reads via MediaDrm.getPropertyString in g67.d). The bridge
// keeps the CDM session open, so close it before returning. Only the
// host-reported level is ever claimed: on any bridge failure or
// absence this returns "" and the caller omits maxSecurityLevel
// (nullable in the official ContentDecryptionModule) rather than
// fabricating an L1 claim the device may not hold.
function widevineLevel() {
    try {
        if (typeof __udrm_widevine_keyrequest !== "function") return "";
        var wv = JSON.parse(__udrm_widevine_keyrequest());
        var level = wv.securityLevel ? String(wv.securityLevel) : "";
        try {
            if (typeof __uwv_close === "function" && wv.sessionId) __uwv_close(b64decode(wv.sessionId));
        } catch (e) { /* close is best-effort */ }
        return level || "";
    } catch (e) { return ""; }
}
// Pick a playable manifest URL from a PlaybackInfoResponse manifest
// (single Manifests object or array). The host VideoSource carries
// no format/mime field and MIME-pins only a .mpd URL suffix, so the
// plugin itself must choose playable-shaped entries: DASH-labelled
// first (a .mpd DASH entry above all), then any .mpd path. Returns
// {url, formats} — url "" when nothing playable-shaped exists, with
// the seen formats kept so the caller can name them in its error.
function manifestPick(manifest) {
    var entries = [];
    if (Array.isArray(manifest)) { for (var i=0;i<manifest.length;i++) if (isObj(manifest[i])) entries.push(manifest[i]); }
    else if (isObj(manifest)) entries.push(manifest);
    var formats = [];
    function fmt(m) { return String(m.format || m.type || "").toLowerCase(); }
    for (var j=0;j<entries.length;j++) { var f = fmt(entries[j]); if (f && formats.indexOf(f) < 0) formats.push(f); }
    function isDash(m) { return fmt(m).indexOf("dash") >= 0; }
    function isMpd(m) { return /\.mpd($|[?#])/.test(String(m.url || "").toLowerCase()); }
    var tiers = [
        entries.filter(function (m) { return m.url && isDash(m) && isMpd(m); }),
        entries.filter(function (m) { return m.url && isDash(m); }),
        entries.filter(function (m) { return m.url && isMpd(m); })
    ];
    for (var t=0;t<tiers.length;t++) if (tiers[t].length) return { url: String(tiers[t][0].url), formats: formats };
    return { url: "", formats: formats };
}
function resolve(args) {
    var c = ensureSession(cfg(args));
    var title = args.title || "";
    if (!title) throw new Error("UniFlix could not load this title's catalog details; open the title page once and try again");
    var hit = searchMax(c, title, args.type, args.year);
    var programId = hit.id, editId = ((isObj(hit.edit) ? hit.edit : {}).id) || "", label = hit.name || title;
    // The host omits default-valued args, so season 0 (specials) arrives
    // as undefined: default it here instead of matching "Sundefined".
    var reqSeason = numOrNull(args.season); if (reqSeason === null) reqSeason = 0;
    var reqEpisode = numOrNull(args.episode); if (reqEpisode === null) reqEpisode = 0;
    if (args.type === "series") { var ep = episodeId(c, hit, reqSeason, reqEpisode); programId = ep.id; editId = ep.editId || editId; label = ep.title || label; }
    // Mint the application session id once and keep it on c, so the
    // resolve result's session field below persists the very id this
    // playback used instead of a fresh id on every play.
    if (!c.applicationSessionId) c.applicationSessionId = guid();
    var cdm = { drmKeySystem: "widevine" };
    var wvLevel = widevineLevel();
    if (wvLevel) cdm.maxSecurityLevel = wvLevel;
    var payload = {
        appBundle: "com.wbd.beam", consumptionType: "streaming",
        deviceInfo: { deviceId: c.deviceId || guid(), deviceType: "phone",
            browser: { name: "android", version: "" }, make: "Google", model: "Pixel 9 Pro XL",
            os: { name: "Android", version: "17" }, platform: "android", player: "uniflix" },
        editId: editId || null, firstPlay: true, gdpr: false,
        // DeviceMediaCapabilities as the app builds it for a Pixel-class
        // phone (g67/c0l): codec ids are h264/h265/av1 + aac/eac3, profile
        // names from oh4, HDR strings hdr10/hlg/dolbyvision*, colour gamut
        // "standard", Widevine level only as MediaDrm reports it, manifests
        // carries dash only (hls is null in ManifestsFormats).
        capabilities: {
            manifests: { formats: { dash: {} } },
            codecs: {
                video: { decoders: [
                    { codec: "h264", profiles: ["baseline", "main", "high"], maxLevel: "5.1",
                        levelConstraints: { width: { min: 0, max: 3840 }, height: { min: 0, max: 2160 }, framerate: { min: 0, max: 60 } } },
                    { codec: "h265", profiles: ["main", "main10"], maxLevel: "5.1",
                        levelConstraints: { width: { min: 0, max: 3840 }, height: { min: 0, max: 2160 }, framerate: { min: 0, max: 60 } } },
                    { codec: "av1", profiles: ["main", "main10"], maxLevel: "5.1",
                        levelConstraints: { width: { min: 0, max: 3840 }, height: { min: 0, max: 2160 }, framerate: { min: 0, max: 60 } } }
                ], hdrFormats: ["hdr10", "hlg"] },
                audio: { decoders: [{ codec: "aac", profiles: ["lc", "he", "hev2", "xhe"] }, { codec: "eac3", profiles: ["atmos"] }] }
            },
            contentProtection: { contentDecryptionModules: [cdm] },
            devicePlatform: {
                network: { capabilities: { protocols: { http: { byteRangeRequests: true } } }, lastKnownStatus: { networkTransportType: "wifi" } },
                // Static Pixel-class sink claim: hdr10/hlg are advertised
                // regardless of the actual panel (the app derives these
                // from the device profile, not a runtime display probe);
                // a non-HDR panel simply never selects those renditions.
                videoSink: { capabilities: { colorGamuts: ["standard"], hdrFormats: ["hdr10", "hlg"] }, lastKnownStatus: { width: 1344, height: 2992 } }
            }
        },
        playbackSessionId: guid(), applicationSessionId: c.applicationSessionId,
        userPreferences: { videoQuality: null, uiLanguage: "en", audio: null, text: null },
        preload: false, programId: programId, playerInitialState: null,
        contentPlaylistId: null, playbackContext: null, advertisingInfo: null
    };
    var playUrl = boltUrl(c, "/playback-orchestrator/any/playback-orchestrator/v1/playbackInfo");
    var playBody = JSON.stringify(payload);
    var r = boltFetch(c, playUrl, "POST",
        discoHeaders(c, { "Authorization": "Bearer " + c.accessToken, "Content-Type": "application/json" }), playBody);
    throwIfRevoked(c);
    if (r.status === 401) {
        if (!refreshAccess(c)) throw sessionExpiredError("Max playback failed", softObj(r.text), r.status, r);
        r = boltFetch(c, playUrl, "POST",
            discoHeaders(c, { "Authorization": "Bearer " + c.accessToken, "Content-Type": "application/json" }), playBody);
        throwIfRevoked(c);
        if (r.status === 401) throw sessionExpiredError("Max playback failed", softObj(r.text), r.status, r);
    }
    if (!r.ok) throw boltError("Max playback failed", softObj(r.text), r.status, r);
    var j = parseObj(r.text, "playback");
    var data = isObj(j.data) ? j.data : j;
    // PlaybackInfoResponse carries a nested fallback response of the
    // same shape: an empty primary manifest reads fallback.manifest
    // (one level) before giving up.
    var pick = manifestPick(isObj(data) ? data.manifest : null);
    var streamUrl = pick.url;
    var drmData = data;
    if (!streamUrl && isObj(data.fallback)) {
        var fp = manifestPick(data.fallback.manifest);
        if (fp.url) { streamUrl = fp.url; if (isObj(data.fallback.drm)) drmData = data.fallback; }
        else if (fp.formats.length) pick = fp;
    }
    if (!streamUrl) {
        if (pick.formats.length) throw new Error("Max returned no playable DASH (.mpd) manifest (manifest format: " + pick.formats.join(", ") + "); only DASH playback is supported: " + String(r.text || "").slice(0, 200));
        throw new Error("Max returned no stream URL: " + String(r.text || "").slice(0, 300));
    }
    var wv = (((drmData.drm || {}).schemes || {}).widevine) || {};
    var licenseUrl = (drmData.drm && drmData.drm.drmEnabled === false) ? "" : (wv.licenseUrl || "");
    return JSON.stringify({ streamUrl: streamUrl, title: label, licenseUrl: licenseUrl,
        drmScheme: "widevine", licenseHeaders: {}, headers: { "Authorization": "Bearer " + c.accessToken },
        session: { accessToken: c.accessToken || "", refreshToken: c.refreshToken || "",
            sessionState: c.sessionState || "", fingerprintId: c.fingerprintId || "",
            applicationSessionId: c.applicationSessionId || "" } });
}
// Health probe (host Test button): stored session or credential sign-in,
// then a catalog search only — no playback/manifest fetch.
function probe(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    ensureSession(c);
    var hit = searchMax(c, "The Sopranos", "series", "");
    return JSON.stringify({ ok: true, stage: "search",
        detail: "session ok; search resolved '" + (hit.name || hit.originalName || "The Sopranos") +
            "' (" + (hit.id || "") + ")" });
}

function servers() { return JSON.stringify(["Max"]); }
function alternates(args) { try { return JSON.stringify([JSON.parse(resolve(args))]); } catch (e) { return "[]"; } }
