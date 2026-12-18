// Predefined Adobe/CJK binary CMap reader and lazy cache (pdf.js bcmap format).
// Decodes `BCMAP_ARCHIVE_ZLIB_B64` (fonts_part10.rs) on first use so every
// predefined CMap (Identity, Uni*, RKSJ, GBK, Big5, UHC, EUC, Adobe-*-UCS2)
// resolves exact code->CID and CID->Unicode mappings without shipping multi-MB
// uncompressed tables.

pub(crate) mod bcmap {
    use super::cmap::{EncodingCMap, UnicodeCMapMode};
    use std::collections::HashMap;
    use std::sync::{Arc, Mutex, OnceLock};

    const UCS2_NAMES: [&str; 4] =
        ["Adobe-GB1-UCS2", "Adobe-CNS1-UCS2", "Adobe-Japan1-UCS2", "Adobe-Korea1-UCS2"];

    struct Archive {
        raw: HashMap<String, Vec<u8>>,
        uni_deltas: HashMap<String, (u8, Vec<(u32, u16)>)>,
    }

    static ARCHIVE: OnceLock<Archive> = OnceLock::new();
    static UCS2_CACHE: OnceLock<Mutex<HashMap<String, Arc<HashMap<u32, String>>>>> =
        OnceLock::new();
    static UNI_CID_CACHE: OnceLock<Mutex<HashMap<String, Arc<HashMap<u32, u32>>>>> =
        OnceLock::new();
    static CMAP_CACHE: OnceLock<Mutex<HashMap<String, Arc<EncodingCMap>>>> = OnceLock::new();

    fn read_varint(b: &[u8], pos: &mut usize) -> u32 {
        let mut v = 0u32;
        let mut shift = 0u32;
        while *pos < b.len() {
            let byte = b[*pos];
            *pos += 1;
            v |= ((byte & 0x7F) as u32) << shift;
            if byte & 0x80 == 0 {
                break;
            }
            shift = (shift + 7).min(28);
        }
        v
    }

