//! Fuzz harness and regression tests for the `uniflix_js` pure-Rust JavaScript engine.
//!
//! Exposes libFuzzer/`cargo-fuzz`-ready entry points ([`fuzz_one`] and [`fuzz_one_source`])
//! plus a deterministic seeded mutation driver (`FUZZ_ITERS`, default `3_000`) and targeted
//! regressions for parser/evaluator stack overflows, cyclic coercions, and budget bypasses.

use std::time::{Duration, Instant};

use uniflix_js::budget::CancelToken;
use uniflix_js::{eval_plugin, eval_script, EvalConfig};

/// Default number of deterministic seeded fuzz iterations when `FUZZ_ITERS` is unset.
const DEFAULT_FUZZ_ITERS: usize = 3_000;
/// Tight per-iteration wall-clock timeout enforced by the engine (50 ms).
const FUZZ_TIMEOUT_MS: u64 = 50;
/// Tight per-iteration live heap cap enforced by the engine (4 MiB).
const FUZZ_MEMORY_LIMIT_BYTES: usize = 4 * 1024 * 1024;
/// Tight per-iteration stack budget enforced by the engine (64 KiB).
const FUZZ_MAX_STACK_BYTES: usize = 64 * 1024;
/// Hard per-iteration wall-clock ceiling (timeout + scheduling slack in debug builds).
const MAX_ITER_WALL_TIME: Duration = Duration::from_millis(500);

fn fuzz_config() -> EvalConfig {
    EvalConfig {
        timeout_ms: FUZZ_TIMEOUT_MS,
        memory_limit_bytes: FUZZ_MEMORY_LIMIT_BYTES,
        max_stack_bytes: FUZZ_MAX_STACK_BYTES,
        cancel: CancelToken::new(),
    }
}

/// Fuzz entry point for arbitrary raw bytes (libFuzzer / `cargo-fuzz` compatible).
///
/// Decodes `data` lossily to UTF-8 and runs [`fuzz_one_source`], guaranteeing zero panics,
/// zero native stack overflows, and bounded resource usage.
pub fn fuzz_one(data: &[u8]) {
    let src = String::from_utf8_lossy(data);
    fuzz_one_source(&src);
}

/// Fuzz entry point for a JavaScript source string under strict time, heap, and stack caps.
pub fn fuzz_one_source(src: &str) {
    if let Ok(val) = eval_script(src, fuzz_config(), None) {
        let _ = val.to_js_string();
    }
    if src.contains("resolve") {
        let _ = eval_plugin(src, "resolve", Some(r#"{"title":"t"}"#), true, fuzz_config(), None);
    }
}

/// Deterministic 64-bit SplitMix/XorShift PRNG (zero external dependencies).
struct Rng(u64);

impl Rng {
    fn new(seed: u64) -> Self {
        Self(seed | 1)
    }

    fn next_u64(&mut self) -> u64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.0 = x;
        x.wrapping_mul(0x2545_F491_4F6C_DD1D)
    }

    fn gen_range(&mut self, upper: usize) -> usize {
        if upper <= 1 {
            0
        } else {
            (self.next_u64() as usize) % upper
        }
    }

    fn pick<'a, T>(&mut self, slice: &'a [T]) -> Option<&'a T> {
        slice.get(self.gen_range(slice.len()))
    }
}

