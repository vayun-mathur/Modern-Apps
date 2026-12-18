#[cfg(test)]
mod tricky_test_helpers {
    use super::*;
    use crate::fonts::{FontInfo, FontStyle};
    use crate::model::PathOp;
    use std::sync::Arc;

    pub(super) fn make_sfnt_font_info(data: Vec<u8>, base_font: &str, cached: bool) -> FontInfo {
        let program = if cached {
            let mut doc = lopdf::Document::with_version("1.7");
            let stream = lopdf::Stream::new(lopdf::Dictionary::new(), data);
            let s_id = doc.add_object(lopdf::Object::Stream(stream));
            let fd = lopdf::Dictionary::from_iter([
                ("Type", lopdf::Object::Name(b"FontDescriptor".to_vec())),
                ("FontFile2", lopdf::Object::Reference(s_id)),
            ]);
            let font = lopdf::Dictionary::from_iter([
                ("Type", lopdf::Object::Name(b"Font".to_vec())),
                ("Subtype", lopdf::Object::Name(b"TrueType".to_vec())),
            ]);
            build_glyph_program_for_font(
                &doc,
                &font,
                Some(&fd),
                base_font,
                false,
                false,
                Some("WinAnsiEncoding".to_string()),
            )
            .expect("cached sfnt program")
        } else {
            GlyphProgram::Sfnt { data, upm: 1000.0 }
        };
        let mut encoding = HashMap::new();
        for ch in [' ', 'A', 'B', 'C'] {
            encoding.insert(ch as u32, ch);
        }
        FontInfo {
            two_byte: false,
            wmode: 0,
            vertical_metrics: Arc::default(),
            default_vertical: (0.880, -1.0),
            cid_to_gid: None,
            to_unicode: None,
            encoding: Arc::new(encoding),
            cmap_uni: Arc::default(),
            cmap: None,
            widths: Arc::default(),
            default_width: 0.5,
            t3: None,
            style: FontStyle::default(),
            family: 0,
            base_font: base_font.to_string(),
            glyph_program: Some(Arc::new(program)),
            glyph_names: Arc::default(),
        }
    }

    pub(super) fn encode_simple_glyph(pts: &[(i16, i16, bool)], instructions: &[u8]) -> Vec<u8> {
        let mut g = Vec::new();
        let x_min = pts.iter().map(|p| p.0).min().unwrap_or(0);
        let y_min = pts.iter().map(|p| p.1).min().unwrap_or(0);
        let x_max = pts.iter().map(|p| p.0).max().unwrap_or(0);
        let y_max = pts.iter().map(|p| p.1).max().unwrap_or(0);
        g.extend_from_slice(&1i16.to_be_bytes());
        g.extend_from_slice(&x_min.to_be_bytes());
        g.extend_from_slice(&y_min.to_be_bytes());
        g.extend_from_slice(&x_max.to_be_bytes());
        g.extend_from_slice(&y_max.to_be_bytes());
        g.extend_from_slice(&((pts.len() - 1) as u16).to_be_bytes());
        g.extend_from_slice(&(instructions.len() as u16).to_be_bytes());
        g.extend_from_slice(instructions);
        for &(_, _, on_curve) in pts {
            g.push(if on_curve { 0x01 } else { 0x00 });
        }
        let mut prev_x = 0i16;
        for &(x, _, _) in pts {
            g.extend_from_slice(&(x - prev_x).to_be_bytes());
            prev_x = x;
        }
        let mut prev_y = 0i16;
        for &(_, y, _) in pts {
            g.extend_from_slice(&(y - prev_y).to_be_bytes());
            prev_y = y;
        }
        while g.len() % 4 != 0 {
            g.push(0);
        }
        g
    }

    pub(super) fn encode_composite_glyph(
        components: &[(u16, i16, i16)],
        instructions: &[u8],
    ) -> Vec<u8> {
        let mut g = Vec::new();
        g.extend_from_slice(&(-1i16).to_be_bytes());
        g.extend_from_slice(&0i16.to_be_bytes());
        g.extend_from_slice(&0i16.to_be_bytes());
        g.extend_from_slice(&1000i16.to_be_bytes());
        g.extend_from_slice(&1000i16.to_be_bytes());
        for (idx, &(gid, dx, dy)) in components.iter().enumerate() {
            let mut flags: u16 = 0x0001 | 0x0002; // ARG_1_AND_2_ARE_WORDS | ARGS_ARE_XY_VALUES
            if idx + 1 < components.len() {
                flags |= 0x0020; // MORE_COMPONENTS
            } else if !instructions.is_empty() {
                flags |= 0x0100; // WE_HAVE_INSTRUCTIONS
            }
            g.extend_from_slice(&flags.to_be_bytes());
            g.extend_from_slice(&gid.to_be_bytes());
            g.extend_from_slice(&dx.to_be_bytes());
            g.extend_from_slice(&dy.to_be_bytes());
        }
        if !instructions.is_empty() {
            g.extend_from_slice(&(instructions.len() as u16).to_be_bytes());
            g.extend_from_slice(instructions);
        }
        while g.len() % 4 != 0 {
            g.push(0);
        }
        g
    }

