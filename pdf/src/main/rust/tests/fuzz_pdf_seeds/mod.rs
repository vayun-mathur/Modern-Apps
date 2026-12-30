//! Deterministic valid PDF & JPEG2000 seed corpus builders for `tests/fuzz_pdf.rs`.

use std::io::Write;

pub fn build_j2c(w: u32, h: u32, nc: u16, decomp: u8) -> Vec<u8> {
    let mut out = vec![0xFF, 0x4F, 0xFF, 0x51];
    out.extend_from_slice(&(38u16 + 3 * nc).to_be_bytes());
    out.extend_from_slice(&[0, 0]);
    for v in [w, h, 0, 0, w, h, 0, 0] {
        out.extend_from_slice(&v.to_be_bytes());
    }
    out.extend_from_slice(&nc.to_be_bytes());
    for _ in 0..nc {
        out.extend_from_slice(&[7, 1, 1]);
    }
    let mct = u8::from(nc >= 3);
    out.extend_from_slice(&[0xFF, 0x52, 0, 12, 0, 0, 0, 1, mct, decomp, 2, 2, 0, 1]);
    let sb = 1usize + 3 * decomp as usize;
    out.extend_from_slice(&[0xFF, 0x5C]);
    out.extend_from_slice(&((3 + sb) as u16).to_be_bytes());
    out.push(0x40);
    for i in 0..sb {
        out.push(if i == 0 { 0x40 } else { 0x48 });
    }
    out.extend_from_slice(&[0xFF, 0x90, 0, 10, 0, 0, 0, 0, 0, 0, 0, 1, 0xFF, 0x93]);
    out.extend(std::iter::repeat_n(0u8, (decomp as usize + 1) * nc as usize));
    out.extend_from_slice(&[0xFF, 0xD9]);
    out
}

fn jp2_box(tag: &[u8; 4], body: &[u8]) -> Vec<u8> {
    let mut b = ((8 + body.len()) as u32).to_be_bytes().to_vec();
    b.extend_from_slice(tag);
    b.extend_from_slice(body);
    b
}

pub fn build_jp2(w: u32, h: u32, nc: u16, cs: u32, alpha: bool, pal: bool) -> Vec<u8> {
    let mut out = b"\x00\x00\x00\x0CjP  \r\n\x87\n".to_vec();
    out.extend_from_slice(&jp2_box(b"ftyp", b"jp2 \x00\x00\x00\x00jp2 "));
    let mut ihdr = h.to_be_bytes().to_vec();
    ihdr.extend_from_slice(&w.to_be_bytes());
    ihdr.extend_from_slice(&nc.to_be_bytes());
    ihdr.extend_from_slice(&[7, 7, 0, 0]);
    let mut colr = vec![1, 0, 0];
    colr.extend_from_slice(&cs.to_be_bytes());
    let mut jp2h = jp2_box(b"ihdr", &ihdr);
    jp2h.extend_from_slice(&jp2_box(b"colr", &colr));
    if pal && nc == 1 {
        jp2h.extend_from_slice(&jp2_box(b"pclr", &[0, 2, 3, 7, 7, 7, 0, 0, 0, 255, 128, 64]));
        jp2h.extend_from_slice(&jp2_box(b"cmap", &[0, 0, 1, 0, 0, 0, 1, 1, 0, 0, 1, 2]));
    }
    if alpha && nc == 4 {
        let cdef = [0, 4, 0, 0, 0, 0, 0, 1, 0, 1, 0, 0, 0, 2, 0, 2, 0, 0, 0, 3, 0, 3, 0, 1, 0, 0];
        jp2h.extend_from_slice(&jp2_box(b"cdef", &cdef));
    }
    out.extend_from_slice(&jp2_box(b"jp2h", &jp2h));
    out.extend_from_slice(&jp2_box(b"jp2c", &build_j2c(w, h, nc, 1)));
    out
}

pub fn jp2_seeds() -> Vec<Vec<u8>> {
    vec![
        build_j2c(2, 2, 1, 0),
        build_j2c(4, 4, 3, 1),
        build_jp2(4, 4, 3, 16, false, false),
        build_jp2(4, 4, 1, 17, false, false),
        build_jp2(4, 4, 4, 16, true, false),
        build_jp2(4, 4, 3, 18, false, false),
        build_jp2(4, 4, 1, 16, false, true),
    ]
}

fn raw_stream(dict: &str, body: &[u8]) -> Vec<u8> {
    [format!("{dict}\nstream\n").as_bytes(), body, b"\nendstream"].concat()
}

fn raw_pdf(objs: &[(u32, Vec<u8>)], trailer_extra: &str) -> Vec<u8> {
    let mut out = b"%PDF-1.7\n%\xE2\xE3\xCF\xD3\n".to_vec();
    let max_id = objs.iter().map(|(i, _)| *i as usize).max().unwrap_or(0);
    let mut offs = vec![0usize; max_id + 1];
    for (id, body) in objs {
        offs[*id as usize] = out.len();
        out.extend_from_slice(format!("{id} 0 obj\n").as_bytes());
        out.extend_from_slice(body);
        out.extend_from_slice(b"\nendobj\n");
    }
    let xp = out.len();
    out.extend_from_slice(format!("xref\n0 {}\n0000000000 65535 f \n", offs.len()).as_bytes());
    for &o in &offs[1..] {
        let s = if o == 0 { "0000000000 65535 f \n".into() } else { format!("{o:010} 00000 n \n") };
        out.extend_from_slice(s.as_bytes());
    }
    out.extend_from_slice(
        format!("trailer\n<< /Size {} {trailer_extra} >>\nstartxref\n{xp}\n%%EOF\n", offs.len())
            .as_bytes(),
    );
    out
}