/// Curated JS seed corpus: plugin-like code, built-ins, grammar edges, and hostile inputs.
const SEEDS: &[&str] = &[
    // Real plugin-style code: closures, destructuring, spread, optional chaining, JSON, base64.
    r#"function make(base){let n=base;return (x=1,...r)=>({s:`${n+x}:${r.join('-')}`,a:[...r,n]});}
       const f=make(10); const {s,a:[h,...t]}=f(2,3,4); JSON.stringify({s,h,t,b:btoa("hi")});"#,
    r#"function resolve(args){const o={a:{b:[1,2,3]}}; const v=o?.a?.b?.[1]??9;
       return JSON.stringify({v,u:encodeURIComponent("a b/c?d=1"),d:decodeURIComponent("%61%62")});}"#,
    // Try/catch/finally, switch, labeled loops, for-in, for-of, do-while.
    r#"let out=[]; outer: for(let i=0;i<5;i++){switch(i){case 1:continue outer;case 3:break outer;
       default:out.push(i);}} let k=[]; for(let p in {x:1,y:2}) k.push(p);
       try{throw new TypeError("boom");}catch(e){out.push(e.message);}finally{out.push(9);} out;"#,
    r#"let i=0,s=0; do{i++; if(i===2) continue; s+=i;}while(i<5); for(const c of "abc") s+=c.charCodeAt(0); s;"#,
    // Regexes, String methods, replacement callbacks, split/match/search/exec.
    r#"const r=/([a-z]+)(\d+)/gi; const m="ab12 cd34".match(r);
       const rep="ab12 cd34".replace(/([a-z]+)(\d+)/g,(all,a,b)=>`${b}_${a}`);
       const e=r.exec("xy99"); JSON.stringify({m,rep,idx:e?.index,s:"a,b,,c".split(/,/)});"#,
    // Array builtins, sort comparator, flat/flatMap, splice, reduce, Map, Set.
    r#"const a=[3,1,4,1,5]; a.sort((x,y)=>y-x); a.splice(1,1,9,8);
       const m=new Map([["k",1],["j",2]]); const st=new Set([1,2,2,3]);
       JSON.stringify([a.flatMap(x=>[x,x*2]),a.reduce((p,c)=>p+c,0),m.get("k"),st.size]);"#,
    // TypedArray, ArrayBuffer, DataView, Date, Math, Number, escape/unescape, atob.
    r#"const ab=new ArrayBuffer(8); const dv=new DataView(ab); dv.setUint32(0,0x12345678,false);
       const u8=new Uint8Array(ab); const d=new Date("2024-02-29T12:34:56.500Z");
       [dv.getUint16(0,false),u8[0],d.getUTCFullYear(),Math.imul(3,4),(255).toString(16),
        unescape(escape("a b\u00e9")),atob(btoa("hello"))].join("|");"#,
    // Object statics, Function call/apply/bind, prototype pollution guard.
    r#"const o=Object.assign({},{a:1},{b:2}); o.__proto__={pwn:1};
       const fn=function(x,y){return this.a+x+y;}.bind(o,10);
       [Object.keys(o),Object.values(o),Object.entries(o),fn.call(null,5),fn.apply(null,[6])];"#,
    // JSON.parse reviver + JSON.stringify indent + special numbers.
    r#"const x=JSON.parse('{"a":1,"b":[2,3,null,true]}',(k,v)=>typeof v==="number"?v*2:v);
       JSON.stringify(x,null,2);"#,
    // Cyclic arrays, cyclic Error, cyclic JSON.stringify.
    r#"const a=[]; a.push(a); try{JSON.stringify(a);}catch(e){} [a.toString(),a.join("-"),+a,a.flat(8)];"#,
    r#"const o={}; o.self=o; try{JSON.stringify(o);}catch(e){e.message;}"#,
    r#"const e=new Error("x"); e.message=e; e.name=e; ""+e;"#,
    // Pathological loops, recursion, and allocation bombs (must hit budget cleanly).
    r#"while(true){}"#,
    r#"for(;;){}"#,
    r#"function f(n){return f(n+1);} f(0);"#,
    r#""a".repeat(1e9);"#,
    r#"let s="x"; for(let i=0;i<40;i++) s+=s;"#,
    r#"let a=[]; while(true) a.push("abcdefgh".repeat(64));"#,
    r#""a".padStart(1e12,"xy");"#,
    r#"Array.from({length:1e20});"#,
    // Regex & string edge cases.
    r#"new RegExp("a{100000}");"#,
    r#"/((((a+)+)+)+)$/.test("aaaaaaaaaaaaaaaaaaaa!");"#,
    r#""a".repeat(50000).replaceAll("a","b".repeat(5000));"#,
    r#"String.fromCharCode(0xD800,0xDC00,0xD800,0).codePointAt(0);"#,
    // Overflow & weird syntax edges.
    r#"const a=[]; a["18446744073709551615"]=1; a.length;"#,
    r#"new DataView(new ArrayBuffer(8)).getUint16(Infinity);"#,
    r#"new Date(2024,1e20); new Date(1e20,5,1); new Date(-1e20,0,1);"#,
    r#"/* block */ const x=0x1_ff+0b1010+0o77+.5e-2; `\u{1F600}\x41${`${x}`}`;"#,
    r#"async function resolve(){return "{}";} resolve;"#,
    r#"let [a,,b=1,...r]=[10,20]; const {x:y=2,...z}={w:3}; [a,b,r,y,z];"#,
];

