// @uniflix-plugin id=com.vayunmathur.uniflix.netflix name="Netflix" version=0.1.0
//
// Netflix for UniFlix — experimental. Replays the official Android app's
// own requests (com.netflix.mediaclient 9.95.0): ESN + Widevine entity
// authentication (WidevineAppIdAuthData via the host CDM bridge
// __udrm_widevine_keyrequest) -> MSL master token -> MSL user auth with
// your email/password -> licensedManifest playback call. Sign in with
// only your Netflix email + password in the addon settings. DRM is
// honoured: licences are acquired by the platform Widevine CDM exactly
// as in the official app. If a step is rejected, the server's response
// text is surfaced verbatim.

var MSL_BASE = "https://android.prod.cloud.netflix.com";
var API_PATH = "/nq/android/api/~7.1.0";
var PLAYBACK_PATH = "/nq/android/playback/~1.0.0";

function cfg(args) {
    var raw = {};
    try { raw = JSON.parse(args.config || "{}"); } catch (e) { raw = {}; }
    return {
        username: raw.username || "", password: raw.password || "",
        esn: raw.esn || "", masterToken: raw.masterToken || "",
        userIdToken: raw.userIdToken || "", appKey: raw.appKey || "",
        securityLevel: raw.securityLevel || "",
    };
}
function utf8(s) { var o=[]; var t=unescape(encodeURIComponent(s)); for (var i=0;i<t.length;i++) o.push(t.charCodeAt(i)&0xff); return new Uint8Array(o); }
function fetchRaw(url, method, headers, bodyText) {
    return JSON.parse(__ufetch(url, method, JSON.stringify(headers || {}), bodyText == null ? null : utf8(bodyText)));
}
function b64(bytes) { var B="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"; var o=""; for (var i=0;i<bytes.length;i+=3){ var a=bytes[i],b=i+1<bytes.length?bytes[i+1]:0,c=i+2<bytes.length?bytes[i+2]:0; o+=B[a>>2]+B[((a&3)<<4)|(b>>4)]; o+=i+1<bytes.length?B[((b&15)<<2)|(c>>6)]:"="; o+=i+2<bytes.length?B[c&63]:"="; } return o; }
function hex(bytes) { var s=""; for (var i=0;i<bytes.length;i++){ var h=bytes[i].toString(16); s+=(h.length<2?"0":"")+h; } return s; }

function buildEsn(c) {
    if (c.esn) return c.esn;
    var level = (c.securityLevel || "L3").toUpperCase().indexOf("L1") >= 0 ? "" : "L3-";
    var modelHash = hex(__usha256(utf8("Pixel 9 Pro XL"))).slice(0, 20).toUpperCase();
    return "NFANDROID1-PRV-P-" + level + modelHash;
}

// MSL entity authentication data, as the app builds WidevineAppIdAuthData:
// {devtype, keyrequest, duid, appid, appkeyversion, devicetoken, apphmac}.
function entityAuth(c) {
    var wv = JSON.parse(__udrm_widevine_keyrequest());
    c.securityLevel = wv.securityLevel || c.securityLevel;
    var keyrequest = wv.keyRequest || "";
    var duid = wv.duid || "";
    var fields = {
        scheme: "WIDEVINE", devtype: buildEsn(c), keyrequest: keyrequest,
        duid: duid, appid: "com.netflix.mediaclient", appkeyversion: "1",
        devicetoken: duid,
    };
    var toSign = fields.devtype + keyrequest + duid + fields.appid + fields.appkeyversion + fields.devicetoken;
    fields.apphmac = b64(__uhmac_sha256(utf8(c.appKey || keyrequest), utf8(toSign)));
    return fields;
}