    fn build_name_table(family: &str) -> Vec<u8> {
        let utf16: Vec<u8> = family.encode_utf16().flat_map(|u| u.to_be_bytes()).collect();
        let mut t = Vec::new();
        t.extend_from_slice(&0u16.to_be_bytes()); // format 0
        t.extend_from_slice(&1u16.to_be_bytes()); // count = 1
        t.extend_from_slice(&18u16.to_be_bytes()); // stringOffset = 6 + 12
                                                   // NameRecord: platform 3 (Windows), encoding 1 (Unicode BMP), lang 0x0409, nameID 1
        t.extend_from_slice(&3u16.to_be_bytes());
        t.extend_from_slice(&1u16.to_be_bytes());
        t.extend_from_slice(&0x0409u16.to_be_bytes());
        t.extend_from_slice(&1u16.to_be_bytes());
        t.extend_from_slice(&(utf16.len() as u16).to_be_bytes());
        t.extend_from_slice(&0u16.to_be_bytes());
        t.extend_from_slice(&utf16);
        t
    }

    fn build_cmap_format4(mappings: &[(u16, u16)]) -> Vec<u8> {
        let mut segs: Vec<(u16, u16, i16)> =
            mappings.iter().map(|&(cp, gid)| (cp, cp, gid.wrapping_sub(cp) as i16)).collect();
        segs.sort_by_key(|s| s.0);
        segs.push((0xFFFF, 0xFFFF, 1));
        let seg_count = segs.len() as u16;
        let seg_count_x2 = seg_count * 2;
        let mut sub = Vec::new();
        sub.extend_from_slice(&4u16.to_be_bytes()); // format 4
        let sub_len = 16 + seg_count as usize * 8;
        sub.extend_from_slice(&(sub_len as u16).to_be_bytes());
        sub.extend_from_slice(&0u16.to_be_bytes()); // language
        sub.extend_from_slice(&seg_count_x2.to_be_bytes());
        sub.extend_from_slice(&2u16.to_be_bytes()); // searchRange
        sub.extend_from_slice(&0u16.to_be_bytes()); // entrySelector
        sub.extend_from_slice(&0u16.to_be_bytes()); // rangeShift
        for &(_, end, _) in &segs {
            sub.extend_from_slice(&end.to_be_bytes());
        }
        sub.extend_from_slice(&0u16.to_be_bytes()); // reservedPad
        for &(start, _, _) in &segs {
            sub.extend_from_slice(&start.to_be_bytes());
        }
        for &(_, _, delta) in &segs {
            sub.extend_from_slice(&delta.to_be_bytes());
        }
        for _ in &segs {
            sub.extend_from_slice(&0u16.to_be_bytes()); // idRangeOffset
        }

        let mut cmap = Vec::new();
        cmap.extend_from_slice(&0u16.to_be_bytes()); // version
        cmap.extend_from_slice(&1u16.to_be_bytes()); // numTables
        cmap.extend_from_slice(&3u16.to_be_bytes()); // Windows
        cmap.extend_from_slice(&1u16.to_be_bytes()); // Unicode BMP
        cmap.extend_from_slice(&12u32.to_be_bytes()); // offset
        cmap.extend_from_slice(&sub);
        cmap
    }

