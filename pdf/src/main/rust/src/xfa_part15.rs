// Unit tests for the XFA engine (`xfa::tests`).

#[cfg(test)]
mod tests {
    use super::*;

    fn flate_stream(xml: &str) -> Stream {
        let comp = compress_flate(xml.as_bytes()).expect("flate");
        Stream::new(
            dictionary! {
                "Filter" => name_obj("FlateDecode"),
                "Length" => Object::Integer(comp.len() as i64),
            },
            comp,
        )
    }

    pub(super) fn make_xfa_doc(
        single_stream_xml: Option<&str>,
        packets: &[(&str, &str)],
        page_content: &str,
        needs_rendering: bool,
    ) -> (Document, ObjectId) {
        let mut doc = Document::with_version("1.7");
        let font_id = doc.add_object(dictionary! {
            "Type" => name_obj("Font"),
            "Subtype" => name_obj("Type1"),
            "BaseFont" => name_obj("Helvetica"),
        });
        let cont_id = doc.add_object(Stream::new(dictionary! {}, page_content.as_bytes().to_vec()));
        let pages_id = doc.new_object_id();
        let page_id = doc.add_object(dictionary! {
            "Type" => name_obj("Page"),
            "Parent" => Object::Reference(pages_id),
            "MediaBox" => rect_obj([0.0, 0.0, 612.0, 792.0]),
            "Contents" => Object::Reference(cont_id),
            "Resources" => dictionary! { "Font" => dictionary! { "F1" => Object::Reference(font_id) } },
        });
        doc.objects.insert(
            pages_id,
            Object::Dictionary(dictionary! {
                "Type" => name_obj("Pages"),
                "Kids" => Object::Array(vec![Object::Reference(page_id)]),
                "Count" => 1,
            }),
        );
        let xfa_obj = if let Some(xml) = single_stream_xml {
            Object::Reference(doc.add_object(flate_stream(xml)))
        } else {
            let mut arr = Vec::new();
            for (name, xml) in packets {
                arr.push(Object::string_literal(*name));
                arr.push(Object::Reference(doc.add_object(flate_stream(xml))));
            }
            Object::Array(arr)
        };
        let acro_id = doc.add_object(dictionary! { "XFA" => xfa_obj });
        let mut cat = dictionary! {
            "Type" => name_obj("Catalog"),
            "Pages" => Object::Reference(pages_id),
            "AcroForm" => Object::Reference(acro_id),
        };
        if needs_rendering {
            cat.set("NeedsRendering", Object::Boolean(true));
        }
        let cat_id = doc.add_object(cat);
        doc.trailer.set("Root", cat_id);
        (doc, page_id)
    }

    pub(super) fn decode_fields_wire(buf: &[u8]) -> Vec<(i64, u8, String, String, u8, Vec<String>)> {
        let mut pos = 0usize;
        let read_u32 = |p: &mut usize| -> u32 {
            let v = u32::from_le_bytes(buf[*p..*p + 4].try_into().unwrap());
            *p += 4;
            v
        };
        let read_i64 = |p: &mut usize| -> i64 {
            let v = i64::from_le_bytes(buf[*p..*p + 8].try_into().unwrap());
            *p += 8;
            v
        };
        let read_str = |p: &mut usize| -> String {
            let len = u16::from_le_bytes(buf[*p..*p + 2].try_into().unwrap()) as usize;
            *p += 2;
            let s = String::from_utf8_lossy(&buf[*p..*p + len]).into_owned();
            *p += len;
            s
        };
        let count = read_u32(&mut pos) as usize;
        let mut base = Vec::with_capacity(count);
        for _ in 0..count {
            let id = read_i64(&mut pos);
            let tc = buf[pos];
            pos += 1;
            pos += 16; // 4 x f32 rect
            let name = read_str(&mut pos);
            let val = read_str(&mut pos);
            let checked = buf[pos];
            pos += 1;
            base.push((id, tc, name, val, checked, Vec::new()));
        }
        if pos + 4 <= buf.len() && read_u32(&mut pos) == crate::forms::FORM_FIELD_EXT_MAGIC {
            for item in &mut base {
                let _flags = read_u32(&mut pos);
                let _max_len = read_u32(&mut pos);
                let oc = u16::from_le_bytes(buf[pos..pos + 2].try_into().unwrap()) as usize;
                pos += 2;
                for _ in 0..oc {
                    item.5.push(read_str(&mut pos));
                }
            }
        }
        base
    }

