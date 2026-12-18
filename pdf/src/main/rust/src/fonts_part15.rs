// EncodingCMap, predefined_codespace, and parse_encoding_cmap — included inside `mod cmap`.

/// Codespace ranges for the predefined mixed-width CMap families (PDF 9.7.5.2,
/// Table 118). Returning `None` means "fixed 2-byte".
pub fn predefined_codespace(name: &str) -> Option<Vec<(u32, u32, u8)>> {
    if name.contains("UTF32") {
        return Some(vec![(0x0000_0000, 0x0010_FFFF, 4)]);
    }
    if name.contains("UTF8") {
        return Some(vec![
            (0x00, 0x7F, 1),
            (0xC080, 0xDFBF, 2),
            (0xE08080, 0xEFBFBF, 3),
            (0xF080_8080, 0xF7BF_BFBF, 4),
        ]);
    }
    if name.contains("UTF16") {
        return Some(vec![(0x0000, 0xD7FF, 2), (0xD800_DC00, 0xDBFF_DFFF, 4), (0xE000, 0xFFFF, 2)]);
    }
    if matches!(name, "Roman" | "Katakana" | "Hiragana" | "Hankaku" | "WP-Symbol") {
        return Some(vec![(0x00, 0xFF, 1)]);
    }
    if name.contains("RKSJ") {
        return Some(vec![
            (0x00, 0x80, 1),
            (0x8140, 0x9FFC, 2),
            (0xA0, 0xDF, 1),
            (0xE040, 0xFCFC, 2),
        ]);
    }
    if name.starts_with("EUC-") || (name.contains("-EUC-") && name.starts_with("78-")) {
        return Some(vec![(0x00, 0x80, 1), (0x8EA0, 0x8EFE, 2), (0xA1A1, 0xFEFE, 2)]);
    }
    if name.starts_with("CNS-EUC") {
        return Some(vec![(0x00, 0x7F, 1), (0x8EA1_A1A1, 0x8EB0_FEFE, 4), (0xA1A1, 0xFEFE, 2)]);
    }
    if name.contains("GBK") {
        let mut cs = vec![(0x00, 0x80, 1), (0x8140, 0xFEFE, 2)];
        if name.contains("GBK2K") {
            cs.push((0x8130_8130, 0xFE39_FE39, 4));
        }
        return Some(cs);
    }
    if name.contains("GB") && name.contains("EUC") {
        return Some(vec![(0x00, 0x80, 1), (0xA1A1, 0xFEFE, 2)]);
    }
    if name.contains("-B5") || name.starts_with("B5") {
        return Some(vec![(0x00, 0x80, 1), (0xA140, 0xFEFE, 2)]);
    }
    if name.contains("Johab") {
        return Some(vec![(0x00, 0x80, 1), (0x8431, 0xF9FE, 2)]);
    }
    if name.contains("UHC") || name.contains("KSC") {
        return Some(vec![(0x00, 0x80, 1), (0x8141, 0xFEFE, 2)]);
    }
    None
}

