// @uniflix-plugin id=com.vayunmathur.uniflix.max name="Max" version=1.0.0
//
// Max (HBO Max) for UniFlix. Sign in with only your Max email + password
// in the addon settings. Flow (reverse-engineered from com.wbd.stream):
// labs feature-flags -> HMAC key -> POST /login (Bolt IdP) -> GI token
// exchanged at /v2_token for a Bolt JWT pair -> CMS search/episodes ->
// playbackInfo -> DASH manifest + Widevine licence URL for the platform
// CDM (DRM honoured, not bypassed). If the server demands an Arkose
// challenge (arkoseRequired) this plugin cannot complete it and surfaces
// that error.

var BOLT = "https://default.any-any.prd.api.discomax.com";
var LABS_PROJECT = "d8665e86-8706-415d-8d84-d55ceddccfb5";
var DECORATORS = "viewingHistory,articleBodyRichText.richTextHtml,isFavorite,contentAction,badges";

function cfg(args) {
    var raw = {};
    try { raw = JSON.parse(args.config || "{}"); } catch (e) { raw = {}; }
    return {
        username: raw.username || "", password: raw.password || "",
        accessToken: raw.accessToken || "", refreshToken: raw.refreshToken || "",
        deviceId: raw.deviceId || "", applicationSessionId: raw.applicationSessionId || "",
        keyId: raw.keyId || "", hmacKey: raw.hmacKey || "",
    };
}
function utf8(s) { var o=[]; var t=unescape(encodeURIComponent(s)); for (var i=0;i<t.length;i++) o.push(t.charCodeAt(i)&0xff); return new Uint8Array(o); }
function fetchRaw(url, method, headers, bodyText) {
    return JSON.parse(__ufetch(url, method, JSON.stringify(headers || {}), bodyText == null ? null : utf8(bodyText)));
}
function fetchJson(url, headers, method, bodyText) {
    var r = fetchRaw(url, method || "GET", headers, bodyText == null ? null : bodyText);
    if (!r.ok) throw new Error("Max request failed (" + r.status + ") for " + url.split("?")[0] + ": " + String(r.text || "").slice(0, 300));
    try { return JSON.parse(r.text); } catch (e) { throw new Error("Max returned non-JSON for " + url.split("?")[0] + ": " + String(r.text || "").slice(0, 200)); }
}
function guid() { var b=__urand(16); function h(n){return ("0"+n.toString(16)).slice(-2);} var s=""; for (var i=0;i<b.length;i++) s+=h(b[i]); return s.slice(0,8)+"-"+s.slice(8,12)+"-"+s.slice(12,16)+"-"+s.slice(16,20)+"-"+s.slice(20); }
function b64decode(str) {
    var B="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"; var o=[];
    var clean=String(str).replace(/[^A-Za-z0-9+/=]/g,""); var acc=0,bits=0;
    for (var i=0;i<clean.length;i++){ var ch=clean[i]; if (ch==="=") break; var v=B.indexOf(ch); if (v<0) continue; acc=(acc<<6)|v; bits+=6; if (bits>=8){ bits-=8; o.push((acc>>bits)&0xff); } }
    return new Uint8Array(o);
}
function bytesToStr(bytes) { var s=""; for (var i=0;i<bytes.length;i++) s+=String.fromCharCode(bytes[i]); return s; }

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
function signHeader(c, method, path, queryPairs, bodyStr) {
    var ts = String(Math.floor(Date.now()/1000));
    var p = path;
    if (queryPairs && queryPairs.length) p += "?" + queryPairs.map(function(kv){ return kv[0]+"="+kv[1]; }).join("&");
    var secret = utf8(bytesToStr(b64decode(c.hmacKey)));
    var sig = hexNoPad(hmacSha256(secret, utf8(ts+":"+method.toUpperCase()+":"+p+":"+(bodyStr||""))));
    return { "x-disco-client-id": c.keyId+":"+ts+":"+sig };
}