    #[test]
    fn parses_single_stream_xdp_and_array_packets_and_length_units() {
        assert!((parse_xfa_length("1in").unwrap() - 72.0).abs() < 0.01);
        assert!((parse_xfa_length("25.4mm").unwrap() - 72.0).abs() < 0.01);
        assert!((parse_xfa_length("2.54cm").unwrap() - 72.0).abs() < 0.01);
        assert!((parse_xfa_length("1pc").unwrap() - 12.0).abs() < 0.01);
        assert!((parse_xfa_length("14pt").unwrap() - 14.0).abs() < 0.01);
        assert!((parse_xfa_length("20px").unwrap() - 20.0).abs() < 0.01);

        let xdp = r#"<xdp:xdp xmlns:xdp="http://ns.adobe.com/xdp/">
            <template xmlns="http://www.xfa.org/schema/xfa-template/3.3/">
                <subform name="form1" layout="tb">
                    <draw name="Title"><value><exData contentType="text/html">
                        <body><p>Hello <b>World</b></p><p>Line 2</p></body>
                    </exData></value></draw>
                </subform>
            </template>
            <xfa:datasets xmlns:xfa="http://www.xfa.org/schema/xfa-data/1.0/">
                <xfa:data><form1><Note>Alpha &amp; Beta</Note></form1></xfa:data>
            </xfa:datasets>
        </xdp:xdp>"#;
        let (doc_single, _) = make_xfa_doc(Some(xdp), &[], "", true);
        let pk_single = extract_xfa_packets(&doc_single).expect("single XDP");
        assert!(pk_single.single_stream);
        assert!(pk_single.template_xml().unwrap().contains("<subform"));
        assert_eq!(lookup_dataset_value(&doc_single, "form1[0].Note[0]").as_deref(), Some("Alpha & Beta"));

        let tpl = r#"<template><subform name="form1" layout="tb"><field name="City"/></subform></template>"#;
        let ds = r#"<xfa:datasets xmlns:xfa="http://www.xfa.org/schema/xfa-data/1.0/"><xfa:data><form1><City>Seattle</City></form1></xfa:data></xfa:datasets>"#;
        let (doc_arr, _) = make_xfa_doc(
            None,
            &[
                ("preamble", "<xdp:xdp xmlns:xdp=\"http://ns.adobe.com/xdp/\">"),
                ("config", "<config/>"),
                ("template", tpl),
                ("datasets", ds),
                ("postamble", "</xdp:xdp>"),
            ],
            "",
            true,
        );
        let pk_arr = extract_xfa_packets(&doc_arr).expect("array XFA");
        assert!(!pk_arr.single_stream);
        assert_eq!(pk_arr.packets.len(), 5);
        assert_eq!(lookup_dataset_value(&doc_arr, "form1.City").as_deref(), Some("Seattle"));
    }

    #[test]
    fn detects_dynamic_vs_static_xfa() {
        let tpl = r#"<template><subform name="f"><field name="a"/></subform></template>"#;
        let stub = "BT /F1 12 Tf 72 700 Td (Please wait... If this message is not eventually replaced by the proper contents of the document, your PDF viewer may not be able to display this type of document.) Tj ET";
        let (doc_stub, _) = make_xfa_doc(None, &[("template", tpl)], stub, false);
        assert!(is_dynamic_xfa(&doc_stub), "Adobe placeholder stub must be detected as dynamic XFA");

        let real_page = "BT /F1 12 Tf 72 700 Td (Real Invoice #1042) Tj ET";
        let (doc_needs_render, _) = make_xfa_doc(None, &[("template", tpl)], real_page, true);
        assert!(is_dynamic_xfa(&doc_needs_render), "/NeedsRendering true must be dynamic XFA");

        let (doc_static, _) = make_xfa_doc(None, &[("template", tpl)], real_page, false);
        assert!(!is_dynamic_xfa(&doc_static), "Static XFA with real page content must return false");

        let plain = Document::with_version("1.7");
        assert!(!is_dynamic_xfa(&plain));
    }