fn decode_unicode_code(mode: UnicodeCMapMode, code: u32) -> Option<u32> {
    match mode {
        UnicodeCMapMode::None => None,
        UnicodeCMapMode::Ucs2 => (code <= 0xFFFF).then_some(code),
        UnicodeCMapMode::Utf32 => Some(code),
        UnicodeCMapMode::Utf16 => {
            if code <= 0xFFFF {
                Some(code)
            } else {
                let hi = (code >> 16) & 0xFFFF;
                let lo = code & 0xFFFF;
                if (0xD800..=0xDBFF).contains(&hi) && (0xDC00..=0xDFFF).contains(&lo) {
                    Some(((hi - 0xD800) << 10) + (lo - 0xDC00) + 0x10000)
                } else {
                    None
                }
            }
        }
        UnicodeCMapMode::Utf8 => {
            if code <= 0x7F {
                Some(code)
            } else if code <= 0xFFFF {
                let b0 = (code >> 8) & 0xFF;
                let b1 = code & 0xFF;
                Some(((b0 & 0x1F) << 6) | (b1 & 0x3F))
            } else if code <= 0xFF_FFFF {
                let b0 = (code >> 16) & 0xFF;
                let b1 = (code >> 8) & 0xFF;
                let b2 = code & 0xFF;
                Some(((b0 & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F))
            } else {
                let b0 = (code >> 24) & 0xFF;
                let b1 = (code >> 16) & 0xFF;
                let b2 = (code >> 8) & 0xFF;
                let b3 = code & 0xFF;
                Some(((b0 & 0x07) << 18) | ((b1 & 0x3F) << 12) | ((b2 & 0x3F) << 6) | (b3 & 0x3F))
            }
        }
    }
}

/// A Type0 `/Encoding` CMap: variable-length codespace ranges plus code->CID
/// mappings (from `begincidrange`/`begincidchar` or predefined bcmaps), and
/// the writing mode.
#[derive(Default, Clone)]
pub struct EncodingCMap {
    pub codespace: Vec<(u32, u32, u8)>,
    pub single: HashMap<u32, u32>,
    pub ranges: Vec<(u32, u32, u32)>,
    pub wmode: u8,
    pub unicode_mode: UnicodeCMapMode,
    pub unicode_to_cid: Option<Arc<HashMap<u32, u32>>>,
    pub parent: Option<Arc<EncodingCMap>>,
    pub cid_to_unicode: Option<Arc<HashMap<u32, String>>>,
    pub vertical_vy: HashMap<u32, f64>,
    pub identity_two_byte: bool,
}

impl EncodingCMap {
    pub fn lookup_cid(&self, code: u32) -> Option<u32> {
        if let Some(&c) = self.single.get(&code) {
            return Some(c);
        }
        for &(lo, hi, c0) in &self.ranges {
            if code >= lo && code <= hi {
                return Some(c0.saturating_add(code - lo));
            }
        }
        if let Some(uni_map) = &self.unicode_to_cid {
            if let Some(cp) = decode_unicode_code(self.unicode_mode, code) {
                if let Some(&cid) = uni_map.get(&cp) {
                    return Some(cid);
                }
            }
        }
        if let Some(parent) = &self.parent {
            return parent.lookup_cid(code);
        }
        None
    }

    pub fn to_cid(&self, code: u32) -> u32 {
        self.lookup_cid(code).unwrap_or(code)
    }

    pub fn to_unicode(&self, code: u32) -> Option<String> {
        if let Some(ucs2) = &self.cid_to_unicode {
            let cid = self.to_cid(code);
            if let Some(s) = ucs2.get(&cid) {
                return Some(s.clone());
            }
        }
        if self.unicode_mode != UnicodeCMapMode::None {
            if let Some(cp) = decode_unicode_code(self.unicode_mode, code) {
                if let Some(ch) = char::from_u32(cp) {
                    return Some(ch.to_string());
                }
            }
        }
        if let Some(parent) = &self.parent {
            return parent.to_unicode(code);
        }
        None
    }

    pub fn code_len(&self, first_byte: u8) -> usize {
        for &(lo, hi, n) in &self.codespace {
            let shift = (n.saturating_sub(1)) * 8;
            let flo = (lo >> shift) & 0xFF;
            let fhi = (hi >> shift) & 0xFF;
            if (first_byte as u32) >= flo && (first_byte as u32) <= fhi {
                return n as usize;
            }
        }
        if self.codespace.is_empty() {
            2
        } else {
            self.codespace[0].2 as usize
        }
    }

    pub fn code_len_at(&self, bytes: &[u8]) -> usize {
        let Some(&first) = bytes.first() else { return 1 };
        let n = self.code_len(first);
        let Some(&second) = bytes.get(1) else { return n };
        for &(lo, hi, len) in &self.codespace {
            let len = len as usize;
            if len <= n || len > 4 {
                continue;
            }
            let s1 = (len - 1) * 8;
            if !((lo >> s1) & 0xFF..=(hi >> s1) & 0xFF).contains(&(first as u32)) {
                continue;
            }
            let s2 = (len - 2) * 8;
            if ((lo >> s2) & 0xFF..=(hi >> s2) & 0xFF).contains(&(second as u32)) {
                return len;
            }
        }
        n
    }
}

/// Parse a Type0 `/Encoding` CMap stream. Handles `codespacerange`,
/// `cidrange`, `cidchar`, `usecmap`, `%` comments, `<< >>` dicts, and `/WMode`.
pub fn parse_encoding_cmap(data: &[u8]) -> EncodingCMap {
    let mut cm = EncodingCMap::default();
    #[derive(PartialEq)]
    enum T {
        Hex(Vec<u8>),
        Int(u32),
        Kw(String),
    }
    let mut toks: Vec<T> = Vec::new();
    let mut i = 0;
    while i < data.len() {
        let b = data[i];
        if b == b'%' {
            while i < data.len() && data[i] != b'\n' && data[i] != b'\r' {
                i += 1;
            }
        } else if b == b'<' && data.get(i + 1) == Some(&b'<') {
            i += 2;
        } else if b == b'>' && data.get(i + 1) == Some(&b'>') {
            i += 2;
        } else if b == b'<' {
            let mut hex = String::new();
            i += 1;
            while i < data.len() && data[i] != b'>' {
                if !data[i].is_ascii_whitespace() {
                    hex.push(data[i] as char);
                }
                i += 1;
            }
            if i < data.len() {
                i += 1;
            }
            toks.push(T::Hex(hex_to_bytes(&hex)));
        } else if b.is_ascii_digit() {
            let s = i;
            while i < data.len() && data[i].is_ascii_digit() {
                i += 1;
            }
            let n: u32 =
                std::str::from_utf8(&data[s..i]).ok().and_then(|x| x.parse().ok()).unwrap_or(0);
            toks.push(T::Int(n));
        } else if b.is_ascii_alphabetic() || b == b'/' {
            let s = i;
            i += 1;
            while i < data.len()
                && (data[i].is_ascii_alphanumeric() || matches!(data[i], b'/' | b'.' | b'-' | b'_'))
            {
                i += 1;
            }
            toks.push(T::Kw(String::from_utf8_lossy(&data[s..i]).into_owned()));
        } else {
            i += 1;
        }
    }
    let byte_len = |bytes: &[u8]| -> u8 { bytes.len().clamp(1, 4) as u8 };
    let mut j = 0;
    while j < toks.len() {
        match &toks[j] {
            T::Kw(k) if k == "usecmap" => {
                if let Some(T::Kw(name)) = j.checked_sub(1).and_then(|p| toks.get(p)) {
                    let base = name.trim_start_matches('/');
                    if let Some(parent) = super::bcmap::load_predefined_cmap(base) {
                        for &r in &parent.codespace {
                            if !cm.codespace.contains(&r) {
                                cm.codespace.push(r);
                            }
                        }
                        if parent.wmode == 1 {
                            cm.wmode = 1;
                        }
                        cm.parent = Some(parent);
                    } else if let Some(cs) = predefined_codespace(base) {
                        for r in cs {
                            if !cm.codespace.contains(&r) {
                                cm.codespace.push(r);
                            }
                        }
                    }
                    if base.ends_with("-V") {
                        cm.wmode = 1;
                    }
                }
                j += 1;
            }
            T::Kw(k) if k == "/WMode" => {
                if let Some(T::Int(w)) = toks.get(j + 1) {
                    cm.wmode = if *w >= 1 { 1 } else { 0 };
                }
                j += 1;
            }
            T::Kw(k) if k == "begincodespacerange" => {
                j += 1;
                while j + 1 < toks.len() {
                    if let (T::Hex(lo), T::Hex(hi)) = (&toks[j], &toks[j + 1]) {
                        cm.codespace.push((code(lo), code(hi), byte_len(lo)));
                        j += 2;
                    } else {
                        break;
                    }
                }
            }
            T::Kw(k) if k == "begincidrange" => {
                j += 1;
                while j + 2 < toks.len() {
                    match (&toks[j], &toks[j + 1], &toks[j + 2]) {
                        (T::Hex(lo), T::Hex(hi), T::Int(cid)) => {
                            cm.ranges.push((code(lo), code(hi), *cid));
                            j += 3;
                        }
                        _ => break,
                    }
                }
            }
            T::Kw(k) if k == "begincidchar" => {
                j += 1;
                while j + 1 < toks.len() {
                    match (&toks[j], &toks[j + 1]) {
                        (T::Hex(c), T::Int(cid)) => {
                            cm.single.insert(code(c), *cid);
                            j += 2;
                        }
                        _ => break,
                    }
                }
            }
            _ => {
                j += 1;
            }
        }
    }
    cm
}
