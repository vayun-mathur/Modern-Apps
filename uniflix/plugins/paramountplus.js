// @uniflix-plugin id=com.vayunmathur.uniflix.paramountplus name="Paramount+" version=1.6.8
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
//   -> GET /apps-api/v3.0/{deviceType}/contentsearch/search.json?term=
//      -> show_id / movie_content_id; episodes via the show's Episodes
//         section (menu -> videos/config -> videos/section?begin=&rows=,
//         paged to the section's itemCount)
//   -> POST /apps-api/v3.4/{deviceType}/irdeto-control/session-token.json
//      (TopazSessionRequest) -> streamingUrl for the player.

var PPLUS_BASE = "https://www.paramountplus.com";

function cfg(args) {
    var raw = {};
    try { raw = JSON.parse(args.config || "{}"); } catch (e) { raw = {}; }
    if (!isObj(raw)) raw = {};
    // String-only, like the other maintained plugins' cfg(): a
    // non-string config value (number, bool, object) is absent, never
    // coerced into a Cookie header, a URL path segment, or a credential.
    function s(v) { return typeof v === "string" ? v : ""; }
    return {
        username: s(raw.username),
        password: s(raw.password),
        cookie: s(raw.cookie),
        deviceId: s(raw.deviceId),
        deviceType: s(raw.deviceType) || "androidphone",
        licenseUrl: s(raw.licenseUrl),
        appVersion: s(raw.appVersion) || "17.5.0",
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

// User-Agent in the official app's shape: its UA interceptor appends
// "<deviceType>/<appVersion>" to the system Dalvik agent string.
function ua(c) {
    return "Dalvik/2.1.0 (Linux; U; Android 17; Pixel 9 Pro XL Build/CP4A.261105.040.A1) " +
        c.deviceType + "/" + c.appVersion;
}
function isObj(v) { return v !== null && typeof v === "object" && !(v instanceof Array); }
function isArr(v) { return v instanceof Array; }
function strField(v) {
    if (typeof v === "string") return v;
    if (typeof v === "number" && isFinite(v)) return String(v);
    return "";
}
function parseBodyObject(text) {
    var parsed = null;
    try { parsed = JSON.parse(text || "{}"); } catch (e) { parsed = null; }
    return isObj(parsed) ? parsed : null;
}
function fetchJson(url, headers) {
    var r = fetchRaw(url, "GET", headers, null);
    var path = url.split("?")[0];
    if (!r || typeof r !== "object") {
        throw new Error("Paramount+ request for " + path + " returned no response object");
    }
    if (!r.ok) {
        throw new Error("Paramount+ request failed (" + r.status + ") for " +
            path + ": " + String(r.text || "").slice(0, 200));
    }
    var parsed = null;
    try { parsed = JSON.parse(r.text); } catch (e) {
        throw new Error("Paramount+ returned non-JSON for " + path + ": " + String(r.text || "").slice(0, 200));
    }
    if (!isObj(parsed)) {
        throw new Error("Paramount+ returned malformed JSON for " + path +
            ": expected an object, got " + (parsed === null ? "null" : typeof parsed) +
            ": " + String(r.text || "").slice(0, 200));
    }
    return parsed;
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
// details to store: {cookie, deviceId}. Called by the app's Sign in
// button, and automatically by resolve() when no cookie is stored yet.
function doLogin(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    var username = c.username;
    var password = c.password;
    if (!username || !password) {
        throw new Error("Enter your Paramount+ email and password, then Sign in");
    }
    // The endpoint the API gateway actually serves (verified live):
    // form login at /apps-api/v2.1/{deviceType}/auth/login.json. Bad
    // credentials come back as {success:false, errorCode:INVALID_CREDENTIALS}.
    var devId = c.deviceId || deviceId();
    var form = "j_username=" + encodeURIComponent(username) +
        "&j_password=" + encodeURIComponent(password) +
        "&deviceId=" + encodeURIComponent(devId);
    var r = fetchRaw(PPLUS_BASE + "/apps-api/v2.1/" + c.deviceType + "/auth/login.json",
        "POST",
        {
            "Content-Type": "application/x-www-form-urlencoded",
            "Accept": "application/json",
            "Cache-Control": "max-age=0",
            "User-Agent": ua(c),
        },
        form);
    var j = parseBodyObject(r && r.text) || {};
    if (!r || !r.ok) {
        // A transport/HTML failure carries no usable wire fields; surface it
        // verbatim instead of degrading to "no session cookie returned".
        throw new Error("Paramount+ sign-in failed (" + (r ? r.status : "no response") +
            ") for /apps-api/v2.1/" + c.deviceType + "/auth/login.json: " +
            String((r && r.text) || "").slice(0, 200));
    }
    if (j.success === false) {
        // Wire shape is {success, maxLoginAttempts, errorCode} only (no message).
        if (j.maxLoginAttempts === true) {
            throw new Error("Paramount+ sign-in failed: too many login attempts, try again later" +
                (j.errorCode ? " (" + j.errorCode + ")" : ""));
        }
        // Name the failure in words, not only the server's token: a bad
        // password must read as invalid credentials end-to-end while
        // keeping the verbatim errorCode for diagnosis.
        var code = strField(j.errorCode);
        if (!code) {
            throw new Error("Paramount+ sign-in failed: invalid credentials, check email and password");
        }
        if (code.toUpperCase().indexOf("CREDENTIAL") >= 0) {
            throw new Error("Paramount+ sign-in failed: invalid credentials (" + code + ")");
        }
        throw new Error("Paramount+ sign-in failed: " + code);
    }
    // The login body carries no cookie on the wire ({success,
    // maxLoginAttempts, errorCode} only); the session arrives solely as
    // Set-Cookie response headers. The official API client persists
    // them with JavaNetCookieJar over a CookieManager(ACCEPT_ALL,
    // CookieStore) (rp4 cases 33/42 in classes.dex), i.e. it keeps
    // every Set-Cookie pair with no name whitelist — collecting all
    // pairs here matches; the real cookie names remain knowable only
    // from an actual sign-in response.
    var cookie = cookieFromResponse(r);
    if (!cookie) {
        throw new Error("Paramount+ sign-in failed (" + r.status + "): no session cookie returned (headers: " + Object.keys(r.headers || {}).join(",") + ", body: " + String(r.text || "").slice(0, 200) + ")");
    }
    return { cookie: cookie, deviceId: devId };
}

// Plugin-contract login: returns the session details as a JSON string for
// the app to merge into the addon config.
function login(config) {
    return JSON.stringify(doLogin(config || {}));
}

// Ensures c has a cookie for this resolve: the stored one, or a fresh
// sign-in. Returns true when the cookie was minted by that sign-in (a
// just-minted cookie cannot be "expired", so callers must not re-sign-in
// on its behalf). The sign-in's deviceId is kept on c so the login and
// the playback session present the same device.
function ensureSession(c) {
    if (c.cookie) return false;
    if (!c.username || !c.password) return false;
    // A failed lazy sign-in surfaces its own server error verbatim
    // (e.g. INVALID_CREDENTIALS), like login() and the other plugins'
    // ensureSession: masking it here would degrade the resolve to a
    // generic Topaz auth failure and lose the actionable code.
    var previousCookie = c.cookie;
    var session = doLogin({ username: c.username, password: c.password,
        deviceType: c.deviceType, appVersion: c.appVersion, deviceId: c.deviceId });
    c.cookie = session.cookie || "";
    if (session.deviceId) c.deviceId = session.deviceId;
    // Persist at mint time, not only via the caller's final session
    // return: any post-login throw (search, episode scan, Topaz)
    // would otherwise lose both the fresh cookie and its minted
    // deviceId, and the next resolve would mint a different device.
    // saveSession carries the cookie (changed vs previousCookie)
    // plus the deviceId through __usaveconfig where the host
    // supports it, with its blank/unchanged guards.
    if (c.cookie) saveSession(c, previousCookie);
    return !!c.cookie;
}

function pplusHeaders(c) {
    var h = { "Accept": "application/json", "User-Agent": ua(c) };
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

function catalogTitle(args) {
    // The app passes the catalog title itself, fetched through its keyless
    // TMDB proxy (the TMDB key stays on the server and never reaches this
    // plugin or the device config). Like the other maintained plugins,
    // this plugin never takes a TMDB key of its own.
    if (args && args.title) return args.title;
    throw new Error("UniFlix could not load this title's catalog details; open the title page once and try again");
}

function searchParamount(c, title) {
    // The official template is /apps-api/{apiVersion}/{deviceType}{content}/
    // contentsearch/search.json. {content} is "/content" only for the
    // Pluto brand (sp4.D3: bf7.a.b() is `this == PLUTO`; this app selects
    // paramountPlus, so it is always ""); the empty form is proven both
    // there and live (empty -> 200, "/content" -> 404, 2026-12-06 anon).
    // The app's content search (verified live): returns shows and movies,
    // NOT episodes. Keys are snake_case on the wire.
    // -> {"terms":[{term_type:"show", show_id, title} |
    //               {term_type:"movie", movie_content_id, title}]}
    var url = PPLUS_BASE + "/apps-api/v3.0/" + c.deviceType +
        "/contentsearch/search.json?term=" + encodeURIComponent(title);
    return fetchJson(url, pplusHeaders(c));
}

function yearFromAny(v) {
    if (typeof v === "number" && isFinite(v)) {
        if (v >= 1900 && v <= 2099) return Math.floor(v);
        // Epoch millis (may be negative for pre-1970 premieres).
        var y = new Date(v).getUTCFullYear();
        return y >= 1900 && y <= 2099 ? y : 0;
    }
    if (typeof v === "string") {
        var m = v.match(/(19|20)[0-9]{2}/);
        return m ? parseInt(m[0], 10) : 0;
    }
    return 0;
}
function yearInObject(obj, keys) {
    if (!isObj(obj)) return 0;
    for (var i = 0; i < keys.length; i++) {
        var y = yearFromAny(obj[keys[i]]);
        if (y) return y;
    }
    return 0;
}
function baseTitleNorm(raw) {
    var cut = String(raw || "").split(":")[0];
    return normTitle(cut);
}
// Title matches among content-search terms of the wanted kind
// ("show" for series, "movie" for movies), ranked: exact matches
// outrank subtitle/base variants ("Space Show: The Movie" for
// "Space Show"), which outrank substrings; ties keep server order.
// No year ranking happens here: the verified search DTO (f74) has
// no year/date key at all, so a search term's year is unknowable.
function termCandidates(terms, title, kind) {
    var want = normTitle(title);
    if (!want || !isArr(terms)) return [];
    var wantBase = baseTitleNorm(title);
    var out = [];
    for (var i = 0; i < terms.length; i++) {
        var it = isObj(terms[i]) ? terms[i] : {};
        if (strField(it.term_type || it.termType) !== kind) continue;
        var name = normTitle(it.title || "");
        if (!name) continue;
        var category = -1;
        if (name === want) category = 0;
        else if (baseTitleNorm(it.title) === want || name === wantBase) category = 1;
        else if (name.length >= 3 && (name.indexOf(want) >= 0 || want.indexOf(name) >= 0)) category = 2;
        if (category < 0) continue;
        out.push({ term: it, category: category, lenDiff: Math.abs(name.length - want.length), index: i });
    }
    out.sort(function (a, b) {
        return a.category - b.category || a.lenDiff - b.lenDiff || a.index - b.index;
    });
    return out;
}
function candidateId(term, kind) {
    if (kind === "show") {
        return strField(term.show_id !== undefined && term.show_id !== null ? term.show_id : term.showId);
    }
    return strField(term.movie_content_id !== undefined && term.movie_content_id !== null ?
        term.movie_content_id : term.movieContentId);
}
// Per-candidate year, fetched only when a title/year decision needs
// it. Strictly the official DTO keys, nothing invented: shows read
// only showPremiereDateStr from GET
// /apps-api/v3.0/{deviceType}/shows/{showId}.json ->
// show.results[0] (ShowNetworkResponse, m0k; live anonymous probe
// 2026-12-09: "1966-09-08 00:50:00" for the original series);
// movies read only originalReleaseYear/airDate from the
// VideoDataDto (ovn) reached via GET
// /apps-api/v2.0/{deviceType}/video/cid/{contentId}.json ->
// itemList[0], with the /movies/{id}.json movieContent/
// trailerContent VideoDataDtos as the same-key fallback. No year
// is ever parsed out of title text, and the movie detail's
// firstAvailableDate (availability, not release) is never used.
// Any failure/absent field yields 0 (year unobtainable).
function candidateYear(c, term, kind) {
    var id = candidateId(term, kind);
    if (!id) return 0;
    try {
        if (kind === "show") {
            var j = fetchJson(PPLUS_BASE + "/apps-api/v3.0/" + c.deviceType +
                "/shows/" + encodeURIComponent(id) + ".json", pplusHeaders(c));
            var results = isObj(j.show) && isArr(j.show.results) ? j.show.results : [];
            return yearInObject(results[0], ["showPremiereDateStr"]);
        }
        var fromVideo = 0;
        try {
            var v = fetchJson(PPLUS_BASE + "/apps-api/v2.0/" + c.deviceType +
                "/video/cid/" + encodeURIComponent(id) + ".json", pplusHeaders(c));
            var items = isArr(v.itemList) ? v.itemList : [];
            fromVideo = yearInObject(items[0], ["originalReleaseYear", "airDate"]);
        } catch (e) {
            // Fall through: a failed video/cid fetch must not
            // skip the movie-detail fallback below.
            fromVideo = 0;
        }
        if (fromVideo) return fromVideo;
        var d = fetchJson(PPLUS_BASE + "/apps-api/v3.0/" + c.deviceType +
            "/movies/" + encodeURIComponent(id) + ".json", pplusHeaders(c));
        var movie = isObj(d.movie) ? d.movie : {};
        return yearInObject(movie.movieContent, ["originalReleaseYear", "airDate"]) ||
            yearInObject(movie.trailerContent, ["originalReleaseYear", "airDate"]);
    } catch (e) {
        return 0;
    }
}
function describeCandidates(list, kind) {
    var parts = [];
    for (var i = 0; i < list.length; i++) {
        parts.push("'" + strField(list[i].term.title) + "' (" + kind + " id " +
            (candidateId(list[i].term, kind) || "?") + ", year " +
            (list[i].fetchedYear ? list[i].fetchedYear : "unknown") + ")");
    }
    return parts.join(", ");
}

// A section item is a playable episode only when it is a full
// episode: VideoDataDto (ovn) carries fullEpisode plus status /
// mediaType. Live items read fullEpisode:true, status:"PREMIUM"
// (an entitlement tier, not eligibility), mediaType:"Full
// Episode". Absent fields stay eligible (older replies omit
// them); an explicit non-full marker never is.
function episodeEligible(it) {
    if (it.fullEpisode === false) return false;
    var status = strField(it.status).toUpperCase();
    if (status === "CLIP" || status === "TRAILER" || status === "PREVIEW" ||
        status === "TEASER" || status === "BONUS" || status === "EXTRA") return false;
    var mediaType = strField(it.mediaType).toLowerCase();
    if (mediaType && mediaType.indexOf("full episode") < 0 &&
        (mediaType.indexOf("clip") >= 0 || mediaType.indexOf("trailer") >= 0 ||
         mediaType.indexOf("preview") >= 0 || mediaType.indexOf("teaser") >= 0 ||
         mediaType.indexOf("bonus") >= 0 || mediaType.indexOf("extra") >= 0)) return false;
    return true;
}

// Episode contentId for showId/season/episode via the show's Episodes
// section: menu -> videoConfigUniqueName -> section ids -> section items.
function episodeContentId(c, showId, season, episode) {
    var menu = fetchJson(PPLUS_BASE + "/apps-api/v3.0/" + c.deviceType +
        "/shows/" + showId + "/menu.json", pplusHeaders(c));
    var uniqueName = "";
    var fallbackName = "";
    var menuTitles = [];
    if (!isArr(menu.showMenu)) {
        throw new Error("Paramount+ show menu for show " + showId +
            " has no showMenu list (keys: " + Object.keys(menu).join(",") + ")");
    }
    var menus = menu.showMenu;
    for (var i = 0; i < menus.length && !uniqueName; i++) {
        var links = isObj(menus[i]) && isArr(menus[i].links) ? menus[i].links : [];
        for (var k = 0; k < links.length; k++) {
            if (!isObj(links[k])) continue;
            if (links[k].title) menuTitles.push(String(links[k].title));
            if (!links[k].videoConfigUniqueName) continue;
            if (!fallbackName) fallbackName = links[k].videoConfigUniqueName;
            if (links[k].title === "Episodes") {
                uniqueName = links[k].videoConfigUniqueName;
                break;
            }
        }
    }
    if (!uniqueName) uniqueName = fallbackName;
    if (!uniqueName) {
        throw new Error("Paramount+ show menu has no Episodes section for show " + showId + " (links: " + menuTitles.join(", ") + ")");
    }
    var config = fetchJson(PPLUS_BASE + "/apps-api/v2.0/" + c.deviceType +
        "/shows/" + showId + "/videos/config/" + uniqueName + ".json", pplusHeaders(c));
    var sectionIds = isArr(config.sectionIds) ? config.sectionIds.filter(function (v) {
        return v !== null && v !== undefined && String(v) !== "";
    }) : [];
    if (!sectionIds.length && isArr(config.results) && isObj(config.results[0]) &&
        config.results[0].id !== null && config.results[0].id !== undefined) {
        sectionIds = [config.results[0].id];
    }
    if (!sectionIds.length) {
        throw new Error("Paramount+ episode config for show " + showId +
            " (" + uniqueName + ") has no sectionIds (keys: " +
            Object.keys(config).join(",") + ", results: " +
            (isArr(config.results) ? config.results.length : "absent") + ")");
    }
    // The official app filters the section by season (seasonNum +
    // params=seasonNum=...) and pages with begin/rows=100 (halves the
    // section pages a long season needs versus rows=50); keep the client-side
    // season/episode check as a guard in case the server ignores the filter.
    // Paging budget, sized for the host's 30s engine limit: the fixed
    // steps of a resolve cost ~6 requests, so 30 section pages (100
    // rows each, at most 15 pages in any one section and 20 sections)
    // leaves ample headroom while making a lying itemCount, a server
    // that ignores begin, or a many-section show terminate with a
    // diagnostic instead of looping until the engine is killed.
    var MAX_SECTION_PAGES = 30;
    var MAX_PAGES_PER_SECTION = 15;
    var MAX_SECTIONS = 20;
    var pagesScanned = 0;
    var ineligibleMatch = null;
    function ineligibleError() {
        return new Error("Paramount+ episode S" + season + "E" + episode + " for show " +
            showId + " matched only a non-full-episode item '" +
            strField(ineligibleMatch.title) + "' (contentId=" +
            strField(ineligibleMatch.contentId) + ", fullEpisode=" +
            ineligibleMatch.fullEpisode + ", status=" +
            strField(ineligibleMatch.status) + ", mediaType=" +
            strField(ineligibleMatch.mediaType) +
            "); no playable full episode with those numbers exists in the scanned sections");
    }
    var sectionsToScan = Math.min(sectionIds.length, MAX_SECTIONS);
    for (var s = 0; s < sectionsToScan; s++) {
        var begin = 0;
        var total = -1;
        var pagesInSection = 0;
        while (total < 0 || begin < total) {
            if (pagesScanned >= MAX_SECTION_PAGES || pagesInSection >= MAX_PAGES_PER_SECTION) {
                // A pending only-ineligible match is the actionable
                // diagnosis; the budget must not mask it.
                if (ineligibleMatch) throw ineligibleError();
                throw new Error("Paramount+ episode scan exceeded its paging budget for show " +
                    showId + " S" + season + "E" + episode + " (pages: " + pagesScanned +
                    ", sections scanned: " + s + " of " + sectionIds.length +
                    ", section " + sectionIds[s] + " itemCount: " + total +
                    ", begin: " + begin + "); the server may be ignoring the season filter");
            }
            pagesScanned++;
            pagesInSection++;
            var section = fetchJson(PPLUS_BASE + "/apps-api/v2.0/" + c.deviceType +
                "/videos/section/" + sectionIds[s] + ".json?begin=" + begin +
                "&rows=100&seasonNum=" + season + "&params=" +
                encodeURIComponent("seasonNum=" + season), pplusHeaders(c));
            var sItems = isObj(section.sectionItems) ? section.sectionItems : {};
            if (!isArr(sItems.itemList)) {
                throw new Error("Paramount+ episode section " + sectionIds[s] +
                    " for show " + showId + " has no itemList (keys: " +
                    Object.keys(section).join(",") + ", sectionItems keys: " +
                    Object.keys(sItems).join(",") + ")");
            }
            var items = sItems.itemList;
            if (total < 0) {
                var parsedTotal = parseInt(sItems.itemCount, 10);
                total = isFinite(parsedTotal) && parsedTotal >= 0 ? parsedTotal : items.length;
            }
            for (var m = 0; m < items.length; m++) {
                var it = isObj(items[m]) ? items[m] : {};
                var cid = strField(it.contentId);
                if (parseInt(it.seasonNum, 10) === season &&
                    parseInt(it.episodeNum, 10) === episode && cid) {
                    if (episodeEligible(it)) {
                        return { contentId: cid, title: strField(it.title) };
                    }
                    // Numerically right but not a playable full
                    // episode: keep scanning for an eligible match,
                    // and remember this one to name if none exists.
                    if (!ineligibleMatch) ineligibleMatch = it;
                }
            }
            if (!items.length) break;
            begin += items.length;
        }
    }
    if (sectionIds.length > sectionsToScan) {
        if (ineligibleMatch) throw ineligibleError();
        throw new Error("Paramount+ episode scan exceeded its section budget for show " +
            showId + " S" + season + "E" + episode + " (sections: " + sectionIds.length +
            ", scanned: " + sectionsToScan + ", pages: " + pagesScanned + ")");
    }
    if (ineligibleMatch) throw ineligibleError();
    return null;
}

function pickContent(c, args, title) {
    var search = searchParamount(c, title);
    if (!isArr(search.terms)) {
        throw new Error("Paramount+ search for '" + title + "' returned no terms list (keys: " +
            Object.keys(search).join(",") + ", success=" + search.success + ")");
    }
    var terms = search.terms;
    var kind = args.type === "series" ? "show" : "movie";
    var candidates = termCandidates(terms, title, kind);
    // Only the best title tier competes: an exact match is never
    // ambiguous with a mere substring hit (unchanged behaviour).
    var pool = candidates.length ? candidates.filter(function (cand) {
        return cand.category === candidates[0].category;
    }) : [];
    var wantYear = parseInt(args.year, 10) || 0;
    var chosen = pool.length ? pool[0] : null;
    if (wantYear && pool.length > 1) {
        // Search terms carry no year, so fetch each candidate's year
        // and prefer the exact-year one. Rivals that stay
        // indistinguishable (same year, or no year obtainable, or no
        // exact-year rival at all) are named, never played at random:
        // silently playing a remake is worse than failing loudly.
        for (var y = 0; y < pool.length; y++) pool[y].fetchedYear = candidateYear(c, pool[y].term, kind);
        var exact = pool.filter(function (cand) { return cand.fetchedYear === wantYear; });
        if (exact.length === 1) {
            chosen = exact[0];
        } else {
            var rivals = exact.length > 1 ? exact : pool;
            throw new Error("Paramount+ ambiguous title match for '" + title +
                "' (" + wantYear + "): " + rivals.length + " " + kind +
                " candidates are indistinguishable: " + describeCandidates(rivals, kind) +
                "; refusing to play one at random");
        }
    }
    if (args.type === "series") {
        var showId = chosen ? candidateId(chosen.term, "show") : "";
        if (!showId) {
            throw new Error("Paramount+ has no show match for '" + title + "' (terms: " + terms.length + ")");
        }
        var ep = episodeContentId(c, showId, args.season, args.episode);
        if (!ep) {
            throw new Error("Paramount+ has no match for '" + title + "'" +
                " S" + args.season + "E" + args.episode);
        }
        return ep;
    }
    var movieId = chosen ? candidateId(chosen.term, "movie") : "";
    if (!movieId) {
        throw new Error("Paramount+ has no match for '" + title + "' (terms: " + terms.length + ")");
    }
    return { contentId: movieId, title: strField(chosen.term.title) || title };
}

// The app learns its public IP from /apps/user/ip.json and sends it as
// clientSettings.ipAddress; without it Topaz replies invalidIp. The live
// reply also carries region, sent as clientRegion when present; both
// fields are omitted, never fabricated, when the lookup fails/absent.
function clientIp(c) {
    try {
        var j = fetchJson(PPLUS_BASE + "/apps/user/ip.json", pplusHeaders(c));
        // Live reply (anon probe 2026-12-06) is {success, ip, region};
        // the app's DTO only models {success, ip} and drops the rest.
        return { ip: strField(j.ip), region: strField(j.region) };
    } catch (e) {
        return { ip: "", region: "" };
    }
}

// Topaz POST is version-coupled to v3.4: the phone app's jb6 version
// (v3.1 default, v3.2 Millstone flag, v3.3 CMAF flag) belongs to the
// separate GET session-token flow (hb6.c, checked in c9l.i), not this
// POST (hb6.b). Live anon probe 2026-12-06: POST v3.1-v3.3 -> 500
// "Request method 'POST' not supported", POST v3.4 -> 200 auth error;
// GET v3.1 -> 200 auth error, GET v3.4 -> 500. Keep POST on v3.4.
var TOPAZ_VERSION = "v3.4";

function b64DecodeBytes(str) {
    var clean = String(str).replace(/[^A-Za-z0-9+/=]/g, "");
    var out = [];
    var acc = 0;
    var bits = 0;
    for (var i = 0; i < clean.length; i++) {
        var ch = clean[i];
        if (ch === "=") break;
        var v = B64.indexOf(ch);
        if (v < 0) continue;
        acc = (acc << 6) | v;
        bits += 6;
        if (bits >= 8) { bits -= 8; out.push((acc >> bits) & 0xff); }
    }
    return new Uint8Array(out);
}

// The device's real Widevine level from the host CDM bridge, as Max
// reads it: the host-reported level verbatim when present, and a
// bridge failure/absence yields "" (drmLevel omitted) rather than
// a fabricated or coerced level.
function widevineLevel() {
    try {
        if (typeof __udrm_widevine_keyrequest !== "function") return "";
        var wv = JSON.parse(__udrm_widevine_keyrequest());
        var level = wv.securityLevel ? String(wv.securityLevel) : "";
        try {
            if (typeof __uwv_close === "function" && wv.sessionId) {
                __uwv_close(b64DecodeBytes(wv.sessionId));
            }
        } catch (e) { /* close is best-effort */ }
        return level;
    } catch (e) {
        return "";
    }
}

// Playback via the Topaz (Irdeto) session service, as in the official app:
// POST /apps-api/v3.4/{deviceType}/irdeto-control/session-token.json with a
// TopazSessionRequest; the response carries streamingUrl, the Widevine
// licence url, and a session token sent as Bearer auth for licence (and
// stream) requests. Returns {streamUrl, licenseUrl, licenseHeaders, headers}.
function streamingUrl(c, contentId, canRelogin) {
    // The app chooses session-token vs anonymous-session-token by its
    // login-state flag (hb6: POST session-token.json vs POST
    // anonymous-session-token.json, chosen in c9l.f, never retried across
    // verbs): with a session cookie it calls the session endpoint, with
    // no cookie it calls the anonymous endpoint, which is how free/clear
    // titles play without an account. Mirror that choice here; after a
    // re-login the retry recomputes it and lands on the session endpoint.
    function topazUrl() {
        return PPLUS_BASE + "/apps-api/" + TOPAZ_VERSION + "/" + c.deviceType +
            "/irdeto-control/" + (c.cookie ? "session-token.json" : "anonymous-session-token.json");
    }
    var url = topazUrl();
    // One deviceId for the whole resolve: the sign-in and the playback
    // session must present the same device, so pin it before either call
    // (a fresh random id per call made a just-minted cookie look foreign).
    // A minted id is persisted at mint time, so it stays stable across
    // resolves even when this playback attempt then throws.
    if (!c.deviceId) {
        var previousDeviceId = c.deviceId;
        c.deviceId = deviceId();
        saveMintedDeviceId(c, previousDeviceId);
    }
    // The IP lookup is one fetch per buildBody(); a Topaz retry rebuilds
    // the body, so cache the lookup for this streamingUrl() call.
    var cachedIp = null;
    function ipOnce() { if (!cachedIp) cachedIp = clientIp(c); return cachedIp; }
    // No drmLevel cache: buildBody() runs per Topaz attempt (the
    // re-login retry rebuilds it), and each attempt reports the
    // CDM level freshly rather than reusing the first attempt's.
    function buildBody() {
        // Body shape recovered from the official serializers + the
        // jadx-skipped c9l.f construction (dexdump, 561 insns, classes3.dex):
        // PlaybackInfoRequest.platform is the Conviva app name
        // ("PP_AndroidApp" for US Paramount+, f2o/xlg.D), version is
        // "<platform> <appVersion>" (ik3.f), model/firmwareVersion are
        // Build.MODEL / Build.VERSION.RELEASE, drm is the part of
        // AviaDeviceCapabilities' "widevine:<level>" before the colon and
        // drmLevel the part after it (tpe.w + ram), videoSupport/
        // audioSupport are null (omitted), download/debug are false.
        // ClientSettings.userAgent is ik3.h, not the HTTP Dalvik agent:
        // "<app label>/<appVersion> (com.cbs.app; build:420001043;
        // Android SDK <sdk>; mobile; <model>)" (app label "Paramount+"
        // from @string/app_name_release in base.apk). Its domain is null
        // (omitted), and deviceId there is an advertising-id-shaped GUID,
        // which our random GUID matches in shape. Supplemental's
        // platformType is ik3.g ("mobile"/"tablet"/"tv"->"ctv"), bundle
        // is "com.cbs.ott" (ram), and streamType is null (omitted).
        var clientSettings = {
            deviceId: c.deviceId,
            userAgent: "Paramount+/" + c.appVersion +
                " (com.cbs.app; build:420001043; Android SDK 37; mobile; Pixel 9 Pro XL)",
            deviceLanguage: "en-US",
            selectedLanguage: "en-US",
        };
        // ipAddress is optional on the wire; an empty string is not the
        // same as absent and can read as an invalid IP, so omit it when
        // the IP lookup failed instead of sending "".
        var ipInfo = ipOnce();
        if (ipInfo.ip) clientSettings.ipAddress = ipInfo.ip;
        if (ipInfo.region) clientSettings.clientRegion = ipInfo.region;
        // Every other ClientSettings field (t83: vguid, subsession,
        // session, build, imsUserId, referer, the GDPR/GPP/usPrivacy
        // strings, atts, lat, ...) and the request's mopsData map are
        // optional and filled in the app from a started platform
        // session + profile/privacy state (yam/zam/vam in c9l.f, from
        // c2o/xin). This plugin has none of that state, and the fields
        // are omitted rather than fabricated: the gateway reaches its
        // auth check without them (anon probe 2026-12-06, same `at`:
        // Topaz v3.4 -> 200 isLoggedIn:false). The app's own session
        // bootstrap, POST /apps-api/v3.1/{deviceType}/platform/
        // start.json (StartApi, StartRequestParams/StartNetworkResponse
        // {deviceId, session{id,jwt}, refreshInSec, location}), is NOT
        // called here: on this plugin's host it is not served at all
        // (anon probe 2026-12-06: start.json -> 404 for androidphone/
        // android/androidtv, while search/login/Topaz on the same host
        // answer), so the app must reach it on a different apiHost and
        // a call from here would only add a guaranteed-404 request.
        // Cookie-only playback is the flow verified live.
        var playbackInfo = {
            contentId: contentId,
            platform: "PP_AndroidApp",
            version: "PP_AndroidApp " + c.appVersion,
            model: "Pixel 9 Pro XL",
            firmwareVersion: "17",
            drm: "widevine",
            download: false,
            debug: false,
            // packageCode/addOns/aBTestId omitted: packageCode and
            // addOns are the account's plan/add-on state (zam, from
            // xin), aBTestId is null in c9l.f.
        };
        // drmLevel is the CDM's real level (see widevineLevel):
        // omitted when the host bridge cannot report one.
        var level = widevineLevel();
        if (level) playbackInfo.drmLevel = [level];
        return JSON.stringify({
            playbackInfoRequest: playbackInfo,
            clientSettings: clientSettings,
            supplemental: {
                bundle: "com.cbs.ott",
                // The app's standalone, non-kids values (ygl order in
                // c9l.f): coppa is oam.isCoppa as "1"/"0", the three
                // continuousPlay* flags and endCard are the content's
                // isContinuousPlay (c2o.l(), contPlayState) as "1"/"0"
                // and "true"/"false". A fresh single-title resolve is
                // neither kids nor continuous-play, so "0"/"false" is
                // what the app itself sends for it. recommended
                // (related-show ids) and callSignId (live call sign)
                // stay omitted: no such state exists for this resolve.
                coppa: "0",
                continuousPlay: "0",
                continuousPlaySession: "0",
                continuousPlayPreroll: "0",
                endCard: "false",
                platformType: "mobile",
            },
        });
    }
    var headers = {
        "Content-Type": "application/json",
        "Accept": "application/json",
        "User-Agent": ua(c),
    };
    if (c.cookie) headers["Cookie"] = c.cookie;
    var r = fetchRaw(url, "POST", headers, buildBody());
    if (!r || typeof r !== "object") {
        throw new Error("Paramount+ playback session failed: Topaz returned no response object for content " + contentId);
    }
    var j = parseBodyObject(r.text) || {};
    // Wire reply (official serializer, sam.<clinit> in classes3.dex):
    // exactly {success, ls_session, url, streamingUrl, daiParams,
    // rulesMatched, ruleIds, invalidIp, isInVPN, message,
    // freewheelParams, pauseAds, clid3, documentId} — no
    // preroll/postroll fields at all. prerollStreamingUrls/
    // postrollStreamingUrls exist only on the separate GET flow's
    // DrmSessionNetworkResponse (ac6), where c9l.i keeps them apart
    // from streamingUrl; a preroll is an ad, not the content, so it
    // must never be returned as the stream. Only these wire spellings
    // are read; Kotlin property names are not a gateway variant.
    // pauseAds/clid3 are AdSlot{url} and, with documentId +
    // freewheelParams, form the player's TopazAdConfiguration (nam in
    // c9l.f): pause-ad and CLID3 linear-tracking URLs, not playable
    // content or a licence — ignored here except in diagnostics.
    // daiParams {daiCmsId, dai-excl, dai-aor, dai-sr} (aq4) likewise
    // never rewrites streamingUrl in the app: c9l.f carries it as
    // zp4 into the player, which sets it as DAI ad parameters /
    // analytics on an already-chosen URI (zgi, MediaDataHolder.l).
    // The stitcher service is a different, unrelated endpoint —
    // GET /apps-api/v4.0/{deviceType}/streaming-url.json (v8l) ->
    // StitcherStreamingUrlDto{isSuccess, stitcherPaths[{type,path}]},
    // joined to a config-supplied stitcher base (pref_stitcher_base_
    // url, c9l.j/p) — it takes no daiParams and does not post-process
    // a Topaz reply; on this host it 404s anonymously (2026-12-06),
    // as does platform/start above. streamingUrl below is final.
    // The official app does NOT fall back POST->GET on failure: c9l.e
    // (GET) and c9l.f (POST) are separate entry points chosen upfront
    // by the isTopazVodEnabled flag (jb6.c), and inside POST it chooses
    // session-token vs anonymous-session-token by a login-state flag,
    // never by retrying the other verb. So no GET fallback here either.
    function streamOf(o) {
        return strField(o.streamingUrl);
    }
    function invalidIpOf(o) { return o.invalidIp === true; }
    function rulesMatchedOf(o) {
        return typeof o.rulesMatched === "boolean" ? o.rulesMatched : undefined;
    }
    // Only an auth-shaped failure of a stored cookie (success:false
    // with no geo/rule flags) can mean the cookie expired: re-sign-in
    // once and retry with a rebuilt body. Geo/rule failures and
    // failures of a cookie minted seconds ago in this same resolve are
    // not fixed by signing in again, and a spare sign-in only burns
    // the account's login attempts.
    var failed = j.success === false || !streamOf(j);
    // A near-expiry cookie can also answer success:true with no stream
    // (only isLoggedIn:false / an errors string betray it), and a hard
    // 401/403 is the same signal at the transport level; both are
    // auth-shaped, not geo/rule failures.
    var authShaped = !invalidIpOf(j) &&
        j.isInVPN !== true && rulesMatchedOf(j) !== false &&
        // v3.4's anonymous/auth reply also carries isLoggedIn/errors.
        ((j.success === false &&
          (j.isLoggedIn === false || typeof j.errors === "string" ||
           j.invalidIp === undefined)) ||
         j.isLoggedIn === false || typeof j.errors === "string" ||
         r.status === 401 || r.status === 403);
    if (failed && authShaped && canRelogin && c.username && c.password) {
        var previousCookie = c.cookie;
        var fresh = doLogin({ username: c.username, password: c.password,
            deviceType: c.deviceType, appVersion: c.appVersion, deviceId: c.deviceId });
        c.cookie = fresh.cookie;
        if (fresh.deviceId) c.deviceId = fresh.deviceId;
        // Persist the fresh cookie now, before the retry: if the
        // retried playback still fails, the throw below must not
        // discard a good sign-in. saveSession keeps the existing
        // guards (never blank, never unchanged vs previousCookie).
        saveSession(c, previousCookie);
        headers["Cookie"] = c.cookie;
        url = topazUrl();
        r = fetchRaw(url, "POST", headers, buildBody());
        if (!r || typeof r !== "object") {
            throw new Error("Paramount+ playback session failed: Topaz returned no response object for content " + contentId);
        }
        j = parseBodyObject(r.text) || {};
        failed = j.success === false || !streamOf(j);
    }
    if (failed) {
        // Live anon probe 2026-12-06 (no cookie, no credentials): free /
        // clear content (a movie trailer id) answers success:true WITH
        // streamingUrl (+daiParams), and that path above already returns
        // it. Paid episodes/movies (section items status=PREMIUM,
        // subscriptionLevel=PAID, isProtected=true) answer success:true
        // with ls_session + url (licence) but NO streamingUrl — success
        // alone is not free playback. A show id sent as contentId answers
        // success:true with only documentId/playbackSessionId — no
        // stream and no licence, an unrecognised shape, not proof of
        // paid-lock either. Search terms carry no usable free flag
        // (requiredAddOns=[] and isContentAccessibleInCMS=true even for
        // paid titles), so title matching cannot prefer "free" terms.
        // Name both no-stream anonymous shapes instead of falling
        // through to a generic sign-in-first hint.
        if (!c.cookie && j.success === true && !streamOf(j)) {
            var anonDoc = strField(j.documentId);
            var anonDiag = " [status " + r.status + ", topaz=" + TOPAZ_VERSION +
                ", contentId=" + contentId + ", success=" + j.success +
                ", documentId=" + anonDoc +
                ", playbackSessionId=" + strField(j.playbackSessionId) +
                ", hasStreamingUrl=false" +
                ", hasLicenseUrl=" + !!strField(j.url) +
                ", hasLsSession=" + !!strField(j.ls_session) +
                ", keys: " + Object.keys(j).join(",") + "]: " +
                String(r.text || "").slice(0, 300);
            if (strField(j.ls_session) || strField(j.url)) {
                throw new Error("Paramount+ this title is not free: " +
                    "anonymous playback succeeded (success=true" +
                    (anonDoc ? ", documentId=" + anonDoc : "") +
                    ") but returned no streamingUrl for paid/subscription " +
                    "content (contentId=" + contentId + "); sign in with a " +
                    "subscribed Paramount+ account in the addon settings " +
                    "to watch it" + anonDiag);
            }
            throw new Error("Paramount+ anonymous playback returned an " +
                "unrecognised success shape: success=true" +
                (anonDoc ? ", documentId=" + anonDoc : "") +
                " but no streamingUrl or licence URL for contentId=" +
                contentId + "; this content id may not be a playable " +
                "episode or movie id" + anonDiag);
        }
        // Surface the server reply verbatim: the wire flags explain the
        // failure (invalidIp/isInVPN/rulesMatched) when message is empty.
        // With no cookie this was an anonymous attempt: the honest next
        // step is signing in for the first time, not "again".
        var serverText = strField(j.message) || strField(j.errors);
        var hint = c.cookie ? "sign in again in the addon settings" :
            "sign in in the addon settings first to watch this title";
        var detail = serverText || hint;
        if (!c.cookie && serverText &&
            serverText.toLowerCase().indexOf("sign in") < 0 &&
            serverText.toLowerCase().indexOf("log in") < 0) {
            detail = serverText + "; " + hint;
        }
        throw new Error("Paramount+ playback session failed: " + detail +
            " [status " + r.status + ", topaz=" + TOPAZ_VERSION +
            ", contentId=" + contentId + ", success=" + j.success +
            ", isLoggedIn=" + j.isLoggedIn +
            ", invalidIp=" + invalidIpOf(j) + ", isInVPN=" + j.isInVPN +
            ", rulesMatched=" + rulesMatchedOf(j) +
            ", hasDaiParams=" + !!j.daiParams +
            ", hasPauseAds=" + !!(j.pauseAds && j.pauseAds.url) +
            ", hasClid3=" + !!(j.clid3 && j.clid3.url) +
            ", hasStreamingUrl=" + !!streamOf(j) +
            ", hasLicenseUrl=" + !!j.url + ", keys: " +
            Object.keys(j).join(",") + "]: " +
            String(r.text || "").slice(0, 300));
    }
    var stream = streamOf(j);
    if (!stream) {
        throw new Error("Paramount+ returned no stream URL for content " + contentId +
            " (keys: " + Object.keys(j).join(",") + "): " +
            String(r.text || "").slice(0, 200));
    }
    var token = strField(j.ls_session);
    var licenseHeaders = {};
    var streamHeaders = {};
    if (token) {
        licenseHeaders["Authorization"] = "Bearer " + token;
        streamHeaders["Authorization"] = "Bearer " + token;
    }
    if (c.cookie) streamHeaders["Cookie"] = c.cookie;
    return {
        streamUrl: stream,
        licenseUrl: strField(j.url) || c.licenseUrl || "",
        licenseHeaders: licenseHeaders,
        headers: streamHeaders,
    };
}

// Persists a deviceId minted during this call, on its own: the
// stored-cookie path mints one inside streamingUrl() while the
// cookie itself is unchanged, so saveSession()'s cookie-change
// guard would skip it and a later throw would discard it, giving
// the next resolve a different device. Same guards, deviceId
// edition: never blank, never unchanged.
function saveMintedDeviceId(c, previousDeviceId) {
    if (!c.deviceId || c.deviceId === previousDeviceId) return null;
    var session = { deviceId: c.deviceId };
    // Remember the minted id on c as well: when __usaveconfig is
    // absent or fails, resolve() still returns it in the result
    // session field (see resolve), so deviceId persistence does
    // not depend solely on the host binding.
    c._mintedDeviceSession = session;
    try {
        if (typeof __usaveconfig === "function") {
            __usaveconfig(JSON.stringify(session));
        }
    } catch (e) { /* persistence must never break playback */ }
    return session;
}

function saveSession(c, originalCookie) {
    if (!c.cookie || c.cookie === originalCookie) return null;
    var session = { cookie: c.cookie };
    if (c.deviceId) session.deviceId = c.deviceId;
    // Every host caller wires this (JsStreamProvider.onSaveConfig ->
    // JsPluginEngine __usaveconfig, supplied by AddonsViewModel and by
    // RegistryFactory.AllInstalled in DetailViewModel), and the resolve
    // result's session field below carries the same map for hosts that
    // only read the result.
    try {
        if (typeof __usaveconfig === "function") {
            __usaveconfig(JSON.stringify(session));
        }
    } catch (e) { /* persistence must never break playback */ }
    return session;
}

function resolve(args) {
    var c = cfg(args);
    var originalCookie = c.cookie;
    var freshSession = ensureSession(c);
    var title = catalogTitle(args);
    var item = pickContent(c, args, title);
    var contentId = strField(item.contentId);
    if (!contentId) {
        throw new Error("Paramount+ match for '" + title + "' carried no content id (keys: " +
            Object.keys(item).join(",") + ")");
    }
    var playback = streamingUrl(c, contentId, !freshSession);
    var label = item.title || title;
    // No subtitles field: no pre-playback DTO the app reads carries
    // captions — VideoDataNetworkResponse (ovn: pid/contentId/.../
    // streamingUrl/liveStreamingUrl/daistreamKey, no caption field),
    // ContinuousPlayVideoDataNetworkResponse (l94) and the Topaz/
    // config DTOs have none. In the app, captions arrive with the
    // manifest itself (Avia caption tracks / side-loaded captionUris
    // parsed from it), so the player's manifest parsing is the only
    // caption source here too.
    var result = {
        streamUrl: playback.streamUrl,
        title: label,
        licenseUrl: playback.licenseUrl,
        drmScheme: "widevine",
        licenseHeaders: playback.licenseHeaders || {},
        headers: playback.headers || {},
    };
    var session = saveSession(c, originalCookie);
    // A deviceId minted mid-resolve (stored cookie, no stored
    // deviceId) leaves the cookie unchanged, so saveSession may
    // have returned null; still carry the minted id in the result
    // session field for hosts that only read the result.
    if (c._mintedDeviceSession) {
        if (!session) session = {};
        if (session.deviceId !== c._mintedDeviceSession.deviceId) {
            session.deviceId = c._mintedDeviceSession.deviceId;
        }
    }
    if (session) result.session = session;
    return JSON.stringify(result);
}

// Cheap signed-in check for a stored cookie: GET
// /apps-api/v3.0/{deviceType}/login/status.json (the official app's
// login-status call, yin -> UserInfoDto with userId/ppid/email). Live
// anonymous probe (2026-12-09, no cookie): 200
// {success:false, isLoggedIn:false, errors:"User is not logged in
// please log in."}; without `at` it is an empty 400. A signed-in reply
// confirms the user (isLoggedIn:true and/or the UserInfo identity
// fields), so a dead cookie is distinguishable from a live one without
// any playback/Topaz call — search alone cannot, as it answers
// anonymously too.
function loginStatus(c) {
    return fetchJson(PPLUS_BASE + "/apps-api/v3.0/" + c.deviceType +
        "/login/status.json", pplusHeaders(c));
}

function statusIsAuthenticated(j) {
    if (j.isLoggedIn === true) return true;
    if (j.isLoggedIn === false) return false;
    return j.success !== false &&
        !!(strField(j.userId) || strField(j.ppid) || strField(j.email) ||
           strField(j.paramountStreamingId) || strField(j.providerUserId) ||
           isObj(j.activeProfile) ||
           (isArr(j.accountProfiles) && j.accountProfiles.length > 0));
}

// Health probe (host Test button): verified stored cookie or credential
// sign-in, then a content search only — never the Topaz/playback
// session. Anonymous is healthy too: free/clear titles play without
// sign-in. A stored cookie is only healthy when login/status confirms
// it; an unverified cookie reads not-ok, not "stored session".
function probe(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    var originalCookie = c.cookie;
    var hadCookie = !!c.cookie;
    ensureSession(c);
    if (c.cookie) {
        var verified = false;
        var verifyError = "";
        try {
            verified = statusIsAuthenticated(loginStatus(c));
        } catch (e) {
            verifyError = String((e && e.message) || e || "");
        }
        if (!verified) {
            return JSON.stringify({ ok: false, stage: "session",
                detail: "stored Paramount+ session is not signed in" +
                    (verifyError ? " (login status check failed: " +
                        verifyError.slice(0, 160) + ")" :
                        " (login status did not confirm a signed-in user)") +
                    "; sign in again in the addon settings" });
        }
    }
    var res = searchParamount(c, "Star Trek");
    var terms = (res && res.terms) || [];
    var hit = null;
    for (var i = 0; i < terms.length; i++) {
        var it = terms[i] || {};
        if (it.show_id || it.movie_content_id || it.contentId || it.id) { hit = it; break; }
    }
    if (!hit) throw new Error("Paramount+ health check: search returned no match for 'Star Trek'");
    var sessionLabel = hadCookie ? "stored session" : (c.cookie ? "signed in" : "anonymous");
    var result = { ok: true, stage: "search",
        detail: sessionLabel + "; search resolved '" + (hit.title || "Star Trek") + "'" };
    // A credential sign-in during probe minted this cookie: persist it
    // exactly as resolve() does (saveSession __usaveconfig + the result
    // session field, guarded against blank/unchanged), instead of
    // burning the login and forcing the next call to sign in again.
    var session = saveSession(c, originalCookie);
    if (session) result.session = session;
    return JSON.stringify(result);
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
