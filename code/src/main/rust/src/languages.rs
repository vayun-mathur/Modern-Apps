//! Language specification type and lookup table for the 10 supported languages.

use crate::lang_jvm_web::{JAVA, JAVASCRIPT, KOTLIN, PYTHON, TYPESCRIPT};
use crate::lang_systems::{CPP, C_LANG, GO, JSON, RUST};

/// Lexical and token-classification specification for one language.
#[derive(Debug, Clone, Copy)]
pub(crate) struct LanguageSpec {
    /// `// ...` line comments.
    pub(crate) line_comment_slash: bool,
    /// `# ...` line comments (Python).
    pub(crate) line_comment_hash: bool,
    /// `/* ... */` block comments.
    pub(crate) block_comment: bool,
    /// Whether `/* ... */` block comments nest (Rust, Kotlin).
    pub(crate) nested_block_comment: bool,
    /// `""" ... """` triple-quoted double strings.
    pub(crate) triple_double_string: bool,
    /// Whether `""" ... """` interprets backslash escapes (false for Kotlin raw strings).
    pub(crate) triple_double_escaped: bool,
    /// `''' ... '''` triple-quoted single strings (Python).
    pub(crate) triple_single_string: bool,
    /// `'...'` multi-character string literals (JavaScript, TypeScript, Python).
    pub(crate) single_quote_string: bool,
    /// `'a'` character/rune literals.
    pub(crate) single_quote_char: bool,
    /// Emit character literals as `KIND_NUMBER` (C/C++) rather than `KIND_STRING`.
    pub(crate) char_kind_is_number: bool,
    /// Backtick template literals with escapes and `${...}` (JavaScript, TypeScript).
    pub(crate) backtick_template: bool,
    /// Backtick raw strings without escapes (Go).
    pub(crate) backtick_raw: bool,
    /// Rust raw/byte/C strings (`r#"..."#`, `b"..."`, `br#"..."#`, `c"..."`).
    pub(crate) rust_raw_strings: bool,
    /// Rust lifetime vs character literal disambiguation (`'a` vs `'a'`).
    pub(crate) rust_lifetimes: bool,
    /// Rust outer/inner attributes (`#[...]`, `#![...]`).
    pub(crate) rust_attributes: bool,
    /// Rust macro invocations (`ident!`).
    pub(crate) rust_macros: bool,
    /// Python prefixed strings (`f""`, `r""`, `b""`, `fr""`, etc.).
    pub(crate) python_string_prefixes: bool,
    /// C++ raw and prefixed strings (`R"(...)"`, `u8"..."`, `L"..."`, etc.).
    pub(crate) cpp_raw_strings: bool,
    /// C/C++ preprocessor directives (`#include <...>`, `#define`, etc.).
    pub(crate) c_preprocessor: bool,
    /// `@Annotation` / `@decorator` syntax.
    pub(crate) at_annotations: bool,
    /// JSON-only fast scanner mode.
    pub(crate) json_mode: bool,
    /// Allow `$` in identifiers (Java, JavaScript, TypeScript).
    pub(crate) ident_allows_dollar: bool,
    /// `->` member access (C, C++).
    pub(crate) arrow_member: bool,
    /// Sorted list of keywords (`KIND_KEYWORD`).
    pub(crate) keywords: &'static [&'static str],
    /// Sorted list of boolean/null/constant literals (`KIND_NUMBER`).
    pub(crate) constants: &'static [&'static str],
    /// Sorted list of builtin/primitive types (`KIND_TYPE`).
    pub(crate) builtin_types: &'static [&'static str],
    /// Keywords that introduce a function identifier (`fn`, `fun`, `def`, `func`, `function`).
    pub(crate) fn_decl_keywords: &'static [&'static str],
    /// Keywords that introduce a type identifier (`class`, `struct`, `interface`, etc.).
    pub(crate) type_decl_keywords: &'static [&'static str],
    /// Modifiers that may precede a struct/class field inside braces.
    pub(crate) field_modifiers: &'static [&'static str],
}

/// Default empty specification used as a base via struct-update syntax.
pub(crate) const BASE: LanguageSpec = LanguageSpec {
    line_comment_slash: false,
    line_comment_hash: false,
    block_comment: false,
    nested_block_comment: false,
    triple_double_string: false,
    triple_double_escaped: false,
    triple_single_string: false,
    single_quote_string: false,
    single_quote_char: false,
    char_kind_is_number: false,
    backtick_template: false,
    backtick_raw: false,
    rust_raw_strings: false,
    rust_lifetimes: false,
    rust_attributes: false,
    rust_macros: false,
    python_string_prefixes: false,
    cpp_raw_strings: false,
    c_preprocessor: false,
    at_annotations: false,
    json_mode: false,
    ident_allows_dollar: false,
    arrow_member: false,
    keywords: &[],
    constants: &[],
    builtin_types: &[],
    fn_decl_keywords: &[],
    type_decl_keywords: &[],
    field_modifiers: &[],
};

impl LanguageSpec {
    /// Checks whether `word` is a keyword in this language.
    #[inline]
    pub(crate) fn is_keyword(&self, word: &str) -> bool {
        self.keywords.binary_search(&word).is_ok()
    }

    /// Checks whether `word` is a constant literal (`true`, `false`, `null`, ...).
    #[inline]
    pub(crate) fn is_constant(&self, word: &str) -> bool {
        self.constants.binary_search(&word).is_ok()
    }

    /// Checks whether `word` is a builtin/primitive type.
    #[inline]
    pub(crate) fn is_builtin_type(&self, word: &str) -> bool {
        self.builtin_types.binary_search(&word).is_ok()
    }

    /// Checks whether `word` introduces a function name.
    #[inline]
    pub(crate) fn is_fn_decl_keyword(&self, word: &str) -> bool {
        self.fn_decl_keywords.contains(&word)
    }

    /// Checks whether `word` introduces a type name.
    #[inline]
    pub(crate) fn is_type_decl_keyword(&self, word: &str) -> bool {
        self.type_decl_keywords.contains(&word)
    }

    /// Checks whether `word` is a modifier allowed before a field declaration.
    #[inline]
    pub(crate) fn is_field_modifier(&self, word: &str) -> bool {
        self.field_modifiers.contains(&word)
    }
}

/// Resolves a canonical language id (`TreeSitterNative.languageIdFor`) to its specification.
pub(crate) fn lookup(id: &str) -> Option<&'static LanguageSpec> {
    match id {
        "kotlin" => Some(&KOTLIN),
        "java" => Some(&JAVA),
        "javascript" => Some(&JAVASCRIPT),
        "typescript" => Some(&TYPESCRIPT),
        "python" => Some(&PYTHON),
        "rust" => Some(&RUST),
        "go" => Some(&GO),
        "json" => Some(&JSON),
        "c" => Some(&C_LANG),
        "cpp" => Some(&CPP),
        _ => None,
    }
}

/// Returns all 10 `(language_id, spec)` pairs (used by tests to verify sorted tables).
#[cfg(test)]
pub(crate) fn all_specs() -> &'static [(&'static str, &'static LanguageSpec)] {
    &[
        ("kotlin", &KOTLIN),
        ("java", &JAVA),
        ("javascript", &JAVASCRIPT),
        ("typescript", &TYPESCRIPT),
        ("python", &PYTHON),
        ("rust", &RUST),
        ("go", &GO),
        ("json", &JSON),
        ("c", &C_LANG),
        ("cpp", &CPP),
    ]
}
