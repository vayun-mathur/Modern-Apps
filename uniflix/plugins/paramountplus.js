// @uniflix-plugin id=com.vayunmathur.uniflix.paramountplus name="Paramount+" version=1.0.0
//
// Paramount+ for UniFlix. Uses your own Paramount+ session: no credentials
// are stored in this file and nothing is scraped from the official app.
//
// Easiest setup: in the addon's detail screen, type your Paramount+ email
// and password and tap Sign in. The app stores them (encrypted, on-device),
// the plugin exchanges them for a session cookie at
// POST /apps-api/identity/v1/login, and the app saves that cookie (plus any
// licence details the login returns) back into the config. Playback then
// uses the saved cookie, re-signing-in automatically when none is stored.
//
// That is the only input: username + password. The app passes the catalog
// title to resolve() itself, fetched through its keyless TMDB proxy (the
// TMDB key stays on the server), and device/license defaults are internal.
//
// Manual config (per-addon config JSON) still works:
//   { "username": "<Paramount+ email>", "password": "<password>" }
// - username/password (or a cookie) are required for subscription (locked)
//   content. Without them only free/unlocked items can resolve.
// - licenseUrl is optional: set it when a title's stream is a Widevine DASH
//   manifest and you have the licence endpoint for your session. Clear
//   streams need none.
//
// Flow (from the official Android app, com.cbs.app 17.5.0):
//   TMDB id -> title -> GET /apps-api/v3.0/{deviceType}/vod/search.json
//   -> contentId (episodes carry season/episode numbers directly)
//   -> GET /apps-api/v4.0/{deviceType}/streaming-url.json (fallback:
//      GET /apps-api/v2.0/{deviceType}/video/cid/{contentId}.json)
//   -> streamUrl (+ licence fields when configured).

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

function fetchRaw(url, method, headers, bodyText) {
    var body = bodyText == null ? null : utf8Bytes(bodyText);
    return JSON.parse(__ufetch(url, method, JSON.stringify(headers || {}), body));
}

var APP_UA = "Dalvik/2.1.0 (Linux; U; Android 14; Pixel 9 Pro XL) ParamountPlus/17.5.0";
// Session established by platform/start.json for this plugin call.
var SESSION = { jwt: "", cookie: "" };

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
    ensureSession(c);
    var url = PPLUS_BASE + "/apps-api/identity/v1/login";
    var loginHeaders = {
        "Content-Type": "application/json",
        "Accept": "application/json",
        "User-Agent": APP_UA,
    };
    if (SESSION.jwt) loginHeaders["Authorization"] = "Bearer " + SESSION.jwt;
    if (SESSION.cookie) loginHeaders["Cookie"] = SESSION.cookie;
    var r = fetchRaw(url, "POST", loginHeaders,
        JSON.stringify({ email: username, password: password }));
    if (!r.ok) {
        // Legacy form login used by the app as a fallback.
        var form = "j_username=" + encodeURIComponent(username) +
            "&j_password=" + encodeURIComponent(password) +
            "&deviceId=uniflix";
        r = fetchRaw(PPLUS_BASE + "/apps-api/v2.1/" + c.deviceType + "/auth/login.json",
            "POST",
            {
                "Content-Type": "application/x-www-form-urlencoded",
                "Accept": "application/json",
                "User-Agent": APP_UA,
            },
            form);
    }
    var cookie = cookieFromResponse(r);
    if (!cookie) {
        // Some deployments return the session in the JSON body instead.
        try {
            var j = JSON.parse(r.text || "{}");
            cookie = j.cookie || j.sessionCookie || "";
            var out = { cookie: cookie };
            if (j.licenseUrl) out.licenseUrl = j.licenseUrl;
            if (j.licenseAcquisitionUrl) out.licenseUrl = j.licenseAcquisitionUrl;
            if (cookie) return out;
        } catch (e) { /* fall through to the error below */ }
        throw new Error("Paramount+ sign-in failed (" + r.status + "): check email and password");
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
    var cookie = c.cookie || SESSION.cookie;
    if (cookie) h["Cookie"] = cookie;
    if (SESSION.jwt) h["Authorization"] = "Bearer " + SESSION.jwt;
    return h;
}

