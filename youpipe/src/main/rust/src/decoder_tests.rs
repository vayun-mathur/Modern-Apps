//! Comprehensive unit tests for the local pure-Rust YouTube `base.js` decoder.

use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Mutex, MutexGuard};

use crate::decoder::{
    clear_caches, decode, decode_batch, deobfuscate_throttling, player_metadata, throttling_param,
    url_encode, Param,
};
use crate::http::{Error, HttpClient, Request, Response, Result};

static TEST_LOCK: Mutex<()> = Mutex::new(());

fn lock_and_clear() -> MutexGuard<'static, ()> {
    let g = TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    clear_caches();
    g
}

struct MockYoutube {
    iframe_api: Result<(u16, String)>,
    embed_html: Result<(u16, String)>,
    base_js: Result<(u16, String)>,
    base_js_hits: AtomicUsize,
    iframe_hits: AtomicUsize,
    embed_hits: AtomicUsize,
}

impl MockYoutube {
    fn with_classic(player_id: &str, base_js: &str) -> Self {
        Self {
            iframe_api: Ok((
                200,
                format!(
                    r#"var scriptUrl = 'https:\/\/www.youtube.com\/s\/player\/{player_id}\/www-widgetapi.vflset\/www-widgetapi.js';"#
                ),
            )),
            embed_html: Ok((404, String::new())),
            base_js: Ok((200, base_js.to_string())),
            base_js_hits: AtomicUsize::new(0),
            iframe_hits: AtomicUsize::new(0),
            embed_hits: AtomicUsize::new(0),
        }
    }
}

impl HttpClient for MockYoutube {
    fn execute(&self, request: Request<'_>) -> Result<Response> {
        let pick = if request.url.contains("/iframe_api") {
            self.iframe_hits.fetch_add(1, Ordering::SeqCst);
            &self.iframe_api
        } else if request.url.contains("/embed/") {
            self.embed_hits.fetch_add(1, Ordering::SeqCst);
            &self.embed_html
        } else if request.url.contains("base.js") {
            self.base_js_hits.fetch_add(1, Ordering::SeqCst);
            &self.base_js
        } else {
            return Err(Error::Network(format!("unexpected URL: {}", request.url)));
        };
        match pick {
            Ok((code, body)) => Ok(Response {
                code: *code,
                body: body.as_bytes().to_vec(),
                latest_url: request.url,
                headers: Default::default(),
            }),
            Err(e) => Err(Error::Network(e.to_string())),
        }
    }
}

/// Classic NewPipe/yt-dlp style `base.js` with `signatureTimestamp`, `sig` helper object, and
/// classic `enhanced_except_` `n`-parameter array-of-functions solver.
const CLASSIC_BASE_JS: &str = r#"
var _yt_player={};
(function(g){
var cfg={signatureTimestamp:20662};
var XY={
  r:function(a){a.reverse()},
  s:function(a,b){a.splice(0,b)},
  w:function(a,b){var c=a[0];a[0]=a[b%a.length];a[b%a.length]=c}
};
var decSig=function(a){a=a.split("");XY.s(a,1);XY.w(a,2);XY.r(a);return a.join("")};
c&&(c=decSig(decodeURIComponent(c)));
var decN=function(a){
  var b=a.split(""),c=[
    function(d){d.reverse()},
    function(d,e){d.push(d.shift());d.unshift(e)},
    "Z",
    function(d){d.splice(0,1)}
  ];
  c[0](b);
  c[1](b,c[2]);
  try{
    if(a.length<2){throw new Error("short");}
  }catch(d){
    return "enhanced_except_classic-"+a;
  }
  return b.join("");
};
var nArr=[decN];
b&&(b=nArr[0](b));
})(_yt_player);
"#;

