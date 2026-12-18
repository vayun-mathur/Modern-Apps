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

#[cfg(test)]
mod brotli_tests {
    use super::*;

    const BR_EMPTY: &[u8] = &[0x3F];
    const BR_HELLO: &[u8] = &[
        0x0F, 0x0C, 0x80, 0x48, 0x65, 0x6C, 0x6C, 0x6F, 0x2C, 0x20, 0x42, 0x72, 0x6F, 0x74, 0x6C,
        0x69, 0x20, 0x50, 0x44, 0x46, 0x20, 0x73, 0x74, 0x72, 0x65, 0x61, 0x6D, 0x21, 0x03,
    ];
    // 256-byte ramp (0..=255) repeated 64 times = 16,384 bytes (> 4 KiB buffer).
    const BR_MULTI_16K: &[u8] = &[
        0x1F, 0xFF, 0x3F, 0xE8, 0x2F, 0x0E, 0xEC, 0x58, 0x19, 0x58, 0x43, 0xAA, 0x07, 0x8E, 0x1A,
        0x36, 0x6E, 0xED, 0x40, 0x0C, 0x6C, 0xDB, 0xDE, 0x64, 0xB5, 0x0E, 0xCE, 0x0B, 0xB9, 0xEF,
        0x14, 0x07, 0xE7, 0x95, 0x9C, 0x47, 0x1C, 0x84, 0x0A, 0xC7, 0x08, 0x79, 0xAF, 0x2C, 0x43,
        0x1E, 0x4D, 0xA4, 0x20, 0x26, 0xD8, 0xC4, 0xB1, 0x7B, 0x7F, 0x47, 0xD7, 0x06, 0x00, 0x40,
        0x84, 0x09, 0x65, 0x5C, 0x48, 0xA5, 0x8D, 0x75, 0x3E, 0xC4, 0x94, 0x4B, 0x6D, 0x7D, 0xCC,
        0xB5, 0xCF, 0x7D, 0x1F, 0x00, 0x21, 0x18, 0x41, 0x31, 0x9C, 0x20, 0x29, 0x9A, 0x61, 0x39,
        0x5E, 0x10, 0x25, 0x59, 0x51, 0x35, 0xDD, 0x30, 0x2D, 0xDB, 0x71, 0x3D, 0x3F, 0x08, 0xA3,
        0x38, 0x49, 0xB3, 0xBC, 0x28, 0xAB, 0xBA, 0x69, 0xBB, 0x7E, 0x18, 0xA7, 0x79, 0x59, 0xB7,
        0xFD, 0x38, 0xAF, 0xFB, 0x79, 0xBF, 0xDF, 0x1F, 0x40, 0x30, 0x82, 0x62, 0x38, 0x41, 0x52,
        0x34, 0xC3, 0x72, 0xBC, 0x20, 0x4A, 0xB2, 0xA2, 0x6A, 0xBA, 0x61, 0x5A, 0xB6, 0xE3, 0x7A,
        0x7E, 0x10, 0x46, 0x71, 0x92, 0x66, 0x79, 0x51, 0x56, 0x75, 0xD3, 0x76, 0xFD, 0x30, 0x4E,
        0xF3, 0xB2, 0x6E, 0xFB, 0x71, 0x5E, 0xF7, 0xF3, 0x7E, 0x3F, 0x80, 0x08, 0x13, 0xCA, 0xB8,
        0x90, 0x4A, 0x1B, 0xEB, 0x7C, 0x10, 0x46, 0x71, 0x92, 0x66, 0x79, 0x51, 0x56, 0x75, 0xD3,
        0x76, 0xFD, 0x30, 0x4E, 0xF3, 0xB2, 0x6E, 0xFB, 0x71, 0x5E, 0xF7, 0xF3, 0x7E, 0x3F, 0x88,
        0x45, 0xCD, 0x23, 0xAB, 0x67, 0xEF, 0xA3,
    ];
    // 1 MiB of b'A' compressed to 14 bytes.
    const BR_BOMB_1M: &[u8] =
        &[0x5F, 0xFF, 0xFF, 0x8F, 0x5F, 0x22, 0x28, 0x1E, 0x0B, 0x04, 0x72, 0xEF, 0x1F, 0x00];
    // 2 rows, 2 cols, 3 colors, 8bpc PNG Sub + Up predictor payload.
    const BR_PNG_PRED: &[u8] = &[
        0x1F, 0x0D, 0x00, 0xF8, 0x05, 0x36, 0xC6, 0x30, 0xF0, 0xB4, 0xDB, 0xC5, 0x2E, 0x81, 0x40,
        0xBA, 0xAB, 0x01,
    ];

    #[test]
    fn normalize_brotli_names() {
        assert_eq!(normalize_filter_name("BrotliDecode"), FilterKind::Brotli);
        assert_eq!(normalize_filter_name("/BrotliDecode"), FilterKind::Brotli);
        assert_eq!(normalize_filter_name("BROTLIDECODE"), FilterKind::Brotli);
        assert_eq!(normalize_filter_name("Br"), FilterKind::Brotli);
        assert_eq!(normalize_filter_name("/Br"), FilterKind::Brotli);
        assert_eq!(normalize_filter_name("br"), FilterKind::Brotli);
    }