// Establishes the anonymous app session the official app creates at
// launch (POST platform/start.json -> session {id, jwt} + cookies).
// Every later apps-api call carries that JWT. No-ops once established.
function ensureSession(c) {
    if (SESSION.jwt) return;
    var url = PPLUS_BASE + "/apps-api/v3.1/" + c.deviceType + "/platform/start.json";
    var body = JSON.stringify({
        deviceId: "uniflix",
        deviceMake: "Google",
        deviceModel: "Pixel 9 Pro XL",
        deviceVersion: "14",
        appVersion: c.appVersion,
        deviceTypeIdentifier: c.deviceType,
        drmCapabilities: "widevine",
        isClientDNT: false,
        usPrivacy: "1YNN",
        updateType: "initial",
    });
    var r = fetchRaw(url, "POST",
        { "Content-Type": "application/json", "Accept": "application/json", "User-Agent": APP_UA },
        body);
    if (!r.ok) {
        throw new Error("Paramount+ session start failed (" + r.status + "): " +
            String(r.text || "").slice(0, 200));
    }
    SESSION.cookie = cookieFromResponse(r);
    try {
        var j = JSON.parse(r.text || "{}");
        SESSION.jwt = (j.session && j.session.jwt) || j.jwt || "";
    } catch (e) { SESSION.jwt = ""; }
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
    var url = PPLUS_BASE + "/apps-api/v3.0/" + c.deviceType +
        "/vod/search.json?query=" + encodeURIComponent(title);
    return fetchJson(url, pplusHeaders(c));
}

// Episodes are the reliable shape: each carries contentId plus
// season/episode numbers. Movies may appear under other keys depending on
// the backend version, so accept any list that carries a contentId.
function candidates(searchJson) {
    var out = [];
    var lists = [searchJson.episodes, searchJson.movies, searchJson.shows,
        searchJson.results, searchJson.items];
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
        var series = normTitle(it.seriesTitle || it.showTitle || it.title || "");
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

function streamingUrl(c, args, contentId) {
    var type = args.type === "series" ? "episode" : "movie";
    var url = PPLUS_BASE + "/apps-api/v4.0/" + c.deviceType + "/streaming-url.json" +
        "?appName=ParamountPlus&appVersion=" + encodeURIComponent(c.appVersion) +
        "&contentId=" + encodeURIComponent(contentId) +
        "&contentType=" + type + "&drmLevel=widevine&streamType=vod";
    var direct = "";
    try {
        direct = firstStreamUrl(fetchJson(url, pplusHeaders(c)));
    } catch (e) {
        direct = "";
    }
    if (direct) return direct;
    var cidUrl = PPLUS_BASE + "/apps-api/v2.0/" + c.deviceType +
        "/video/cid/" + encodeURIComponent(contentId) + ".json";
    var fallback = firstStreamUrl(fetchJson(cidUrl, pplusHeaders(c)));
    if (fallback) return fallback;
    throw new Error("Paramount+ returned no stream URL for content " + contentId);
}

function resolve(args) {
    var c = cfg(args);
    ensureSession(c);
    c.cookie = sessionCookie(c, args);
    var title = tmdbTitle(c, args);
    var item = pickContent(c, args, title);
    if (item.isContentLocked && !c.cookie) {
        throw new Error("This Paramount+ title needs a subscription: set cookie in the plugin settings");
    }
    var contentId = item.contentId || item.movieContentId || item.episodeContentId;
    var stream = streamingUrl(c, args, contentId);
    var headers = {};
    if (c.cookie) headers["Cookie"] = c.cookie;
    var label = item.videoTitle || item.episodeTitle || title;
    return JSON.stringify({
        streamUrl: stream,
        title: label,
        licenseUrl: c.licenseUrl,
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