/// Modern 2024-2026 lookup-table `base.js` exercising:
/// - global string table `var Q="...".split(";")`
/// - `String.prototype.split.call`, `Array.prototype.splice.call`
/// - self-referential array `c[0]=c`, closures, `indexOf`, `String.fromCharCode`, bitwise XOR,
///   `new Date("...")`, `push`/`shift`/`unshift`/`reverse`, and `try/catch`
const MODERN_BASE_JS: &str = r#"
var _yt_player={};
(function(g){
var Q="split;join;reverse;splice;push;shift;unshift;indexOf;fromCharCode;charCodeAt;enhanced_except_modern-;abcde;n".split(";");
var meta={signatureTimestamp:21450};
var $H={
  m1:function(a,b){Array.prototype[Q[3]].call(a,0,b)},
  m2:function(a){a[Q[2]]()},
  m3:function(a,b){var t=a[0];a[0]=a[b%a.length];a[b%a.length]=t}
};
var sigFn=function(a){a=a[Q[0]]("");$H.m3(a,3);$H.m1(a,1);$H.m2(a);return a[Q[1]]("")};
if(s){a.set("sig",encodeURIComponent(sigFn(s)));}
var nCore=function(a){
  var b=String.prototype[Q[0]].call(a,""),
      c=[
        null,
        function(d,e){
          var idx=d[Q[7]](e);
          if(idx>=0){d[Q[3]](idx,1);d[Q[4]](e);}
        },
        function(d,k){
          var code=(d[0][Q[9]](0)^k)&0x7f;
          if(code>=33&&code<=126){d[0]=String[Q[8]](code);}
        },
        function(d){
          var ts=new Date("1970-01-01T00:00:01.000Z")/1e3;
          for(var i=0;i<ts;i++){d[Q[6]](d.pop());}
        },
        "b"
      ];
  c[0]=c;
  try{
    c[0][1](b,c[4]);
    c[0][2](b,1);
    c[0][3](b);
  }catch(e){
    return Q[10]+a;
  }
  return b[Q[1]]("");
};
var nWrap=[nCore];
(b=d.get(Q[12]))&&(b=nWrap[0](b));
})(_yt_player);
"#;

#[test]
fn iframe_api_discovery_and_sts_extraction() {
    let _g = lock_and_clear();
    let mock = MockYoutube::with_classic("bed7a914", CLASSIC_BASE_JS);
    let meta = player_metadata(&mock).unwrap();
    assert_eq!(meta.player_id, "bed7a914");
    assert_eq!(meta.signature_timestamp, 20662);
    assert_eq!(mock.iframe_hits.load(Ordering::SeqCst), 1);
    assert_eq!(mock.embed_hits.load(Ordering::SeqCst), 0);
    assert_eq!(mock.base_js_hits.load(Ordering::SeqCst), 1);

    // Second call hits 24h cache with zero additional HTTP requests.
    let meta2 = player_metadata(&mock).unwrap();
    assert_eq!(meta2.player_id, "bed7a914");
    assert_eq!(mock.base_js_hits.load(Ordering::SeqCst), 1);
}

#[test]
fn embed_html_fallback_when_iframe_api_fails() {
    let _g = lock_and_clear();
    let mock = MockYoutube {
        iframe_api: Err(Error::Network("iframe_api blocked".into())),
        embed_html: Ok((
            200,
            r#"<html><script>ytcfg.set({"jsUrl":"\/s\/player\/ab12cd34\/player_ias.vflset\/en_US\/base.js"});</script></html>"#.into(),
        )),
        base_js: Ok((200, CLASSIC_BASE_JS.into())),
        base_js_hits: AtomicUsize::new(0),
        iframe_hits: AtomicUsize::new(0),
        embed_hits: AtomicUsize::new(0),
    };
    let meta = player_metadata(&mock).unwrap();
    assert_eq!(meta.player_id, "ab12cd34");
    assert_eq!(meta.signature_timestamp, 20662);
    assert_eq!(mock.iframe_hits.load(Ordering::SeqCst), 1);
    assert_eq!(mock.embed_hits.load(Ordering::SeqCst), 1);
    assert_eq!(mock.base_js_hits.load(Ordering::SeqCst), 1);
}

