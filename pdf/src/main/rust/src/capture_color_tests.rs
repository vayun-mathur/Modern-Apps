//! Synthetic round-trip for the captured-scan colour shift.
//!
//! A captured page saved through `PdfExporter` comes back as a Skia-written
//! PDF whose image is `FlateDecode` with an `[/ICCBased ...]` sRGB profile
//! (device-verified against `android.graphics.pdf.PdfDocument` output:
//! `/Width 842 /Height 105 /ColorSpace [/ICCBased 5 0 R] /Filter
//! /FlateDecode`, sample bytes identical to the source patches to +-1).
//! Rust decodes that to a raw raster, so the page reaches the consumer as
//! wire format 2 — one little-endian ARGB word per pixel. The regression
//! was at that seam: the consumer fed the words to
//! `Bitmap.copyPixelsFromBuffer`, which on a real device reads ARGB_8888
//! memory as R,G,B,A bytes, so every red patch rendered blue and vice
//! versa (JPEG-in-PDF pages, which pass through as format 1, never
//! shifted — which is why only captures looked wrong).
//!
//! This test drives a known colour-patch image through the real pipeline
//! (`interpret_page` -> `wire::serialize`), then decodes the payload
//! exactly as the fixed consumer does (little-endian ARGB words) and
//! requires every patch back within a tight tolerance. It also pins the
//! payload's word order directly, so a future "optimisation" that emits
//! bitmap-memory bytes instead fails here rather than on a phone.

#[cfg(test)]
mod capture_color {
    use crate::wire::serialize;
    use crate::*;
    use lopdf::content::Operation;

    /// The eight patches, in order: saturated primaries (an R/B swap is
    /// unmissable on these), orange/teal (a swap moves both channels), a
    /// mid grey (swap-invariant control), a skin tone and a dark slate.
    const PATCHES: [(u8, u8, u8); 8] = [
        (255, 0, 0),
        (0, 255, 0),
        (0, 0, 255),
        (255, 128, 0),
        (0, 128, 192),
        (128, 128, 128),
        (232, 180, 150),
        (32, 48, 64),
    ];
    const PATCH_W: u32 = 10;
    const W: u32 = PATCH_W * 8;
    const H: u32 = 10;

    fn flate(data: &[u8]) -> Vec<u8> {
        use flate2::write::ZlibEncoder;
        use std::io::Write;
        let mut enc = ZlibEncoder::new(Vec::new(), flate2::Compression::fast());
        enc.write_all(data).expect("flate write");
        enc.finish().expect("flate finish")
    }

    /// One-page document shaped like Skia's capture output: a single
    /// FlateDecode, ICCBased (no /Alternate, /N 3) image filling the page.
    fn captured_doc() -> (Document, ObjectId) {
        let mut samples = Vec::with_capacity((W * H * 3) as usize);
        for _y in 0..H {
            for (r, g, b) in PATCHES {
                for _x in 0..PATCH_W {
                    samples.extend_from_slice(&[r, g, b]);
                }
            }
        }
        let mut doc = Document::with_version("1.4");
        // The profile bytes are never parsed by the renderer (only /N and
        // /Alternate are read); the dict shape is what Skia emits.
        let icc_id = doc.add_object(Stream::new(dictionary! { "N" => 3 }, vec![0u8; 16]));
        let img_id = doc.add_object(Stream::new(
            dictionary! {
                "Type" => "XObject", "Subtype" => "Image",
                "Width" => W, "Height" => H,
                "ColorSpace" => Object::Array(vec![
                    Object::Name(b"ICCBased".to_vec()), Object::Reference(icc_id),
                ]),
                "BitsPerComponent" => 8, "Filter" => "FlateDecode",
            },
            flate(&samples),
        ));
        let content = Content {
            operations: vec![
                Operation::new("q", vec![]),
                Operation::new(
                    "cm",
                    vec![200.into(), 0.into(), 0.into(), 100.into(), 0.into(), 0.into()],
                ),
                Operation::new("Do", vec![Object::Name(b"Im0".to_vec())]),
                Operation::new("Q", vec![]),
            ],
        }
        .encode()
        .unwrap();
        let content_id = doc.add_object(Stream::new(dictionary! {}, content));
        let pages_id = doc.new_object_id();
        let page_id = doc.add_object(dictionary! {
            "Type" => "Page", "Parent" => pages_id,
            "MediaBox" => vec![0.into(), 0.into(), 200.into(), 100.into()],
            "Resources" => dictionary! { "XObject" => dictionary! { "Im0" => img_id } },
            "Contents" => content_id,
        });
        doc.objects.insert(
            pages_id,
            Object::Dictionary(dictionary! {
                "Type" => "Pages", "Kids" => vec![page_id.into()], "Count" => 1,
            }),
        );
        let catalog_id = doc.add_object(dictionary! { "Type" => "Catalog", "Pages" => pages_id });
        doc.trailer.set("Root", catalog_id);
        (doc, page_id)
    }

    /// The format-2 payload of the page's only image, decoded from the wire
    /// buffer at its documented offset (see `wire::serialize`).
    fn image_payload(wire: &[u8]) -> (u8, u32, u32, &[u8]) {
        // header (21, v12 adds truncated byte) + tag (1) + ctm (24) = w at 46; format after w/h.
        let rd32 = |at: usize| u32::from_le_bytes(wire[at..at + 4].try_into().unwrap());
        let (w, h) = (rd32(46), rd32(50));
        let format = wire[54];
        let len = rd32(54 + 1 + 4 + 1 + 1) as usize;
        let start = 54 + 1 + 4 + 1 + 1 + 4;
        (format, w, h, &wire[start..start + len])
    }

    #[test]
    fn captured_patch_round_trip_keeps_colours() {
        let (doc, page_id) = captured_doc();
        let page = interpret_page(&doc, page_id).expect("interpret captured page");
        let wire = serialize(&page);
        let (format, w, h, payload) = image_payload(&wire);
        assert_eq!(format, 2, "a decoded raw raster must leave as format 2 (ARGB words)");
        assert_eq!((w, h), (W, H));
        assert_eq!(payload.len(), (W * H * 4) as usize);
        for (i, &(r, g, b)) in PATCHES.iter().enumerate() {
            // Patch centre, read as the fixed consumer reads it: one
            // little-endian ARGB word per pixel.
            let x = (i as u32) * PATCH_W + PATCH_W / 2;
            let at = (((H / 2) * W + x) * 4) as usize;
            let word = u32::from_le_bytes(payload[at..at + 4].try_into().unwrap());
            let (pr, pg, pb) =
                (((word >> 16) & 0xFF) as u8, ((word >> 8) & 0xFF) as u8, (word & 0xFF) as u8);
            assert_eq!(((word >> 24) & 0xFF) as u8, 255, "patch {i} must stay opaque");
            for (want, got, chan) in [(r, pr, "R"), (g, pg, "G"), (b, pb, "B")] {
                assert!(
                    (want as i32 - got as i32).abs() <= 2,
                    "patch {i} channel {chan}: want {want}, got {got} \
                     (an R/B swap would put red at 255 in B, not R)"
                );
            }
        }
    }
}
