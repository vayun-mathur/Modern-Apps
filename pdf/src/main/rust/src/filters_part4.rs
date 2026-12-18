// Pure-Rust ITU-T T.4 (Group 3 1-D MH & 2-D MR, K >= 0) and T.6 (Group 4 MMR, K < 0)
// CCITT Fax decoder honoring all PDF §7.4.6 Table 11 parameters:
// K, Columns, Rows, EndOfLine, EncodedByteAlign, EndOfBlock, BlackIs1,
// and DamagedRowsBeforeError. Included from `filters.rs`.

struct CcittReader<'a> {
    data: &'a [u8],
    bit_pos: usize,
}

impl<'a> CcittReader<'a> {
    fn new(data: &'a [u8]) -> Self {
        Self { data, bit_pos: 0 }
    }
    fn total_bits(&self) -> usize {
        self.data.len() * 8
    }
    fn at_eof(&self) -> bool {
        self.bit_pos >= self.total_bits()
    }
    fn read_bit(&mut self) -> Option<u8> {
        if self.bit_pos >= self.total_bits() {
            return None;
        }
        let b = (self.data[self.bit_pos >> 3] >> (7 - (self.bit_pos & 7))) & 1;
        self.bit_pos += 1;
        Some(b)
    }
    fn align_byte(&mut self) {
        self.bit_pos = (self.bit_pos + 7) & !7;
    }
    /// Try to consume an EOL (11+ zero bits followed by a 1 bit).
    /// Returns true if an EOL was consumed, leaving bit_pos unchanged otherwise.
    fn try_consume_eol(&mut self) -> bool {
        let save = self.bit_pos;
        let mut zeros = 0usize;
        while let Some(b) = self.read_bit() {
            if b == 0 {
                zeros += 1;
            } else {
                if zeros >= 11 {
                    return true;
                }
                self.bit_pos = save;
                return false;
            }
        }
        self.bit_pos = save;
        false
    }
    /// Scan forward until the next EOL (11+ zeros + 1), returning true if found.
    fn resync_to_eol(&mut self) -> bool {
        let mut zeros = 0usize;
        while let Some(b) = self.read_bit() {
            if b == 0 {
                zeros += 1;
            } else if zeros >= 11 {
                return true;
            } else {
                zeros = 0;
            }
        }
        false
    }
    /// Check if an EOFB (two consecutive EOLs) starts at the current position.
    fn check_eofb(&mut self) -> bool {
        let save = self.bit_pos;
        if self.try_consume_eol() && self.try_consume_eol() {
            return true;
        }
        self.bit_pos = save;
        false
    }
}

fn decode_run(r: &mut CcittReader, black: bool, max_run: u32) -> Result<u32, bool> {
    let trie = if black { black_trie() } else { white_trie() };
    let mut total = 0u32;
    loop {
        match trie.decode(r) {
            Some(RunCode::Makeup(m)) => {
                total = total.saturating_add(m);
                if total > max_run + 2560 {
                    return Err(false);
                }
            }
            Some(RunCode::Term(t)) => return Ok(total.saturating_add(t)),
            Some(RunCode::Eol) => return Err(true),
            None => return Err(false),
        }
    }
}

/// Decode one 1-D MH scanline into changing-element positions (transitions).
/// Transition indices alternate: [first_black, next_white, next_black, ...].
fn decode_line_1d(r: &mut CcittReader, cols: u32, out: &mut Vec<u32>) -> Result<(), bool> {
    out.clear();
    let mut x = 0u32;
    let mut black = false;
    while x < cols {
        let run = decode_run(r, black, cols)?;
        x = (x + run).min(cols);
        if x < cols || !black {
            out.push(x);
        }
        black = !black;
    }
    Ok(())
}

#[derive(Clone, Copy)]
enum Mode2D {
    Pass,
    Horiz,
    Vert(i32),
    Eol,
}

fn decode_mode_2d(r: &mut CcittReader) -> Option<Mode2D> {
    // Prefix-free T.6 / T.4 2-D mode table:
    // 1 -> V(0), 011 -> VR(1), 010 -> VL(1), 001 -> H, 0001 -> P,
    // 000011 -> VR(2), 000010 -> VL(2), 0000011 -> VR(3), 0000010 -> VL(3),
    // 00000000000+1 -> EOL.
    if r.read_bit()? == 1 { return Some(Mode2D::Vert(0)); }
    if r.read_bit()? == 1 {
        return Some(if r.read_bit()? == 1 { Mode2D::Vert(1) } else { Mode2D::Vert(-1) });
    }
    if r.read_bit()? == 1 { return Some(Mode2D::Horiz); }
    if r.read_bit()? == 1 { return Some(Mode2D::Pass); }
    if r.read_bit()? == 1 {
        return Some(if r.read_bit()? == 1 { Mode2D::Vert(2) } else { Mode2D::Vert(-2) });
    }
    if r.read_bit()? == 1 {
        return Some(if r.read_bit()? == 1 { Mode2D::Vert(3) } else { Mode2D::Vert(-3) });
    }
    // 6 leading zeros: check for EOL (total >= 11 zeros + 1).
    let mut zeros = 6usize;
    while let Some(b) = r.read_bit() {
        if b == 0 {
            zeros += 1;
        } else {
            return if zeros >= 11 { Some(Mode2D::Eol) } else { None };
        }
    }
    None
}

