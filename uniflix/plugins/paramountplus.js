// @uniflix-plugin id=com.vayunmathur.uniflix.paramountplus name="Paramount+" version=1.0.0
//
// Paramount+ for UniFlix. Uses your own Paramount+ session: no credentials
// are stored in this file and nothing is scraped from the official app.
//
// Configure it in the addon's settings (per-addon config JSON):
//   {
//     "tmdbApiKey": "<your TMDB api key>",
//     "cookie": "<Cookie header value from your signed-in paramountplus.com session>",
//     "deviceType": "androidphone",
//     "licenseUrl": ""
//   }
// - tmdbApiKey is required: the plugin only receives a TMDB id, so it looks
//   the title up on TMDB before searching Paramount+.
// - cookie is required for subscription (locked) content. Without it only
//   free/unlocked items can resolve.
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

function fetchJson(url, headers) {
    var r = JSON.parse(__ufetch(url, "GET", JSON.stringify(headers || {}), null));
    if (!r.ok) {
        throw new Error("Paramount+ request failed (" + r.status + ") for " + url.split("?")[0]);
    }
    try {
        return JSON.parse(r.text);
    } catch (e) {
        throw new Error("Paramount+ returned non-JSON for " + url.split("?")[0]);
    }
}

function pplusHeaders(c) {
    var h = { "Accept": "application/json" };
    if (c.cookie) h["Cookie"] = c.cookie;
    return h;
}

function normTitle(s) {
    return String(s || "").toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();
}

function tmdbTitle(c, args) {
    if (!c.tmdbApiKey) {
        throw new Error("Set tmdbApiKey in the Paramount+ plugin settings");
    }
    var kind = args.type === "series" ? "tv" : "movie";
    var url = TMDB_BASE + "/" + kind + "/" + args.tmdb +
        "?api_key=" + encodeURIComponent(c.tmdbApiKey);
    var j = fetchJson(url, {});
    var title = j.title || j.name || "";
    if (!title) throw new Error("TMDB has no title for id " + args.tmdb);
    return title;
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