function boltError(prefix, j, status) {
    var errs = (j && j.errors) || [];
    if (errs.length) { var e=errs[0]||{}; return new Error(prefix + ": " + (e.detail || e.code || e.status || status)); }
    return new Error(prefix + " (" + status + ")");
}
function labsKey(c) {
    var j = fetchJson(BOLT + "/labs/api/v1/sessions/feature-flags/decisions",
        { "Content-Type": "application/json" }, "POST", JSON.stringify({ projectId: LABS_PROJECT }));
    var flag = j["config-hmac"] || {};
    var conf = flag.config || {};
    if (typeof conf === "string") { try { conf = JSON.parse(conf); } catch (e) { conf = {}; } }
    if (!conf.id || !conf.key) throw new Error("Max sign-in failed: labs config-hmac flag missing");
    c.keyId = conf.id; c.hmacKey = conf.key;
}
function doLogin(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    if (!c.username || !c.password) throw new Error("Enter your Max email and password, then Sign in");
    if (!c.keyId || !c.hmacKey) labsKey(c);
    var deviceId = c.deviceId || guid();
    var body = JSON.stringify({ credentials: { username: c.username, password: c.password } });
    var headers = { "Content-Type": "application/json", "x-gisdk-auth-token-req": "true" };
    var sig = signHeader(c, "POST", "/login", null, body); headers["x-disco-client-id"] = sig["x-disco-client-id"];
    var r = fetchRaw(BOLT + "/login", "POST", headers, body);
    var j = {}; try { j = JSON.parse(r.text || "{}"); } catch (e) { j = {}; }
    if (!r.ok || (j.errors && j.errors.length)) {
        var code = ((j.errors || [])[0] || {}).code || "";
        if (code === "arkoseRequired") throw new Error("Max sign-in failed: arkoseRequired — Max asked for a security challenge this plugin cannot complete; sign in once in the official Max app, then try again");
        if (code === "hmac.invalid.signature" || code === "invalidHmacSignature") { labsKey(c); throw new Error("Max sign-in failed: " + code + " (refreshed signing key; try Sign in again)"); }
        throw boltError("Max sign-in failed", j, r.status);
    }
    var giToken = (((j.data || {}).attributes) || {}).token || "";
    if (!giToken) throw new Error("Max sign-in failed: no token in response: " + String(r.text || "").slice(0, 200));
    // Exchange GI token for Bolt JWT pair.
    var r2 = fetchRaw(BOLT + "/v2_token?realm=bolt", "GET", { "Authorization": "Bearer " + giToken }, null);
    var j2 = {}; try { j2 = JSON.parse(r2.text || "{}"); } catch (e) { j2 = {}; }
    if (!r2.ok) throw boltError("Max token exchange failed", j2, r2.status);
    var access = (((j2.data || {}).attributes) || {}).token || "";
    var refresh = "";
    var inc = j2.included || [];
    for (var i=0;i<inc.length;i++){ var t=(((inc[i]||{}).attributes)||{}).token; if (t && t !== access) refresh = t; }
    var rel = ((j2.data || {}).relationships || {}).refreshToken || {};
    if (!refresh && rel.data && rel.data.id) { /* id only; included scan above is the value source */ }
    if (!access) throw new Error("Max token exchange failed: no access token: " + String(r2.text || "").slice(0, 200));
    return { accessToken: access, refreshToken: refresh, deviceId: deviceId,
        applicationSessionId: c.applicationSessionId || guid(), keyId: c.keyId, hmacKey: c.hmacKey };
}
function login(config) { return JSON.stringify(doLogin(config || {})); }

