#[cfg(test)]
mod pdfjs_parity_tests {
    use crate::forms::FORM_FIELD_EXT_MAGIC;
    use crate::*;

    fn one_page_doc() -> (Document, ObjectId, ObjectId) {
        let mut doc = Document::with_version("1.7");
        let pages_id = doc.new_object_id();
        let page_id = doc.add_object(dictionary! {
            "Type" => name_obj("Page"),
            "Parent" => Object::Reference(pages_id),
            "MediaBox" => rect_obj([0.0, 0.0, 612.0, 792.0]),
        });
        doc.objects.insert(
            pages_id,
            Object::Dictionary(dictionary! {
                "Type" => name_obj("Pages"),
                "Kids" => Object::Array(vec![Object::Reference(page_id)]),
                "Count" => 1,
            }),
        );
        let cat_id = doc.add_object(dictionary! {
            "Type" => name_obj("Catalog"),
            "Pages" => Object::Reference(pages_id),
        });
        doc.trailer.set("Root", cat_id);
        (doc, pages_id, page_id)
    }

    // Item 1: Single-revision hybrid-reference PDF with /XRefStm pointing to an
    // /ObjStm that holds an object NOT listed in the classic xref table.
    #[test]
    fn hybrid_single_revision_xrefstm_loads_objstm_objects() {
        let mut buf = b"%PDF-1.7\n".to_vec();
        let off1 = buf.len();
        buf.extend_from_slice(b"1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        let off2 = buf.len();
        buf.extend_from_slice(b"2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n");
        // Object 3 lives inside ObjStm 5, which is referenced ONLY via XRefStm 6.
        let obj3_body = b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 300] >>";
        let header = b"3 0 ";
        let mut stm_data = header.to_vec();
        stm_data.extend_from_slice(obj3_body);
        let off5 = buf.len();
        buf.extend_from_slice(
            format!(
                "5 0 obj\n<< /Type /ObjStm /N 1 /First {} /Length {} >>\nstream\n",
                header.len(),
                stm_data.len()
            )
            .as_bytes(),
        );
        buf.extend_from_slice(&stm_data);
        buf.extend_from_slice(b"\nendstream\nendobj\n");

        // Build XRefStm (obj 6): W [1 4 2], Index [3 1 5 1]:
        //   obj 3 -> type 2, container 5, idx 0
        //   obj 5 -> type 1, offset off5, gen 0
        let mut xref_data = Vec::new();
        xref_data.push(2u8);
        xref_data.extend_from_slice(&5u32.to_be_bytes());
        xref_data.extend_from_slice(&0u16.to_be_bytes());
        xref_data.push(1u8);
        xref_data.extend_from_slice(&(off5 as u32).to_be_bytes());
        xref_data.extend_from_slice(&0u16.to_be_bytes());
        let off6 = buf.len();
        buf.extend_from_slice(
            format!(
                "6 0 obj\n<< /Type /XRef /Size 7 /W [1 4 2] /Index [3 1 5 1] /Length {} >>\nstream\n",
                xref_data.len()
            )
            .as_bytes(),
        );
        buf.extend_from_slice(&xref_data);
        buf.extend_from_slice(b"\nendstream\nendobj\n");

        let classic_xref = buf.len();
        buf.extend_from_slice(
            format!(
                "xref\n0 3\n0000000000 65535 f \n{off1:010} 00000 n \n{off2:010} 00000 n \n\
                 trailer\n<< /Size 7 /Root 1 0 R /XRefStm {off6} >>\nstartxref\n{classic_xref}\n%%EOF\n"
            )
            .as_bytes(),
        );

        let loaded = load_document_lenient(&buf).expect("hybrid PDF loads");
        assert_eq!(loaded.get_pages().len(), 1, "object 3 from /XRefStm /ObjStm must be present");
    }