#[test]
fn missing_signature_timestamp_fails_cleanly() {
    let _g = lock_and_clear();
    let mock = MockYoutube::with_classic("nosts123", "var _yt_player = {};");
    let err = player_metadata(&mock).unwrap_err();
    assert!(err.to_string().contains("signatureTimestamp"), "got: {err}");
}

#[test]
fn classic_sig_and_n_deobfuscation_in_js_engine() {
    let _g = lock_and_clear();
    let mock = MockYoutube::with_classic("bed7a914", CLASSIC_BASE_JS);

    // Classic sig: "abcdef" -> splice(0,1)="bcdef" -> swap(0,2)="dcbef" -> reverse="febcd"
    let sig = decode(&mock, "bed7a914", Param::Signature, "abcdef").unwrap();
    assert_eq!(sig, "febcd");

    // Classic n: "1234" -> reverse="4321" -> push(shift)="3214" -> unshift("Z")="Z3214"
    let n = decode(&mock, "bed7a914", Param::Throttling, "1234").unwrap();
    assert_eq!(n, "Z3214");

    // `base.js` was fetched only once for both sig and n.
    assert_eq!(mock.base_js_hits.load(Ordering::SeqCst), 1);
}

#[test]
fn modern_lookup_table_sig_and_n_deobfuscation() {
    let _g = lock_and_clear();
    let mock = MockYoutube::with_classic("mod2026a", MODERN_BASE_JS);

    let meta = player_metadata(&mock).unwrap();
    assert_eq!(meta.player_id, "mod2026a");
    assert_eq!(meta.signature_timestamp, 21450);

    // Modern sig: "ABCDE" -> swap(0,3)="DBCAE" -> splice(0,1)="BCAE" -> reverse="EACB"
    let sig = decode(&mock, "mod2026a", Param::Signature, "ABCDE").unwrap();
    assert_eq!(sig, "EACB");

    // Modern n: "abcd"
    //   1. move "b" to end -> ["a","c","d","b"]
    //   2. xor d[0] ('a'=97 ^ 1 = 96 = '`') -> ["`","c","d","b"]
    //   3. rotate right by ts=1 -> ["b","`","c","d"] -> "b`cd"
    let n = decode(&mock, "mod2026a", Param::Throttling, "abcd").unwrap();
    assert_eq!(n, "b`cd");

    // Safe quoting of special characters in input (quotes, backslash, newline) does not break JS.
    let sig_special = decode(&mock, "mod2026a", Param::Signature, r#"a"b\c'd"#).unwrap();
    assert_eq!(sig_special.len(), 6);

    assert_eq!(mock.base_js_hits.load(Ordering::SeqCst), 1);
}

#[test]
fn batch_decode_fetches_player_once_and_reuses_cache() {
    let _g = lock_and_clear();
    let mock = MockYoutube::with_classic("batch001", CLASSIC_BASE_JS);

    let first = decode_batch(
        &mock,
        "batch001",
        &["abcdef".into(), "123456".into()],
        &["1234".into(), "abcd".into()],
    )
    .unwrap();
    assert_eq!(first.signatures.get("abcdef").map(String::as_str), Some("febcd"));
    assert_eq!(first.signatures.get("123456").map(String::as_str), Some("65234"));
    assert_eq!(first.n_parameters.get("1234").map(String::as_str), Some("Z3214"));
    assert_eq!(first.n_parameters.get("abcd").map(String::as_str), Some("Zcbad"));
    assert_eq!(mock.base_js_hits.load(Ordering::SeqCst), 1);

    // Re-decoding cached values hits zero HTTP even if client returns error.
    let failing = MockYoutube {
        iframe_api: Err(Error::Network("offline".into())),
        embed_html: Err(Error::Network("offline".into())),
        base_js: Err(Error::Network("offline".into())),
        base_js_hits: AtomicUsize::new(0),
        iframe_hits: AtomicUsize::new(0),
        embed_hits: AtomicUsize::new(0),
    };
    let second = decode_batch(&failing, "batch001", &["abcdef".into()], &["1234".into()]).unwrap();
    assert_eq!(second.signatures.get("abcdef").map(String::as_str), Some("febcd"));
    assert_eq!(second.n_parameters.get("1234").map(String::as_str), Some("Z3214"));
    assert_eq!(failing.base_js_hits.load(Ordering::SeqCst), 0);
}

#[test]
fn malformed_base_js_missing_solver_and_js_timeout_fail_cleanly() {
    let _g = lock_and_clear();
    // 1. Missing solver
    let no_solver = MockYoutube::with_classic("nosolv01", "var x = {signatureTimestamp: 100};");
    assert!(decode(&no_solver, "nosolv01", Param::Signature, "abc").is_err());
    assert!(decode(&no_solver, "nosolv01", Param::Throttling, "abc").is_err());

    // 2. Internal JS exception caught by YouTube's `enhanced_except_` fallback becomes an error
    let classic = MockYoutube::with_classic("bed7a914", CLASSIC_BASE_JS);
    let err = decode(&classic, "bed7a914", Param::Throttling, "").unwrap_err();
    assert!(err.to_string().contains("enhanced_except_"), "got: {err}");

    // 3. Infinite loop in extracted solver trips the 200 ms JS deadline
    let hanging_js = r#"
var x = {signatureTimestamp: 200};
var decN = function(a) {
  try { while (true) {} } catch(d) { return "enhanced_except_hang-" + a; }
};
"#;
    let hanging = MockYoutube::with_classic("hang0001", hanging_js);
    let err = decode(&hanging, "hang0001", Param::Throttling, "abc").unwrap_err();
    assert!(
        err.to_string().to_lowercase().contains("time")
            || err.to_string().to_lowercase().contains("deadline"),
        "expected timeout error, got: {err}"
    );

    // 4. Non-200 base.js response fails cleanly
    let not_found = MockYoutube {
        iframe_api: Ok((404, String::new())),
        embed_html: Ok((404, String::new())),
        base_js: Ok((404, "Not Found".into())),
        base_js_hits: AtomicUsize::new(0),
        iframe_hits: AtomicUsize::new(0),
        embed_hits: AtomicUsize::new(0),
    };
    let err = decode(&not_found, "missing1", Param::Throttling, "x").unwrap_err();
    assert!(err.to_string().contains("404"), "got: {err}");
}

#[test]
fn throttling_param_extraction_and_url_rewriting() {
    let _g = lock_and_clear();
    assert_eq!(throttling_param("https://x/y?a=1&n=ABC&b=2").as_deref(), Some("ABC"));
    assert_eq!(throttling_param("https://x/y?n=ABC").as_deref(), Some("ABC"));
    assert_eq!(throttling_param("https://x/y?a=1"), None);
    assert_eq!(throttling_param("https://x/y?cpn=ABC"), None);

    assert_eq!(url_encode("a+b/c=d"), "a%2Bb%2Fc%3Dd");
    assert_eq!(url_encode("plain-Value_1.0~"), "plain-Value_1.0~");

    let mock = MockYoutube::with_classic("bed7a914", CLASSIC_BASE_JS);
    let no_n = "https://example.com/videoplayback?itag=18";
    assert_eq!(deobfuscate_throttling(&mock, "bed7a914", no_n).unwrap(), no_n);

    // Only the `n=` query value changes; path/other query params with identical text stay intact.
    let url = "https://example.com/1234/videoplayback?id=1234&n=1234&sig=1234";
    assert_eq!(
        deobfuscate_throttling(&mock, "bed7a914", url).unwrap(),
        "https://example.com/1234/videoplayback?id=1234&n=Z3214&sig=1234"
    );
}
