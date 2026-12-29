//! Extended edge-case, corpus, and invariant tests for the pure-Rust syntax highlighter.

use super::highlight_source;
use super::languages::all_specs;

fn out(lang: &str, src: &str) -> Vec<i32> {
    let result = highlight_source(lang, src);
    assert!(result.is_some(), "expected Some for {lang:?}");
    result.unwrap_or_default()
}

fn spans<'a>(src: &'a str, v: &[i32]) -> Vec<(&'a str, i32)> {
    v.chunks_exact(3)
        .filter_map(|t| {
            let [s, e, k] = *t else {
                return None;
            };
            let su = usize::try_from(s).ok()?;
            let eu = usize::try_from(e).ok()?;
            Some((src.get(su..eu)?, k))
        })
        .collect()
}

fn assert_invariants(src: &str, v: &[i32]) {
    assert_eq!(v.len() % 3, 0);
    let mut prev_end: usize = 0;
    for t in v.chunks_exact(3) {
        let [s, e, k] = *t else {
            continue;
        };
        let su = usize::try_from(s).unwrap_or(usize::MAX);
        let eu = usize::try_from(e).unwrap_or(usize::MAX);
        assert!(su < eu, "invalid range {s}..{e}");
        assert!(su >= prev_end, "overlap: {su} < {prev_end}");
        assert!(eu <= src.len(), "end {eu} > len {}", src.len());
        assert!((0..=7).contains(&k), "invalid kind {k}");
        assert!(src.get(su..eu).is_some(), "non-char-boundary {su}..{eu}");
        prev_end = eu;
    }
}

#[test]
fn language_tables_are_strictly_sorted_for_binary_search() {
    for &(id, spec) in all_specs() {
        for (name, list) in [
            ("keywords", spec.keywords),
            ("constants", spec.constants),
            ("builtin_types", spec.builtin_types),
        ] {
            for pair in list.windows(2) {
                let Some([a, b]) = <&[&str; 2]>::try_from(pair).ok() else {
                    continue;
                };
                assert!(a < b, "{id} {name} not strictly sorted: {a:?} >= {b:?}");
            }
        }
    }
}

#[test]
fn rust_lifetimes_vs_char_literals_and_raw_strings() {
    let src = "fn f<'a, 'static>(s: &'a str) -> char { let r = r#\"hi \"q\"\"#; let b = b'x'; let u = '\\u{1F600}'; 'é' }";
    let v = out("rust", src);
    assert_invariants(src, &v);
    let toks = spans(src, &v);
    assert!(toks.contains(&("fn", 0)));
    assert!(toks.contains(&("f", 5)));
    assert!(toks.contains(&("str", 6)));
    assert!(toks.contains(&("char", 6)));
    assert!(toks.contains(&("r#\"hi \"q\"\"#", 1)));
    assert!(toks.contains(&("b'x'", 1)));
    assert!(toks.contains(&("'\\u{1F600}'", 1)));
    assert!(toks.contains(&("'é'", 1)));
    // Lifetimes must not be mis-scanned as unclosed strings.
    assert!(!toks.iter().any(|&(t, k)| k == 1 && t.contains("'a")));
}

#[test]
fn rust_nested_block_comments_and_attributes() {
    let src =
        "#![allow(unused)]\n#[derive(Debug)]\n/* outer /* inner */ still comment */ fn main() {}\n";
    let v = out("rust", src);
    assert_invariants(src, &v);
    let toks = spans(src, &v);
    assert!(toks.contains(&("#![allow(unused)]", 4)));
    assert!(toks.contains(&("#[derive(Debug)]", 4)));
    assert!(toks.contains(&("/* outer /* inner */ still comment */", 3)));
    assert!(toks.contains(&("fn", 0)));
    assert!(toks.contains(&("main", 5)));
}