    #[test]
    fn binds_repeating_subforms_choice_check_exclgroup_and_formcalc_sum() {
        let tpl = r#"<template>
            <subform name="Invoice" layout="tb">
                <pageSet>
                    <pageArea name="Page1">
                        <medium stock="letter"/>
                        <contentArea x="0.5in" y="0.5in" w="7.5in" h="10in"/>
                    </pageArea>
                </pageSet>
                <field name="Company"><bind match="global"/><ui><textEdit/></ui></field>
                <field name="StaticNote"><bind match="none"/><value><text>Fixed</text></value></field>
                <field name="Customer"><bind match="dataRef" ref="$record.Buyer.FullName"/></field>
                <subform name="Items" layout="table" columnWidths="3in 1.5in">
                    <subform name="Row" layout="row">
                        <occur min="0" max="-1"/>
                        <field name="Desc" h="20pt"><ui><textEdit/></ui></field>
                        <field name="Amount" h="20pt"><ui><numericEdit/></ui></field>
                    </subform>
                </subform>
                <field name="Total" h="20pt">
                    <calculate><script>Sum(Row[*].Amount) + 5</script></calculate>
                    <ui><numericEdit/></ui>
                </field>
                <field name="AvgAmt" h="20pt">
                    <calculate><script>Avg(Row[*].Amount)</script></calculate>
                </field>
                <field name="Summary" h="20pt">
                    <calculate><script>Concat("Min=", Min(Row[*].Amount), " Max=", Max(Row[*].Amount))</script></calculate>
                </field>
                <field name="Country" h="20pt">
                    <ui><choiceList/></ui>
                    <items><text>United States</text><text>Canada</text></items>
                    <items save="1"><text>US</text><text>CA</text></items>
                </field>
                <field name="Agree" h="16pt">
                    <ui><checkButton/></ui>
                    <items><integer>1</integer><integer>0</integer></items>
                </field>
                <exclGroup name="PayMethod" layout="lr-tb">
                    <field name="Card" w="80pt" h="16pt">
                        <caption placement="right"><value><text>Card</text></value></caption>
                        <ui><checkButton shape="round"/></ui>
                        <items><text>card</text></items>
                    </field>
                    <field name="Wire" w="80pt" h="16pt">
                        <caption placement="right"><value><text>Wire</text></value></caption>
                        <ui><checkButton shape="round"/></ui>
                        <items><text>wire</text></items>
                    </field>
                </exclGroup>
            </subform>
        </template>"#;
        let ds = r#"<xfa:datasets xmlns:xfa="http://www.xfa.org/schema/xfa-data/1.0/">
            <xfa:data>
                <Invoice>
                    <Company>Acme Corp</Company>
                    <Buyer><FullName>Ada Lovelace</FullName></Buyer>
                    <Items>
                        <Row><Desc>Widget A</Desc><Amount>10</Amount></Row>
                        <Row><Desc>Widget B</Desc><Amount>25.5</Amount></Row>
                        <Row><Desc>Widget C</Desc><Amount>14.5</Amount></Row>
                    </Items>
                    <Country>CA</Country>
                    <Agree>1</Agree>
                    <PayMethod>wire</PayMethod>
                </Invoice>
            </xfa:data>
        </xfa:datasets>"#;
        let (doc, _) = make_xfa_doc(None, &[("template", tpl), ("datasets", ds)], "", true);
        let pages = build_xfa_pages(&doc).expect("xfa layout");
        assert_eq!(pages.len(), 1);
        let fields = &pages[0].fields;

        let by_path = |needle: &str| {
            fields.iter().find(|f| f.name.contains(needle)).unwrap_or_else(|| panic!("missing {needle}"))
        };
        assert_eq!(by_path("Company").value, "Acme Corp");
        assert_eq!(by_path("StaticNote").value, "Fixed");
        assert_eq!(by_path("FullName").value, "Ada Lovelace");
        assert_eq!(fields.iter().filter(|f| f.name.contains("Desc")).count(), 3, "repeating Row cloned 3x");
        assert_eq!(by_path("Total").value, "55", "Sum(10, 25.5, 14.5) + 5 == 55");
        assert_eq!(by_path("AvgAmt").value, "16.666667".chars().take(9).collect::<String>());
        assert_eq!(by_path("Summary").value, "Min=10 Max=25.5");
        assert_eq!(by_path("Country").value, "Canada", "save CA maps to display Canada");
        assert_eq!(by_path("Agree").checked, 1);

        let radios: Vec<&XfaFormFieldRecord> = fields.iter().filter(|f| f.type_code == 5).collect();
        assert_eq!(radios.len(), 2);
        assert_eq!(radios[0].checked, 0, "Card unchecked");
        assert_eq!(radios[1].checked, 1, "Wire checked");
    }