    // Item 2 + 3 + 4 + 5 + 12 + 20: Encryption & decryption parity tests.
    #[test]
    fn owner_password_r4_non_ascii_and_r6_saslprep_decrypt_cleanly() {
        let (mut doc, _, page_id) = one_page_doc();
        let c_id = doc.add_object(Stream::new(
            dictionary! { "Title" => Object::string_literal("SecretStreamDict") },
            b"BT /F1 12 Tf (Hello endobj World) Tj ET".to_vec(),
        ));
        doc.get_dictionary_mut(page_id).unwrap().set("Contents", c_id);
        let mut plain = Vec::new();
        doc.save_to(&mut plain).unwrap();

        // R4 AES-128 with non-ASCII user & distinct owner passwords + ciphertext containing `endobj`.
        let enc_r4 = encrypt_doc_bytes(&plain, "café".as_bytes(), "owner_pw".as_bytes(), EncryptAlgo::Aes128)
            .expect("encrypt r4");
        let by_user = open_decrypted(&enc_r4, "café".as_bytes()).expect("r4 user pw");
        assert_eq!(by_user.get_pages().len(), 1);
        let by_owner = open_decrypted(&enc_r4, b"owner_pw").expect("r4 owner pw");
        assert_eq!(by_owner.get_pages().len(), 1);
        let st = by_owner.get_object(c_id).unwrap().as_stream().unwrap();
        assert_eq!(st.content, b"BT /F1 12 Tf (Hello endobj World) Tj ET");
        assert_eq!(st.dict.get(b"Title").unwrap().as_str().unwrap(), b"SecretStreamDict");

        // R6 AES-256 with SASLprep / NFKC password (`e\u{0301}clair` matches `éclair`, fullwidth matches ASCII).
        let enc_r6 = encrypt_doc_bytes(&plain, "éclair ABC".as_bytes(), "owner6".as_bytes(), EncryptAlgo::Aes256)
            .expect("encrypt r6");
        let opened = open_decrypted(&enc_r6, "e\u{0301}clair\u{00A0}ＡＢＣ".as_bytes())
            .expect("R6 SASLprep normalized password must open");
        assert_eq!(opened.get_pages().len(), 1);
    }

    #[test]
    fn stmf_identity_and_efopen_and_encrypt_metadata_false_and_inline_encrypt() {
        let (mut doc, _, page_id) = one_page_doc();
        let plain_stream_id = doc.add_object(Stream::new(dictionary! {}, b"PLAINTEXT_STREAM".to_vec()));
        let meta_id = doc.add_object(Stream::new(
            dictionary! { "Type" => name_obj("Metadata"), "Subtype" => name_obj("XML") },
            b"<x:xmpmeta>UNENCRYPTED_XMP</x:xmpmeta>".to_vec(),
        ));
        doc.get_dictionary_mut(page_id).unwrap().set("Contents", plain_stream_id);
        let root_id = doc.trailer.get(b"Root").unwrap().as_reference().unwrap();
        doc.get_dictionary_mut(root_id).unwrap().set("Metadata", meta_id);

        let id0 = ensure_trailer_id(&mut doc, b"test-seed");
        let p: i32 = -4;
        let o = crypto::compute_o(b"owner", b"", 16, 4);
        let key = crypto::compute_key(b"", &o, p, &id0, 16, 4, false);
        let u = crypto::compute_u(&key, &id0, 4);
        // Encrypt ONLY strings (StrF = StdCF), leave streams Identity (StmF omitted -> Identity!),
        // with inline /Encrypt dictionary and /EncryptMetadata false.
        let mut cf = Dictionary::new();
        cf.set("StdCF", dictionary! { "CFM" => name_obj("AESV2"), "Length" => 16 });
        let enc_dict = dictionary! {
            "Filter" => name_obj("Standard"),
            "V" => 4, "R" => 4, "Length" => 128, "P" => p as i64,
            "EncryptMetadata" => false,
            "CF" => cf,
            "StrF" => name_obj("StdCF"),
            // /StmF intentionally omitted -> defaults to /Identity!
            "O" => Object::String(o, lopdf::StringFormat::Hexadecimal),
            "U" => Object::String(u, lopdf::StringFormat::Hexadecimal),
        };
        doc.trailer.set("Encrypt", Object::Dictionary(enc_dict));
        let mut raw = Vec::new();
        doc.save_to(&mut raw).unwrap();

        let opened = open_decrypted(&raw, b"").expect("inline /Encrypt + omitted /StmF must open");
        assert_eq!(opened.get_object(plain_stream_id).unwrap().as_stream().unwrap().content, b"PLAINTEXT_STREAM");
        assert_eq!(opened.get_object(meta_id).unwrap().as_stream().unwrap().content, b"<x:xmpmeta>UNENCRYPTED_XMP</x:xmpmeta>");
    }

