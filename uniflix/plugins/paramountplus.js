// @uniflix-plugin id=com.vayunmathur.uniflix.paramountplus name="Paramount+" version=1.0.0
//
// Paramount+ for UniFlix. Uses your own Paramount+ session: no credentials
// are stored in this file and nothing is scraped from the official app.
//
// Easiest setup: in the addon's detail screen, type your Paramount+ email
// and password and tap Sign in. The app stores them (encrypted, on-device),
// the plugin exchanges them for a session cookie at
// POST /apps-api/v2.1/{deviceType}/auth/login.json, and the app saves that
// cookie back into the config. Playback then uses the saved cookie,
// re-signing-in automatically when none is stored.
//
// That is the only input: username + password. The app passes the catalog
// title to resolve() itself, fetched through its keyless TMDB proxy (the
// TMDB key stays on the server), and device/license defaults are internal.
//
// Flow (reverse-engineered from com.cbs.app 17.5.0 and verified live):
//   every request: ?at=<AES-256-CBC(millis|appSecret)> (see atToken below)
//   TMDB id -> app-supplied title
//   -> GET /apps-api/v3.0/{deviceType}/vod/search.json?term=&start=0&rows=40
//      -> terms[] with contentId + season/episode numbers
//   -> POST /apps-api/v3.4/{deviceType}/irdeto-control/session-token.json
//      (TopazSessionRequest) -> streamingUrl for the player.

var PPLUS_BASE = "https://www.paramountplus.com";
var TMDB_BASE = "https://api.themoviedb.org/3";

function cfg(args) {
    var raw = {};
    try { raw = JSON.parse(args.config || "{}"); } catch (e) { raw = {}; }
    return {
        tmdbApiKey: raw.tmdbApiKey || "",
        cookie: raw.cookie || "",
        deviceType: raw.deviceType || "androidphone",
        licenseUrl: raw.licenseUrl || "",
        appVersion: raw.appVersion || "17.5.0",
    };
}

function utf8Bytes(s) {
    var out = [];
    var str = unescape(encodeURIComponent(s));
    for (var i = 0; i < str.length; i++) out.push(str.charCodeAt(i) & 0xff);
    return new Uint8Array(out);
}

// --- Access token (`at`), exactly as the official app builds it --------
// Its OkHttp AccessTokenInterceptor appends ?at=<token> to EVERY apps-api
// request; without it the API rejects the call (empty 400). Token:
//   plaintext = "<current epoch millis>|6cba3247567fb390"  (the app secret)
//   AES-256-CBC/PKCS5 encrypt with the app's hardcoded key + random IV
//   bytes = [0x00, 0x10] + IV + ciphertext, base64, URL-encoded.
var AT_KEY_HEX = "302a6a0d70a7e9b967f91d39fef3e387816e3095925ae4537bce96063311f9c5";
var AT_SECRET = "6cba3247567fb390";
var B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

function hexBytes(hex) {
    var out = [];
    for (var i = 0; i < hex.length; i += 2) out.push(parseInt(hex.slice(i, i + 2), 16));
    return new Uint8Array(out);
}

function b64Encode(bytes) {
    var out = "";
    for (var i = 0; i < bytes.length; i += 3) {
        var a = bytes[i];
        var b = i + 1 < bytes.length ? bytes[i + 1] : 0;
        var c = i + 2 < bytes.length ? bytes[i + 2] : 0;
        out += B64[a >> 2] + B64[((a & 3) << 4) | (b >> 4)];
        out += i + 1 < bytes.length ? B64[((b & 15) << 2) | (c >> 6)] : "=";
        out += i + 2 < bytes.length ? B64[c & 63] : "=";
    }
    return out;
}

function atToken() {
    var iv = __urand(16);
    var plain = utf8Bytes(String(Date.now()) + "|" + AT_SECRET);
    var ct = __uaescbc_seal(hexBytes(AT_KEY_HEX), iv, plain);
    var all = [0, 16];
    for (var i = 0; i < iv.length; i++) all.push(iv[i]);
    for (var k = 0; k < ct.length; k++) all.push(ct[k]);
    return b64Encode(new Uint8Array(all));
}

function withAt(url) {
    if (url.indexOf(PPLUS_BASE) !== 0) return url;
    var sep = url.indexOf("?") >= 0 ? "&" : "?";
    return url + sep + "at=" + encodeURIComponent(atToken());
}

function fetchRaw(url, method, headers, bodyText) {
    var body = bodyText == null ? null : utf8Bytes(bodyText);
    return JSON.parse(__ufetch(withAt(url), method, JSON.stringify(headers || {}), body));
}

// Exact User-Agent the official app sends (its UA interceptor appends
// "<deviceTypeName>/<appVersion>" to the system Dalvik agent string).
var APP_UA = "Dalvik/2.1.0 (Linux; U; Android 17; Pixel 9 Pro XL Build/CP4A.261105.040.A1) androidphone/17.5.0";
function fetchJson(url, headers) {
    var r = fetchRaw(url, "GET", headers, null);
    if (!r.ok) {
        throw new Error("Paramount+ request failed (" + r.status + ") for " +
            url.split("?")[0] + ": " + String(r.text || "").slice(0, 200));
    }
    try {
        return JSON.parse(r.text);
    } catch (e) {
        throw new Error("Paramount+ returned non-JSON for " + url.split("?")[0]);
    }
}

