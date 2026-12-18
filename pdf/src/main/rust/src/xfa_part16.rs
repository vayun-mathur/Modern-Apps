// Additional XFA unit tests: single-stream XDP write-back, missing datasets insertion,
// exclGroup radio editing, draw shapes + XHTML, lr-tb/position layout, FormCalc guards.

#[cfg(test)]
mod more_tests {
    use super::tests::{decode_fields_wire, make_xfa_doc};
    use super::*;

    #[test]
    fn single_stream_xdp_writeback_preserves_template_and_updates_datasets() {
        let xdp = r#"<xdp:xdp xmlns:xdp="http://ns.adobe.com/xdp/">
            <template xmlns="http://www.xfa.org/schema/xfa-template/3.3/">
                <subform name="App" layout="tb">
                    <field name="Email" w="200pt" h="20pt"><ui><textEdit/></ui></field>
                </subform>
            </template>
            <xfa:datasets xmlns:xfa="http://www.xfa.org/schema/xfa-data/1.0/">
                <xfa:data><App><Email>old@example.com</Email></App></xfa:data>
            </xfa:datasets>
        </xdp:xdp>"#;
        let (doc, _) = make_xfa_doc(Some(xdp), &[], "", true);
        let h = next_handle();
        registry().lock().unwrap_or_else(|e| e.into_inner()).insert(h, doc);

        let before = decode_fields_wire(&list_form_fields(h, 0).expect("list"));
        assert_eq!(before.len(), 1);
        assert_eq!(before[0].3, "old@example.com");

        assert!(set_text_field(h, before[0].0, "new@example.com"));
        let after = decode_fields_wire(&list_form_fields(h, 0).expect("re-list"));
        assert_eq!(after[0].3, "new@example.com");

        {
            let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
            let d = reg.get(&h).unwrap();
            let pk = extract_xfa_packets(d).unwrap();
            assert!(pk.template_xml().unwrap().contains("Email"), "template preserved");
            assert_eq!(lookup_dataset_value(d, "App[0].Email[0]").as_deref(), Some("new@example.com"));
        }
        close_document(h);
    }

    #[test]
    fn array_xfa_without_datasets_creates_packet_and_switches_exclgroup_radio() {
        let tpl = r#"<template>
            <subform name="Survey" layout="tb">
                <field name="Comment" w="200pt" h="20pt"><ui><textEdit/></ui></field>
                <exclGroup name="Choice" layout="lr-tb">
                    <field name="YesOpt" w="70pt" h="16pt">
                        <caption placement="right"><value><text>Yes</text></value></caption>
                        <ui><checkButton shape="round"/></ui>
                        <items><text>yes</text></items>
                    </field>
                    <field name="NoOpt" w="70pt" h="16pt">
                        <caption placement="right"><value><text>No</text></value></caption>
                        <ui><checkButton shape="round"/></ui>
                        <items><text>no</text></items>
                    </field>
                </exclGroup>
            </subform>
        </template>"#;
        let (doc, _) = make_xfa_doc(
            None,
            &[("preamble", "<xdp:xdp>"), ("template", tpl), ("postamble", "</xdp:xdp>")],
            "",
            true,
        );
        let h = next_handle();
        registry().lock().unwrap_or_else(|e| e.into_inner()).insert(h, doc);

        let before = decode_fields_wire(&list_form_fields(h, 0).expect("list"));
        assert_eq!(before.len(), 3);
        assert!(set_text_field(h, before[0].0, "Created fresh dataset"));
        assert!(set_checkbox(h, before[2].0, true)); // select "no"

        let after = decode_fields_wire(&list_form_fields(h, 0).expect("re-list"));
        assert_eq!(after[0].3, "Created fresh dataset");
        assert_eq!(after[1].4, 0, "YesOpt unchecked");
        assert_eq!(after[2].4, 1, "NoOpt checked");
        close_document(h);
    }

    #[test]
    fn renders_draw_shapes_xhtml_position_lrtb_and_guards_formcalc() {
        let tpl = r#"<template>
            <subform name="Canvas" layout="tb">
                <draw w="300pt" h="36pt">
                    <value><exData contentType="text/html">
                        <body><p>Welcome <b>User</b></p><p>Second line</p></body>
                    </exData></value>
                </draw>
                <subform name="PosBox" layout="position" w="300pt" h="60pt">
                    <draw x="10pt" y="5pt" w="100pt" h="1pt">
                        <value><line><edge thickness="1pt"><color value="255,0,0"/></edge></line></value>
                    </draw>
                    <draw x="10pt" y="12pt" w="80pt" h="30pt">
                        <value><rectangle>
                            <corner radius="6pt"/>
                            <fill><color value="200,220,255"/></fill>
                            <edge thickness="1pt"/>
                        </rectangle></value>
                    </draw>
                    <draw x="110pt" y="12pt" w="30pt" h="30pt">
                        <value><arc startAngle="0" sweepAngle="360">
                            <fill><color value="0,200,0"/></fill>
                            <edge thickness="1pt"/>
                        </arc></value>
                    </draw>
                </subform>
                <subform name="Flow" layout="lr-tb" w="120pt">
                    <field name="A" w="70pt" h="20pt"><value><text>10</text></value></field>
                    <field name="B" w="70pt" h="20pt"><value><text>0</text></value></field>
                    <field name="DivSafe" w="70pt" h="20pt">
                        <calculate><script>if (A > 5) then Round(A / 3, 2) else 0 endif</script></calculate>
                    </field>
                    <field name="ZeroDiv" w="70pt" h="20pt">
                        <calculate><script>A / B</script></calculate>
                    </field>
                    <field name="DeepGuard" w="70pt" h="20pt">
                        <calculate><script>((((((((((((((((((((((((((((((((((((((((1))))))))))))))))))))))))))))))))))))))))</script></calculate>
                    </field>
                </subform>
            </subform>
        </template>"#;
        let (doc, _) = make_xfa_doc(None, &[("template", tpl)], "", true);
        let pd = render_xfa_page(&doc, 0).expect("render");
        assert!(pd.prims.iter().any(|p| matches!(p, Prim::Fill { argb: 0xFFC8_DCFF, .. })));
        assert!(pd.prims.iter().any(|p| matches!(p, Prim::Fill { argb: 0xFF00_C800, .. })));
        assert!(pd.prims.iter().any(|p| matches!(p, Prim::Stroke { argb: 0xFFFF_0000, .. })));
        assert!(pd.prims.iter().any(|p| matches!(p, Prim::Text { text, .. } if text.contains("Welcome User"))));
        assert!(pd.prims.iter().any(|p| matches!(p, Prim::Text { text, .. } if text == "3.33")));

        // Verify lr-tb wrapped B onto a lower line (lower PDF y than A).
        let pages = build_xfa_pages(&doc).expect("pages");
        let fa = pages[0].fields.iter().find(|f| f.name.ends_with("A[0]")).unwrap();
        let fb = pages[0].fields.iter().find(|f| f.name.ends_with("B[0]")).unwrap();
        assert!(fb.rect[1] < fa.rect[1], "B must wrap below A in 120pt lr-tb container");

        // Verify document_text works for dynamic XFA.
        let h = next_handle();
        registry().lock().unwrap_or_else(|e| e.into_inner()).insert(h, doc);
        let text = document_text(h).expect("doc text");
        assert!(text.contains("Welcome User") && text.contains("3.33"));
        close_document(h);
    }
}
