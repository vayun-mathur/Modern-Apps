// @uniflix-plugin id=com.vayunmathur.uniflix.netflix name="Netflix" version=0.2.0
//
// Netflix for UniFlix — experimental. Replays the official Android app's
// own requests (com.netflix.mediaclient 9.95.0), as decompiled:
//
//   ESN (o/C16375hVe.java) -> MSL entity authentication with
//   WidevineAppIdAuthData (o/pNA.java, scheme "WIDEVINE_APPID", built by
//   o/pMP.java; CDM bytes via the host bridge __udrm_widevine_keyrequest)
//   -> MSL master token (o/pOA.java) -> MSL user authentication with
//   scheme "EMAIL_PASSWORD" (registered in o/pOP.java) -> Playback API
//   "licensedManifest" (o/kFU.java + o/C24099kGr.java) whose response is
//   parsed like o/kGK.java / o/C24089kGh.java.
//
// Sign in with only your Netflix email + password in the addon settings.
// If a step is rejected, the server's response text is surfaced verbatim.
//
// Known limits (see "Live-only questions" in the audit trail):
//  * On the wire an MSL message is { mastertoken|entityauthdata,
//    headerdata, signature } plus encrypted payload chunks: the header
//    object this plugin builds (o/C34720pOw.java) is ENCRYPTED into
//    "headerdata" with the entity/master crypto context, and payloads
//    are encrypted with session keys from the MSL key exchange. Those
//    keys come from a key-exchange step (o/AbstractC34704pOg.java) that
//    needs RSA/ECC primitives the plugin host does not expose, so this
//    plugin sends the correct plaintext shapes and a live sign-in trace
//    is still required to finish the wire encryption.
//  * The app id, app key version and HMAC app key used for
//    WidevineAppIdAuthData.apphmac live in o/pLY.java behind runtime
//    string decryption; they are not statically recoverable from the
//    APK. Supply them via the addon config keys appId / appKeyVersion /
//    appKey (base64) once captured from a live trace; apphmac itself is
//    HMAC-SHA256 (o/C34677pNg.java) over the raw concatenation
//    devtype || keyrequest || duid || appid || appkeyversion
//    (o/pNA.java serialisation, no separators).
//  * Licence bytes arrive INSIDE the MSL response as
//    licenseResponseBase64 (o/C24089kGh.java) and are bound to the CDM
//    session that produced challenges.primary[0].challengeBase64.
//    UniFlix's player creates its own CDM session after resolve()
//    returns, so pre-fetched licence bytes can never be answered into
//    that session; there is deliberately no licenseResponseBase64 field
//    in the resolve() result. When Netflix returns licence bytes
//    without a playable stream URL, resolve() fails with that reason
//    instead of handing the player bytes it cannot use.

var MSL_BASE = "https://android.prod.cloud.netflix.com";
var MSL_PATH = "/msl";
var API_PATH = "/nq/android/api/~7.1.0";
var PLAYBACK_PATH = "/nq/android/playback/~1.0.0";
// Codec profiles the app's StreamingManifestParamBuilder appends the
// suffixes "imsc1.1" / "nflx-cmisc" / "BIF320" to (o/kFU.java). The base
// list is device-capability driven in the app (o/InterfaceC24834kfF);
// this conservative Widevine list mirrors a Pixel-class L3 device.
var BASE_PROFILES = [
    "playready-h264mpl40-dash", "playready-h264mpl41-dash",
    "playready-h264hpl40-dash", "hevc-h264mpl41-dash",
    "hevc-h264hpl41-dash", "heaac-2-dash", "heaac-2hq-dash",
    "ddplus-2.0-dash", "ddplus-5.1-dash",
];

