#[cfg(test)]
mod pdfjs_parity_image_tests {
    use super::*;
    use lopdf::{dictionary, Document, Object, Stream};
    use std::collections::HashMap;

    #[test]
    fn higher_res_smask_upsamples_base_image_and_honors_arbitrary_decode() {
        let mut doc = Document::with_version("1.7");
        let smask_id = doc.add_object(Stream::new(
            dictionary! {
                "Type" => "XObject", "Subtype" => "Image",
                "Width" => 4, "Height" => 4, "BitsPerComponent" => 8,
                "ColorSpace" => "DeviceGray",
                "Decode" => vec![0.into(), Object::Real(0.5)],
            },
            vec![255u8; 16],
        ));
        let base_dict = dictionary! {
            "Type" => "XObject", "Subtype" => "Image",
            "Width" => 1, "Height" => 1, "BitsPerComponent" => 8,
            "ColorSpace" => "DeviceRGB",
            "SMask" => Object::Reference(smask_id),
        };
        let img = extract_image(&doc, &Stream::new(base_dict, vec![255, 0, 0]), 0xFF00_0000, &HashMap::new())
            .expect("upsampled masked image");
        assert_eq!((img.w, img.h), (4, 4), "base image must upsample to higher-res 4x4 SMask");
        assert_eq!(img.data[0], 255);
        assert_eq!(img.data[1], 0);
        assert!((126..=129).contains(&img.data[3]), "SMask /Decode [0 0.5] caps alpha ~128, got {}", img.data[3]);
    }

    #[test]
    fn raw_16bit_preserves_precision_for_decode_and_color_key_mask() {
        let doc = Document::with_version("1.7");
        let dict = dictionary! {
            "Type" => "XObject", "Subtype" => "Image",
            "Width" => 2, "Height" => 1, "BitsPerComponent" => 16,
            "ColorSpace" => "DeviceGray",
            "Decode" => vec![0.into(), 256.into()],
            "Mask" => vec![128.into(), 128.into()],
        };
        let img = extract_image(
            &doc,
            &Stream::new(dict, vec![0x00, 0x80, 0x00, 0x81]),
            0xFF00_0000,
            &HashMap::new(),
        )
        .expect("16-bit image decodes");
        assert_eq!(img.data[3], 0, "pixel 0 (0x0080) matches exact 16-bit color key");
        assert_eq!(img.data[7], 255, "pixel 1 (0x0081) must NOT be masked by 8-bit truncation");
        assert!((120..=136).contains(&img.data[4]), "16-bit narrow /Decode preserves low byte, got {}", img.data[4]);
    }

    #[test]
    fn oc_config_ve_usage_base_unchanged_and_indirect_ocgs_array() {
        let mut doc = Document::with_version("1.7");
        let g_on = doc.add_object(dictionary! { "Type" => "OCG", "Name" => "On" });
        let g_off = doc.add_object(dictionary! { "Type" => "OCG", "Name" => "Off" });
        let g_print_only = doc.add_object(dictionary! {
            "Type" => "OCG", "Name" => "PrintOnly",
            "Usage" => dictionary! {
                "View" => dictionary! { "ViewState" => "OFF" },
                "Print" => dictionary! { "PrintState" => "ON" },
            },
        });
        let catalog_id = doc.add_object(dictionary! {
            "Type" => "Catalog",
            "OCProperties" => dictionary! {
                "OCGs" => vec![g_on.into(), g_off.into(), g_print_only.into()],
                "D" => dictionary! {
                    "BaseState" => "Unchanged",
                    "OFF" => vec![g_off.into()],
                },
            },
        });
        doc.trailer.set("Root", catalog_id);

        let view_cfg = OcConfig::from_doc(&doc);
        let print_cfg = OcConfig::from_doc_for_print(&doc);
        assert!(view_cfg.is_ocg_visible(g_on), "/BaseState /Unchanged keeps g_on visible");
        assert!(!view_cfg.is_ocg_visible(g_off), "/OFF hides g_off");
        assert!(!view_cfg.is_ocg_visible(g_print_only), "/ViewState /OFF hides on display");
        assert!(print_cfg.is_ocg_visible(g_print_only), "/PrintState /ON shows on print");

        let ocmd_ve = doc.add_object(dictionary! {
            "Type" => "OCMD",
            "OCGs" => vec![g_off.into()],
            "P" => "AllOn",
            "VE" => vec![
                Object::Name(b"And".to_vec()),
                g_on.into(),
                Object::Array(vec![Object::Name(b"Not".to_vec()), g_off.into()]),
            ],
        });
        assert!(!view_cfg.object_hidden(&doc, &Object::Reference(ocmd_ve)), "/VE visible beats /OCGs");

        let arr_id = doc.add_object(Object::Array(vec![g_off.into()]));
        let ocmd_ind = doc.add_object(dictionary! {
            "Type" => "OCMD",
            "OCGs" => Object::Reference(arr_id),
            "P" => "AllOn",
        });
        assert!(view_cfg.object_hidden(&doc, &Object::Reference(ocmd_ind)), "indirect /OCGs array resolves");
    }

    #[test]
    fn jpeg_leading_junk_and_stencil_separation_none() {
        let mut junk = vec![0x00, 0x11, 0x22];
        junk.extend_from_slice(&super::dct_decode_tests::cyan_cmyk_jpeg());
        assert_eq!(jpeg_num_components(&junk), Some(4), "leading junk before SOI stripped");
        assert!(decode_jpeg_rgba_decoded(&junk, false).is_some());

        let doc = Document::with_version("1.7");
        let dict = dictionary! {
            "Type" => "XObject", "Subtype" => "Image",
            "Width" => 8, "Height" => 1, "ImageMask" => true,
        };
        let img = extract_image(&doc, &Stream::new(dict, vec![0x00]), 0x0000_0000, &HashMap::new())
            .expect("stencil decodes");
        assert!(img.data.chunks(4).all(|p| p[3] == 0), "Separation /None stencil must be transparent");
    }
}