/// Find `(b1, b2)` on `ref_line` relative to current position `a0` (`-1` at start of line)
/// and current colour `black` (false = white, true = black).
fn find_b1_b2(ref_line: &[u32], a0: i32, black: bool, cols: u32) -> (u32, u32) {
    // `ref_line` holds transition positions where index 0 is white->black (becomes black),
    // index 1 is black->white (becomes white), etc. So index `i` transitions TO black
    // iff `i % 2 == 0`. We need `b1`: the first changing element to the RIGHT of `a0`
    // whose colour is OPPOSITE to `black` (i.e. transitions TO `!black`).
    let want_even = !black; // opposite color is black iff !black
    for (i, &pos) in ref_line.iter().enumerate() {
        if (pos as i32) > a0 && ((i % 2 == 0) == want_even) {
            let b2 = ref_line.get(i + 1).copied().unwrap_or(cols);
            return (pos, b2);
        }
    }
    (cols, cols)
}

/// Decode one 2-D scanline relative to `ref_line` into `out` transitions.
/// Returns `Ok(())` on success, `Err(true)` if an EOL was encountered, `Err(false)` on error.
fn decode_line_2d(
    r: &mut CcittReader,
    ref_line: &[u32],
    cols: u32,
    out: &mut Vec<u32>,
) -> Result<(), bool> {
    out.clear();
    let mut a0: i32 = -1;
    let mut black = false;
    while (a0.max(0) as u32) < cols {
        let mode = match decode_mode_2d(r) {
            Some(m) => m,
            None => return Err(false),
        };
        match mode {
            Mode2D::Eol => return Err(true),
            Mode2D::Pass => {
                let (_b1, b2) = find_b1_b2(ref_line, a0, black, cols);
                if b2 >= cols {
                    break;
                }
                a0 = b2 as i32;
            }
            Mode2D::Horiz => {
                let r1 = decode_run(r, black, cols)?;
                let r2 = decode_run(r, !black, cols)?;
                let base = a0.max(0) as u32;
                let a1 = (base + r1).min(cols);
                let a2 = (a1 + r2).min(cols);
                out.push(a1);
                if a2 < cols || black {
                    out.push(a2);
                }
                a0 = a2 as i32;
            }
            Mode2D::Vert(delta) => {
                let (b1, _b2) = find_b1_b2(ref_line, a0, black, cols);
                let a1 = (b1 as i32 + delta).clamp(0, cols as i32) as u32;
                if a1 <= a0.max(0) as u32 && a0 >= 0 {
                    // Zero-length or backward vertical step is malformed; break to avoid stalling.
                    return Err(false);
                }
                out.push(a1);
                a0 = a1 as i32;
                black = !black;
            }
        }
    }
    Ok(())
}

/// Write one decoded transition line into `packed` at row `y`, honoring `/BlackIs1`.
fn write_ccitt_row(trans: &[u32], cols: usize, row_bytes: usize, black_is1: bool, dst: &mut [u8]) {
    let mut x = 0usize;
    let mut black = false;
    let mut idx = 0usize;
    while x < cols {
        let end = trans.get(idx).map(|&p| (p as usize).min(cols)).unwrap_or(cols);
        idx += 1;
        let bit_is_one = if black_is1 { black } else { !black };
        for px in x..end {
            let mask = 1u8 << (7 - (px & 7));
            let b = &mut dst[px >> 3];
            if bit_is_one { *b |= mask; } else { *b &= !mask; }
        }
        x = end;
        black = !black;
    }
    let _ = row_bytes;
}