/// Tab-delimited JS grammar/token fragments injected by grammar-level mutations.
const TOKEN_BANK: &str = concat!(
    "(\t)\t{\t}\t[\t]\t;\t,\t.\t?.\t...\t=>\t?\t:\t??\t??=\t&&\t||\t===\t!==\t**\t++\t--\t",
    "!\t~\t+\t-\t/\t`\t${\tvar \tlet \tconst \tfunction \tasync \treturn \tthrow \ttry{\t",
    "}catch(e){\t}finally{\twhile(\tfor(\tswitch(\tcase \tdefault:\tnew \ttypeof \tdelete \t",
    "void \t in \t of \t instanceof \tnull\tundefined\ttrue\tfalse\tNaN\tInfinity\t-Infinity\t",
    "1e20\t18446744073709551615\tJSON.stringify(\tJSON.parse(\t.toString()\t.join()\t",
    ".flat(128)\t.repeat(1e9)\t.padStart(1e12)\t.bind(null)\t.replaceAll('a','bb')\t",
    "new RegExp('a{99999}')\tnew DataView(new ArrayBuffer(8)).getUint32(Infinity)\t",
    "Array.from({length:1e20})"
);

fn pick_token(rng: &mut Rng) -> &'static str {
    let count = TOKEN_BANK.split('\t').count();
    TOKEN_BANK.split('\t').nth(rng.gen_range(count)).unwrap_or(";")
}

/// Byte-level mutation over raw input bytes (may produce invalid UTF-8 and control chars).
fn mutate_bytes(rng: &mut Rng, base: &[u8], other: &[u8]) -> Vec<u8> {
    let mut buf = base.to_vec();
    let ops = 1 + rng.gen_range(4);
    for _ in 0..ops {
        match rng.gen_range(7) {
            0 if !buf.is_empty() => {
                // Bit flip.
                let idx = rng.gen_range(buf.len());
                if let Some(b) = buf.get_mut(idx) {
                    *b ^= 1u8 << (rng.gen_range(8) as u32);
                }
            }
            1 if !buf.is_empty() => {
                // Overwrite with tricky byte (NUL, control, quote, slash, high UTF-8).
                const INTERESTING: &[u8] = &[
                    0x00, 0x0a, 0x0d, 0x1b, b'"', b'\'', b'`', b'\\', b'/', b'{', b'}', 0x80, 0xc0,
                    0xed, 0xff,
                ];
                let idx = rng.gen_range(buf.len());
                if let (Some(slot), Some(&val)) = (buf.get_mut(idx), rng.pick(INTERESTING)) {
                    *slot = val;
                }
            }
            2 => {
                // Insert random/tricky byte slice (including invalid UTF-8 sequences).
                let idx = rng.gen_range(buf.len() + 1);
                let chunk: &[u8] = match rng.gen_range(5) {
                    0 => b"\x00\xff\xfe",
                    1 => b"\xed\xa0\x80", // lone UTF-16 high surrogate in UTF-8
                    2 => b"\xe2\x80\xa8", // U+2028 line separator
                    3 => b"\\u{10ffff}",
                    _ => b"/${`\\/",
                };
                if buf.len() + chunk.len() <= 8_192 {
                    let _ = buf.splice(idx..idx, chunk.iter().copied());
                }
            }
            3 if buf.len() > 2 => {
                // Delete random slice.
                let a = rng.gen_range(buf.len());
                let max_del = (buf.len() - a).min(32);
                let del = 1 + rng.gen_range(max_del);
                let _ = buf.drain(a..(a + del).min(buf.len()));
            }
            4 if !buf.is_empty() && buf.len() < 4_096 => {
                // Duplicate slice.
                let a = rng.gen_range(buf.len());
                let len = (1 + rng.gen_range(24)).min(buf.len() - a);
                let slice: Vec<u8> = buf.get(a..a + len).map(|s| s.to_vec()).unwrap_or_default();
                let dst = rng.gen_range(buf.len() + 1);
                let _ = buf.splice(dst..dst, slice);
            }
            5 if !other.is_empty() => {
                // Splice prefix of `buf` with suffix of `other`.
                let split_a = rng.gen_range(buf.len() + 1);
                let split_b = rng.gen_range(other.len());
                buf.truncate(split_a);
                if let Some(tail) = other.get(split_b..) {
                    let take = tail.len().min(4_096usize.saturating_sub(buf.len()));
                    if let Some(part) = tail.get(..take) {
                        buf.extend_from_slice(part);
                    }
                }
            }
            _ => {
                // Repeat a short token burst.
                let tok = pick_token(rng);
                let reps = 1 + rng.gen_range(24);
                let idx = rng.gen_range(buf.len() + 1);
                let burst = tok.repeat(reps);
                if buf.len() + burst.len() <= 8_192 {
                    let _ = buf.splice(idx..idx, burst.as_bytes().iter().copied());
                }
            }
        }
    }
    buf
}