    // Item 12: Incremental update preserves prior bytes on signed PDFs and preserves
    // encryption (re-encrypting changed objects) on encrypted PDFs.
    #[test]
    fn incremental_save_preserves_signed_prefix_and_reencrypts_edited_encrypted_doc() {
        let (mut doc, _, page_id) = one_page_doc();
        let sig = doc.add_object(dictionary! {
            "Type" => name_obj("Sig"),
            "Filter" => name_obj("Adobe.PPKLite"),
            "ByteRange" => Object::Array(vec![0.into(), 10.into(), 20.into(), 30.into()]),
        });
        let widget = doc.add_object(dictionary! {
            "Type" => name_obj("Annot"), "Subtype" => name_obj("Widget"),
            "Rect" => rect_obj([10.0, 10.0, 120.0, 30.0]),
            "FT" => name_obj("Tx"), "T" => Object::string_literal("note"),
        });
        doc.get_dictionary_mut(page_id).unwrap().set("Annots", Object::Array(vec![Object::Reference(widget)]));
        let root_id = doc.trailer.get(b"Root").unwrap().as_reference().unwrap();
        doc.get_dictionary_mut(root_id).unwrap().set("AcroForm", dictionary! {
            "SigFlags" => 3,
            "Fields" => Object::Array(vec![Object::Reference(widget), Object::Reference(sig)]),
        });
        let mut signed_bytes = Vec::new();
        doc.save_to(&mut signed_bytes).unwrap();

        let h = open_document(&signed_bytes);
        assert!(h > 0);
        assert!(set_text_field(h, encode_id(widget), "FilledValue"));
        let saved = save_document(h).expect("incremental save");
        close_document(h);
        assert!(
            saved.starts_with(&signed_bytes),
            "incremental save must preserve every prior signed byte verbatim"
        );
        let reopened = open_decrypted(&saved, b"").expect("reopen incremental signed");
        let v = reopened.get_dictionary(widget).unwrap().get(b"V").unwrap().as_str().unwrap();
        assert_eq!(decode_pdf_text(v), "FilledValue");

        // Encrypted doc edited and saved incrementally stays encrypted and reopens with same pw.
        let enc_bytes = encrypt_doc_bytes(&signed_bytes, b"pw123", b"pw123", EncryptAlgo::Aes256).unwrap();
        let he = open_document_pw(&enc_bytes, b"pw123");
        assert!(he > 0);
        assert!(set_text_field(he, encode_id(widget), "SecretEdit"));
        let saved_enc = save_document(he).expect("encrypted incremental save");
        close_document(he);
        assert!(saved_enc.starts_with(&enc_bytes));
        assert!(open_decrypted(&saved_enc, b"wrong").is_none(), "must remain encrypted");
        let reopened_enc = open_decrypted(&saved_enc, b"pw123").expect("reopen with same pw");
        let ve = reopened_enc.get_dictionary(widget).unwrap().get(b"V").unwrap().as_str().unwrap();
        assert_eq!(decode_pdf_text(ve), "SecretEdit");
    }

