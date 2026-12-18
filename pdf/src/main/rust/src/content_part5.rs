impl<'a> Lexer<'a> {
    // -- Inline images (§8.9.7) --------------------------------------------

    /// Parse `BI <dict> ID <binary> EI`, with `BI` already consumed.
    fn inline_image(&mut self) -> InlineResult {
        // 1. Key/value pairs up to the `ID` keyword. They are NOT wrapped in `<< >>`.
        let mut dict = Dictionary::new();
        loop {
            self.skip_ws();
            let Some(b) = self.peek() else {
                return InlineResult::Abort;
            };
            if b == b'/' {
                let key = self.name();
                let before = self.p;
                match self.object(0) {
                    Some(v) => {
                        if dict.len() < MAX_DICT_ENTRIES {
                            dict.set(key, v);
                        }
                    }
                    None => {
                        if self.p == before {
                            self.p += 1;
                        }
                    }
                }
                continue;
            }
            if is_regular(b) {
                let before = self.p;
                let tok = self.keyword();
                match tok.as_slice() {
                    b"ID" => break,
                    b"EI" => return InlineResult::Image(Stream::new(dict, Vec::new())),
                    b"true" | b"false" | b"null" => continue,
                    _ if tok.is_empty() => {
                        self.p = before + 1;
                        continue;
                    }
                    _ => continue,
                }
            }
            self.p += 1;
        }

        // 2. §8.9.7: one whitespace byte separates `ID` from the data.
        if self.peek().is_some_and(is_ws) {
            self.p += 1;
        }
        let data_start = self.p;
        let remaining = self.d.len() - data_start;

        // 3. Prefer a COMPUTED length over scanning for `EI`.
        for len in inline_len_candidates(&dict, remaining) {
            for extra in [0usize, 1usize] {
                if extra == 1 && !self.d.get(data_start).copied().is_some_and(is_ws) {
                    continue;
                }
                let s = data_start + extra;
                let Some(end) = s.checked_add(len) else { continue };
                if end > self.d.len() {
                    continue;
                }
                if let Some(after) = ei_at(self.d, end) {
                    let data = self.d[s..end].to_vec();
                    self.p = after;
                    return InlineResult::Image(Stream::new(dict, data));
                }
            }
        }

        // 3b. Filter-aware EOD scanning for filtered inline images without `/L`.
        if let Some((data_s, data_end, after)) = find_filtered_inline_end(self.d, data_start, &dict) {
            let data = self.d[data_s..data_end].to_vec();
            self.p = after;
            return InlineResult::Image(Stream::new(dict, data));
        }

        // 4. Scan — validated with syntax-aware lookahead.
        if let Some((data_end, after)) = scan_for_ei(self.d, data_start) {
            let data = self.d[data_start..data_end].to_vec();
            self.p = after;
            return InlineResult::Image(Stream::new(dict, data));
        }

        // 5. Truncated stream inside image data: keep bounded data and stop.
        let end = self.d.len().min(data_start.saturating_add(MAX_INLINE_DATA));
        let data = self.d[data_start.min(end)..end].to_vec();
        self.p = self.d.len();
        InlineResult::Image(Stream::new(dict, data))
    }
}

/// Fixed operand arity for content-stream operators (§A.1). Returns `None` for
/// variable-arity operators (`sc`/`SC`/`scn`/`SCN`) or unknown tokens.
fn fixed_op_arity(op: &str) -> Option<usize> {
    Some(match op {
        "q" | "Q" | "S" | "s" | "f" | "F" | "f*" | "B" | "B*" | "b" | "b*" | "n" | "W" | "W*"
        | "h" | "BT" | "ET" | "T*" | "EMC" | "BX" | "EX" | "EI" => 0,
        "w" | "J" | "j" | "M" | "i" | "gs" | "g" | "G" | "cs" | "CS" | "sh" | "Do" | "TL"
        | "Tc" | "Tw" | "Tz" | "Ts" | "Tr" | "Tj" | "'" | "TJ" | "ri" | "BMC" | "MP" => 1,
        "d" | "m" | "l" | "Tf" | "Td" | "TD" | "BDC" | "DP" | "d0" => 2,
        "rg" | "RG" | "\"" => 3,
        "v" | "y" | "re" | "k" | "K" => 4,
        "cm" | "c" | "Tm" | "d1" => 6,
        _ => return None,
    })
}

/// Recover PostScript-style nested operands like `/F2 /GS2 gs 5.711 Tf`
/// (pdf.js `evaluator.js:4941-4956`) in single-pass O(N) time.
pub(crate) fn repair_nested_operands(ops: &mut [Operation]) {
    let mut excess_stack: Vec<usize> = Vec::new();
    for i in 0..ops.len() {
        let Some(need) = fixed_op_arity(&ops[i].operator) else {
            excess_stack.clear();
            continue;
        };
        let have = ops[i].operands.len();
        if have > need {
            excess_stack.push(i);
        } else if have < need && !excess_stack.is_empty() {
            let mut deficit = need - have;
            let mut borrowed: Vec<Object> = Vec::with_capacity(deficit);
            while deficit > 0 {
                let Some(&prev_idx) = excess_stack.last() else {
                    break;
                };
                let prev_arity = fixed_op_arity(&ops[prev_idx].operator).unwrap_or(0);
                let prev_len = ops[prev_idx].operands.len();
                if prev_len <= prev_arity {
                    excess_stack.pop();
                    continue;
                }
                let excess = prev_len - prev_arity;
                let take = excess.min(deficit);
                let start = excess - take;
                let drained: Vec<Object> = ops[prev_idx].operands.drain(start..excess).collect();
                for obj in drained.into_iter().rev() {
                    borrowed.push(obj);
                }
                deficit -= take;
                if ops[prev_idx].operands.len() <= prev_arity {
                    excess_stack.pop();
                }
            }
            if !borrowed.is_empty() {
                borrowed.reverse();
                borrowed.append(&mut ops[i].operands);
                ops[i].operands = borrowed;
            }
        }
    }
}