/// Grammar / token-level & deep-nesting mutation over valid UTF-8 JS snippets.
fn mutate_grammar(rng: &mut Rng, seed_a: &str, seed_b: &str) -> String {
    match rng.gen_range(6) {
        0 => {
            // Deep nesting stress (parens, brackets, braces, templates, unary, new, **, chains).
            let depth = 16 + rng.gen_range(260);
            match rng.gen_range(9) {
                0 => format!("{}1{}", "(".repeat(depth), ")".repeat(depth)),
                1 => format!("{}1{}", "[".repeat(depth), "]".repeat(depth)),
                2 => format!("{};{}", "{".repeat(depth), "}".repeat(depth)),
                3 => format!("{}1", "!".repeat(depth)),
                4 => format!("{}Object", "new ".repeat(depth)),
                5 => format!("{}1", "2**".repeat(depth)),
                6 => format!("const a={{}}; a{}", ".x".repeat(depth)),
                7 => format!("let {}x{}=1;", "[".repeat(depth), "]".repeat(depth)),
                _ => format!("{}1{}", "`${".repeat(depth), "}`".repeat(depth)),
            }
        }
        1 => {
            // Nested parenthesised assignments (arrow-function backtracking stress).
            let depth = 8 + rng.gen_range(40);
            let mut s = String::new();
            for i in 0..depth {
                s.push_str(&format!("(v{i}="));
            }
            s.push('1');
            for _ in 0..depth {
                s.push(')');
            }
            if rng.gen_range(2) == 0 {
                s.push_str("=>1");
            }
            s
        }
        2 => {
            // Token-level splice between two seeds with random operator/builtin injection.
            let mid_a = floor_char_boundary(seed_a, rng.gen_range(seed_a.len() + 1));
            let mid_b = floor_char_boundary(seed_b, rng.gen_range(seed_b.len() + 1));
            let tok = pick_token(rng);
            let left = seed_a.get(..mid_a).unwrap_or("");
            let right = seed_b.get(mid_b..).unwrap_or("");
            format!("{left}{tok}{right}")
        }
        3 => {
            // Random token soup expression/statement program.
            let count = 4 + rng.gen_range(48);
            let mut out = String::new();
            for _ in 0..count {
                out.push_str(pick_token(rng));
            }
            out
        }
        4 => {
            // Wrap seed in a closure / try-catch / arrow / loop / template.
            match rng.gen_range(4) {
                0 => format!("(function(){{ {seed_a} }})()"),
                1 => format!("try{{ {seed_a} }}catch(e){{ {seed_b} }}"),
                2 => format!("const f=(x=1)=>{{ {seed_a} }}; f();"),
                _ => format!("for(let i=0;i<3;i++){{ {seed_a} }}"),
            }
        }
        _ => {
            // Cyclic / DAG container stress combined with a seed.
            let depth = 4 + rng.gen_range(24);
            format!(
                "let a=['x']; for(let i=0;i<{depth};i++) a=[a,a]; a.push(a); \
                 try{{ JSON.stringify(a); }}catch(e){{}} a.toString(); a.join(','); a.flat(16); {seed_a}"
            )
        }
    }
}