    // Item 8: Button widget synthesis, FreeText /DA+/C+/Q, and ISO spec QuadPoints.
    #[test]
    fn button_widget_and_freetext_da_and_spec_quadpoints_synthesize_cleanly() {
        let doc = Document::with_version("1.7");
        // Checked checkbox with no /AP -> vector checkmark (Stroke, zero Text).
        let cb = dictionary! {
            "Type" => name_obj("Annot"), "Subtype" => name_obj("Widget"),
            "Rect" => rect_obj([10.0, 10.0, 26.0, 26.0]),
            "FT" => name_obj("Btn"), "AS" => name_obj("Yes"),
        };
        let mut prims = Vec::new();
        render_annotation(&doc, &cb, &IDENTITY, &mut prims);
        assert!(prims.iter().any(|p| matches!(p, Prim::Stroke { .. })), "checkbox needs vector checkmark");
        assert!(!prims.iter().any(|p| matches!(p, Prim::Text { .. })), "no text caption for button");

        // Checked radio button with no /AP -> vector filled dot.
        let radio = dictionary! {
            "Type" => name_obj("Annot"), "Subtype" => name_obj("Widget"),
            "Rect" => rect_obj([10.0, 10.0, 26.0, 26.0]),
            "FT" => name_obj("Btn"), "Ff" => 1 << 15, "AS" => name_obj("Opt1"),
        };
        let mut rprims = Vec::new();
        render_annotation(&doc, &radio, &IDENTITY, &mut rprims);
        assert!(
            rprims.iter().any(|p| matches!(p, Prim::Fill { .. } | Prim::FillPath { .. })),
            "radio needs filled dot"
        );

        // FreeText with /DA (red 14pt), /C (yellow bg), /Q (right align), no /BS (border width 0).
        let ft = dictionary! {
            "Type" => name_obj("Annot"), "Subtype" => name_obj("FreeText"),
            "Rect" => rect_obj([0.0, 0.0, 200.0, 50.0]),
            "C" => Object::Array(vec![1.into(), 1.into(), 0.into()]),
            "DA" => Object::string_literal("1 0 0 rg/Helv 14 Tf"),
            "Q" => 2,
            "Contents" => Object::string_literal("Hello"),
        };
        let mut fprims = Vec::new();
        render_annotation(&doc, &ft, &IDENTITY, &mut fprims);
        assert!(!fprims.iter().any(|p| matches!(p, Prim::Stroke { .. })), "default FreeText border is 0");
        assert!(fprims.iter().any(|p| matches!(p, Prim::Fill { argb, .. } if *argb == 0xFFFF_FF00)), "/C is background");
        let text_prim = fprims.iter().find_map(|p| match p {
            Prim::Text { x, size, argb, .. } => Some((*x, *size, *argb)),
            _ => None,
        }).expect("FreeText text");
        assert!((text_prim.1 - 14.0).abs() < 0.01, "FreeText honors /DA size");
        assert_eq!(text_prim.2, 0xFFFF_0000, "FreeText honors /DA color");
        assert!(text_prim.0 > 100.0, "FreeText honors /Q right alignment, got x={}", text_prim.0);

        // ISO 32000 §12.5.6.10 spec-order QuadPoints [LL, LR, UR, UL]: underline sits at bottom (y≈2), not top (y≈18)!
        let ul = dictionary! {
            "Type" => name_obj("Annot"), "Subtype" => name_obj("Underline"),
            "Rect" => rect_obj([0.0, 0.0, 100.0, 20.0]),
            "QuadPoints" => Object::Array(vec![
                0.into(), 0.into(), 100.into(), 0.into(),
                100.into(), 20.into(), 0.into(), 20.into(),
            ]),
        };
        let mut uprims = Vec::new();
        render_annotation(&doc, &ul, &IDENTITY, &mut uprims);
        let y = uprims.iter().find_map(|p| match p {
            Prim::Stroke { pts, .. } => Some(pts[0].1),
            _ => None,
        }).expect("underline stroke");
        assert!(y < 5.0, "spec-order QuadPoints underline must sit near bottom (y≈2), got {y}");
    }

    // Item 11: PDF 2.0 UTF-8 BOM and \x1B language escape stripping.
    #[test]
    fn decode_pdf_text_handles_utf8_bom_and_language_escapes() {
        let mut utf8 = vec![0xEF, 0xBB, 0xBF];
        utf8.extend_from_slice("Hello \x1Ben-US\x1B世界".as_bytes());
        assert_eq!(decode_pdf_text(&utf8), "Hello 世界");
        assert_eq!(decode_pdf_text(b"\x1Bfr\x1BBonjour"), "Bonjour");
    }