// Extracts a Cookie header value from a login response's Set-Cookie headers.
function cookieFromResponse(r) {
    var headers = r.headers || {};
    var setCookie = "";
    for (var k in headers) {
        if (String(k).toLowerCase() === "set-cookie") setCookie = headers[k];
    }
    if (!setCookie) return "";
    var lines = String(setCookie).split("\n");
    var pairs = [];
    for (var i = 0; i < lines.length; i++) {
        var pair = String(lines[i]).split(";")[0].trim();
        if (pair.indexOf("=") > 0) pairs.push(pair);
    }
    return pairs.join("; ");
}

// Signs in with the config's username/password and returns the session
// details to store: {cookie, licenseUrl?}. Called by the app's Sign in
// button, and automatically by resolve() when no cookie is stored yet.
function doLogin(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    var username = (config && config.username) || "";
    var password = (config && config.password) || "";
    if (!username || !password) {
        throw new Error("Enter your Paramount+ email and password, then Sign in");
    }
    // The endpoint the API gateway actually serves (verified live):
    // form login at /apps-api/v2.1/{deviceType}/auth/login.json. Bad
    // credentials come back as {success:false, errorCode:INVALID_CREDENTIALS}.
    var form = "j_username=" + encodeURIComponent(username) +
        "&j_password=" + encodeURIComponent(password) +
        "&deviceId=" + encodeURIComponent(deviceId());
    var r = fetchRaw(PPLUS_BASE + "/apps-api/v2.1/" + c.deviceType + "/auth/login.json",
        "POST",
        {
            "Content-Type": "application/x-www-form-urlencoded",
            "Accept": "application/json",
            "User-Agent": APP_UA,
        },
        form);
    var j = {};
    try { j = JSON.parse(r.text || "{}"); } catch (e) { j = {}; }
    if (j.success === false) {
        throw new Error("Paramount+ sign-in failed: " + (j.message || j.errorCode || "check email and password"));
    }
    var cookie = cookieFromResponse(r) || j.cookie || j.sessionCookie || "";
    if (!cookie) {
        throw new Error("Paramount+ sign-in failed (" + r.status + "): no session cookie returned");
    }
    return { cookie: cookie };
}

// Plugin-contract login: returns the session details as a JSON string for
// the app to merge into the addon config.
function login(config) {
    return JSON.stringify(doLogin(config || {}));
}

// A cookie for this resolve: the stored one, or a fresh sign-in.
function sessionCookie(c, args) {
    if (c.cookie) return c.cookie;
    if (args && args.config) {
        try {
            var raw = JSON.parse(args.config || "{}");
            if (raw.username && raw.password) return doLogin(raw).cookie || "";
        } catch (e) { /* surfaces via the locked-content error below */ }
    }
    return "";
}

function pplusHeaders(c) {
    var h = { "Accept": "application/json", "User-Agent": APP_UA };
    if (c.cookie) h["Cookie"] = c.cookie;
    return h;
}

// A random device GUID for this session, in the shape the app persists.
function deviceId() {
    var b = __urand(16);
    function hex(n) { return ("0" + n.toString(16)).slice(-2); }
    var s = "";
    for (var i = 0; i < b.length; i++) s += hex(b[i]);
    return s.slice(0, 8) + "-" + s.slice(8, 12) + "-" + s.slice(12, 16) + "-" +
        s.slice(16, 20) + "-" + s.slice(20);
}

function normTitle(s) {
    return String(s || "").toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();
}

function tmdbTitle(c, args) {
    // Preferred: the app passes the catalog title itself, fetched through
    // its keyless TMDB proxy (the TMDB key stays on the server and never
    // reaches this plugin or the device config).
    if (args.title) return args.title;
    // Legacy fallback for a manually configured key.
    if (c.tmdbApiKey) {
        var kind = args.type === "series" ? "tv" : "movie";
        var url = TMDB_BASE + "/" + kind + "/" + args.tmdb +
            "?api_key=" + encodeURIComponent(c.tmdbApiKey);
        var j = fetchJson(url, {});
        var title = j.title || j.name || "";
        if (title) return title;
    }
    throw new Error("UniFlix could not load this title's catalog details; open the title page once and try again");
}

function searchParamount(c, title) {
    // The app's VOD search takes `term` (not `query`) plus start/rows.
    var url = PPLUS_BASE + "/apps-api/v3.0/" + c.deviceType +
        "/vod/search.json?term=" + encodeURIComponent(title) + "&start=0&rows=40";
    return fetchJson(url, pplusHeaders(c));
}