function cfg(args) {
    var raw = {};
    try { raw = JSON.parse(args.config || "{}"); } catch (e) { raw = {}; }
    return {
        username: raw.username || "", password: raw.password || "",
        esn: raw.esn || "", masterToken: raw.masterToken || "",
        userIdToken: raw.userIdToken || "",
        appKey: raw.appKey || "", appId: raw.appId || "",
        appKeyVersion: raw.appKeyVersion || "",
        securityLevel: raw.securityLevel || "",
        deviceManufacturer: raw.deviceManufacturer || "",
        deviceModel: raw.deviceModel || "",
    };
}
function utf8(s) { var o = []; var t = unescape(encodeURIComponent(s)); for (var i = 0; i < t.length; i++) o.push(t.charCodeAt(i) & 0xff); return new Uint8Array(o); }
function concatBytes(parts) {
    var n = 0; for (var i = 0; i < parts.length; i++) n += parts[i].length;
    var out = new Uint8Array(n); var off = 0;
    for (var j = 0; j < parts.length; j++) { out.set(parts[j], off); off += parts[j].length; }
    return out;
}
function b64(bytes) { var B = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"; var o = ""; for (var i = 0; i < bytes.length; i += 3) { var a = bytes[i], b = i + 1 < bytes.length ? bytes[i + 1] : 0, c = i + 2 < bytes.length ? bytes[i + 2] : 0; o += B[a >> 2] + B[((a & 3) << 4) | (b >> 4)]; o += i + 1 < bytes.length ? B[((b & 15) << 2) | (c >> 6)] : "="; o += i + 2 < bytes.length ? B[c & 63] : "="; } return o; }
function b64decode(s) {
    var B = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    var rev = {}; for (var i = 0; i < B.length; i++) rev[B[i]] = i;
    var clean = String(s || "").replace(/[^A-Za-z0-9+/=]/g, "");
    var out = [];
    for (var j = 0; j + 3 < clean.length || (j < clean.length && clean.length - j >= 4); j += 4) {
        var a = rev[clean[j]] || 0, b = rev[clean[j + 1]] || 0;
        var c = clean[j + 2] === "=" ? 0 : (rev[clean[j + 2]] || 0);
        var d = clean[j + 3] === "=" ? 0 : (rev[clean[j + 3]] || 0);
        out.push(((a << 2) | (b >> 4)) & 0xff);
        if (clean[j + 2] !== "=") out.push((((b & 15) << 4) | (c >> 2)) & 0xff);
        if (clean[j + 3] !== "=") out.push((((c & 3) << 6) | d) & 0xff);
        if (j + 4 >= clean.length) break;
    }
    return new Uint8Array(out);
}
function fetchRaw(url, method, headers, bodyText) {
    return JSON.parse(__ufetch(url, method, JSON.stringify(headers || {}), bodyText == null ? null : utf8(bodyText)));
}
function widevine() {
    return JSON.parse(__udrm_widevine_keyrequest());
}

// ESN sanitiser (o/hUW.java / o/C16349hUd.e): uppercase, keep
// [A-Z0-9-=], replace every other character with '='.
function sanitizeEsnPart(s) {
    var up = String(s).toUpperCase(); var out = "";
    for (var i = 0; i < up.length; i++) {
        var ch = up[i];
        var ok = (ch >= "A" && ch <= "Z") || (ch >= "0" && ch <= "9") || ch === "-" || ch === "=";
        out += ok ? ch : "=";
    }
    return out;
}
// ESN (o/C16375hVe.java): client type + "PRV-" + form factor + optional
// "L3-", suffixed with sanitize(manufacturer[0..5] + model[0..45]
// with whitespace folded to '_'). No hashing is involved.
function buildEsn(c) {
    if (c.esn) return c.esn;
    var manuf = c.deviceManufacturer || "Google";
    var padded = manuf.length < 5 ? (manuf + "       ").slice(0, 5) : manuf.slice(0, 5);
    var manuf5 = padded.replace(/\s/g, "_");
    var model = (c.deviceModel || "Pixel 9 Pro XL").slice(0, 45).trim().replace(/\s/g, "_");
    var level = (c.securityLevel || "L3").toUpperCase().indexOf("L1") >= 0 ? "" : "L3-";
    return "NFANDROID1-PRV-P-" + level + sanitizeEsnPart(manuf5 + model);
}

// MSL entity authentication data (o/pNA.java): the authdata object is
// nested under { scheme, authdata } by o/AbstractC34689pNs.java, byte
// fields are base64 (o/pOO.java), appkeyversion is a number, and
// apphmac is HMAC-SHA256 over the RAW bytes (decoded, not base64 text).
function entityAuth(c, wv) {
    var devtype = buildEsn(c);
    var keyrequest = wv.provisionRequest || wv.keyRequest || "";
    var duid = wv.duid || "";
    var appid = c.appId || "com.netflix.mediaclient";
    var appkeyversion = parseInt(c.appKeyVersion || "1", 10);
    if (!c.appKey) {
        throw new Error("Netflix app key is not configured: WidevineAppIdAuthData.apphmac needs the app key from a live trace (addon config appKey, base64); the APK keeps it behind runtime string decryption (o/pLY.java)");
    }
    var toSign = concatBytes([
        utf8(devtype), b64decode(keyrequest), b64decode(duid),
        utf8(appid), utf8(String(appkeyversion)),
    ]);
    var apphmac = b64(__uhmac_sha256(b64decode(c.appKey), toSign));
    return {
        scheme: "WIDEVINE_APPID",
        authdata: {
            devtype: devtype, keyrequest: keyrequest, duid: duid,
            appid: appid, appkeyversion: appkeyversion, apphmac: apphmac,
        },
    };
}

// MSL message header (o/C34720pOw.java). Handshake messages carry no
// payload (o/C34716pOs.java). Capabilities use the wire names from
// o/C34711pOn.java.
function mslHeader(c, handshake, userAuth) {
    var header = {
        timestamp: Date.now(),
        messageid: Date.now(),
        nonreplayable: false,
        renewable: true,
        handshake: !!handshake,
        capabilities: {
            compressionalgos: ["GZIP"],
            languages: ["en-US"],
            encoderformats: ["JSON"],
        },
    };
    if (c._entityAuth) header.entityauthdata = c._entityAuth;
    if (c.masterToken) {
        try { header.mastertoken = JSON.parse(c.masterToken); }
        catch (e) { header.mastertoken = c.masterToken; }
    }
    if (userAuth) header.userauthdata = userAuth;
    if (c.userIdToken) {
        try { header.useridtoken = JSON.parse(c.userIdToken); }
        catch (e) { /* useridtoken is an object on the wire; keep unset */ }
    }
    return header;
}

function mslSend(c, header, payload, routingPath, requestName) {
    var headers = {
        "Content-Type": "application/msl; charset=UTF-8",
        "Accept": "application/msl",
        "Content-Encoding": "msl_v1",
        "X-Netflix.Client.Request.Name": requestName,
        "X-Netflix.Request.Routing": JSON.stringify({ path: routingPath + "/" + requestName }),
    };
    var message = { header: header };
    if (payload != null) message.payload = payload;
    var r = fetchRaw(MSL_BASE + MSL_PATH, "POST", headers, JSON.stringify(message));
    if (!r.ok) {
        throw new Error("Netflix request failed (" + r.status + ") for " + requestName + ": " + String(r.text || "").slice(0, 300));
    }
    var j = {};
    try { j = JSON.parse(r.text || "{}"); } catch (e) { j = {}; }
    var respHeader = j.header || {};
    if (respHeader.errordata || respHeader.errormsg) {
        throw new Error("Netflix request failed for " + requestName + ": " + String(r.text || "").slice(0, 300));
    }
    return { json: j, header: respHeader, raw: r };
}

// Login = MSL handshake (entity auth) + user auth inside the session.
function doLogin(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    if (!c.username || !c.password) throw new Error("Enter your Netflix email and password, then Sign in");
    var wv = widevine();
    c.securityLevel = wv.securityLevel || c.securityLevel;
    c.esn = buildEsn(c);
    c._entityAuth = entityAuth(c, wv);
    var handshake = mslSend(c, mslHeader(c, true, null), null, API_PATH, "handshake");
    var keydata = handshake.header.keyresponsedata || {};
    var master = keydata.mastertoken || "";
    if (!master) {
        throw new Error("Netflix handshake returned no master token: " + String(handshake.raw.text || "").slice(0, 300));
    }
    c.masterToken = typeof master === "string" ? master : JSON.stringify(master);
    delete c._entityAuth;
    // User authentication: email/password as the MSL user-auth payload
    // (scheme EMAIL_PASSWORD, o/pOP.java; wrapped as { scheme, authdata }
    // by o/pOL.java). The app reaches it via activateAccByEmailPassword
    // once an entity session exists (o/C24522kYm.java).
    var userAuth = {
        scheme: "EMAIL_PASSWORD",
        authdata: { email: c.username, password: c.password },
    };
    var user = mslSend(c, mslHeader(c, false, userAuth), null, API_PATH, "activateAccByEmailPassword");
    var userToken = user.header.useridtoken || "";
    return {
        esn: c.esn, masterToken: c.masterToken,
        userIdToken: typeof userToken === "string" ? userToken : JSON.stringify(userToken || ""),
        securityLevel: c.securityLevel || "",
    };
}
function login(config) { return JSON.stringify(doLogin(config || {})); }

function ensureSession(c) {
    if (c.masterToken) return c;
    if (c.username && c.password) { var s = doLogin(c); for (var k in s) c[k] = s[k]; return c; }
    throw new Error("Sign in to Netflix in the addon settings first");
}

function extractStreamUrl(entry) {
    if (!entry || typeof entry !== "object") return "";
    if (entry.streamUrl) return entry.streamUrl;
    if (entry.manifestUrl) return entry.manifestUrl;
    if (typeof entry.url === "string" && entry.url.indexOf("http") === 0) return entry.url;
    if (entry.urls && entry.urls.length) return entry.urls[0];
    var m = entry.manifest;
    if (typeof m === "string" && m.indexOf("http") === 0) return m;
    if (m && typeof m === "object") {
        if (m.url) return m.url;
        if (m.urls && m.urls.length) return m.urls[0];
    }
    return "";
}

function resolve(args) {
    var c = ensureSession(cfg(args));
    var title = args.title || "";
    if (!title) throw new Error("UniFlix could not load this title's catalog details; open the title page once and try again");
    var wv = {};
    try { wv = widevine(); } catch (e) { wv = {}; }
    // Playback payload (o/kFU.java b()): { version: 2, url, languages,
    // params, common }; params from o/kFU.java e() + o/C24099kGr.java
    // c(). clientTime is in SECONDS (kbu.a / 1000).
    var params = {
        manifestVersion: "v2", method: "licensedManifest", drmType: "widevine",
        useHttpsStreams: true, supportsWatermark: true,
        profiles: BASE_PROFILES.concat(["imsc1.1", "nflx-cmisc", "BIF320"]),
        challenges: {
            primary: [{
                challengeBase64: wv.keyRequest || "",
                drmSessionId: wv.sessionId || wv.duid || "",
                clientTime: Math.floor(Date.now() / 1000),
            }],
        },
        licenseType: "standard",
    };
    var payload = {
        version: 2, url: "/licensedManifest", languages: ["en-US"],
        params: params,
        common: { challenge: wv.keyRequest || "", drmType: "widevine" },
    };
    var resp = mslSend(c, mslHeader(c, false, null), payload, PLAYBACK_PATH, "licensedManifest");
    // Response (o/kGK.java): { common, result: [ { movieId, ... } ] }.
    var result = resp.json.result;
    var entry = null;
    if (result && result.length !== undefined) {
        entry = result[0] || null;
    } else if (result && typeof result === "object") {
        entry = result;
    }
    if (entry && entry.licenseResponseBase64) {
        throw new Error("Netflix returned licence bytes (licenseResponseBase64) inside the MSL response for '" + title + "'; those bytes are bound to the CDM session that issued the challenge and cannot be handed to UniFlix's player session, so this title cannot be played from a JS plugin yet");
    }
    var streamUrl = extractStreamUrl(entry) || extractStreamUrl(resp.json);
    if (!streamUrl) {
        throw new Error("Netflix returned no stream URL for '" + title + "': " + String(resp.raw.text || "").slice(0, 300));
    }
    return JSON.stringify({
        streamUrl: streamUrl, title: title, licenseUrl: "",
        drmScheme: "widevine", licenseHeaders: {}, headers: {},
    });
}
function servers() { return JSON.stringify(["Netflix"]); }
function alternates(args) { try { return JSON.stringify([JSON.parse(resolve(args))]); } catch (e) { return "[]"; } }