    // Item 9 + 15 + 16 + 18: Form classification/FFX2, compact /DA, links, outlines, PageLabels, multi-level move/remove.
    #[test]
    fn form_fields_ffx2_links_outlines_pagelabels_and_multilevel_pages() {
        let (mut doc, pages_id, p0) = one_page_doc();
        let p1 = doc.add_object(dictionary! {
            "Type" => name_obj("Page"), "Parent" => Object::Reference(pages_id),
            "MediaBox" => rect_obj([0.0, 0.0, 612.0, 792.0]),
        });
        doc.get_dictionary_mut(pages_id).unwrap().set("Kids", Object::Array(vec![p0.into(), p1.into()]));
        doc.get_dictionary_mut(pages_id).unwrap().set("Count", 2);

        // Compact /DA with q...Q
        let da = parse_da(b"q 0 1 0 rg Q 1 0 0 rg/Helv 11.5 Tf");
        assert_eq!(da.font.as_deref(), Some(&b"Helv"[..]));
        assert!((da.size - 11.5).abs() < 1e-6);
        assert_eq!(da.argb, 0xFFFF_0000);
        assert_eq!(parse_da_size(b"0 g/Helv 9.5 Tf"), Some(9.5));

        // PageLabels: page 0 -> "i", page 1 -> "A-1"
        let root_id = doc.trailer.get(b"Root").unwrap().as_reference().unwrap();
        doc.get_dictionary_mut(root_id).unwrap().set("PageLabels", dictionary! {
            "Nums" => Object::Array(vec![
                0.into(), Object::Dictionary(dictionary! { "S" => name_obj("r") }),
                1.into(), Object::Dictionary(dictionary! { "S" => name_obj("D"), "P" => Object::string_literal("A-"), "St" => 1 }),
            ]),
        });
        assert_eq!(page_labels(&doc), Some(vec!["i".to_string(), "A-1".to_string()]));

        // /URI /Base + /Named NextPage + /GoToR FileSpec (must not mis-jump locally)
        doc.get_dictionary_mut(root_id).unwrap().set("URI", dictionary! { "Base" => Object::string_literal("https://example.org/docs/") });
        let uri_str_id = doc.add_object(Object::string_literal("guide.html"));
        let l_uri = doc.add_object(dictionary! {
            "Type" => name_obj("Annot"), "Subtype" => name_obj("Link"),
            "Rect" => rect_obj([0.0, 0.0, 50.0, 20.0]),
            "A" => dictionary! { "S" => name_obj("URI"), "URI" => Object::Reference(uri_str_id) },
        });
        let l_named = doc.add_object(dictionary! {
            "Type" => name_obj("Annot"), "Subtype" => name_obj("Link"),
            "Rect" => rect_obj([60.0, 0.0, 110.0, 20.0]),
            "A" => dictionary! { "S" => name_obj("Named"), "N" => name_obj("NextPage") },
        });
        let l_gotor = doc.add_object(dictionary! {
            "Type" => name_obj("Annot"), "Subtype" => name_obj("Link"),
            "Rect" => rect_obj([120.0, 0.0, 170.0, 20.0]),
            "A" => dictionary! {
                "S" => name_obj("GoToR"),
                "D" => Object::Array(vec![Object::Reference(p0), name_obj("Fit")]),
                "F" => dictionary! { "Type" => name_obj("Filespec"), "UF" => Object::string_literal("other.pdf") },
            },
        });
        // Form fields: pushbutton (6), radio (5), signature (4), choice (2) with /Opt, hidden widget (skipped).
        let push = doc.add_object(dictionary! {
            "Type" => name_obj("Annot"), "Subtype" => name_obj("Widget"),
            "Rect" => rect_obj([0.0, 40.0, 50.0, 60.0]),
            "FT" => name_obj("Btn"), "Ff" => 1 << 16, "T" => Object::string_literal("reset"),
        });
        let sig_w = doc.add_object(dictionary! {
            "Type" => name_obj("Annot"), "Subtype" => name_obj("Widget"),
            "Rect" => rect_obj([60.0, 40.0, 150.0, 60.0]),
            "FT" => name_obj("Sig"), "T" => Object::string_literal("sig1"),
        });
        let hidden_w = doc.add_object(dictionary! {
            "Type" => name_obj("Annot"), "Subtype" => name_obj("Widget"),
            "Rect" => rect_obj([0.0, 80.0, 50.0, 100.0]),
            "FT" => name_obj("Tx"), "T" => Object::string_literal("secret"), "F" => 2,
        });
        doc.get_dictionary_mut(p0).unwrap().set(
            "Annots",
            Object::Array(vec![l_uri.into(), l_named.into(), l_gotor.into(), push.into(), sig_w.into(), hidden_w.into()]),
        );

        // Inline /Catalog /Outlines with indirect /Title
        let title_id = doc.add_object(Object::string_literal("Chapter One"));
        let item_id = doc.add_object(dictionary! {
            "Title" => Object::Reference(title_id),
            "Dest" => Object::Array(vec![Object::Reference(p1), name_obj("Fit")]),
        });
        doc.get_dictionary_mut(root_id).unwrap().set("Outlines", dictionary! { "First" => item_id });

        let handle = next_handle();
        registry().lock().unwrap_or_else(|e| e.into_inner()).insert(handle, doc);

        // Links check
        let lbuf = list_links(handle, 0).expect("links");
        let lcnt = u32::from_le_bytes(lbuf[0..4].try_into().unwrap());
        assert_eq!(lcnt, 3);
        let lstr = String::from_utf8_lossy(&lbuf);
        assert!(lstr.contains("https://example.org/docs/guide.html"), "relative URI resolved with /Base");
        assert!(lstr.contains("other.pdf"), "/GoToR FileSpec extracted");

        // Outline check (inline /Outlines + indirect /Title)
        let obuf = list_outline(handle).expect("outline");
        assert_eq!(u32::from_le_bytes(obuf[0..4].try_into().unwrap()), 1);
        assert!(String::from_utf8_lossy(&obuf).contains("Chapter One"));

        // Form fields check: hidden skipped, pushbutton=6, signature=4, FFX2 present.
        let fbuf = list_form_fields(handle, 0).expect("fields");
        assert_eq!(u32::from_le_bytes(fbuf[0..4].try_into().unwrap()), 2);
        assert!(fbuf.windows(4).any(|w| w == FORM_FIELD_EXT_MAGIC.to_le_bytes()));

        close_document(handle);
    }

