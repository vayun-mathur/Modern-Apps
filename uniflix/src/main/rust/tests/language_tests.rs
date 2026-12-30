//! Language, scoping, operator, and built-in unit tests for `uniflix_js`.

use uniflix_js::{eval_script, EvalConfig};

fn run_str(code: &str) -> String {
    let res = eval_script(code, EvalConfig::default(), None);
    assert!(res.is_ok(), "JS failed: {:?}", res.err());
    res.map_or_else(|_| String::new(), |v| v.to_js_string())
}

#[test]
fn closures_scoping_and_hoisting() {
    let out = run_str(
        r#"
        var hoistedResult = add(20, 22);
        function add(a, b) { return a + b; }
        function makeCounter(start) {
            let n = start;
            return () => { n += 1; return n; };
        }
        const c = makeCounter(10);
        const a = c();
        const b = c();
        let x = 1;
        { let x = 99; }
        var v = 5;
        { var v = 7; }
        JSON.stringify({ hoistedResult, a, b, x, v });
        "#,
    );
    assert_eq!(out, r#"{"hoistedResult":42,"a":11,"b":12,"x":1,"v":7}"#);
}

#[test]
fn es6_syntax_templates_destructuring_spread_defaults_optional_nullish() {
    let out = run_str(
        r#"
        const greet = (name = "world", ...rest) => `hi ${name}:${rest.join("-")}`;
        const [first, , third = 30, ...tail] = [10, 20, undefined, 40, 50];
        const { a, b: renamed = 99, ...objRest } = { a: 1, c: 3, d: 4 };
        const obj = { nested: { val: 7 } };
        const missing = null;
        const opt1 = obj?.nested?.val;
        const opt2 = missing?.nested?.val ?? "fallback";
        const zero = 0 ?? 42;
        const merged = [...[1, 2], 3, ...[4]];
        const objMerged = { ...{ x: 1 }, y: 2 };
        JSON.stringify({
            g: greet(undefined, "a", "b"),
            first, third, tail, a, renamed, objRest,
            opt1, opt2, zero, merged, objMerged
        });
        "#,
    );
    assert_eq!(
        out,
        r#"{"g":"hi world:a-b","first":10,"third":30,"tail":[40,50],"a":1,"renamed":99,"objRest":{"c":3,"d":4},"opt1":7,"opt2":"fallback","zero":0,"merged":[1,2,3,4],"objMerged":{"x":1,"y":2}}"#
    );
}

#[test]
fn array_methods_comprehensive() {
    let out = run_str(
        r#"
        const nums = [3, 1, 4, 1, 5, 9];
        const mapped = nums.map(x => x * 2);
        const filtered = nums.filter(x => x > 3);
        const sum = nums.reduce((acc, x) => acc + x, 0);
        const found = nums.find(x => x > 4);
        const hasNine = nums.some(x => x === 9);
        const allPos = nums.every(x => x > 0);
        const sliced = nums.slice(1, 4);
        const copy = [...nums];
        const spliced = copy.splice(2, 2, 99);
        const sorted = [10, 2, 30, 1].sort((a, b) => a - b);
        const flat = [1, 2, 3].flatMap(x => [x, x * 10]);
        JSON.stringify({
            mapped, filtered, sum, found, hasNine, allPos,
            sliced, spliced, copy, sorted, flat, joined: sorted.join("|")
        });
        "#,
    );
    assert_eq!(
        out,
        r#"{"mapped":[6,2,8,2,10,18],"filtered":[4,5,9],"sum":23,"found":5,"hasNine":true,"allPos":true,"sliced":[1,4,1],"spliced":[4,1],"copy":[3,1,99,5,9],"sorted":[1,2,10,30],"flat":[1,10,2,20,3,30],"joined":"1|2|10|30"}"#
    );
}

#[test]
fn object_and_string_methods() {
    let out = run_str(
        r#"
        const o = { a: 1, b: 2 };
        const keys = Object.keys(o);
        const vals = Object.values(o);
        const entries = Object.entries(o);
        const assigned = Object.assign({}, o, { c: 3 });
        const fromE = Object.fromEntries([["k1", "v1"], ["k2", "v2"]]);
        const s = "  Hello, World! 2026  ";
        const trimmed = s.trim();
        const replaced = trimmed.replace(/[0-9]+/g, "XXXX");
        const matched = trimmed.match(/(\w+),\s*(\w+)/);
        const split = "a:b:c".split(":");
        JSON.stringify({
            keys, vals, entries, assigned, fromE,
            slice: trimmed.slice(0, 5),
            sub: trimmed.substring(7, 12),
            idx: trimmed.indexOf("World"),
            pad: "7".padStart(3, "0"),
            sw: trimmed.startsWith("Hello"),
            ew: trimmed.endsWith("2026"),
            replaced,
            m0: matched[0], m1: matched[1], m2: matched[2], mi: matched.index,
            split
        });
        "#,
    );
    assert_eq!(
        out,
        r#"{"keys":["a","b"],"vals":[1,2],"entries":[["a",1],["b",2]],"assigned":{"a":1,"b":2,"c":3},"fromE":{"k1":"v1","k2":"v2"},"slice":"Hello","sub":"World","idx":7,"pad":"007","sw":true,"ew":true,"replaced":"Hello, World! XXXX","m0":"Hello, World","m1":"Hello","m2":"World","mi":0,"split":["a","b","c"]}"#
    );
}

#[test]
fn control_flow_try_catch_finally_for_of_in_switch() {
    let out = run_str(
        r#"
        let log = [];
        try {
            log.push("try");
            throw new Error("boom");
        } catch (e) {
            log.push("catch:" + e.message);
        } finally {
            log.push("finally");
        }
        let ofSum = 0;
        for (const v of [10, 20, 30]) ofSum += v;
        let inKeys = [];
        for (var k in { x: 1, y: 2 }) inKeys.push(k);
        function classify(n) {
            switch (n) {
                case 1: return "one";
                case 2:
                case 3: return "two-or-three";
                default: return "other";
            }
        }
        JSON.stringify({ log, ofSum, inKeys, s1: classify(1), s2: classify(2), s3: classify(9) });
        "#,
    );
    assert_eq!(
        out,
        r#"{"log":["try","catch:boom","finally"],"ofSum":60,"inKeys":["x","y"],"s1":"one","s2":"two-or-three","s3":"other"}"#
    );
}

#[test]
fn typed_arrays_dataview_date_math_uri_and_proto_safety() {
    let out = run_str(
        r#"
        var buf = new Uint8Array(8);
        var dv = new DataView(buf.buffer);
        dv.setUint32(0, 0x12345678);
        dv.setUint32(4, 0x9abcdef0);
        var readBack = dv.getUint32(0);
        var pre1970 = new Date(-100000000000).getUTCFullYear();
        var iso = new Date(0).toISOString();
        var encoded = encodeURIComponent("a b+c/d");
        var decoded = decodeURIComponent(encoded);
        var u = unescape(encodeURIComponent("café"));
        var utf8Len = u.length;
        var a = {};
        a["__proto__"] = { polluted: true };
        var b = {};
        JSON.stringify({
            b0: buf[0], b1: buf[1], b2: buf[2], b3: buf[3],
            readBack,
            pre1970,
            iso,
            encoded,
            decoded,
            utf8Len,
            polluted: b.polluted === true,
            mathFloor: Math.floor(3.9),
            hex: (255).toString(16)
        });
        "#,
    );
    assert_eq!(
        out,
        r#"{"b0":18,"b1":52,"b2":86,"b3":120,"readBack":305419896,"pre1970":1966,"iso":"1970-01-01T00:00:00.000Z","encoded":"a%20b%2Bc%2Fd","decoded":"a b+c/d","utf8Len":5,"polluted":false,"mathFloor":3,"hex":"ff"}"#
    );
}