#[test]
fn rust_ranges_and_numeric_variants() {
    let src = "let a = 0..10; let h = 0xFF_u32; let b = 0b1010_0101; let o = 0o755; let f = 3.14e-2_f64; let s = 42.to_string();";
    let v = out("rust", src);
    assert_invariants(src, &v);
    let toks = spans(src, &v);
    assert!(toks.contains(&("0", 2)));
    assert!(toks.contains(&("10", 2)));
    assert!(toks.contains(&("0xFF_u32", 2)));
    assert!(toks.contains(&("0b1010_0101", 2)));
    assert!(toks.contains(&("0o755", 2)));
    assert!(toks.contains(&("3.14e-2_f64", 2)));
    assert!(toks.contains(&("42", 2)));
    assert!(toks.contains(&("to_string", 5)));
}

#[test]
fn kotlin_nested_comments_raw_strings_and_properties() {
    let src = "/* a /* b */ c */\nval raw = \"\"\"hello \\\"world\\\"\"\"\"\nval x = obj.prop + obj.call(1_000L)\n";
    let v = out("kotlin", src);
    assert_invariants(src, &v);
    let toks = spans(src, &v);
    assert!(toks.contains(&("/* a /* b */ c */", 3)));
    assert!(toks.contains(&("val", 0)));
    assert!(toks.contains(&("\"\"\"hello \\\"world\\\"\"\"\"", 1)));
    assert!(toks.contains(&("prop", 7)));
    assert!(toks.contains(&("call", 5)));
    assert!(toks.contains(&("1_000L", 2)));
}

#[test]
fn python_prefixed_strings_decorators_and_constants() {
    let src = "@app.route\nclass Foo:\n    def f(self) -> int:\n        \"\"\"doc\"\"\"\n        a = f\"hi {x}\" + r'raw' + b\"by\" + fr'''tri'''\n        return self.val if True and not None else 0x10\n";
    let v = out("python", src);
    assert_invariants(src, &v);
    let toks = spans(src, &v);
    assert!(toks.contains(&("app", 4)));
    assert!(toks.contains(&("route", 4)));
    assert!(toks.contains(&("class", 0)));
    assert!(toks.contains(&("Foo", 6)));
    assert!(toks.contains(&("def", 0)));
    assert!(toks.contains(&("f", 5)));
    assert!(toks.contains(&("int", 6)));
    assert!(toks.contains(&("\"\"\"doc\"\"\"", 1)));
    assert!(toks.contains(&("f\"hi {x}\"", 1)));
    assert!(toks.contains(&("r'raw'", 1)));
    assert!(toks.contains(&("b\"by\"", 1)));
    assert!(toks.contains(&("fr'''tri'''", 1)));
    assert!(toks.contains(&("val", 7)));
    assert!(toks.contains(&("True", 2)));
    assert!(toks.contains(&("None", 2)));
    assert!(toks.contains(&("0x10", 2)));
}

#[test]
fn javascript_and_typescript_templates_and_constants() {
    let js = "const s = `hi ${a ? \"nested `x`\" : 'y'}`; console.log(true, null, undefined, 0xFF, obj.prop);";
    let v = out("javascript", js);
    assert_invariants(js, &v);
    let toks = spans(js, &v);
    assert!(toks.contains(&("const", 0)));
    assert!(toks.contains(&("`hi ${a ? \"nested `x`\" : 'y'}`", 1)));
    assert!(toks.contains(&("log", 5)));
    assert!(toks.contains(&("true", 2)));
    assert!(toks.contains(&("null", 2)));
    assert!(toks.contains(&("undefined", 2)));
    assert!(toks.contains(&("0xFF", 2)));
    assert!(toks.contains(&("prop", 7)));

    let ts = "@Component\nclass App implements OnInit { readonly id: number = 1; run(): Promise<void> {} }";
    let v = out("typescript", ts);
    assert_invariants(ts, &v);
    let toks = spans(ts, &v);
    assert!(toks.contains(&("Component", 4)));
    assert!(toks.contains(&("App", 6)));
    assert!(toks.contains(&("OnInit", 6)));
    assert!(toks.contains(&("readonly", 0)));
    assert!(toks.contains(&("id", 7)));
    assert!(toks.contains(&("number", 6)));
    assert!(toks.contains(&("run", 5)));
    assert!(toks.contains(&("Promise", 6)));
    assert!(toks.contains(&("void", 6)));
}