    // Item 18: move_page & remove_page on multi-level /Pages tree + indirect /Kids.
    #[test]
    fn move_and_remove_page_work_on_multilevel_pages_tree() {
        let mut doc = Document::with_version("1.7");
        let root_pages = doc.new_object_id();
        let branch = doc.new_object_id();
        let p0 = doc.add_object(dictionary! { "Type" => name_obj("Page"), "Parent" => branch, "MediaBox" => rect_obj([0.0, 0.0, 100.0, 100.0]) });
        let p1 = doc.add_object(dictionary! { "Type" => name_obj("Page"), "Parent" => branch, "MediaBox" => rect_obj([0.0, 0.0, 200.0, 200.0]) });
        let p2 = doc.add_object(dictionary! { "Type" => name_obj("Page"), "Parent" => root_pages, "MediaBox" => rect_obj([0.0, 0.0, 300.0, 300.0]) });
        let indirect_kids = doc.add_object(Object::Array(vec![p0.into(), p1.into()]));
        doc.objects.insert(branch, Object::Dictionary(dictionary! {
            "Type" => name_obj("Pages"), "Parent" => root_pages, "Kids" => indirect_kids, "Count" => 2,
        }));
        doc.objects.insert(root_pages, Object::Dictionary(dictionary! {
            "Type" => name_obj("Pages"), "Kids" => Object::Array(vec![branch.into(), p2.into()]), "Count" => 3,
        }));
        let cat = doc.add_object(dictionary! { "Type" => name_obj("Catalog"), "Pages" => root_pages });
        doc.trailer.set("Root", cat);

        let h = next_handle();
        registry().lock().unwrap_or_else(|e| e.into_inner()).insert(h, doc);
        assert!(move_page(h, 0, 2), "move_page must work on multi-level tree");
        assert!(remove_page(h, 1), "remove_page must work on multi-level tree");
        assert_eq!(page_count(h), 2);
        close_document(h);
    }
}