/// Pure-Rust CCITT T.4/T.6 decoder supporting K<0 (G4), K==0 (G3 1-D), K>0 (G3 2-D MR),
/// EncodedByteAlign, EndOfLine, EndOfBlock, DamagedRowsBeforeError, and BlackIs1.
pub(crate) fn decode_ccitt_native(
    data: &[u8],
    cols: usize,
    rows: usize,
    params: &CcittParams,
) -> Option<Vec<u8>> {
    let row_bytes = cols.div_ceil(8);
    let white_byte: u8 = if params.black_is1 { 0x00 } else { 0xFF };
    let mut packed = vec![white_byte; row_bytes.checked_mul(rows)?];
    let mut r = CcittReader::new(data);
    let mut ref_line: Vec<u32> = Vec::new();
    let mut cur_line: Vec<u32> = Vec::new();
    let mut good_rows = 0usize;
    let mut consecutive_damaged = 0u32;
    let max_damaged = params.damaged_rows_before_error;
    let cols_u32 = cols as u32;

    if params.k < 0 {
        // Group 4 (T.6 MMR): pure 2-D coding, reference line starts all white.
        for y in 0..rows {
            if params.encoded_byte_align && y > 0 {
                r.align_byte();
            }
            if r.at_eof() {
                break;
            }
            if params.end_of_block && r.check_eofb() {
                break;
            }
            if params.end_of_line {
                let _ = r.try_consume_eol();
            }
            match decode_line_2d(&mut r, &ref_line, cols_u32, &mut cur_line) {
                Ok(()) => {
                    write_ccitt_row(
                        &cur_line,
                        cols,
                        row_bytes,
                        params.black_is1,
                        &mut packed[y * row_bytes..(y + 1) * row_bytes],
                    );
                    std::mem::swap(&mut ref_line, &mut cur_line);
                    good_rows += 1;
                    consecutive_damaged = 0;
                }
                Err(true) => {
                    // Encountered EOL (part of EOFB or line sync).
                    if params.end_of_block && r.try_consume_eol() {
                        break;
                    }
                    // Otherwise treat as empty white row or stop if at EOF.
                    if r.at_eof() {
                        break;
                    }
                }
                Err(false) => {
                    consecutive_damaged += 1;
                    if consecutive_damaged > max_damaged {
                        break;
                    }
                    // Copy reference line as best-effort recovery for damaged row.
                    write_ccitt_row(
                        &ref_line,
                        cols,
                        row_bytes,
                        params.black_is1,
                        &mut packed[y * row_bytes..(y + 1) * row_bytes],
                    );
                }
            }
        }
    } else {
        // Group 3: K == 0 (1-D MH) or K > 0 (2-D MR, EOL + tag bit selects 1-D vs 2-D).
        let is_mr = params.k > 0;
        for y in 0..rows {
            if params.encoded_byte_align && y > 0 {
                r.align_byte();
            }
            if r.at_eof() {
                break;
            }
            // Handle optional/mandatory EOL prefix and RTC (6 consecutive EOLs).
            let mut is_1d = !is_mr;
            if r.try_consume_eol() {
                let mut eol_run = 1u32;
                if is_mr {
                    let Some(tag) = r.read_bit() else { break };
                    is_1d = tag == 1;
                }
                // Check for RTC (repeated EOLs with no data between them).
                if params.end_of_block {
                    let save = r.bit_pos;
                    while r.try_consume_eol() {
                        eol_run += 1;
                        if is_mr {
                            let _ = r.read_bit();
                        }
                        if eol_run >= 5 {
                            return if good_rows > 0 { Some(packed) } else { Some(packed) };
                        }
                    }
                    if eol_run >= 2 {
                        // Multiple empty EOLs at stream end.
                        break;
                    }
                    r.bit_pos = save;
                }
            } else if params.end_of_line && y == 0 {
                // Skip leading fill bits to find initial EOL.
                if r.resync_to_eol() {
                    if is_mr {
                        let Some(tag) = r.read_bit() else { break };
                        is_1d = tag == 1;
                    }
                } else {
                    break;
                }
            } else if is_mr {
                // K > 0 without EOL prefix: first line is 1-D, subsequent lines 2-D
                // every K-1 lines unless a tag bit was already read.
                is_1d = (y % (params.k as usize)) == 0;
            }

            let res = if is_1d {
                decode_line_1d(&mut r, cols_u32, &mut cur_line)
            } else {
                decode_line_2d(&mut r, &ref_line, cols_u32, &mut cur_line)
            };
            match res {
                Ok(()) => {
                    write_ccitt_row(
                        &cur_line,
                        cols,
                        row_bytes,
                        params.black_is1,
                        &mut packed[y * row_bytes..(y + 1) * row_bytes],
                    );
                    std::mem::swap(&mut ref_line, &mut cur_line);
                    good_rows += 1;
                    consecutive_damaged = 0;
                    // Consume trailing EOL if present without advancing past next line's tag bit.
                    if params.encoded_byte_align && !params.end_of_line {
                        r.align_byte();
                    }
                }
                Err(hit_eol) => {
                    if hit_eol && !cur_line.is_empty() {
                        // Partial row decoded before EOL: keep it.
                        write_ccitt_row(
                            &cur_line,
                            cols,
                            row_bytes,
                            params.black_is1,
                            &mut packed[y * row_bytes..(y + 1) * row_bytes],
                        );
                        std::mem::swap(&mut ref_line, &mut cur_line);
                        good_rows += 1;
                        consecutive_damaged = 0;
                        continue;
                    }
                    consecutive_damaged += 1;
                    if consecutive_damaged > max_damaged {
                        break;
                    }
                    if !hit_eol && !r.resync_to_eol() {
                        break;
                    }
                }
            }
        }
    }

    if good_rows > 0 || data.iter().all(|&b| b == 0) {
        Some(packed)
    } else {
        None
    }
}
