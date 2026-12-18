//! Adobe Standard 14 ("Core 14") font glyph-width metrics.
//!
//! When a PDF references one of the 14 standard fonts (Helvetica, Times,
//! Courier, Symbol, ZapfDingbats and their bold/italic variants) without
//! embedding it *and* without supplying a `/Widths` array, a conforming reader
//! is expected to fall back to the publicly-standardized AFM metrics for that
//! face. This module provides those metrics as pure data so a non-embedded
//! standard font can still be spaced correctly.
//!
//! Widths are returned in *text-space units* (AFM units / 1000.0), so e.g. the
//! Helvetica space glyph is `0.278`. Values are the canonical Adobe AFM
//! `WX` numbers keyed by glyph name (the AFM `N` field).
//!
//! Pure data + lookup: no I/O, no external dependencies.

use std::collections::HashMap;

/// Returns a map of glyph-name -> advance width (in text-space units, i.e.
/// AFM width / 1000.0) for the given base font name, or `None` if the name does
/// not resolve to one of the Adobe Core-14 faces.
///
/// The name is matched case-insensitively and tolerates subset prefixes
/// (`ABCDEF+Helvetica`) and common style suffixes. Standard substitution
/// aliases are honoured (Arial -> Helvetica, TimesNewRoman -> Times, etc.).
pub(crate) fn standard_14_widths(base_font: &str) -> Option<HashMap<String, f64>> {
    let face = resolve_face(base_font)?;
    Some(match face {
        Face::Helvetica => build(HELVETICA),
        Face::HelveticaBold => build(HELVETICA_BOLD),
        Face::HelveticaOblique => build(HELVETICA),
        Face::HelveticaBoldOblique => build(HELVETICA_BOLD),
        Face::TimesRoman => build(TIMES_ROMAN),
        Face::TimesBold => build(TIMES_BOLD),
        Face::TimesItalic => build(TIMES_ITALIC),
        Face::TimesBoldItalic => build(TIMES_BOLD_ITALIC),
        Face::Courier => build_courier(),
        Face::Symbol => build(SYMBOL),
        Face::ZapfDingbats => build(ZAPF_DINGBATS),
    })
}

/// The canonical Core-14 face a base-font name resolves to. Oblique variants of
/// Helvetica share the upright metrics, so they map onto the same tables; they
/// are kept as distinct variants for clarity at the call site.
enum Face {
    Helvetica,
    HelveticaBold,
    HelveticaOblique,
    HelveticaBoldOblique,
    TimesRoman,
    TimesBold,
    TimesItalic,
    TimesBoldItalic,
    Courier,
    Symbol,
    ZapfDingbats,
}

/// Maps a (possibly subset-tagged / aliased) base-font name onto a Core-14 face.
fn resolve_face(base_font: &str) -> Option<Face> {
    // Strip a subset prefix like "ABCDEF+" then lowercase for matching.
    let name = base_font.split('+').next_back().unwrap_or(base_font);
    let n = name.to_ascii_lowercase();

    let bold = n.contains("bold");
    let italic = n.contains("italic") || n.contains("oblique");

    // Order matters: check the specific decorative faces before the text families.
    if n.contains("zapf") || n.contains("dingbat") {
        return Some(Face::ZapfDingbats);
    }
    if n.contains("symbol") {
        return Some(Face::Symbol);
    }
    // "monotype" is a foundry name, not a monospaced face: Monotype Corsiva is a
    // script font and must not be given Courier's uniform 600-unit advance.
    if n.contains("courier")
        || n.contains("lucidaconsole")
        || n.contains("consolas")
        || (n.contains("mono") && !n.contains("monotype"))
    {
        return Some(Face::Courier);
    }
    // "sans" wins over "serif" because "sans-serif" contains both, and this test
    // runs first: without the exclusion every sans-serif face took Times metrics.
    if n.contains("times")
        || n.contains("cambria")
        || n.contains("georgia")
        || n.contains("garamond")
        || n.contains("palatino")
        || n.contains("antiqua")
        || n.contains("minion")
        || n.contains("bookman")
        || n.contains("century") && !n.contains("gothic")
        || (n.contains("serif") && !n.contains("sans"))
    {
        return Some(match (bold, italic) {
            (true, true) => Face::TimesBoldItalic,
            (true, false) => Face::TimesBold,
            (false, true) => Face::TimesItalic,
            (false, false) => Face::TimesRoman,
        });
    }
    if n.contains("helvetica")
        || n.contains("arial")
        || n.contains("calibri")
        || n.contains("trebuchet")
        || n.contains("verdana")
        || n.contains("tahoma")
        || n.contains("impact")
        || n.contains("centurygothic")
        || n.contains("gillsans")
        || n.contains("segoe")
        || n.contains("lucida")
        || n.contains("roboto")
        || n.contains("sans")
    {
        return Some(match (bold, italic) {
            (true, true) => Face::HelveticaBoldOblique,
            (true, false) => Face::HelveticaBold,
            (false, true) => Face::HelveticaOblique,
            (false, false) => Face::Helvetica,
        });
    }
    None
}

/// Fallback AFM width table by generic family (`0`=sans, `1`=serif, `2`=mono)
/// and style when a non-embedded font has no `/Widths` and isn't a known face.
pub(crate) fn fallback_family_widths(family: u8, bold: bool, italic: bool) -> HashMap<String, f64> {
    match family {
        2 => build_courier(),
        1 => match (bold, italic) {
            (true, true) => build(TIMES_BOLD_ITALIC),
            (true, false) => build(TIMES_BOLD),
            (false, true) => build(TIMES_ITALIC),
            (false, false) => build(TIMES_ROMAN),
        },
        _ => {
            if bold {
                build(HELVETICA_BOLD)
            } else {
                build(HELVETICA)
            }
        }
    }
}

/// Builds a glyph-name -> text-space-width map from an AFM `(name, WX)` slice.
fn build(entries: &[(&str, u16)]) -> HashMap<String, f64> {
    entries.iter().map(|(name, wx)| ((*name).to_string(), f64::from(*wx) / 1000.0)).collect()
}

/// Courier and its variants are monospaced: every glyph advances 600 AFM units
/// (0.6). We synthesize the map from the full glyph-name set so any WinAnsi /
/// StandardEncoding name resolves to the correct 0.6.
fn build_courier() -> HashMap<String, f64> {
    HELVETICA.iter().map(|(name, _)| ((*name).to_string(), 0.6)).collect()
}

// ---------------------------------------------------------------------------
// Canonical Adobe Core-14 AFM widths (name, WX-in-1000-units).
//
// These are the published, standardized AFM `WX` values. Covers the full
// StandardEncoding / WinAnsi Latin set (ASCII 0x20-0x7E plus common Latin-1
// accented glyphs and punctuation).
// ---------------------------------------------------------------------------

include!("afm_part1.rs");
include!("afm_part2.rs");
include!("afm_part3.rs");
include!("afm_part4.rs");