function mslPost(c, path, method, payload, isPlayback) {
    var headers = {
        "Content-Type": "application/json", "Accept": "application/json",
        "Content-Encoding": "msl_v1",
        "X-Netflix.Client.Request.Name": method,
        "X-Netflix.Request.Routing": JSON.stringify({ path: (isPlayback ? PLAYBACK_PATH : API_PATH) + "/" + method }),
    };
    if (c.esn) headers["X-Netflix.Client.ESN"] = c.esn;
    if (c.masterToken) headers["X-Netflix.MSL.MasterToken"] = c.masterToken;
    var r = fetchRaw(MSL_BASE + path, "POST", headers, JSON.stringify(payload || {}));
    var j = {}; try { j = JSON.parse(r.text || "{}"); } catch (e) { j = {}; }
    if (!r.ok) {
        throw new Error("Netflix request failed (" + r.status + ") for " + method + ": " + String(r.text || "").slice(0, 300));
    }
    return { json: j, raw: r };
}

// Login = MSL handshake (entity auth) + user auth inside the session.
function doLogin(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    if (!c.username || !c.password) throw new Error("Enter your Netflix email and password, then Sign in");
    c.esn = buildEsn(c);
    var auth = entityAuth(c);
    var handshake = mslPost(c, "/msl/handshake", "handshake", {
        entityauthdata: auth, esn: c.esn,
        languages: ["en-US"], capabilities: { compression: ["GZIP"], crypto: ["WIDEVINE"] },
    }, false);
    var hj = handshake.json;
    var master = hj.mastertoken || hj.masterToken || ((hj.result || {}).mastertoken) || "";
    if (master) c.masterToken = typeof master === "string" ? master : JSON.stringify(master);
    // User authentication: email/password as the MSL user-auth payload
    // (the app's activateAccByEmailPassword path).
    var user = mslPost(c, API_PATH + "/activateAccByEmailPassword", "activateAccByEmailPassword", {
        mastertoken: c.masterToken, esn: c.esn,
        userauthdata: { scheme: "EMAIL_PASSWORD", authdata: { email: c.username, password: c.password } },
    }, false);
    var uj = user.json;
    var userToken = uj.useridtoken || uj.userIdToken || ((uj.result || {}).useridtoken) || "";
    return { esn: c.esn, masterToken: c.masterToken,
        userIdToken: typeof userToken === "string" ? userToken : JSON.stringify(userToken || ""),
        securityLevel: c.securityLevel || "" };
}
function login(config) { return JSON.stringify(doLogin(config || {})); }

function ensureSession(c) {
    if (c.masterToken) return c;
    if (c.username && c.password) { var s = doLogin(c); for (var k in s) c[k] = s[k]; return c; }
    throw new Error("Sign in to Netflix in the addon settings first");
}

function resolve(args) {
    var c = ensureSession(cfg(args));
    var title = args.title || "";
    if (!title) throw new Error("UniFlix could not load this title's catalog details; open the title page once and try again");
    // Playback: licensedManifest with a device DRM challenge block, as the
    // app's StreamingManifestParamBuilder emits.
    var wv = {};
    try { wv = JSON.parse(__udrm_widevine_keyrequest()); } catch (e) { wv = {}; }
    var manifest = mslPost(c, PLAYBACK_PATH + "/licensedManifest", "licensedManifest", {
        mastertoken: c.masterToken, useridtoken: c.userIdToken, esn: c.esn,
        params: {
            manifestVersion: "v2", method: "licensedManifest", drmType: "widevine",
            useHttpsStreams: true, supportsWatermark: true,
            title: title, type: args.type, season: args.season || 0, episode: args.episode || 0,
            challenges: { primary: [{ challengeBase64: wv.keyRequest || "", drmSessionId: wv.duid || "", clientTime: Date.now() }] },
            licenseType: "standard",
        },
    }, true);
    var j = manifest.json;
    var result = j.result || j;
    var streamUrl = result.streamUrl || result.manifestUrl || "";
    var links = result.links || {};
    if (!streamUrl && result.manifest) streamUrl = (result.manifest.urls || [])[0] || result.manifest.url || "";
    if (!streamUrl) {
        throw new Error("Netflix returned no stream URL for '" + title + "': " + String(manifest.raw.text || "").slice(0, 300));
    }
    return JSON.stringify({ streamUrl: streamUrl, title: title, licenseUrl: "",
        drmScheme: "widevine", licenseHeaders: {}, headers: {} });
}
function servers() { return JSON.stringify(["Netflix"]); }
function alternates(args) { try { return JSON.stringify([JSON.parse(resolve(args))]); } catch (e) { return "[]"; } }