/// Extract the outermost filter name from an inline image's `/F` or `/Filter`.
fn outermost_inline_filter(dict: &Dictionary) -> Option<&[u8]> {
    let f = abbr(dict, b"F", b"Filter")?;
    match f {
        Object::Name(n) => Some(n.as_slice()),
        Object::Array(a) => match a.first()? {
            Object::Name(n) => Some(n.as_slice()),
            _ => None,
        },
        _ => None,
    }
}

/// Filter-aware EOD scanning for filtered inline images without `/L`.
fn find_filtered_inline_end(
    d: &[u8],
    data_start: usize,
    dict: &Dictionary,
) -> Option<(usize, usize, usize)> {
    let filter = outermost_inline_filter(dict)?;
    for extra in [0usize, 1usize] {
        if extra == 1 && !d.get(data_start).copied().is_some_and(is_ws) {
            continue;
        }
        let s = data_start + extra;
        if s >= d.len() {
            continue;
        }
        let end_opt = match filter {
            b"AHx" | b"ASCIIHexDecode" => find_ascii_hex_end(d, s),
            b"A85" | b"ASCII85Decode" => find_ascii85_end(d, s),
            b"DCT" | b"DCTDecode" => find_dct_end(d, s),
            b"RL" | b"RunLengthDecode" => find_runlength_end(d, s),
            b"Fl" | b"FlateDecode" => find_flate_end(d, s),
            _ => None,
        };
        if let Some(end) = end_opt {
            if let Some(after) = ei_at(d, end) {
                return Some((s, end, after));
            }
        }
    }
    None
}

fn find_ascii_hex_end(d: &[u8], from: usize) -> Option<usize> {
    let mut i = from;
    while i < d.len() {
        if d[i] == b'>' {
            return Some(i + 1);
        }
        i += 1;
    }
    None
}

fn find_ascii85_end(d: &[u8], from: usize) -> Option<usize> {
    let mut i = from;
    while i < d.len() {
        if d[i] == b'~' {
            i += 1;
            while i < d.len() && is_ws(d[i]) {
                i += 1;
            }
            if d.get(i) == Some(&b'>') {
                i += 1;
            }
            return Some(i);
        }
        i += 1;
    }
    None
}

fn find_dct_end(d: &[u8], from: usize) -> Option<usize> {
    let mut i = from;
    while i < d.len() {
        if d[i] != 0xFF {
            i += 1;
            continue;
        }
        i += 1;
        while i < d.len() && d[i] == 0xFF {
            i += 1;
        }
        let Some(&marker) = d.get(i) else {
            return None;
        };
        i += 1;
        match marker {
            0x00 => {}
            0xD9 => return Some(i),
            0xD0..=0xD8 | 0x01 => {}
            0xC0..=0xCF | 0xDA..=0xFE => {
                if i + 2 > d.len() {
                    return None;
                }
                let seg_len = u16::from_be_bytes([d[i], d[i + 1]]) as usize;
                if seg_len >= 2 && i + seg_len <= d.len() {
                    i += seg_len;
                }
            }
            _ => {}
        }
    }
    None
}

fn find_runlength_end(d: &[u8], from: usize) -> Option<usize> {
    let mut i = from;
    while i < d.len() {
        let b = d[i];
        i += 1;
        if b == 128 {
            return Some(i);
        } else if b < 128 {
            let literal_len = b as usize + 1;
            if i + literal_len > d.len() {
                return None;
            }
            i += literal_len;
        } else {
            if i >= d.len() {
                return None;
            }
            i += 1;
        }
    }
    None
}

fn find_flate_end(d: &[u8], from: usize) -> Option<usize> {
    let slice = &d[from..];
    if slice.len() < 2 {
        return None;
    }
    let mut dec = flate2::Decompress::new(true);
    let mut out = [0u8; 4096];
    let mut total_out_cap = 0usize;
    const MAX_FLATE_PROBE_OUT: usize = 32 * 1024 * 1024;
    loop {
        let before_in = dec.total_in() as usize;
        let before_out = dec.total_out() as usize;
        if before_in >= slice.len() {
            return None;
        }
        match dec.decompress(&slice[before_in..], &mut out, flate2::FlushDecompress::None) {
            Ok(flate2::Status::StreamEnd) => {
                let consumed = dec.total_in() as usize;
                if consumed > 0 && from + consumed <= d.len() {
                    return Some(from + consumed);
                }
                return None;
            }
            Ok(flate2::Status::Ok) | Ok(flate2::Status::BufError) => {
                let delta_out = (dec.total_out() as usize).saturating_sub(before_out);
                total_out_cap = total_out_cap.saturating_add(delta_out);
                if total_out_cap > MAX_FLATE_PROBE_OUT
                    || (dec.total_in() as usize == before_in && delta_out == 0)
                {
                    return None;
                }
            }
            Err(_) => return None,
        }
    }
}
