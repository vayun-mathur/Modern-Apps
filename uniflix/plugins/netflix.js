// @uniflix-plugin id=com.vayunmathur.uniflix.netflix name="Netflix" version=0.3.6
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
// Wire encryption (o/C34720pOw.java + o/C34721pOx.java), as implemented
// below:
//  * The entity-auth crypto context for WIDEVINE_APPID is the plaintext
//    context o/C34682pNl.java (via o/C34696pNz.java): a handshake header
//    is sent as { entityauthdata, headerdata, signature } where
//    headerdata is the base64 header JSON and signature is empty.
//  * Handshake headers carry keyrequestdata
//    [{ scheme: "WIDEVINE", keydata: { keyrequest, duid } }]
//    (o/C34708pOk.java, scheme id o/C34707pOj.java). The server answers
//    with keyresponsedata { mastertoken, scheme: "WIDEVINE", keydata:
//    { cdmkeyresponse, encryptionkeyid, hmackeyid } }
//    (o/C34709pOl.java via o/C34648pMe.java).
//  * Loading cdmkeyresponse into the CDM session (__uwv_provide) creates
//    the Widevine crypto context (o/C34649pMf.java): header and payload
//    chunk plaintexts are encrypted as V1 ciphertext envelopes
//    { keyid: "", iv, ciphertext, sha256: "AA==" } (o/C34678pNh.java)
//    and signed with the CDM HMAC key (o/C34679pNi.java V1, raw bytes).
//    The CDM session keys never leave the CDM; the host exposes only
//    CryptoSession encrypt/decrypt/sign/verify (__uwv_*).
//  * Payloads travel as encrypted chunks { payload, signature } whose
//    plaintext is { sequencenumber, messageid, endofmsg, data }
//    (o/C34721pOx.java); a message is the header JSON object followed
//    by concatenated chunk JSON objects on one stream (o/C34716pOs.java).
//  * Header timestamps are SECONDS and message ids increment per
//    message (o/C34720pOw.java sending constructor).
//
// First run (current blockers, in the order a user hits them):
//  1. Sign in needs more than email + password: add appId,
//     appKeyVersion and appKey (base64) to Advanced settings (JSON)
//     on the Addon detail screen and Save settings first (blocker 1
//     below); without them Sign in fails naming those exact keys.
//  2. Playback also needs viewableId set in the Netflix title ID
//     field on the same screen (blocker 2 below).
//  3. Even a successful licensedManifest call is playable only when
//     it returns a stream URL; licence bytes alone cannot be used
//     (blocker 3 below).
// If a step is rejected, the server's response text is surfaced verbatim.
//
// Known limits:
//  * Blocker 1 — app-key triple: the app id, app key version and
//    HMAC app key used for WidevineAppIdAuthData.apphmac live in
//    o/pLY.java behind DexGuard runtime string decryption (pLY.a()
//    -> hOi.e() appid, pLY.b() -> hOi.d() appkeyversion, pLY.c() ->
//    a(hOi.b()) HMAC SecretKey, via the injected o/hOi config). No
//    class in any of the six base-APK dexes implements Lo/hOi;, no
//    shipped asset/properties/manifest entry names it, and no
//    anonymously fetchable config endpoint is identified in the
//    decompile, so the triple is not APK-resident and cannot be
//    hardcoded like other plugins' app-public constants. Supply it
//    via the addon config keys appId / appKeyVersion / appKey
//    (base64) once captured from a live trace; apphmac itself is
//    HMAC-SHA256 (o/C34677pNg.java) over the raw concatenation
//    devtype || keyrequest || duid || appid || appkeyversion
//    (o/pNA.java serialisation, no separators).
//  * Proxy ESN: the app's server-assigned proxy ESN does not ride any
//    MSL response. It comes from a separate non-MSL "getProxyEsn"
//    request (o/jWG.java, result.esn, keyed by the master token's
//    serial number), is persisted as nf_drm_proxy_esn {esn,ts,sn}
//    (o/hUX.java) and is sent as the X-Netflix-ProxyEsn header on
//    Zuul/websocket traffic, not on MSL messages. Entity auth here
//    uses the device ESN (o/C16375hVe.java), so this flow neither
//    needs nor adopts a proxy ESN.
//  * Blocker 2 — title -> Netflix viewableId: the app's title search is GraphQL
//    (Irma/Pinot, TitleSearchResult in o/C27193lkl.java) over NetflixId
//    cookies, and its falcor pathEvaluator lives on
//    /nq/aui/endpoint/^1.0.0-mobile/pathEvaluator (o/C25149klC.java),
//    not an MSL method on /nq/android/api, so a TMDB title alone
//    cannot be resolved to a viewableId inside this MSL flow. Set the
//    addon config key viewableId to the Netflix title id, a bare
//    numeric id, or a full netflix.com/title/<id> or
//    netflix.com/watch/<id> URL (all parsed by
//    parseViewableId); licensedManifest params carry it as viewableId
//    (o/kFZ.java).
//  * Blocker 3 — licence bytes arrive INSIDE the MSL response as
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
    // Garbage-config guard, like the other providers: a stored config
    // that is not a JSON object (null / number / string / array) is an
    // empty config, and non-string field values are dropped instead of
    // leaking into string operations (buildEsn, utf8, b64decode) as
    // TypeErrors. Two fields keep their previous coercion for backward
    // compatibility: viewableId was read through String() in
    // parseViewableId and appKeyVersion through parseInt, so JSON
    // numbers for those two still work.
    if (!raw || typeof raw !== "object" || Array.isArray(raw)) raw = {};
    function s(v) { return typeof v === "string" ? v : ""; }
    function idv(v) {
        return (typeof v === "number" && isFinite(v)) ? String(v) : s(v);
    }
    return {
        username: s(raw.username), password: s(raw.password),
        esn: s(raw.esn), masterToken: s(raw.masterToken),
        userIdToken: s(raw.userIdToken),
        appKey: s(raw.appKey), appId: s(raw.appId),
        appKeyVersion: idv(raw.appKeyVersion),
        viewableId: idv(raw.viewableId), xid: s(raw.xid),
        securityLevel: s(raw.securityLevel),
        deviceManufacturer: s(raw.deviceManufacturer),
        deviceModel: s(raw.deviceModel),
    };
}
function utf8(s) { var o = []; var t = unescape(encodeURIComponent(s)); for (var i = 0; i < t.length; i++) o.push(t.charCodeAt(i) & 0xff); return new Uint8Array(o); }
function utf8Decode(bytes) { var s = ""; for (var i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]); return decodeURIComponent(escape(s)); }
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
// Accept a bare numeric viewableId, a netflix.com/title/<id> or
// netflix.com/watch/<id> URL, or a title/<id> / watch/<id> fragment,
// from config or resolve args (o/kFZ.java carries the id as a
// string). Returns "" when no id can be parsed.
function parseViewableId(raw) {
    var s = String(raw || "").trim();
    if (!s) return "";
    if (/^\d+$/.test(s)) return s;
    var m = s.match(/\/(?:title|watch)\/(\d+)/) || s.match(/^(?:title|watch)\/(\d+)/);
    return m ? m[1] : "";
}
// Minimal DEFLATE (RFC 1951) inflate + GZIP (RFC 1952) wrapper, pure
// JS: the host exposes no zlib binding, and MSL payload chunks may
// carry compressionalgo "GZIP" (o/C34721pOx.java decompresses chunk
// data with the negotiated algo before use).
function inflateRaw(data) {
    var bitPos = 0;
    function bits(n) {
        var v = 0;
        for (var i = 0; i < n; i++) {
            var byte = data[Math.floor(bitPos / 8)] || 0;
            v |= ((byte >> (bitPos % 8)) & 1) << i;
            bitPos++;
        }
        return v;
    }
    function huffman(lengths) {
        var maxBits = 0, i;
        for (i = 0; i < lengths.length; i++) if (lengths[i] > maxBits) maxBits = lengths[i];
        var blCount = [];
        for (i = 0; i <= maxBits; i++) blCount[i] = 0;
        for (i = 0; i < lengths.length; i++) if (lengths[i]) blCount[lengths[i]]++;
        var nextCode = [], code = 0;
        for (i = 1; i <= maxBits; i++) { code = (code + blCount[i - 1]) << 1; nextCode[i] = code; }
        var table = {};
        for (i = 0; i < lengths.length; i++) {
            if (lengths[i]) {
                var c = nextCode[lengths[i]]++;
                var key = lengths[i] + ":" + c;
                table[key] = i;
            }
        }
        return { table: table, maxBits: maxBits };
    }
    function decode(huff) {
        var code = 0, len = 0;
        while (len <= huff.maxBits) {
            code = (code << 1) | bits(1);
            len++;
            var key = len + ":" + code;
            if (huff.table[key] !== undefined) return huff.table[key];
        }
        throw new Error("Netflix GZIP chunk: invalid Huffman code");
    }
    var out = [];
    var LEN_BASE = [3,4,5,6,7,8,9,10,11,13,15,17,19,23,27,31,35,43,51,59,67,83,99,115,131,163,195,227,258];
    var LEN_EXT = [0,0,0,0,0,0,0,0,1,1,1,1,2,2,2,2,3,3,3,3,4,4,4,4,5,5,5,5,0];
    var DIST_BASE = [1,2,3,4,5,7,9,13,17,25,33,49,65,97,129,193,257,385,513,769,1025,1537,2049,3073,4097,6145,8193,12289,16385,24577];
    var DIST_EXT = [0,0,0,0,1,1,2,2,3,3,4,4,5,5,6,6,7,7,8,8,9,9,10,10,11,11,12,12,13,13];
    var done = false;
    while (!done) {
        var bfinal = bits(1);
        var btype = bits(2);
        if (btype === 0) {
            bitPos = Math.ceil(bitPos / 8) * 8;
            var p = Math.floor(bitPos / 8);
            var len2 = data[p] | (data[p + 1] << 8);
            for (var j = 0; j < len2; j++) out.push(data[p + 4 + j]);
            bitPos = (p + 4 + len2) * 8;
        } else {
            var litHuff, distHuff;
            if (btype === 1) {
                var ll = [], dd = [], i2;
                for (i2 = 0; i2 < 288; i2++) ll.push(i2 < 144 ? 8 : (i2 < 256 ? 9 : (i2 < 280 ? 7 : 8)));
                for (i2 = 0; i2 < 32; i2++) dd.push(5);
                litHuff = huffman(ll); distHuff = huffman(dd);
            } else if (btype === 2) {
                var hlit = bits(5) + 257, hdist = bits(5) + 1, hclen = bits(4) + 4;
                var order = [16,17,18,0,8,7,9,6,10,5,11,4,12,3,13,2,14,1,15];
                var cl = [];
                for (var i3 = 0; i3 < 19; i3++) cl.push(0);
                for (var i4 = 0; i4 < hclen; i4++) cl[order[i4]] = bits(3);
                var clHuff = huffman(cl);
                var lengths2 = [];
                while (lengths2.length < hlit + hdist) {
                    var sym = decode(clHuff);
                    if (sym < 16) lengths2.push(sym);
                    else if (sym === 16) {
                        var rep = 3 + bits(2), prev = lengths2[lengths2.length - 1];
                        while (rep-- > 0) lengths2.push(prev);
                    } else if (sym === 17) { var r2 = 3 + bits(3); while (r2-- > 0) lengths2.push(0); }
                    else { var r3 = 11 + bits(7); while (r3-- > 0) lengths2.push(0); }
                }
                litHuff = huffman(lengths2.slice(0, hlit));
                distHuff = huffman(lengths2.slice(hlit));
            } else {
                throw new Error("Netflix GZIP chunk: invalid block type");
            }
            while (true) {
                var s = decode(litHuff);
                if (s < 256) { out.push(s); }
                else if (s === 256) break;
                else {
                    var li = s - 257;
                    var length3 = LEN_BASE[li] + bits(LEN_EXT[li]);
                    var dsym = decode(distHuff);
                    var dist = DIST_BASE[dsym] + bits(DIST_EXT[dsym]);
                    for (var k = 0; k < length3; k++) out.push(out[out.length - dist]);
                }
            }
        }
        if (bfinal) done = true;
    }
    return new Uint8Array(out);
}
function gunzip(data) {
    if (data.length < 18 || data[0] !== 0x1f || data[1] !== 0x8b) throw new Error("Netflix GZIP chunk: bad gzip header");
    var flg = data[3];
    var p = 10;
    if (flg & 4) { var xlen = data[p] | (data[p + 1] << 8); p += 2 + xlen; }
    if (flg & 8) { while (data[p] !== 0) p++; p++; }
    if (flg & 16) { while (data[p] !== 0) p++; p++; }
    if (flg & 2) p += 2;
    return inflateRaw(data.slice(p, data.length - 8));
}
function fetchRaw(url, method, headers, bodyText) {
    return JSON.parse(__ufetch(url, method, JSON.stringify(headers || {}), bodyText == null ? null : utf8(bodyText)));
}
function widevine() {
    return JSON.parse(__udrm_widevine_keyrequest());
}
function closeWvSession(sessionId) {
    if (!sessionId) return;
    try { __uwv_close(b64decode(sessionId)); } catch (e) { /* host closes at call end */ }
}
function closeSession(c) {
    if (!c || !c._wvSessionId) return;
    var sid = c._wvSessionId;
    c._wvSessionId = "";
    if (doLogin._session === c) doLogin._session = null;
    closeWvSession(sid);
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
    if (c.esn) return sanitizeEsnPart(c.esn);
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
// The keyrequest bytes are the CDM session's streaming key request
// (the same bytes carried in keyrequestdata), never the provision
// request.
function entityAuth(c, wv) {
    var devtype = buildEsn(c);
    var keyrequest = wv.keyRequest || "";
    var duid = wv.duid || "";
    var appid = c.appId;
    var appkeyversion = parseInt(c.appKeyVersion || "1", 10);
    if (!(appkeyversion > 0)) appkeyversion = 1;
    if (!c.appKey || !c.appId) {
        // Kept short on purpose: the host caps sign-in errors at 280
        // chars (pluginErrorText), and a longer named-keys message was
        // truncated mid-key, hiding exactly what to add.
        throw new Error("Netflix app key is not configured: add appId, appKeyVersion and appKey (base64, from a live trace) in Advanced settings (JSON), then Save settings; the APK does not ship them.");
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

// Split a stream of concatenated JSON objects (MSL JSON encoder format,
// o/pNR.java "JSON") into parsed objects, honouring string escapes.
function splitJsonObjects(text) {
    var objs = []; var depth = 0; var inStr = false; var esc = false; var start = -1;
    for (var i = 0; i < text.length; i++) {
        var ch = text[i];
        if (start < 0) {
            if (ch === "{") { start = i; depth = 1; inStr = false; esc = false; }
            continue;
        }
        if (inStr) {
            if (esc) esc = false;
            else if (ch === "\\") esc = true;
            else if (ch === "\"") inStr = false;
            continue;
        }
        if (ch === "\"") inStr = true;
        else if (ch === "{") depth++;
        else if (ch === "}") {
            depth--;
            if (depth === 0) {
                objs.push(JSON.parse(text.slice(start, i + 1)));
                start = -1;
            }
        }
    }
    return objs;
}

// Live CDM crypto context for this engine invocation, created by
// loading the handshake's cdmkeyresponse into the CDM session.
function wvEncrypt(c, plainBytes) {
    var iv = __urand(16);
    var ct = __uwv_encrypt(b64decode(c._wvSessionId), b64decode(c._encKeyId), iv, plainBytes);
    var envelope = { keyid: "", iv: b64(iv), ciphertext: b64(ct), sha256: "AA==" };
    return utf8(JSON.stringify(envelope));
}
function wvDecrypt(c, envelopeBytes) {
    var envelope = JSON.parse(utf8Decode(envelopeBytes));
    return __uwv_decrypt(
        b64decode(c._wvSessionId), b64decode(c._encKeyId),
        b64decode(envelope.iv || ""), b64decode(envelope.ciphertext || ""),
    );
}
function wvSign(c, dataBytes) {
    return __uwv_sign(b64decode(c._wvSessionId), b64decode(c._hmacKeyId), dataBytes);
}
function wvVerify(c, dataBytes, sigBytes) {
    return !!__uwv_verify(b64decode(c._wvSessionId), b64decode(c._hmacKeyId), dataBytes, sigBytes);
}

// MSL message header plaintext (o/C34720pOw.java sending constructor).
// entityauthdata/mastertoken are envelope fields, not header fields.
function mslHeaderPlain(c, handshake, userAuth) {
    var header = {
        timestamp: Math.floor(Date.now() / 1000),
        messageid: c._msgId,
        nonreplayable: false,
        renewable: true,
        handshake: !!handshake,
        capabilities: {
            compressionalgos: ["GZIP"],
            languages: ["en-US"],
            maxpayloadchunksize: -1,
            encoderformats: ["JSON"],
        },
    };
    if (handshake && c._keyRequestData) header.keyrequestdata = [c._keyRequestData];
    if (userAuth) header.userauthdata = userAuth;
    if (c.userIdToken) {
        try { header.useridtoken = JSON.parse(c.userIdToken); } catch (e) { /* object on the wire */ }
    }
    return header;
}

function encryptEnvelope(c, plainBytes) {
    var enc = wvEncrypt(c, plainBytes);
    return { data: b64(enc), signature: b64(wvSign(c, enc)) };
}
function decryptEnvelope(c, b64Data, b64Sig) {
    var enc = b64decode(b64Data || "");
    if (!wvVerify(c, enc, b64decode(b64Sig || ""))) {
        throw new Error("Netflix MSL response signature verification failed");
    }
    return wvDecrypt(c, enc);
}

// MSL error envelope (o/C34710pOm.java): a failed message's first
// object carries errordata instead of headerdata — the error JSON
// { errorcode (enum name), internalcode, errormsg, usermsg }. The app
// parses it with the ENTITY-AUTH crypto context (the pOm constructor
// decrypts via the entity scheme's context, never the message's CDM
// session context), which for WIDEVINE_APPID is the identity context
// o/C34682pNl.java — so errordata is plaintext here on every message,
// handshake or not. Surface the server's errorcode/errormsg verbatim.
function mslErrorText(c, respEnvelope, handshake) {
    try {
        var plain = b64decode(respEnvelope.errordata || "");
        var err = JSON.parse(utf8Decode(plain));
        var parts = [];
        if (err.errorcode) parts.push(String(err.errorcode));
        if (err.errormsg) parts.push(String(err.errormsg));
        if (err.usermsg) parts.push(String(err.usermsg));
        if (err.internalcode !== undefined) parts.push("internalcode " + err.internalcode);
        if (parts.length) return parts.join(": ");
    } catch (e) { /* fall through to the raw envelope */ }
    return JSON.stringify(respEnvelope).slice(0, 300);
}

// Send one MSL message and return { header, payloadText } with the
// response header decrypted and payload chunks reassembled.
function mslSend(c, handshake, userAuth, payloadObj, routingPath, requestName) {
    var headers = {
        "content-type": "application/json",
        "Content-Encoding": "msl_v1",
        "X-Netflix.Client.Request.Name": requestName,
        "X-Netflix.Request.Routing": JSON.stringify({ path: routingPath + "/" + requestName }),
    };
    var headerPlain = mslHeaderPlain(c, handshake, userAuth);
    var headerJson = JSON.stringify(headerPlain);
    var bodyText;
    if (handshake) {
        // Plaintext entity-auth context (o/C34682pNl.java): headerdata
        // is the raw header JSON, signature is empty, no payload.
        bodyText = JSON.stringify({
            entityauthdata: c._entityAuth,
            headerdata: b64(utf8(headerJson)),
            signature: "",
        });
    } else {
        var encHeader = encryptEnvelope(c, utf8(headerJson));
        var envelope = {
            mastertoken: JSON.parse(c.masterToken),
            headerdata: encHeader.data,
            signature: encHeader.signature,
        };
        bodyText = JSON.stringify(envelope);
        // Request payload chunks at the app's chunk size (65536, from
        // the MSL client config "useChunking =true, chunkSize =65536");
        // only the last chunk carries endofmsg (o/C34716pOs.java).
        var payloadBytes = payloadObj == null ? new Uint8Array(0) : utf8(JSON.stringify(payloadObj));
        var CHUNK_SIZE = 65536;
        var seq = 1;
        if (!payloadBytes.length) {
            var emptyChunk = { sequencenumber: 1, messageid: c._msgId, endofmsg: true, data: "" };
            var encEmpty = encryptEnvelope(c, utf8(JSON.stringify(emptyChunk)));
            bodyText += JSON.stringify({ payload: encEmpty.data, signature: encEmpty.signature });
        }
        for (var off = 0; off < payloadBytes.length; off += CHUNK_SIZE, seq++) {
            var slice = payloadBytes.slice(off, Math.min(payloadBytes.length, off + CHUNK_SIZE));
            var chunkPlain = {
                sequencenumber: seq,
                messageid: c._msgId,
                endofmsg: off + CHUNK_SIZE >= payloadBytes.length,
                data: b64(slice),
            };
            var encChunk = encryptEnvelope(c, utf8(JSON.stringify(chunkPlain)));
            bodyText += JSON.stringify({ payload: encChunk.data, signature: encChunk.signature });
        }
    }
    c._msgId++;
    var r = fetchRaw(MSL_BASE + MSL_PATH, "POST", headers, bodyText);
    if (!r.ok) {
        throw new Error("Netflix request failed (" + r.status + ") for " + requestName + ": " + String(r.text || "").slice(0, 300));
    }
    var objs = splitJsonObjects(String(r.text || ""));
    if (!objs.length) {
        throw new Error("Netflix request failed for " + requestName + ": " + String(r.text || "").slice(0, 300));
    }
    var respEnvelope = objs[0];
    if (respEnvelope.errordata) {
        throw new Error("Netflix MSL error for " + requestName + ": " + mslErrorText(c, respEnvelope, handshake));
    }
    if (respEnvelope.errormsg) {
        throw new Error("Netflix MSL error for " + requestName + ": " + String(respEnvelope.errormsg));
    }
    // Handshake: adopt the key exchange before decrypting the header.
    var respHeaderPlain;
    if (handshake) {
        // Identity entity-auth context: headerdata is plaintext JSON
        // carrying keyresponsedata (see parseHandshakeHeader).
        respHeaderPlain = parseHandshakeHeader(c, respEnvelope);
    } else {
        respHeaderPlain = JSON.parse(utf8Decode(decryptEnvelope(c, respEnvelope.headerdata, respEnvelope.signature)));
    }
    if (respHeaderPlain.errormsg) {
        throw new Error("Netflix MSL error for " + requestName + ": " + String(respHeaderPlain.errormsg));
    }
    // Renewed tokens ride the response envelope/header, but adoption
    // is deferred until the payload below has been verified
    // (signatures, chunk sequence, endofmsg): a failed or truncated
    // reply must not replace the tokens this session is using.
    var pendingMaster = !handshake
        ? (respEnvelope.mastertoken || respHeaderPlain.mastertoken || null) : null;
    var pendingUser = !handshake ? (respHeaderPlain.useridtoken || null) : null;
    // Payload chunks (o/C34721pOx.java): reassemble by sequencenumber
    // until endofmsg, decompressing per-chunk compressionalgo data.
    var chunks = [];
    var sawEnd = false;
    for (var i = 1; i < objs.length; i++) {
        var chunk = objs[i];
        if (!chunk.payload) continue;
        var chunkPlainBytes = decryptEnvelope(c, chunk.payload, chunk.signature);
        var chunkObj = JSON.parse(utf8Decode(chunkPlainBytes));
        chunks.push(chunkObj);
        if (chunkObj.endofmsg) sawEnd = true;
    }
    chunks.sort(function (a2, b2) { return (a2.sequencenumber || 0) - (b2.sequencenumber || 0); });
    // Collect chunk parts and concatenate once: appending with
    // concatBytes per chunk copies the whole prefix every time (O(n^2)
    // bytes copied for an n-chunk payload).
    var payloadParts = [];
    for (var ci = 0; ci < chunks.length; ci++) {
        var co = chunks[ci];
        if (co.sequencenumber !== undefined && co.sequencenumber !== ci + 1) {
            throw new Error("Netflix MSL payload chunk sequence gap: expected " + (ci + 1) + ", got " + co.sequencenumber);
        }
        var dataBytes = co.data ? b64decode(co.data) : new Uint8Array(0);
        if (co.compressionalgo === "GZIP") dataBytes = gunzip(dataBytes);
        else if (co.compressionalgo && co.compressionalgo !== "GZIP") {
            throw new Error("Netflix MSL payload chunk uses unsupported compressionalgo '" + co.compressionalgo + "'");
        }
        payloadParts.push(dataBytes);
    }
    var payloadBytes = concatBytes(payloadParts);
    if (chunks.length && !sawEnd) {
        throw new Error("Netflix MSL payload is truncated: no endofmsg chunk");
    }
    var payloadText = utf8Decode(payloadBytes);
    // Payload verified: now adopt demonstrably newer tokens only.
    if (pendingMaster) {
        var masterStr = typeof pendingMaster === "string" ? pendingMaster : JSON.stringify(pendingMaster);
        if (isNewerMasterToken(masterStr, c.masterToken)) {
            c.masterToken = masterStr;
            c._sessionDirty = true;
        }
    }
    if (pendingUser) {
        var userStr = typeof pendingUser === "string" ? pendingUser : JSON.stringify(pendingUser);
        var userData = userTokenData(userStr);
        var masterData = masterTokenData(c.masterToken);
        var currentUser = userTokenData(c.userIdToken);
        // Bound to the (possibly just-adopted) master token, as the
        // app requires (pOE.b), and newer than the token it replaces.
        var bound = userData.valid && masterData.valid && !!userData.mtserialnumber &&
            !!masterData.serialnumber && userData.mtserialnumber === masterData.serialnumber;
        var newerUser = !currentUser.valid || userData.expiration > currentUser.expiration;
        if (bound && newerUser) {
            c.userIdToken = userStr;
            c._sessionDirty = true;
        }
    }
    return { header: respHeaderPlain, payloadText: payloadText };
}

// Handshake response headers use the entity-auth crypto context, not
// the new Widevine context: in o/C34720pOw.java's receiving
// constructor, a response with no master token (poa == null) selects
// the entity-auth scheme's context, which for WIDEVINE_APPID is the
// identity context o/C34682pNl.java (encrypt/decrypt are identity,
// sign is empty, verify is true). The Widevine context created from
// keyresponsedata (o/C34718pOu.java static d()) applies only to the
// payload chunks and to later messages. So the handshake headerdata
// is plaintext JSON carrying keyresponsedata; this function tries
// plaintext first, then the CDM path if key ids are already known.
function parseHandshakeHeader(c, respEnvelope) {
    var headerBytes = b64decode(respEnvelope.headerdata || "");
    try {
        return JSON.parse(utf8Decode(headerBytes));
    } catch (e) { /* encrypted — fall through */ }
    if (c._encKeyId) {
        return JSON.parse(utf8Decode(decryptEnvelope(c, respEnvelope.headerdata, respEnvelope.signature)));
    }
    throw new Error("Netflix handshake response header is encrypted but carries no readable keyresponsedata: " + String(respEnvelope.headerdata || "").slice(0, 120));
}

function adoptKeyResponse(c, header) {
    var keydata = (header.keyresponsedata || {}).keydata || {};
    var master = (header.keyresponsedata || {}).mastertoken || "";
    if (!master || !keydata.cdmkeyresponse) {
        throw new Error("Netflix handshake returned no master token: " + JSON.stringify(header).slice(0, 300));
    }
    __uwv_provide(b64decode(c._wvSessionId), b64decode(keydata.cdmkeyresponse));
    c._encKeyId = keydata.encryptionkeyid || "";
    c._hmacKeyId = keydata.hmackeyid || "";
    c.masterToken = typeof master === "string" ? master : JSON.stringify(master);
}

// Login = MSL handshake (entity auth) + user auth inside the session.
// On any failure the CDM session opened here is closed; on success
// ownership passes to the caller via doLogin._session (login()/resolve()
// close it in their finally blocks, the host closes any remainder).
function doLogin(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    try {
    if (!c.username || !c.password) throw new Error("Enter your Netflix email and password, then Sign in");
    var wv = widevine();
    c.securityLevel = wv.securityLevel || c.securityLevel;
    c.esn = buildEsn(c);
    c._wvSessionId = wv.sessionId || "";
    c._msgId = Date.now();
    c._keyRequestData = {
        scheme: "WIDEVINE",
        keydata: { keyrequest: wv.keyRequest || "", duid: wv.duid || "" },
    };
    c._entityAuth = entityAuth(c, wv);
    var handshake = mslSend(c, true, null, null, API_PATH, "handshake");
    adoptKeyResponse(c, handshake.header);
    delete c._entityAuth;
    // User authentication: email/password as the MSL user-auth payload
    // (scheme EMAIL_PASSWORD, o/pOP.java; wrapped as { scheme, authdata }
    // by o/pOL.java). The app reaches it via activateAccByEmailPassword
    // once an entity session exists (o/C24522kYm.java).
    var userAuth = {
        scheme: "EMAIL_PASSWORD",
        authdata: { email: c.username, password: c.password },
    };
    var user = mslSend(c, false, userAuth, null, API_PATH, "activateAccByEmailPassword");
    var userToken = user.header.useridtoken || "";
    var out = {
        esn: c.esn, masterToken: c.masterToken,
        userIdToken: typeof userToken === "string" ? userToken : JSON.stringify(userToken || ""),
        securityLevel: c.securityLevel || "",
    };
    // Keep the CDM session + key ids on the config object for a
    // following resolve() in the same engine invocation.
    c._loggedIn = true;
    c._sessionDirty = true;
    doLogin._session = c;
    return out;
    } catch (e) { closeSession(c); throw e; }
}
function login(config) {
    try { return JSON.stringify(doLogin(config || {})); }
    finally { if (doLogin._session) closeSession(doLogin._session); }
}

// Master token tokendata (o/pOA.java) is base64 JSON with
// renewalwindow/expiration/sequencenumber/serialnumber in SECONDS. A
// stored token alone is never reusable across engine invocations
// anyway: its Widevine encryption/HMAC key ids live in the CDM
// session created by the handshake, which the host closes when the
// call returns.
function masterTokenData(tokenStr) {
    try {
        var token = JSON.parse(tokenStr || "{}");
        var data = JSON.parse(utf8Decode(b64decode(token.tokendata || "")));
        return {
            valid: true,
            expiration: data.expiration || 0, renewalwindow: data.renewalwindow || 0,
            sequencenumber: data.sequencenumber || 0, serialnumber: data.serialnumber || 0,
        };
    } catch (e) {
        return { valid: false, expiration: 0, renewalwindow: 0, sequencenumber: 0, serialnumber: 0 };
    }
}
function masterTokenInfo(c) { return masterTokenData(c.masterToken); }
// User id token tokendata (o/pOE.java): renewalwindow/expiration plus
// mtserialnumber binding it to its master token (pOE.b checks it
// against the master token's serialnumber, o/pOA.java e).
function userTokenData(tokenStr) {
    try {
        var token = JSON.parse(tokenStr || "{}");
        var data = JSON.parse(utf8Decode(b64decode(token.tokendata || "")));
        return {
            valid: true, expiration: data.expiration || 0,
            mtserialnumber: data.mtserialnumber || 0, serialnumber: data.serialnumber || 0,
        };
    } catch (e) { return { valid: false, expiration: 0, mtserialnumber: 0, serialnumber: 0 }; }
}
// A renewed master token is adopted only when demonstrably newer
// (sequencenumber, else expiration) and for the same serialnumber:
// a different serial would need fresh key ids from a new
// keyresponsedata, which a non-handshake response does not carry,
// so adopting its string would leave token and key ids mismatched.
function isNewerMasterToken(candidateStr, currentStr) {
    var cand = masterTokenData(candidateStr);
    if (!cand.valid) return false;
    var cur = masterTokenData(currentStr);
    if (!cur.valid) return true;
    if (cand.serialnumber && cur.serialnumber && cand.serialnumber !== cur.serialnumber) return false;
    if (cand.sequencenumber !== cur.sequencenumber) return cand.sequencenumber > cur.sequencenumber;
    return cand.expiration > cur.expiration;
}
function ensureSession(c) {
    if (doLogin._session && doLogin._session.masterToken === c.masterToken && c.masterToken) {
        return doLogin._session;
    }
    var info = masterTokenInfo(c);
    var nowSec = Math.floor(Date.now() / 1000);
    var expired = info.expiration > 0 && info.expiration <= nowSec;
    if (c.username && c.password) { var s = doLogin(c); for (var k in s) c[k] = s[k]; return doLogin._session; }
    if (expired) {
        throw new Error("Netflix master token expired at " + info.expiration + " and no email/password is configured to renew it: sign in again in the addon settings");
    }
    throw new Error("Sign in to Netflix in the addon settings first");
}

// Persist a fresh/renewed session mid-call, so a playback response that
// turns out unplayable (licence bytes only, no stream URL) still leaves
// the saved session correct for a retry instead of losing the tokens
// this call's handshake/renewal established when resolve() throws.
function saveSession(c) {
    try {
        if (!c._sessionDirty || !c.masterToken) return;
        if (typeof __usaveconfig === "function") {
            __usaveconfig(JSON.stringify({
                masterToken: c.masterToken, userIdToken: c.userIdToken || "",
                esn: c.esn || "", securityLevel: c.securityLevel || "",
            }));
        }
    } catch (e) { /* host without persistence: success path still returns session */ }
}

// Licence bytes a playback reply can carry: the offline shape
// entry.licenseResponseBase64 (o/C24089kGh.java), and the streaming
// manifest shapes licenses.primary[] and videoTracks[].license.
// Any of them is bound to the CDM session that issued the challenge,
// so none yields a playable stream for UniFlix's own player session.
function licenceValuePresent(v) {
    if (!v) return false;
    if (typeof v === "string") return v.length > 0;
    if (Array.isArray(v)) {
        for (var i = 0; i < v.length; i++) if (licenceValuePresent(v[i])) return true;
        return false;
    }
    if (typeof v === "object") {
        return licenceValuePresent(v.licenseResponseBase64) ||
            licenceValuePresent(v.license) || licenceValuePresent(v.primary);
    }
    return false;
}
function hasLicenceBytes(entry) {
    if (!entry || typeof entry !== "object") return false;
    if (licenceValuePresent(entry.licenseResponseBase64)) return true;
    if (licenceValuePresent(entry.licenses)) return true;
    var tracks = entry.videoTracks;
    if (Array.isArray(tracks)) {
        for (var i = 0; i < tracks.length; i++) {
            var t = tracks[i] || {};
            if (licenceValuePresent(t.license) || licenceValuePresent(t.licenses)) return true;
        }
    }
    return false;
}

// Playback error object (o/C25453krU.java reads result[].error):
// { code, bladeRunnerCode, detail, displayCode, errorDisplayMessage,
// errorNccpCode }. A FAIL/fail code is replaced by bladeRunnerCode.
// Surface the display message (or detail) plus the coded fields
// instead of dumping the raw playback reply.
function playbackErrorText(entry) {
    var e = entry && entry.error;
    if (!e || typeof e !== "object") return "";
    var code = e.code ? String(e.code) : "";
    if ((code === "FAIL" || code === "fail") && e.bladeRunnerCode) {
        code = String(e.bladeRunnerCode);
    }
    var display = e.errorDisplayMessage ? String(e.errorDisplayMessage) : "";
    var detail = e.detail ? String(e.detail) : "";
    var primary = display || detail || code;
    if (!primary) return "";
    var parts = ["Netflix playback error: " + primary];
    if (detail && detail !== primary) parts.push(detail);
    if (code && code !== primary) parts.push("code " + code);
    if (e.displayCode) parts.push("displayCode " + String(e.displayCode));
    if (e.errorNccpCode) parts.push("errorNccpCode " + String(e.errorNccpCode));
    return parts.join("; ");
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

// Playback challenge session counter: the app sends
// challenges.primary[0].drmSessionId as an int session counter
// (o/C24099kGr.java, kBU.e), not the CDM session id string.
var playbackSessionCounter = 0;

function resolve(args) {
    var c = null;
    var playbackSessionId = "";
    try {
    c = ensureSession(cfg(args));
    var title = args.title || "";
    if (!title) throw new Error("UniFlix could not load this title's catalog details; open the title page once and try again");
    // The catalog title is never an id source: a numeric title would
    // otherwise be misaccepted as a viewableId. Only the configured
    // id and an explicit resolve-arg id count.
    var rawViewableId = String(c.viewableId || "").trim() || String(args.viewableId || "").trim();
    var viewableId = parseViewableId(rawViewableId);
    if (!viewableId && rawViewableId) {
        throw new Error("Netflix viewableId invalid: set Netflix title ID (viewableId) to a bare id or a netflix.com/title/<id> or netflix.com/watch/<id> URL, then Save settings");
    }
    if (!viewableId) {
        // Short on purpose (280-char host error cap; the title is not
        // embedded, so a long catalog title cannot push the keys out).
        throw new Error("Netflix viewableId missing: set Netflix title ID (viewableId) on the Addon detail screen to its netflix.com/title/<id> URL or bare id, then Save settings");
    }
    var wv = {};
    try { wv = widevine(); } catch (e) {
        throw new Error("Netflix Widevine CDM unavailable for playback challenge: " + (e && e.message ? e.message : String(e)));
    }
    playbackSessionId = wv.sessionId || "";
    // Playback payload (o/kFZ.java + o/kFU.java): top level
    // { version: 2, url, languages, params: [ per-viewable ] }; each
    // per-viewable object is built by o/C24099kGr.java c() with
    // viewableId as a string and challenges.primary[0].clientTime in
    // SECONDS.
    // licenseType (o/C24099kGr.java): "standard" only when an xid
    // accompanies the request, otherwise "limited"; the xid itself
    // rides the per-viewable object when one is configured.
    playbackSessionCounter++;
    var perViewable = {
        viewableId: String(viewableId),
        manifestVersion: "v2", method: "licensedManifest", drmType: "widevine",
        useHttpsStreams: true, supportsWatermark: true,
        profiles: BASE_PROFILES.concat(["imsc1.1", "nflx-cmisc", "BIF320"]),
        challenges: {
            primary: [{
                challengeBase64: wv.keyRequest || "",
                drmSessionId: playbackSessionCounter,
                clientTime: Math.floor(Date.now() / 1000),
            }],
        },
        licenseType: c.xid ? "standard" : "limited",
    };
    if (c.xid) perViewable.xid = c.xid;
    var payload = {
        version: 2, url: "/licensedManifest", languages: ["en-US"],
        params: [perViewable],
    };
    var resp = mslSend(c, false, null, payload, PLAYBACK_PATH, "licensedManifest");
    saveSession(c);
    var j = {};
    try { j = JSON.parse(resp.payloadText || "{}"); } catch (e) { j = {}; }
    // Response (o/kGK.java): { common, result: [ { movieId, ... } ] }.
    var result = j.result;
    var entry = null;
    if (result && result.length !== undefined) {
        entry = result[0] || null;
    } else if (result && typeof result === "object") {
        entry = result;
    }
    var playbackError = playbackErrorText(entry);
    if (playbackError) throw new Error(playbackError);
    if (hasLicenceBytes(entry)) {
        throw new Error("Netflix returned licence bytes (licenseResponseBase64) bound to the CDM session that issued the challenge; UniFlix's player uses its own session, so no playable stream URL is available for this title");
    }
    var streamUrl = extractStreamUrl(entry) || extractStreamUrl(j);
    if (!streamUrl) {
        throw new Error("Netflix returned no stream URL for '" + title + "': " + String(resp.payloadText || "").slice(0, 300));
    }
    var resultOut = {
        streamUrl: streamUrl, title: title, licenseUrl: "",
        drmScheme: "widevine", licenseHeaders: {}, headers: {},
    };
    // Persist a fresh/renewed master token for the next call; the host
    // merges this `session` map into the stored addon config.
    if (c._sessionDirty && c.masterToken) {
        resultOut.session = {
            masterToken: c.masterToken, userIdToken: c.userIdToken || "",
            esn: c.esn || "", securityLevel: c.securityLevel || "",
        };
    }
    return JSON.stringify(resultOut);
    } finally {
        // Both CDM sessions opened in this call (the MSL crypto session
        // and the playback-challenge session) die here on every exit:
        // success, viewableId/licence/stream errors and MSL errors alike.
        if (playbackSessionId) closeWvSession(playbackSessionId);
        if (c) closeSession(c);
    }
}
// App-key keys the next sign-in/resolve needs, named (never valued) when
// any of them is missing from the saved config.
function missingAppKeys(c) {
    var missing = [];
    if (!c.appKey) missing.push("appKey");
    if (!c.appId) missing.push("appId");
    if (!c.appKeyVersion) missing.push("appKeyVersion");
    return missing;
}
function appKeyConfigFailure(missing) {
    return JSON.stringify({ ok: false, stage: "config",
        detail: "Netflix app key configuration incomplete: missing " + missing.join(", ") +
            "; add the missing key(s) in Advanced settings (JSON), then Save settings" });
}

// One sign-in attempt for a probe with no valid token: the returned
// session rides the probe result's `session` field, which the host
// persists like a resolve session. The login error text is kept
// verbatim; redaction of stored secrets is the host's job.
function probeLogin(config) {
    try {
        var session = JSON.parse(login(config || {}));
        return JSON.stringify({ ok: true, stage: "login",
            detail: "signed in to Netflix (probe login succeeded)", session: session });
    } catch (e) {
        return JSON.stringify({ ok: false, stage: "login",
            detail: e && e.message ? e.message : String(e) });
    }
}

// Health probe (host Test button). A valid unexpired token with the
// app keys present is a no-network fast path: a Netflix session's keys
// live in the CDM session that minted them, so presence is all that
// path can honestly verify. With no valid token, saved credentials
// plus the app keys get one login attempt, like resolve() self-heals.
function probe(config) {
    var c = cfg({ config: JSON.stringify(config || {}) });
    var missingKeys = missingAppKeys(c);
    var hasCredentials = !!(c.username && c.password);
    if (c.masterToken) {
        var info = masterTokenInfo(c);
        if (!info.valid) {
            return JSON.stringify({ ok: false, stage: "session",
                detail: "stored Netflix session is corrupt: the saved master token could not be read; sign in again in the addon settings" });
        }
        var nowSec = Math.floor(Date.now() / 1000);
        var expired = info.expiration > 0 && info.expiration <= nowSec;
        if (!expired) {
            if (missingKeys.length) return appKeyConfigFailure(missingKeys);
            return JSON.stringify({ ok: true, stage: "session",
                detail: "stored Netflix session present (presence-only check, no network call)" });
        }
        if (hasCredentials && !missingKeys.length) return probeLogin(config);
        if (hasCredentials) return appKeyConfigFailure(missingKeys);
        return JSON.stringify({ ok: false, stage: "session",
            detail: "stored Netflix master token expired; sign in again in the addon settings" });
    }
    if (hasCredentials && !missingKeys.length) return probeLogin(config);
    if (hasCredentials) return appKeyConfigFailure(missingKeys);
    return JSON.stringify({ ok: false, stage: "session",
        detail: "no stored Netflix session; sign in in the addon settings" });
}

function servers() { return JSON.stringify(["Netflix"]); }
// alternates surfaces resolve() failures instead of silently
// swallowing them into "[]"; the host maps a thrown alternates call
// to an empty list, so callers still get no alternates on failure,
// but the failure itself is no longer hidden at this contract level.
function alternates(args) { return JSON.stringify([JSON.parse(resolve(args))]); }