fn floor_char_boundary(s: &str, mut idx: usize) -> usize {
    idx = idx.min(s.len());
    while idx > 0 && !s.is_char_boundary(idx) {
        idx -= 1;
    }
    idx
}

fn read_fuzz_iters() -> usize {
    std::env::var("FUZZ_ITERS")
        .ok()
        .and_then(|v| v.parse::<usize>().ok())
        .filter(|&n| n > 0)
        .unwrap_or(DEFAULT_FUZZ_ITERS)
}

#[test]
fn fuzz_js_seed_corpus() {
    for (idx, seed) in SEEDS.iter().enumerate() {
        let start = Instant::now();
        fuzz_one_source(seed);
        let elapsed = start.elapsed();
        assert!(
            elapsed <= MAX_ITER_WALL_TIME,
            "seed #{idx} exceeded wall-clock bound ({elapsed:?} > {MAX_ITER_WALL_TIME:?}): {seed}"
        );
    }
    // Raw byte seeds: invalid UTF-8, NUL bytes, control chars, truncated escapes.
    let byte_seeds: &[&[u8]] = &[
        b"",
        b"\x00\x00\x00",
        b"\xff\xfe\xfd\x80\xc0",
        b"var s = \"\x00\x01\x02\xed\xa0\x80\"; s;",
        b"`\x00${1+\xff}`",
        b"/[\x00-\xff]/gi.test(\"\x00\")",
        b"/* unterminated \xff",
        b"\"\\u{1234",
    ];
    for (idx, bytes) in byte_seeds.iter().enumerate() {
        let start = Instant::now();
        fuzz_one(bytes);
        let elapsed = start.elapsed();
        assert!(
            elapsed <= MAX_ITER_WALL_TIME,
            "byte seed #{idx} exceeded wall-clock bound ({elapsed:?})"
        );
    }
}

#[test]
fn fuzz_js_seeded_mutations() {
    let iters = read_fuzz_iters();
    let mut rng = Rng::new(0xD1B5_4A32_D192_ED03);
    for i in 0..iters {
        let seed_a = rng.pick(SEEDS).copied().unwrap_or("");
        let seed_b = rng.pick(SEEDS).copied().unwrap_or("");
        let start = Instant::now();
        if i % 2 == 0 {
            let mutated = mutate_bytes(&mut rng, seed_a.as_bytes(), seed_b.as_bytes());
            fuzz_one(&mutated);
        } else {
            let mutated = mutate_grammar(&mut rng, seed_a, seed_b);
            fuzz_one_source(&mutated);
        }
        let elapsed = start.elapsed();
        assert!(
            elapsed <= MAX_ITER_WALL_TIME,
            "fuzz iteration #{i} exceeded wall-clock bound ({elapsed:?} > {MAX_ITER_WALL_TIME:?})"
        );
    }
}

#[test]
fn regression_parser_deep_nesting_and_chains() {
    let cases = [
        format!("{}1", "!".repeat(4_000)),
        format!("{}Object", "new ".repeat(4_000)),
        format!("{}1", "2**".repeat(4_000)),
        format!("1{}", "+1".repeat(4_000)),
        format!("const a={{}}; a{}", ".b".repeat(4_000)),
        format!("const f=()=>f; f{}", "()".repeat(4_000)),
        format!("let {}x{}=1;", "[".repeat(4_000), "]".repeat(4_000)),
        format!("{}1{}", "(".repeat(4_000), ")".repeat(4_000)),
        format!("{}1{}", "`${".repeat(4_000), "}`".repeat(4_000)),
        // Exponential arrow backtracking trap (35 nested parenthesised assignments, no `=>`).
        format!("{}1{}", "(a=".repeat(35), ")".repeat(35)),
    ];
    for (idx, src) in cases.iter().enumerate() {
        let start = Instant::now();
        let res = eval_script(src, fuzz_config(), None);
        let elapsed = start.elapsed();
        assert!(elapsed <= MAX_ITER_WALL_TIME, "parser regression #{idx} hung ({elapsed:?})");
        // Deep nesting cases must cleanly reject with SyntaxError; arrow trap evaluates fast.
        if idx < 9 {
            assert!(res.is_err(), "expected syntax depth rejection for case #{idx}");
        }
    }
}

