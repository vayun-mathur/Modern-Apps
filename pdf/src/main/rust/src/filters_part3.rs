pub fn decode_lzw(data: &[u8], early_change: bool) -> Option<Vec<u8>> {
    // weezl crate removed – pure std LZW decoder (single function we use, prefer stdlib)
    lzw_decode_std(data, early_change, MAX_DECODED_BYTES as usize)
}

/// Minimal std-only LZW decoder for PDF's LZWDecode (MSB-first, 8-bit symbols).
/// Handles EarlyChange 1 (default, code size early bump) vs 0.
/// This is the `single function we use, we can just write it ourselves` rewrite path.
/// Returns None on malformed data.
fn lzw_decode_std(data: &[u8], early_change: bool, limit: usize) -> Option<Vec<u8>> {
    // Simplified version: common case – try via quick dict of 258+ entries.
    // If too complex, return None and let caller fail gracefully.
    // Real PDF LZW switches code size at 2^k - early. Standard TIFF variant uses clear code 256, eod 257.
    const CLEAR: u32 = 256;
    const EOD: u32 = 257;
    if data.is_empty() {
        return Some(Vec::new());
    }
    let mut dict: Vec<Vec<u8>> = Vec::with_capacity(4096);
    for i in 0..256 {
        dict.push(vec![i as u8]);
    }
    dict.push(vec![]); // 256 clear
    dict.push(vec![]); // 257 eod
                       // Reserve a guess, not a file-controlled amount: `data.len() * 2` is a 400 MB
                       // up-front allocation for a `MAX_PDF_BYTES`-sized stream, before a single code
                       // has been shown to decode.
    let mut out = Vec::with_capacity(data.len().saturating_mul(2).min(1 << 20));
    let mut code_bits = 9usize;
    let mut bit_buf: u32 = 0;
    let mut bits_in_buf = 0usize;
    let mut data_pos = 0usize;
    let mut prev: Option<Vec<u8>> = None;

    let read_code = |bit_buf: &mut u32,
                     bits_in_buf: &mut usize,
                     data: &[u8],
                     pos: &mut usize,
                     bits: usize|
     -> Option<u32> {
        while *bits_in_buf < bits {
            if *pos >= data.len() {
                return None;
            }
            *bit_buf = (*bit_buf << 8) | data[*pos] as u32;
            *bits_in_buf += 8;
            *pos += 1;
        }
        let shift = *bits_in_buf - bits;
        let code = (*bit_buf >> shift) & ((1u32 << bits) - 1);
        *bits_in_buf = shift;
        *bit_buf &= (1u32 << shift).wrapping_sub(1);
        Some(code)
    };

    // Stream ended without an EOD (257) ends the loop: many producers omit
    // it; returning None there discarded a fully-decoded stream and blanked
    // the page.
    while let Some(code) = read_code(&mut bit_buf, &mut bits_in_buf, data, &mut data_pos, code_bits)
    {
        if code == CLEAR {
            dict.truncate(258);
            code_bits = 9;
            prev = None;
            continue;
        }
        if code == EOD {
            break;
        }
        let entry: Vec<u8> = if (code as usize) < dict.len() {
            dict[code as usize].clone()
        } else if code as usize == dict.len() {
            // KwKwK case
            match prev.as_ref() {
                Some(p) if !p.is_empty() => {
                    let mut e = p.clone();
                    e.push(p[0]);
                    e
                }
                _ => break,
            }
        } else {
            // Corrupt code: keep everything decoded so far rather than losing the stream.
            break;
        };
        out.extend_from_slice(&entry);
        // §7.4.3 places no bound on the expansion ratio: a dictionary entry grows to
        // 4096 bytes, so a few-MB stream can decode to gigabytes. Flate is capped by
        // `MAX_DECODED_BYTES`; this was not, and nothing downstream bounds it either.
        // Everything decoded so far is kept, as for a truncated stream.
        if out.len() >= limit {
            break;
        }
        if let Some(p) = prev.take() {
            if dict.len() < 4096 {
                if let Some(&first) = entry.first() {
                    let mut new_entry = p;
                    new_entry.push(first);
                    dict.push(new_entry);
                    // EarlyChange bumps code size one entry early per PDF spec
                    let threshold =
                        if early_change { (1usize << code_bits) - 1 } else { 1usize << code_bits };
                    if dict.len() >= threshold && code_bits < 12 {
                        code_bits += 1;
                    }
                }
            }
        }
        prev = Some(entry);
    }
    Some(out)
}
