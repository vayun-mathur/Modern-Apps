//! Regression fixture for issue #321's remaining provable render defect:
//! bilevel images were bilinearly smoothed on magnification because the
//! `/Interpolate` decision never reached the consumer.
//!
//! `images::image_should_interpolate` computed the right answer and the Kotlin
//! parser/drawer already honoured a wire-v11 `interpolate` byte, but
//! `Prim::Image` carried no such field and the serializer stayed at v10, so
//! the parser's pre-v11 default (smooth everything) applied to stencils,
//! 1-bit scans and fax images — a magnified QR/barcode/fax page rendered as
//! grey fringes instead of hard black and white ("does not render properly").
//!
//! These tests drive synthetic ordinary PDFs through the real pipeline
//! (`interpret_page` -> `serialize`) on the host, no device needed.

#[cfg(test)]
mod issue321_interpolate {
    use crate::wire::serialize;
    use crate::*;
    use lopdf::content::Operation;

    /// One-page document painting image XObject `/Im0` at 100x100pt, with
    /// optional page `/Rotate` and `/CropBox` extras.
    fn doc_with_image(
        image_dict: Dictionary,
        image_data: Vec<u8>,
        page_extra: Dictionary,
    ) -> (Document, ObjectId) {
        let mut doc = Document::with_version("1.7");
        let img_id = doc.add_object(Stream::new(image_dict, image_data));
        let content = Content {
            operations: vec![
                Operation::new("q", vec![]),
                Operation::new(
                    "cm",
                    vec![100.into(), 0.into(), 0.into(), 100.into(), 10.into(), 10.into()],
                ),
                Operation::new("Do", vec![Object::Name(b"Im0".to_vec())]),
                Operation::new("Q", vec![]),
            ],
        }
        .encode()
        .unwrap();
        let content_id = doc.add_object(Stream::new(dictionary! {}, content));
        let pages_id = doc.new_object_id();
        let mut page = dictionary! {
            "Type" => "Page",
            "Parent" => pages_id,
            "MediaBox" => vec![0.into(), 0.into(), 612.into(), 792.into()],
            "Resources" => dictionary! {
                "XObject" => dictionary! { "Im0" => img_id },
            },
            "Contents" => content_id,
        };
        for (k, v) in page_extra.iter() {
            page.set(k.clone(), v.clone());
        }
        let page_id = doc.add_object(page);
        doc.objects.insert(
            pages_id,
            Object::Dictionary(dictionary! {
                "Type" => "Pages", "Kids" => vec![page_id.into()], "Count" => 1,
            }),
        );
        let catalog_id = doc.add_object(dictionary! {
            "Type" => "Catalog", "Pages" => pages_id,
        });
        doc.trailer.set("Root", catalog_id);
        (doc, page_id)
    }

    fn only_image(doc: &Document, page_id: ObjectId) -> (bool, Vec<u8>) {
        let page = interpret_page(doc, page_id).expect("interpret");
        let interp = page
            .prims
            .iter()
            .find_map(|p| match p {
                Prim::Image { interpolate, .. } => Some(*interpolate),
                _ => None,
            })
            .expect("page must emit one image prim");
        (interp, serialize(&page))
    }

    /// Header (21, v12 adds truncated byte) + tag (1) + ctm (24) + w/h (8) +
    /// format (1) + alpha (4) + blend (1) lands on the v11 interpolate byte.
    const INTERPOLATE_BYTE_AT: usize = 21 + 1 + 24 + 8 + 1 + 4 + 1;

    #[test]
    fn bilevel_image_is_not_interpolated_end_to_end() {
        let (doc, page_id) = doc_with_image(
            dictionary! {
                "Type" => "XObject", "Subtype" => "Image",
                "Width" => 2, "Height" => 2,
                "ColorSpace" => "DeviceGray", "BitsPerComponent" => 1,
            },
            vec![0b1000_0000, 0b0100_0000],
            dictionary! {},
        );
        let (interp, wire) = only_image(&doc, page_id);
        assert!(!interp, "a 1-bit image must never be smoothed on magnification");
        assert_eq!(u32::from_le_bytes(wire[4..8].try_into().unwrap()), 14, "wire must declare v14");
        assert_eq!(wire[INTERPOLATE_BYTE_AT], 0, "v11 interpolate byte must be 0 for bilevel art");
    }

    #[test]
    fn contone_and_explicitly_interpolated_images_stay_smooth() {
        let (doc, page_id) = doc_with_image(
            dictionary! {
                "Type" => "XObject", "Subtype" => "Image",
                "Width" => 2, "Height" => 2,
                "ColorSpace" => "DeviceGray", "BitsPerComponent" => 8,
            },
            vec![0, 85, 170, 255],
            dictionary! {},
        );
        let (interp, wire) = only_image(&doc, page_id);
        assert!(interp, "an 8-bit contone image should be smoothed");
        assert_eq!(wire[INTERPOLATE_BYTE_AT], 1);

        // An explicit /Interpolate true wins even for bilevel art (§8.9.5.1).
        let (doc, page_id) = doc_with_image(
            dictionary! {
                "Type" => "XObject", "Subtype" => "Image",
                "Width" => 2, "Height" => 2,
                "ColorSpace" => "DeviceGray", "BitsPerComponent" => 1,
                "Interpolate" => true,
            },
            vec![0b1000_0000, 0b0100_0000],
            dictionary! {},
        );
        let (interp, _) = only_image(&doc, page_id);
        assert!(interp, "explicit /Interpolate true must be honoured");
    }

    /// Triage probes for two other #321 suspects, at the same pipeline seam:
    /// a `/Rotate 90` page reports swapped display dimensions, and a
    /// `/CropBox` offset page reports the cropped size. (Full coordinate
    /// coverage lives in `geometry`'s tests; this pins the interpret seam.)
    #[test]
    fn rotated_and_cropped_pages_report_display_geometry() {
        let img = || {
            dictionary! {
                "Type" => "XObject", "Subtype" => "Image",
                "Width" => 1, "Height" => 1,
                "ColorSpace" => "DeviceGray", "BitsPerComponent" => 8,
            }
        };
        let (doc, page_id) = doc_with_image(img(), vec![255], dictionary! { "Rotate" => 90 });
        let page = interpret_page(&doc, page_id).expect("interpret rotated");
        assert_eq!((page.width, page.height), (792.0, 612.0), "/Rotate 90 swaps display size");

        let (doc, page_id) = doc_with_image(
            img(),
            vec![255],
            dictionary! { "CropBox" => vec![100.into(), 100.into(), 400.into(), 500.into()] },
        );
        let page = interpret_page(&doc, page_id).expect("interpret cropped");
        assert_eq!((page.width, page.height), (300.0, 400.0), "CropBox ∩ MediaBox is the page");
    }
}