    #[test]
    fn renders_multipage_tb_and_table_layout_into_pagedata_and_search_text() {
        let mut rows_xml = String::new();
        for i in 1..=14 {
            rows_xml.push_str(&format!("<Row><Item>Line Item {i}</Item><Price>{}</Price></Row>", i * 10));
        }
        let tpl = r#"<template>
            <subform name="Doc" layout="tb">
                <pageSet>
                    <pageArea name="P">
                        <medium short="400pt" long="260pt"/>
                        <contentArea x="20pt" y="20pt" w="360pt" h="200pt"/>
                        <draw x="20pt" y="4pt" w="360pt" h="14pt">
                            <value><text>Header Banner</text></value>
                        </draw>
                    </pageArea>
                </pageSet>
                <draw w="360pt" h="24pt">
                    <value><rectangle><fill><color value="230,240,255"/></fill><edge thickness="1pt"/></rectangle></value>
                </draw>
                <subform name="Tbl" layout="table" columnWidths="240pt 120pt">
                    <subform name="Row" layout="row">
                        <occur min="0" max="-1"/>
                        <field name="Item" h="26pt"><border><edge thickness="0.5pt"/></border></field>
                        <field name="Price" h="26pt"><border><edge thickness="0.5pt"/></border></field>
                    </subform>
                </subform>
            </subform>
        </template>"#;
        let ds = format!(
            r#"<xfa:datasets xmlns:xfa="http://www.xfa.org/schema/xfa-data/1.0/"><xfa:data><Doc><Tbl>{rows_xml}</Tbl></Doc></xfa:data></xfa:datasets>"#
        );
        let (doc, _) = make_xfa_doc(None, &[("template", tpl), ("datasets", &ds)], "", true);
        let page_cnt = xfa_page_count(&doc).expect("page count");
        assert!(page_cnt >= 2, "14 x 26pt rows in 200pt contentArea must paginate, got {page_cnt}");

        let p0 = render_xfa_page(&doc, 0).expect("page 0");
        assert!((p0.width - 400.0).abs() < 0.1 && (p0.height - 260.0).abs() < 0.1);
        assert!(p0.prims.iter().any(|p| matches!(p, Prim::Fill { .. })), "rectangle fill emitted");
        assert!(p0.prims.iter().any(|p| matches!(p, Prim::Stroke { .. })), "borders emitted");
        let texts0 = xfa_search_text(&doc, 0).expect("search texts page 0");
        assert!(texts0.iter().any(|p| matches!(p, Prim::Text { text, .. } if text.contains("Line Item 1"))));

        let p1_texts = xfa_search_text(&doc, 1).expect("search texts page 1");
        assert!(p1_texts.iter().any(|p| matches!(p, Prim::Text { text, .. } if text.contains("Header Banner"))));
        assert!(p1_texts.iter().any(|p| matches!(p, Prim::Text { text, .. } if text.contains("Line Item 14") || text.contains("Line Item 8"))));
    }