    fn archive() -> &'static Archive {
        ARCHIVE.get_or_init(|| {
            let data = crate::glyphlist::inflate_zlib_b64(super::BCMAP_ARCHIVE_ZLIB_B64);
            let mut raw = HashMap::new();
            let mut uni_deltas = HashMap::new();
            if data.len() < 2 {
                return Archive { raw, uni_deltas };
            }
            let count = u16::from_be_bytes([data[0], data[1]]) as usize;
            let mut pos = 2usize;
            for _ in 0..count {
                if pos + 2 > data.len() {
                    break;
                }
                let kind = data[pos];
                let nlen = data[pos + 1] as usize;
                pos += 2;
                if pos + nlen + 4 > data.len() {
                    break;
                }
                let name = String::from_utf8_lossy(&data[pos..pos + nlen]).into_owned();
                pos += nlen;
                let plen =
                    u32::from_be_bytes([data[pos], data[pos + 1], data[pos + 2], data[pos + 3]])
                        as usize;
                pos += 4;
                if pos + plen > data.len() {
                    break;
                }
                let payload = &data[pos..pos + plen];
                pos += plen;
                if kind == 0 {
                    raw.insert(name, payload.to_vec());
                } else if kind == 1 && !payload.is_empty() {
                    let ucs2_id = payload[0];
                    let mut p = 1usize;
                    let dcount = read_varint(payload, &mut p) as usize;
                    let mut diffs = Vec::with_capacity(dcount.min(65536));
                    let mut cp = 0u32;
                    for _ in 0..dcount {
                        cp = cp.wrapping_add(read_varint(payload, &mut p));
                        if p + 2 > payload.len() {
                            break;
                        }
                        let cid = u16::from_be_bytes([payload[p], payload[p + 1]]);
                        p += 2;
                        diffs.push((cp, cid));
                    }
                    uni_deltas.insert(name, (ucs2_id, diffs));
                }
            }
            Archive { raw, uni_deltas }
        })
    }

    include!("fonts_part12.rs");

    /// Load a predefined `Adobe-{GB1,CNS1,Japan1,Korea1}-UCS2` CID -> Unicode map.
    pub(crate) fn load_ucs2_map(name: &str) -> Option<Arc<HashMap<u32, String>>> {
        let cache = UCS2_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
        if let Ok(guard) = cache.lock() {
            if let Some(hit) = guard.get(name) {
                return Some(hit.clone());
            }
        }
        let raw = archive().raw.get(name)?;
        let parsed = decode_raw_bcmap(raw)?;
        let arc = Arc::new(parsed.bf);
        if let Ok(mut guard) = cache.lock() {
            guard.insert(name.to_string(), arc.clone());
        }
        Some(arc)
    }

    /// Load a `Uni*-UTF32-H` Unicode-scalar -> CID map (built from inverted UCS2 + delta).
    fn load_uni_cid_map(utf32_name: &str) -> Option<Arc<HashMap<u32, u32>>> {
        let cache = UNI_CID_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
        if let Ok(guard) = cache.lock() {
            if let Some(hit) = guard.get(utf32_name) {
                return Some(hit.clone());
            }
        }
        let (ucs2_id, diffs) = archive().uni_deltas.get(utf32_name)?;
        let ucs2_name = *UCS2_NAMES.get(*ucs2_id as usize)?;
        let ucs2 = load_ucs2_map(ucs2_name)?;
        let mut cids: Vec<u32> = ucs2.keys().copied().collect();
        cids.sort_unstable();
        let mut inv: HashMap<u32, u32> = HashMap::with_capacity(ucs2.len());
        for cid in cids {
            if let Some(s) = ucs2.get(&cid) {
                let mut cs = s.chars();
                if let (Some(c), None) = (cs.next(), cs.next()) {
                    inv.entry(c as u32).or_insert(cid);
                }
            }
        }
        for &(cp, cid) in diffs {
            if cid == 0xFFFF {
                inv.remove(&cp);
            } else {
                inv.insert(cp, cid as u32);
            }
        }
        let arc = Arc::new(inv);
        if let Ok(mut guard) = cache.lock() {
            guard.insert(utf32_name.to_string(), arc.clone());
        }
        Some(arc)
    }

    /// Map a `Uni*-{UCS2,UTF16,UTF8,UTF32}-H` CMap name to its `(utf32_base_name, mode, codespace)`.
    fn uni_base_info(name: &str) -> Option<(&'static str, UnicodeCMapMode, Vec<(u32, u32, u8)>)> {
        let (family, rest) = if let Some(r) = name.strip_prefix("UniGB-") {
            ("UniGB-UTF32-H", r)
        } else if let Some(r) = name.strip_prefix("UniCNS-") {
            ("UniCNS-UTF32-H", r)
        } else if let Some(r) = name.strip_prefix("UniJIS2004-") {
            ("UniJIS2004-UTF32-H", r)
        } else if let Some(r) = name.strip_prefix("UniJISX02132004-") {
            ("UniJISX02132004-UTF32-H", r)
        } else if let Some(r) = name.strip_prefix("UniJISX0213-") {
            ("UniJISX0213-UTF32-H", r)
        } else if let Some(r) = name.strip_prefix("UniJIS-") {
            ("UniJIS-UTF32-H", r)
        } else if let Some(r) = name.strip_prefix("UniKS-") {
            ("UniKS-UTF32-H", r)
        } else {
            return None;
        };
        match rest {
            "UCS2-H" => Some((family, UnicodeCMapMode::Ucs2, vec![(0x0000, 0xFFFF, 2)])),
            "UTF16-H" => Some((
                family,
                UnicodeCMapMode::Utf16,
                vec![(0x0000, 0xD7FF, 2), (0xD800_DC00, 0xDBFF_DFFF, 4), (0xE000, 0xFFFF, 2)],
            )),
            "UTF8-H" => Some((
                family,
                UnicodeCMapMode::Utf8,
                vec![
                    (0x00, 0x7F, 1),
                    (0xC080, 0xDFBF, 2),
                    (0xE08080, 0xEFBFBF, 3),
                    (0xF080_8080, 0xF7BF_BFBF, 4),
                ],
            )),
            "UTF32-H" => {
                Some((family, UnicodeCMapMode::Utf32, vec![(0x0000_0000, 0x0010_FFFF, 4)]))
            }
            _ => None,
        }
    }

    /// Infer the Adobe UCS2 map name from a predefined CMap name when `/CIDSystemInfo` is absent.
    pub(crate) fn infer_ucs2_for_cmap(name: &str) -> Option<&'static str> {
        if name.starts_with("UniGB") || name.starts_with("GB") || name.starts_with("Adobe-GB1") {
            Some("Adobe-GB1-UCS2")
        } else if name.starts_with("UniCNS")
            || name.starts_with("CNS")
            || name.contains("B5")
            || name.starts_with("ETen")
            || name.starts_with("ETHK")
            || name.starts_with("HK")
            || name.starts_with("Adobe-CNS1")
        {
            Some("Adobe-CNS1-UCS2")
        } else if name.starts_with("UniKS")
            || name.starts_with("KSC")
            || name.contains("UHC")
            || name.starts_with("Adobe-Korea1")
        {
            Some("Adobe-Korea1-UCS2")
        } else if name.starts_with("UniJIS")
            || name.contains("RKSJ")
            || name.starts_with("Adobe-Japan1")
            || name.starts_with("EUC-")
            || name.starts_with("78-")
            || name.starts_with("78ms")
            || name.starts_with("83pv")
            || name.starts_with("90")
            || name.starts_with("Add-")
            || name.starts_with("Ext-")
            || name.starts_with("NWP-")
            || matches!(
                name,
                "H" | "V" | "Roman" | "Katakana" | "Hiragana" | "Hankaku" | "WP-Symbol"
            )
        {
            Some("Adobe-Japan1-UCS2")
        } else {
            None
        }
    }

    /// Load a predefined CMap by exact PDF name (e.g. `"90ms-RKSJ-H"`, `"GBK-EUC-H"`,
    /// `"UniGB-UTF16-H"`, `"ETen-B5-H"`, `"KSCms-UHC-H"`). Returns `None` for
    /// `Identity-H/V` and unknown names.
    pub(crate) fn load_predefined_cmap(name: &str) -> Option<Arc<EncodingCMap>> {
        load_predefined_cmap_inner(name, 0)
    }

    fn load_predefined_cmap_inner(name: &str, depth: u8) -> Option<Arc<EncodingCMap>> {
        if depth > 4 || name == "Identity-H" || name == "Identity-V" {
            return None;
        }
        let cache = CMAP_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
        if let Ok(guard) = cache.lock() {
            if let Some(hit) = guard.get(name) {
                return Some(hit.clone());
            }
        }

        let built = if let Some((utf32_base, mode, codespace)) = uni_base_info(name) {
            let uni_map = load_uni_cid_map(utf32_base)?;
            let cid_to_uni = infer_ucs2_for_cmap(name).and_then(load_ucs2_map);
            EncodingCMap {
                codespace,
                single: HashMap::new(),
                ranges: Vec::new(),
                wmode: 0,
                unicode_mode: mode,
                unicode_to_cid: Some(uni_map),
                parent: None,
                cid_to_unicode: cid_to_uni,
                vertical_vy: HashMap::new(),
                identity_two_byte: false,
            }
        } else {
            let raw = archive().raw.get(name)?;
            let parsed = decode_raw_bcmap(raw)?;
            let parent =
                parsed.use_cmap.as_deref().and_then(|u| load_predefined_cmap_inner(u, depth + 1));
            let codespace = if parsed.codespace.is_empty() {
                parent.as_ref().map(|p| p.codespace.clone()).unwrap_or_default()
            } else {
                parsed.codespace
            };
            let cid_to_uni = infer_ucs2_for_cmap(name)
                .and_then(load_ucs2_map)
                .or_else(|| parent.as_ref().and_then(|p| p.cid_to_unicode.clone()));
            EncodingCMap {
                codespace,
                single: parsed.single,
                ranges: parsed.ranges,
                wmode: if parsed.vertical { 1 } else { 0 },
                unicode_mode: UnicodeCMapMode::None,
                unicode_to_cid: None,
                parent,
                cid_to_unicode: cid_to_uni,
                vertical_vy: HashMap::new(),
                identity_two_byte: false,
            }
        };

        let arc = Arc::new(built);
        if let Ok(mut guard) = cache.lock() {
            guard.insert(name.to_string(), arc.clone());
        }
        Some(arc)
    }
}