#[test]
fn go_raw_strings_runes_methods_and_constants() {
    let src = "package main\nfunc (f *Foo) Bar() string { s := `a\\nb`; r := 'x'; fmt.Println(f.X, nil, iota); return s }\n";
    let v = out("go", src);
    assert_invariants(src, &v);
    let toks = spans(src, &v);
    assert!(toks.contains(&("package", 0)));
    assert!(toks.contains(&("func", 0)));
    assert!(toks.contains(&("Foo", 6)));
    assert!(toks.contains(&("Bar", 5)));
    assert!(toks.contains(&("string", 6)));
    assert!(toks.contains(&("`a\\nb`", 1)));
    assert!(toks.contains(&("'x'", 1)));
    assert!(toks.contains(&("Println", 5)));
    assert!(toks.contains(&("X", 7)));
    assert!(toks.contains(&("nil", 2)));
    assert!(toks.contains(&("iota", 2)));
}

#[test]
fn cpp_preprocessor_raw_strings_and_arrow_members() {
    let src = "#include <vector>\n#define MAX 100\nconst char* r = R\"tag(a)b)tag\"; auto p = nullptr; int v = p->field;\n";
    let v = out("cpp", src);
    assert_invariants(src, &v);
    let toks = spans(src, &v);
    assert!(toks.contains(&("#include", 0)));
    assert!(toks.contains(&("<vector>", 1)));
    assert!(toks.contains(&("#define", 0)));
    assert!(toks.contains(&("MAX", 2)));
    assert!(toks.contains(&("100", 2)));
    assert!(toks.contains(&("R\"tag(a)b)tag\"", 1)));
    assert!(toks.contains(&("auto", 6)));
    assert!(toks.contains(&("nullptr", 2)));
    assert!(toks.contains(&("field", 7)));
}

#[test]
fn json_keys_values_escapes_and_negative_scientific() {
    let src = "{\"key\": \"val\\\"\\\\\", \"neg\": -3.14e+2, \"ok\": false, \"n\": null}\n";
    let v = out("json", src);
    assert_invariants(src, &v);
    let toks = spans(src, &v);
    assert_eq!(
        toks,
        vec![
            ("\"key\"", 1),
            ("\"val\\\"\\\\\"", 1),
            ("\"neg\"", 1),
            ("-3.14e+2", 2),
            ("\"ok\"", 1),
            ("false", 2),
            ("\"n\"", 1),
            ("null", 2),
        ]
    );
}

#[test]
fn unterminated_constructs_and_unicode_never_panic_or_loop() {
    let nasty: &[&str] = &[
        "\"unterminated string with é😀",
        "'unterminated char with 日本語",
        "/* unterminated /* nested comment 🚀",
        "r###\"unterminated raw string",
        "R\"delim(unterminated cpp raw",
        "#[unterminated(attr \"with string",
        "`unterminated template ${ { \"x",
        "\"\"\"unterminated triple",
        "'''unterminated single triple",
        "#include <unterminated",
        "let π = 3.14; // 日本語コメント 😀",
        "''''''\"\"\"\"\"\"///////#####@@@@@",
    ];
    for lang in
        ["kotlin", "java", "javascript", "typescript", "python", "rust", "go", "json", "c", "cpp"]
    {
        for &src in nasty {
            let v = out(lang, src);
            assert_invariants(src, &v);
        }
    }
}