    #[test]
    fn dynamic_and_hybrid_xfa_list_and_set_roundtrip_mutates_datasets_xml() {
        let tpl = r#"<template>
            <subform name="form1" layout="tb">
                <field name="CustomerName" w="200pt" h="20pt"><ui><textEdit/></ui></field>
                <field name="OptIn" w="100pt" h="18pt">
                    <ui><checkButton/></ui>
                    <items><integer>1</integer><integer>0</integer></items>
                </field>
                <field name="Tier" w="160pt" h="20pt">
                    <ui><choiceList/></ui>
                    <items><text>Standard</text><text>Premium</text></items>
                    <items save="1"><text>STD</text><text>PRM</text></items>
                </field>
            </subform>
        </template>"#;
        let ds = r#"<xfa:datasets xmlns:xfa="http://www.xfa.org/schema/xfa-data/1.0/">
            <xfa:data><form1><CustomerName>Old</CustomerName><OptIn>0</OptIn><Tier>STD</Tier></form1></xfa:data>
        </xfa:datasets>"#;
        let (doc, _) = make_xfa_doc(None, &[("template", tpl), ("datasets", ds)], "", true);
        let handle = next_handle();
        registry().lock().unwrap_or_else(|e| e.into_inner()).insert(handle, doc);

        let before = decode_fields_wire(&list_form_fields(handle, 0).expect("list dynamic xfa"));
        assert_eq!(before.len(), 3);
        assert!(is_xfa_field_id(before[0].0));
        assert_eq!(before[0].3, "Old");
        assert_eq!(before[1].4, 0);
        assert_eq!(before[2].3, "Standard");
        assert_eq!(before[2].5, vec!["Standard".to_string(), "Premium".to_string()]);

        // Mutate with XML special characters & choice display mapping.
        assert!(set_text_field(handle, before[0].0, "A & B <\"C\"> 'D'"));
        assert!(set_checkbox(handle, before[1].0, true));
        assert!(set_choice_field(handle, before[2].0, "Premium"));

        let after = decode_fields_wire(&list_form_fields(handle, 0).expect("re-list dynamic xfa"));
        assert_eq!(after[0].3, "A & B <\"C\"> 'D'");
        assert_eq!(after[1].4, 1);
        assert_eq!(after[2].3, "Premium");

        // Verify raw datasets XML stream actually persisted escaped text + save value "PRM".
        {
            let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
            let d = reg.get(&handle).unwrap();
            let raw_ds = extract_xfa_packets(d).unwrap().datasets_xml().unwrap();
            assert!(raw_ds.contains("A &amp; B &lt;&quot;C&quot;&gt; &apos;D&apos;"), "raw XML: {raw_ds}");
            assert!(raw_ds.contains("<OptIn>1</OptIn>"), "raw XML: {raw_ds}");
            assert!(raw_ds.contains("<Tier>PRM</Tier>"), "raw XML: {raw_ds}");
        }
        close_document(handle);

        // Hybrid static XFA: AcroForm widget with absent /V falls back to XFA datasets on list,
        // and set_text_field writes back to BOTH AcroForm /V AND <xfa:datasets>.
        let (mut hdoc, page_id) = make_xfa_doc(
            None,
            &[("template", tpl), ("datasets", ds)],
            "BT /F1 12 Tf 72 700 Td (Static Pre-rendered Form) Tj ET",
            false,
        );
        assert!(!is_dynamic_xfa(&hdoc));
        let wid = hdoc.add_object(dictionary! {
            "Type" => name_obj("Annot"),
            "Subtype" => name_obj("Widget"),
            "Rect" => rect_obj([20.0, 700.0, 220.0, 720.0]),
            "FT" => name_obj("Tx"),
            "T" => Object::string_literal("form1[0].CustomerName[0]"),
        });
        hdoc.get_dictionary_mut(page_id)
            .unwrap()
            .set("Annots", Object::Array(vec![Object::Reference(wid)]));

        let hh = next_handle();
        registry().lock().unwrap_or_else(|e| e.into_inner()).insert(hh, hdoc);
        let hfields = decode_fields_wire(&list_form_fields(hh, 0).expect("list hybrid"));
        assert_eq!(hfields.len(), 1);
        assert_eq!(hfields[0].3, "Old", "hybrid fallback reads XFA datasets when /V is absent");

        assert!(set_text_field(hh, encode_id(wid), "Updated Hybrid & Co"));
        {
            let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
            let d = reg.get(&hh).unwrap();
            assert_eq!(
                lookup_dataset_value(d, "form1[0].CustomerName[0]").as_deref(),
                Some("Updated Hybrid & Co")
            );
        }
        close_document(hh);
    }
}