function authHeaders(c) { return { "Authorization": "Bearer " + c.accessToken, "Accept": "application/json" }; }
function boltGet(c, path) {
    var r = fetchRaw(BOLT + path, "GET", authHeaders(c), null);
    if (r.status === 401 && c.refreshToken) {
        var rr2 = fetchRaw(BOLT + "/refreshToken/exchange", "POST",
            { "Authorization": "Bearer " + c.refreshToken, "Content-Type": "application/json" },
            JSON.stringify({ refreshToken: c.refreshToken }));
        var jj = {}; try { jj = JSON.parse(rr2.text || "{}"); } catch (e) { jj = {}; }
        var na = (((jj.data || {}).attributes) || {}).token || "";
        if (na) { c.accessToken = na; r = fetchRaw(BOLT + path, "GET", authHeaders(c), null); }
    }
    if (!r.ok) { var j={}; try{j=JSON.parse(r.text||"{}");}catch(e){} throw boltError("Max request failed", j, r.status); }
    return JSON.parse(r.text);
}
function ensureSession(c) {
    if (c.accessToken) return c;
    if (c.username && c.password) { var s = doLogin(c); for (var k in s) c[k]=s[k]; return c; }
    throw new Error("Sign in to Max in the addon settings first");
}
function norm(s){ return String(s||"").toLowerCase().replace(/[^a-z0-9]+/g," ").trim(); }
function searchMax(c, title) {
    var q = encodeURIComponent(title);
    var res = boltGet(c, "/cms/routes/search/result?contentFilter[query]=" + q + "&include=default&decorators=" + DECORATORS);
    var target = res.target || ((res.data || {}).target) || res;
    var items = target.items || [];
    var want = norm(title); var best=null;
    function consider(o) {
        if (!o || typeof o !== "object") return;
        var name = norm(o.name || o.originalName || "");
        if (!name || !o.id) return;
        if (name === want) best = o;
        else if (!best && (name.indexOf(want) >= 0 || want.indexOf(name) >= 0)) best = o;
    }
    function walk(o, d) { if (!o || d>6) return; if (typeof o==="object"){ consider(o); for (var k in o) walk(o[k], d+1); } }
    for (var i=0;i<items.length;i++) walk(items[i], 0);
    if (!best) throw new Error("Max has no match for '" + title + "'");
    return best;
}
function episodeId(c, show, season, episode) {
    // Collections are reached from the show's route/items; page them and
    // filter season.seasonNumber / episodeNumber.
    var collections = [];
    function walk(o, d) { if (!o || d>5 || typeof o!=="object") return; if (o.id && (o.kind==="episodes" || o.items)) collections.push(o.id); for (var k in o) walk(o[k], d+1); }
    walk(show, 0);
    if (show.id) collections.push(show.id);
    for (var ci=0; ci<collections.length; ci++) {
        for (var page=1; page<=20; page++) {
            var res = boltGet(c, "/cms/collections/" + collections[ci] + "?include=default&page[items.number]=" + page + "&page[items.size]=50&decorators=" + DECORATORS);
            var items = res.items || ((res.data || {}).items) || [];
            for (var i=0;i<items.length;i++) {
                var it = items[i] || {};
                var sn = parseInt(((it.season || {}).seasonNumber), 10);
                var en = parseInt(it.episodeNumber, 10);
                if (sn === season && en === episode && it.id) return { id: it.id, title: it.name || "", editId: ((it.edit || {}).id) || "" };
            }
            if (!items.length) break;
        }
    }
    throw new Error("Max has no match for S" + season + "E" + episode);
}
function resolve(args) {
    var c = ensureSession(cfg(args));
    var title = args.title || "";
    if (!title) throw new Error("UniFlix could not load this title's catalog details; open the title page once and try again");
    var hit = searchMax(c, title);
    var programId = hit.id, editId = ((hit.edit || {}).id) || "", label = hit.name || title;
    if (args.type === "series") { var ep = episodeId(c, hit, args.season, args.episode); programId = ep.id; editId = ep.editId || editId; label = ep.title || label; }
    var payload = {
        appBundle: "com.wbd.beam", consumptionType: "streaming",
        deviceInfo: { deviceId: c.deviceId || guid(), deviceType: "phone",
            browser: { name: "android", version: "" }, make: "Google", model: "Pixel 9 Pro XL",
            os: { name: "Android", version: "17" }, platform: "android", player: "uniflix" },
        editId: editId || null, firstPlay: true, gdpr: false,
        capabilities: { media: { manifests: ["dash","hls"], drm: ["widevine"], codecs: ["h264","h265","aac"] } },
        playbackSessionId: guid(), applicationSessionId: c.applicationSessionId || guid(),
        userPreferences: { videoQuality: null, uiLanguage: "en", audio: null, text: null },
        preload: false, programId: programId, playerInitialState: null,
        contentPlaylistId: null, playbackContext: null, advertisingInfo: null
    };
    var r = fetchRaw(BOLT + "/playback-orchestrator/any/playback-orchestrator/v1/playbackInfo", "POST",
        { "Authorization": "Bearer " + c.accessToken, "Content-Type": "application/json" }, JSON.stringify(payload));
    var j = {}; try { j = JSON.parse(r.text || "{}"); } catch (e) { j = {}; }
    if (!r.ok) throw boltError("Max playback failed", j, r.status);
    var data = j.data || j;
    var manifest = data.manifest || {};
    var streamUrl = manifest.url || "";
    if (Array.isArray(manifest)) { for (var i=0;i<manifest.length;i++){ if (manifest[i] && manifest[i].url) { streamUrl = manifest[i].url; break; } } }
    if (!streamUrl) throw new Error("Max returned no stream URL: " + String(r.text || "").slice(0, 300));
    var wv = (((data.drm || {}).schemes || {}).widevine) || {};
    var licenseUrl = (data.drm && data.drm.drmEnabled === false) ? "" : (wv.licenseUrl || "");
    return JSON.stringify({ streamUrl: streamUrl, title: label, licenseUrl: licenseUrl,
        drmScheme: "widevine", licenseHeaders: {}, headers: { "Authorization": "Bearer " + c.accessToken } });
}
function servers() { return JSON.stringify(["Max"]); }
function alternates(args) { try { return JSON.stringify([JSON.parse(resolve(args))]); } catch (e) { return "[]"; } }