#[test]
fn huge_input_completes_quickly_and_is_well_formed() {
    let line = "pub fn compute(x: i32) -> i32 { let s = \"hello\"; /* c */ x + 42 }\n";
    let mut big = String::with_capacity(line.len() * 3000);
    for _ in 0..3000 {
        big.push_str(line);
    }
    assert!(big.len() > 180_000);
    let v = out("rust", &big);
    assert_invariants(&big, &v);
    // Each line produces 9 tokens (pub, fn, compute, i32, i32, let, "hello", /* c */, 42).
    assert_eq!(v.len() / 3, 3000 * 9);
}

#[test]
fn real_code_corpus_all_ten_languages_and_self_source() {
    let self_rust = include_str!("lexer.rs");
    let v_rs = out("rust", self_rust);
    assert_invariants(self_rust, &v_rs);
    assert!(v_rs.len() / 3 > 300, "expected rich Rust token coverage on lexer.rs");

    let self_kt = include_str!("../../java/com/vayunmathur/code/util/TreeSitterNative.kt");
    let v_kt = out("kotlin", self_kt);
    assert_invariants(self_kt, &v_kt);
    let kt_toks = spans(self_kt, &v_kt);
    assert!(kt_toks.contains(&("package", 0)));
    assert!(kt_toks.contains(&("enum", 0)));
    assert!(kt_toks.contains(&("TsKind", 6)));
    assert!(kt_toks.contains(&("TreeSitterNative", 6)));
    assert!(kt_toks.contains(&("languageIdFor", 5)));
    assert!(kt_toks.contains(&("decodePackedSpans", 5)));
    assert!(kt_toks.contains(&("\"kotlin\"", 1)));
    assert!(kt_toks.contains(&("0x80", 2)));

    type BaselineCase<'a> = (&'a str, &'a str, &'a [(&'a str, i32)]);
    // Verify all 10 baseline snippets cover every expected token class cleanly.
    let baseline: &[BaselineCase<'_>] = &[
        (
            "kotlin",
            "@Deprecated(\"x\")\ndata class Foo(val x: Int) {\n    fun bar(): String = \"hi\" // c\n    /* a /* b */ c */ val n = 3.14; val b = true; val z = obj.prop\n}\n",
            &[("Deprecated", 4), ("data", 0), ("Foo", 6), ("bar", 5), ("\"hi\"", 1), ("// c", 3), ("3.14", 2), ("true", 2), ("prop", 7)],
        ),
        (
            "java",
            "@Override\npublic class Foo {\n    int x = 0xFF; float f = 1.5f; boolean ok = true; Object n = null;\n    String s = \"hi\"; char c = 'a'; // c\n    void bar() { obj.baz(1); }\n}\n",
            &[("Override", 4), ("public", 0), ("Foo", 6), ("int", 6), ("0xFF", 2), ("1.5f", 2), ("true", 2), ("null", 2), ("\"hi\"", 1), ("'a'", 1), ("// c", 3), ("bar", 5), ("baz", 5)],
        ),
        (
            "javascript",
            "import { a } from \"mod\";\nasync function foo(x) {\n    const s = `hi ${x}`; let n = 0xFF; // c\n    return obj.prop + console.log(true, null, undefined);\n}\n",
            &[("import", 0), ("\"mod\"", 1), ("foo", 5), ("`hi ${x}`", 1), ("0xFF", 2), ("// c", 3), ("prop", 7), ("log", 5), ("undefined", 2)],
        ),
        (
            "typescript",
            "interface Foo { x: number; }\ntype A = string | boolean;\nclass Bar implements Foo { x = 1; async run(): Promise<void> {} }\n",
            &[("interface", 0), ("Foo", 6), ("x", 7), ("number", 6), ("type", 0), ("A", 6), ("string", 6), ("boolean", 6), ("Bar", 6), ("run", 5), ("Promise", 6), ("void", 6)],
        ),
        (
            "python",
            "@dec\nclass Foo(Bar):\n    def bar(self, x: int) -> str:\n        \"\"\"doc\"\"\"\n        s = f\"hi {x}\" + r'raw' + b\"by\"\n        return self.prop if True and not None else 3.14 # c\n",
            &[("dec", 4), ("class", 0), ("Foo", 6), ("def", 0), ("bar", 5), ("int", 6), ("str", 6), ("\"\"\"doc\"\"\"", 1), ("f\"hi {x}\"", 1), ("prop", 7), ("True", 2), ("None", 2), ("3.14", 2), ("# c", 3)],
        ),
        (
            "rust",
            "#![allow(unused)]\n#[derive(Debug)]\npub struct Foo<'a> { x: &'a str, n: i32 }\nimpl<'a> Foo<'a> {\n    pub fn bar(&self) -> usize { /* a /* b */ c */ let r = r#\"hi \"q\"\"#; let c = 'a'; println!(\"{}\", self.n + 0xff + 1_000u32); 0 }\n}\n",
            &[("#![allow(unused)]", 4), ("#[derive(Debug)]", 4), ("pub", 0), ("Foo", 6), ("x", 7), ("str", 6), ("n", 7), ("i32", 6), ("bar", 5), ("/* a /* b */ c */", 3), ("r#\"hi \"q\"\"#", 1), ("'a'", 1), ("println", 5), ("0xff", 2), ("1_000u32", 2)],
        ),
        (
            "go",
            "package main\nimport \"fmt\"\ntype Foo struct { X int }\nfunc (f *Foo) Bar() string {\n    s := `raw`; r := 'a'; n := 0x10; b := true; var p *int = nil // c\n    fmt.Println(f.X, s, r, n, b, p)\n    return \"ok\"\n}\n",
            &[("package", 0), ("\"fmt\"", 1), ("Foo", 6), ("int", 6), ("Bar", 5), ("string", 6), ("`raw`", 1), ("'a'", 1), ("0x10", 2), ("true", 2), ("nil", 2), ("// c", 3), ("Println", 5), ("X", 7)],
        ),
        (
            "json",
            "{\"key\": 42, \"neg\": -3.14e+2, \"flag\": true, \"no\": false, \"empty\": null, \"arr\": [1, \"str\", \"esc\\\"\\\\\"]}\n",
            &[("\"key\"", 1), ("42", 2), ("-3.14e+2", 2), ("true", 2), ("false", 2), ("null", 2), ("\"esc\\\"\\\\\"", 1)],
        ),
        (
            "c",
            "#include <stdio.h>\n#define MAX 100\ntypedef struct { int x; } Point;\nstatic int main(void) { /* block */ char c = 'a'; float f = 1.5f; Point p; p.x = 0xFF; printf(\"hi\\n\"); return 0; }\n",
            &[("#include", 0), ("<stdio.h>", 1), ("#define", 0), ("MAX", 2), ("100", 2), ("Point", 6), ("main", 5), ("/* block */", 3), ("'a'", 2), ("1.5f", 2), ("x", 7), ("0xFF", 2), ("printf", 5), ("\"hi\\n\"", 1)],
        ),
        (
            "cpp",
            "#include <vector>\nnamespace ns {\ntemplate<typename T>\nclass Foo {\npublic:\n    int bar(const std::vector<T>& v) const { auto p = nullptr; bool ok = true; return 42; }\n};\n}\n",
            &[("#include", 0), ("<vector>", 1), ("namespace", 0), ("template", 0), ("typename", 0), ("T", 6), ("class", 0), ("Foo", 6), ("public", 0), ("int", 6), ("bar", 5), ("auto", 6), ("nullptr", 2), ("bool", 6), ("true", 2), ("return", 0), ("42", 2)],
        ),
    ];
    for &(lang, src, expected) in baseline {
        let v = out(lang, src);
        assert_invariants(src, &v);
        let toks = spans(src, &v);
        for &want in expected {
            assert!(toks.contains(&want), "{lang}: missing {want:?} in {toks:?}");
        }
    }
}