    pub(super) fn build_test_ttf(
        family: Option<&str>,
        glyphs: &[Vec<u8>],
        cmap_entries: &[(u16, u16)],
        fpgm: Option<&[u8]>,
        prep: Option<&[u8]>,
    ) -> Vec<u8> {
        let num_glyphs = glyphs.len() as u16;
        let mut head = vec![0u8; 54];
        head[0..4].copy_from_slice(&0x0001_0000u32.to_be_bytes());
        head[4..8].copy_from_slice(&0x0001_0000u32.to_be_bytes());
        head[12..16].copy_from_slice(&0x5F0F_3CF5u32.to_be_bytes());
        head[18..20].copy_from_slice(&1000u16.to_be_bytes()); // unitsPerEm = 1000
        head[40..42].copy_from_slice(&1000i16.to_be_bytes()); // xMax
        head[42..44].copy_from_slice(&1000i16.to_be_bytes()); // yMax
        head[46..48].copy_from_slice(&8u16.to_be_bytes()); // lowestRecPPEM
        head[48..50].copy_from_slice(&2i16.to_be_bytes()); // fontDirectionHint
        head[50..52].copy_from_slice(&1i16.to_be_bytes()); // indexToLocFormat = 1 (long)

        let mut hhea = vec![0u8; 36];
        hhea[0..4].copy_from_slice(&0x0001_0000u32.to_be_bytes());
        hhea[4..6].copy_from_slice(&800i16.to_be_bytes());
        hhea[6..8].copy_from_slice(&(-200i16).to_be_bytes());
        hhea[10..12].copy_from_slice(&1000u16.to_be_bytes());
        hhea[18..20].copy_from_slice(&1i16.to_be_bytes());
        hhea[34..36].copy_from_slice(&num_glyphs.to_be_bytes());

        let mut maxp = vec![0u8; 32];
        maxp[0..4].copy_from_slice(&0x0001_0000u32.to_be_bytes());
        maxp[4..6].copy_from_slice(&num_glyphs.to_be_bytes());
        maxp[6..8].copy_from_slice(&64u16.to_be_bytes()); // maxPoints
        maxp[8..10].copy_from_slice(&16u16.to_be_bytes()); // maxContours
        maxp[10..12].copy_from_slice(&64u16.to_be_bytes()); // maxCompositePoints
        maxp[12..14].copy_from_slice(&16u16.to_be_bytes()); // maxCompositeContours
        maxp[14..16].copy_from_slice(&2u16.to_be_bytes()); // maxZones
        maxp[16..18].copy_from_slice(&16u16.to_be_bytes()); // maxTwilightPoints
        maxp[18..20].copy_from_slice(&16u16.to_be_bytes()); // maxStorage
        maxp[20..22].copy_from_slice(&16u16.to_be_bytes()); // maxFunctionDefs
        maxp[22..24].copy_from_slice(&4u16.to_be_bytes()); // maxInstructionDefs
        maxp[24..26].copy_from_slice(&64u16.to_be_bytes()); // maxStackElements
        maxp[26..28].copy_from_slice(&512u16.to_be_bytes()); // maxSizeOfInstructions
        maxp[28..30].copy_from_slice(&8u16.to_be_bytes()); // maxComponentElements
        maxp[30..32].copy_from_slice(&4u16.to_be_bytes()); // maxComponentDepth

        let mut hmtx = Vec::with_capacity(glyphs.len() * 4);
        for _ in glyphs {
            hmtx.extend_from_slice(&1000u16.to_be_bytes());
            hmtx.extend_from_slice(&0i16.to_be_bytes());
        }

        let mut glyf = Vec::new();
        let mut loca = Vec::with_capacity((glyphs.len() + 1) * 4);
        for g in glyphs {
            loca.extend_from_slice(&(glyf.len() as u32).to_be_bytes());
            glyf.extend_from_slice(g);
        }
        loca.extend_from_slice(&(glyf.len() as u32).to_be_bytes());
        if glyf.is_empty() {
            glyf.extend_from_slice(&[0u8; 4]);
        }

        let mut tables: Vec<([u8; 4], Vec<u8>)> = vec![
            (*b"cmap", build_cmap_format4(cmap_entries)),
            (*b"glyf", glyf),
            (*b"head", head),
            (*b"hhea", hhea),
            (*b"hmtx", hmtx),
            (*b"loca", loca),
            (*b"maxp", maxp),
        ];
        if let Some(fam) = family {
            tables.push((*b"name", build_name_table(fam)));
        }
        if let Some(f) = fpgm {
            tables.push((*b"fpgm", f.to_vec()));
        }
        if let Some(p) = prep {
            tables.push((*b"prep", p.to_vec()));
        }
        tables.sort_by_key(|(tag, _)| *tag);

        let num_tables = tables.len() as u16;
        let mut out = Vec::new();
        out.extend_from_slice(&0x0001_0000u32.to_be_bytes());
        out.extend_from_slice(&num_tables.to_be_bytes());
        out.extend_from_slice(&0u16.to_be_bytes());
        out.extend_from_slice(&0u16.to_be_bytes());
        out.extend_from_slice(&0u16.to_be_bytes());

        let mut data_offset = 12 + tables.len() * 16;
        let mut payload = Vec::new();
        for (tag, bytes) in &tables {
            let len = bytes.len() as u32;
            let mut sum = 0u32;
            for chunk in bytes.chunks(4) {
                let mut word = [0u8; 4];
                word[..chunk.len()].copy_from_slice(chunk);
                sum = sum.wrapping_add(u32::from_be_bytes(word));
            }
            out.extend_from_slice(tag);
            out.extend_from_slice(&sum.to_be_bytes());
            out.extend_from_slice(&(data_offset as u32).to_be_bytes());
            out.extend_from_slice(&len.to_be_bytes());
            payload.extend_from_slice(bytes);
            while payload.len() % 4 != 0 {
                payload.push(0);
            }
            data_offset = 12 + tables.len() * 16 + payload.len();
        }
        out.extend_from_slice(&payload);
        out
    }

    pub(super) fn ops_x_bounds(ops: &[PathOp]) -> (f32, f32) {
        let mut min_x = f32::INFINITY;
        let mut max_x = f32::NEG_INFINITY;
        for op in ops {
            match *op {
                PathOp::Move(x, _) | PathOp::Line(x, _) => {
                    min_x = min_x.min(x);
                    max_x = max_x.max(x);
                }
                PathOp::Cubic(x1, _, x2, _, x, _) => {
                    min_x = min_x.min(x1).min(x2).min(x);
                    max_x = max_x.max(x1).max(x2).max(x);
                }
                PathOp::Close => {}
            }
        }
        (min_x, max_x)
    }
}