pub fn pdf_seeds() -> Vec<Vec<u8>> {
    let cat = b"<< /Type /Catalog /Pages 2 0 R >>".to_vec();
    let pgs = b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_vec();
    let s1 = raw_pdf(
        &[
            (1, cat.clone()),
            (2, pgs.clone()),
            (
                3,
                b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] \
                  /Resources << /Font << /F1 5 0 R >> /XObject << /Fm0 6 0 R >> >> /Contents 4 0 R >>"
                    .to_vec(),
            ),
            (
                4,
                raw_stream(
                    "<< /Length 79 >>",
                    b"q 0.2 0.4 0.8 rg 10 10 50 50 re f BT /F1 12 Tf 20 80 Td (Hello) Tj ET /Fm0 Do Q",
                ),
            ),
            (5, b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>".to_vec()),
            (
                6,
                raw_stream(
                    "<< /Type /XObject /Subtype /Form /BBox [0 0 20 20] /Length 14 >>",
                    b"0 0 10 10 re S",
                ),
            ),
        ],
        "/Root 1 0 R",
    );

    let jp2 = build_jp2(4, 4, 3, 16, false, false);
    let mut enc = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::default());
    enc.write_all(b"q 100 0 0 100 10 10 cm /Im0 Do Q").unwrap();
    let fl = enc.finish().unwrap();
    let s2 = raw_pdf(
        &[
            (1, cat),
            (2, pgs.clone()),
            (
                3,
                b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] \
                  /Resources << /XObject << /Im0 5 0 R >> >> /Contents 4 0 R >>"
                    .to_vec(),
            ),
            (4, raw_stream(&format!("<< /Filter /FlateDecode /Length {} >>", fl.len()), &fl)),
            (
                5,
                raw_stream(
                    &format!(
                        "<< /Type /XObject /Subtype /Image /Width 4 /Height 4 /BitsPerComponent 8 \
                         /ColorSpace /DeviceRGB /Filter /JPXDecode /Length {} >>",
                        jp2.len()
                    ),
                    &jp2,
                ),
            ),
        ],
        "/Root 1 0 R",
    );

    let mut s3 = b"%PDF-1.7\n".to_vec();
    let o1 = s3.len();
    let ostm =
        b"1 0 2 35 << /Type /Catalog /Pages 2 0 R >> << /Type /Pages /Kids [3 0 R] /Count 1 >>";
    s3.extend_from_slice(b"4 0 obj\n");
    s3.extend_from_slice(&raw_stream(
        &format!("<< /Type /ObjStm /N 2 /First 9 /Length {} >>", ostm.len()),
        ostm,
    ));
    s3.extend_from_slice(b"\nendobj\n");
    let o3 = s3.len();
    s3.extend_from_slice(
        b"3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] >>\nendobj\n",
    );
    let xo = s3.len();
    let mut xd = vec![0u8, 0, 0, 0, 2, 0, 4, 0, 2, 0, 4, 1];
    for o in [o3, o1, xo] {
        xd.extend_from_slice(&[1, (o >> 8) as u8, (o & 0xFF) as u8, 0]);
    }
    s3.extend_from_slice(
        format!(
            "5 0 obj\n<< /Type /XRef /Size 6 /W [1 2 1] /Root 1 0 R /Length {} >>\nstream\n",
            xd.len()
        )
        .as_bytes(),
    );
    s3.extend_from_slice(&xd);
    s3.extend_from_slice(format!("\nendstream\nendobj\nstartxref\n{xo}\n%%EOF\n").as_bytes());

    let xdp = b"<xdp:xdp><template><subform name=\"f\"><pageSet><pageArea name=\"p\"/></pageSet>\
                <field name=\"n\"><ui><textEdit/></ui></field></subform></template>\
                <xfa:datasets><xfa:data><f><n>Hi</n></f></xfa:data></xfa:datasets></xdp:xdp>";
    let s4 = raw_pdf(
        &[
            (1, b"<< /Type /Catalog /Pages 2 0 R /AcroForm << /XFA 5 0 R >> >>".to_vec()),
            (2, pgs),
            (3, b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] >>".to_vec()),
            (
                4,
                b"<< /Filter /Standard /V 2 /R 3 /Length 128 /P -4 \
                  /O <00112233445566778899AABBCCDDEEFF00112233445566778899AABBCCDDEEFF> \
                  /U <00112233445566778899AABBCCDDEEFF00112233445566778899AABBCCDDEEFF> >>"
                    .to_vec(),
            ),
            (5, raw_stream(&format!("<< /Length {} >>", xdp.len()), xdp)),
        ],
        "/Root 1 0 R /Encrypt 4 0 R /ID [<0123456789ABCDEF> <0123456789ABCDEF>]",
    );

    vec![s1, s2, s3, s4]
}