#[test]
fn regression_cyclic_values_and_dag_blowup() {
    let cases = [
        // Cyclic array coercions & flat.
        "const a=[]; a.push(a); [a.toString(), a.join(','), +a, a.flat(128)];",
        // Cyclic array exponential flat(128).
        "const a=[]; a.push(a); a.push(a); a.flat(128);",
        // Cyclic Error object message/name & uncaught throw.
        "const e=new Error('x'); e.message=e; e.name=e; throw e;",
        // Cyclic mutation inside JSON.parse reviver.
        r#"JSON.parse('{"a":1,"b":{}}', function(k,v){ if(k==="a") this.b.self=this.b; return v; });"#,
        // Non-cyclic DAG 2^30 leaves in JSON.stringify and Array.prototype.join.
        "let a=['xxxxxxxx']; for(let i=0;i<30;i++) a=[a,a]; JSON.stringify(a);",
        "let a=['xxxxxxxx']; for(let i=0;i<30;i++) a=[a,a]; a.join('');",
    ];
    for (idx, src) in cases.iter().enumerate() {
        let start = Instant::now();
        fuzz_one_source(src);
        let elapsed = start.elapsed();
        assert!(
            elapsed <= MAX_ITER_WALL_TIME,
            "cyclic/DAG regression #{idx} hung ({elapsed:?}): {src}"
        );
    }
}

#[test]
fn regression_eval_depth_and_bound_fn_stack() {
    // Combined nested AST expression inside recursive JS calls.
    let nested_rec = format!(
        "function f(n){{ return n>0 ? {}f(n-1){} : 0; }} f(200);",
        "(1+".repeat(40),
        ")".repeat(40)
    );
    let bound_chain = "let f=()=>1; for(let i=0;i<5000;i++) f=f.bind(null); f();";
    for (idx, src) in [nested_rec.as_str(), bound_chain].iter().enumerate() {
        let start = Instant::now();
        let res = eval_script(src, fuzz_config(), None);
        let elapsed = start.elapsed();
        assert!(res.is_err(), "stack regression #{idx} should fail cleanly under budget");
        assert!(elapsed <= MAX_ITER_WALL_TIME, "stack regression #{idx} hung ({elapsed:?})");
    }
    // Deep non-cyclic array/object chains must drop iteratively without overflowing the stack.
    for src in [
        "let a=[]; for(let i=0;i<10000;i++) a=[a]; 1;",
        "let o={}; for(let i=0;i<10000;i++) o={n:o}; 1;",
    ] {
        let start = Instant::now();
        fuzz_one_source(src);
        assert!(start.elapsed() <= MAX_ITER_WALL_TIME, "deep-drop regression hung: {src}");
    }
}

#[test]
fn regression_integer_overflow_and_oom_bypasses() {
    let cases = [
        // Integer overflow panics in debug builds.
        r#"const a=[]; a["18446744073709551615"]=1;"#,
        "new DataView(new ArrayBuffer(8)).getUint16(Infinity);",
        "new DataView(new ArrayBuffer(8)).setUint32(1e30, 0);",
        "new Date(2024, 1e20);",
        "new Date(1e20, 5, 1);",
        "new Date(-1e20, 0, 1);",
        // OOM / memory-cap & timeout bypasses.
        "Array.from({ length: 1e20 });",
        r#""a".padStart(1e12, "x");"#,
        r#""a".padEnd(Infinity, "x");"#,
        r#""a".repeat(100000).replaceAll("a", "b".repeat(10000));"#,
        r#"new RegExp("a{100000}");"#,
        r#"const s="x".repeat(1024*1024); s.concat(s,s,s,s,s,s);"#,
        r#"const s="x".repeat(1024*1024); `${s}${s}${s}${s}${s}${s}`;"#,
        "new Set(Array.from({length: 50000}, (_, i) => i));",
    ];
    for (idx, src) in cases.iter().enumerate() {
        let start = Instant::now();
        fuzz_one_source(src);
        let elapsed = start.elapsed();
        assert!(
            elapsed <= MAX_ITER_WALL_TIME,
            "overflow/OOM regression #{idx} hung ({elapsed:?}): {src}"
        );
    }
}