// Verified live shape: {"terms":[{title, parentSeriesName, contentId,
// seasonNumber, episodeNumber, ...}]}. Older/other keys are accepted too.
function candidates(searchJson) {
    var out = [];
    var lists = [searchJson.terms, searchJson.episodes, searchJson.movies,
        searchJson.shows, searchJson.results, searchJson.items];
    for (var i = 0; i < lists.length; i++) {
        var list = lists[i];
        if (!list) continue;
        for (var k = 0; k < list.length; k++) {
            var it = list[k] || {};
            var cid = it.contentId || it.movieContentId || it.episodeContentId || "";
            if (cid) out.push(it);
        }
    }
    return out;
}

function pickContent(c, args, title) {
    var found = candidates(searchParamount(c, title));
    var want = normTitle(title);
    for (var i = 0; i < found.length; i++) {
        var it = found[i];
        var series = normTitle(it.parentSeriesName || it.seriesTitle || it.showTitle || it.title || "");
        if (args.type === "series") {
            if (it.seasonNumber === args.season && it.episodeNumber === args.episode &&
                (series === want || series.indexOf(want) >= 0 || want.indexOf(series) >= 0)) {
                return it;
            }
        } else if (series === want) {
            return it;
        }
    }
    // Series fallback: exact season/episode even if the title spelling differs.
    if (args.type === "series") {
        for (var m = 0; m < found.length; m++) {
            if (found[m].seasonNumber === args.season &&
                found[m].episodeNumber === args.episode) return found[m];
        }
    }
    throw new Error("Paramount+ has no match for '" + title + "'" +
        (args.type === "series" ? " S" + args.season + "E" + args.episode : ""));
}

function firstStreamUrl(j) {
    if (!j) return "";
    if (j.streamingUrl) return j.streamingUrl;
    if (j.url) return j.url;
    var paths = j.stitcherPaths || j.paths || [];
    for (var i = 0; i < paths.length; i++) {
        var p = paths[i] || {};
        if (p.url || p.path || p.streamingUrl) return p.url || p.path || p.streamingUrl;
    }
    return "";
}

// Playback via the Topaz (Irdeto) session service, as in the official app:
// POST /apps-api/v3.4/{deviceType}/irdeto-control/session-token.json with a
// TopazSessionRequest; the response carries streamingUrl + sessionToken.
// Returns {streamUrl, licenseUrl} (licenseUrl may be empty for clear HLS).
function streamingUrl(c, args, contentId) {
    var url = PPLUS_BASE + "/apps-api/v3.4/" + c.deviceType +
        "/irdeto-control/session-token.json";
    var body = JSON.stringify({
        playbackInfoRequest: {
            contentId: contentId,
            platform: c.deviceType,
            version: c.appVersion,
            model: "Pixel 9 Pro XL",
            firmwareVersion: "17",
            drmLevel: ["widevine:L1"],
            videoSupport: ["h264", "h265"],
            audioSupport: ["aac"],
        },
        clientSettings: {
            deviceId: deviceId(),
            userAgent: APP_UA,
            deviceLanguage: "en-US",
            selectedLanguage: "en-US",
            domain: "paramountplus.com",
            clientRegion: "US",
        },
        supplemental: {
            platformType: c.deviceType,
            streamType: "vod",
        },
    });
    var headers = {
        "Content-Type": "application/json",
        "Accept": "application/json",
        "User-Agent": APP_UA,
    };
    if (c.cookie) headers["Cookie"] = c.cookie;
    var r = fetchRaw(url, "POST", headers, body);
    var j = {};
    try { j = JSON.parse(r.text || "{}"); } catch (e) { j = {}; }
    if (j.isLoggedIn === false || j.success === false) {
        throw new Error("Paramount+ playback session failed: " +
            (j.message || j.errors || "sign in again in the addon settings"));
    }
    var stream = j.streamingUrl || firstStreamUrl(j);
    if (!stream) {
        throw new Error("Paramount+ returned no stream URL for content " + contentId +
            ": " + String(r.text || "").slice(0, 200));
    }
    return { streamUrl: stream, licenseUrl: j.url || c.licenseUrl || "" };
}

function resolve(args) {
    var c = cfg(args);
    c.cookie = sessionCookie(c, args);
    var title = tmdbTitle(c, args);
    var item = pickContent(c, args, title);
    if (item.isContentLocked && !c.cookie) {
        throw new Error("This Paramount+ title needs a subscription: set cookie in the plugin settings");
    }
    var contentId = item.contentId || item.movieContentId || item.episodeContentId;
    var playback = streamingUrl(c, args, contentId);
    var headers = {};
    if (c.cookie) headers["Cookie"] = c.cookie;
    var label = item.title || item.videoTitle || item.episodeTitle || title;
    return JSON.stringify({
        streamUrl: playback.streamUrl,
        title: label,
        licenseUrl: playback.licenseUrl,
        headers: headers,
    });
}

function servers() {
    return JSON.stringify(["Paramount+"]);
}

function alternates(args) {
    try {
        var one = JSON.parse(resolve(args));
        return JSON.stringify([one]);
    } catch (e) {
        return "[]";
    }
}