    #[test]
    fn brotli_decodes_valid_empty_and_multi_chunk_payloads() {
        assert_eq!(decode_brotli(BR_EMPTY).expect("empty brotli"), b"");
        assert_eq!(decode_brotli(BR_HELLO).expect("hello"), b"Hello, Brotli PDF stream!");

        // Extra trailing bytes after end-of-stream are tolerated (matching pdf.js).
        let mut with_trailing = BR_HELLO.to_vec();
        with_trailing.extend_from_slice(b"trailing");
        assert_eq!(decode_brotli(&with_trailing).expect("trailing"), b"Hello, Brotli PDF stream!");

        // Multi-chunk payload larger than the 4 KiB decompressor buffer.
        let expected: Vec<u8> = (0..64).flat_map(|_| 0u8..=255u8).collect();
        let decoded = decode_brotli(BR_MULTI_16K).expect("16 KiB brotli");
        assert_eq!(decoded.len(), 16_384);
        assert_eq!(decoded, expected);
    }

    #[test]
    fn brotli_enforces_decompression_bomb_cap() {
        let capped = decode_brotli_limited(BR_BOMB_1M, 1024).expect("capped prefix");
        assert_eq!(capped.len(), 1024, "output must stop at the configured byte cap");
        assert!(capped.iter().all(|&b| b == b'A'));

        // Same payload without the tight test cap really expands to 1 MiB.
        let full = decode_brotli(BR_BOMB_1M).expect("full 1 MiB");
        assert_eq!(full.len(), 1024 * 1024);
        assert!(full.iter().all(|&b| b == b'A'));
    }

    #[test]
    fn brotli_truncated_stream_recovers_partial_prefix() {
        let expected: Vec<u8> = (0..64).flat_map(|_| 0u8..=255u8).collect();
        let truncated = &BR_MULTI_16K[..BR_MULTI_16K.len() - 4];
        let out = decode_brotli(truncated).expect("partial output, not None");
        assert!(!out.is_empty(), "partial Brotli output must be preserved");
        assert!(out.len() < expected.len());
        assert_eq!(out, expected[..out.len()], "partial output must be a valid prefix");
    }

    #[test]
    fn brotli_invalid_bytes_return_none_without_panicking() {
        assert_eq!(decode_brotli(b""), None);
        assert_eq!(decode_brotli(b"\xFF\xFF\xFF\xFF"), None);
        assert_eq!(decode_brotli(b"\xCE\xFF\xFF\xFF\xFF\xFF\xFF\xFF"), None);

        let doc = Document::new();
        let specs = vec![(FilterKind::Brotli, None)];
        assert_eq!(decode_stream_chain(b"\xFF\xFF\xFF\xFF".to_vec(), &specs, &doc), None);
    }

    #[test]
    fn brotli_chained_with_ascii85_and_predictor() {
        let doc = Document::new();

        // 1. [/ASCII85Decode /BrotliDecode]
        let mut dict = Dictionary::new();
        dict.set(
            "Filter",
            Object::Array(vec![
                Object::Name(b"ASCII85Decode".to_vec()),
                Object::Name(b"BrotliDecode".to_vec()),
            ]),
        );
        let specs = filter_specs_from_dict(&doc, &dict);
        assert_eq!(specs.len(), 2);
        assert_eq!(specs[0].0, FilterKind::Ascii85);
        assert_eq!(specs[1].0, FilterKind::Brotli);
        let a85_hello = b"%h*tZASc1$/0I9\"Dfff0+AbHq+EMXFARTF!!r~>".to_vec();
        assert_eq!(
            decode_stream_chain(a85_hello, &specs, &doc).expect("ASCII85 + Brotli"),
            b"Hello, Brotli PDF stream!"
        );

        // 2. [/BrotliDecode] with PNG Predictor /DecodeParms
        let mut dp = Dictionary::new();
        dp.set("Predictor", Object::Integer(12));
        dp.set("Columns", Object::Integer(2));
        dp.set("Colors", Object::Integer(3));
        dp.set("BitsPerComponent", Object::Integer(8));

        let mut pred_dict = Dictionary::new();
        pred_dict.set("Filter", Object::Array(vec![Object::Name(b"BrotliDecode".to_vec())]));
        pred_dict.set("DecodeParms", Object::Array(vec![Object::Dictionary(dp.clone())]));
        let pred_specs = filter_specs_from_dict(&doc, &pred_dict);
        let want_rgb = vec![10, 20, 30, 15, 25, 35, 11, 21, 31, 16, 26, 36];
        assert_eq!(
            decode_stream_chain(BR_PNG_PRED.to_vec(), &pred_specs, &doc).expect("Brotli+Predictor"),
            want_rgb
        );

        // 3. [/ASCII85Decode /BrotliDecode] with a single /DecodeParms dict routes to Brotli.
        let mut chain_dict = Dictionary::new();
        chain_dict.set(
            "Filter",
            Object::Array(vec![
                Object::Name(b"ASCII85Decode".to_vec()),
                Object::Name(b"BrotliDecode".to_vec()),
            ]),
        );
        chain_dict.set("DecodeParms", Object::Dictionary(dp.clone()));
        let chain_specs = filter_specs_from_dict(&doc, &chain_dict);
        assert!(chain_specs[0].1.is_none());
        assert!(chain_specs[1].1.is_some());
        let a85_png = b"*t85F\"ZF@Sn?grh/qH:!WrW~>".to_vec();
        assert_eq!(
            decode_stream_chain(a85_png, &chain_specs, &doc).expect("A85+Brotli+Predictor"),
            want_rgb
        );

        // 4. Inline image abbreviation /F /Br + /DP << ... >>
        let mut inline_dict = Dictionary::new();
        inline_dict.set("F", Object::Name(b"Br".to_vec()));
        inline_dict.set("DP", Object::Dictionary(dp));
        let inline_specs = filter_specs_from_dict(&doc, &inline_dict);
        assert_eq!(inline_specs[0].0, FilterKind::Brotli);
        assert_eq!(
            decode_stream_chain(BR_PNG_PRED.to_vec(), &inline_specs, &doc).expect("inline /Br"),
            want_rgb
        );
    }
}
