#[test]
fn c_link_keygen_and_from_seed() {
    unsafe {
        let (mut seed, mut seedl, mut bundle, mut bundlel) =
            (ptr::null_mut(), 0, ptr::null_mut(), 0);
        assert_eq!(pqc_link_keygen(&mut seed, &mut seedl, &mut bundle, &mut bundlel), 1);
        let (seed_v, bundle_v) = (take(seed, seedl), take(bundle, bundlel));
        assert_eq!(seed_v.len(), 32);
        let (kem, dsa) = split(&bundle_v);
        assert_eq!(kem.len(), 1206);
        assert!(dsa.is_empty());
        let (mut b2, mut b2l) = (ptr::null_mut(), 0);
        assert_eq!(pqc_link_pub_from_seed(seed_v.as_ptr(), seed_v.len(), &mut b2, &mut b2l), 1);
        assert_eq!(take(b2, b2l), bundle_v);
        for n in [0usize, 1, 31, 33, 64] {
            let s = vec![7u8; n];
            assert_eq!(pqc_link_pub_from_seed(s.as_ptr(), n, &mut b2, &mut b2l), 0, "len {n}");
        }
        assert_eq!(pqc_link_pub_from_seed(ptr::null(), 32, &mut b2, &mut b2l), 0);
        assert_eq!(pqc_link_pub_from_seed(seed_v.as_ptr(), 32, ptr::null_mut(), &mut b2l), 0);
        assert_eq!(pqc_link_pub_from_seed(seed_v.as_ptr(), 32, &mut b2, ptr::null_mut()), 0);
        let (mut s2, mut s2l, mut bb, mut bbl) = (ptr::null_mut(), 0, ptr::null_mut(), 0);
        assert_eq!(pqc_link_keygen(ptr::null_mut(), &mut s2l, &mut bb, &mut bbl), 0);
        assert_eq!(pqc_link_keygen(&mut s2, ptr::null_mut(), &mut bb, &mut bbl), 0);
        assert_eq!(pqc_link_keygen(&mut s2, &mut s2l, ptr::null_mut(), &mut bbl), 0);
        assert_eq!(pqc_link_keygen(&mut s2, &mut s2l, &mut bb, ptr::null_mut()), 0);
    }
}

#[test]
fn c_kem_encaps_decaps_error_paths() {
    unsafe {
        let (pub_der, priv_der) = kem_pair();
        let (mut ct, mut ctl, mut ss, mut ssl) = (ptr::null_mut(), 0, ptr::null_mut(), 0);
        assert_eq!(pqc_kem_encaps(ptr::null(), 1, &mut ct, &mut ctl, &mut ss, &mut ssl), 0);
        assert_eq!(
            pqc_kem_encaps(
                pub_der.as_ptr(),
                pub_der.len(),
                ptr::null_mut(),
                &mut ctl,
                &mut ss,
                &mut ssl
            ),
            0
        );
        assert_eq!(
            pqc_kem_encaps(
                pub_der.as_ptr(),
                pub_der.len(),
                &mut ct,
                ptr::null_mut(),
                &mut ss,
                &mut ssl
            ),
            0
        );
        assert_eq!(
            pqc_kem_encaps(
                pub_der.as_ptr(),
                pub_der.len(),
                &mut ct,
                &mut ctl,
                ptr::null_mut(),
                &mut ssl
            ),
            0
        );
        assert_eq!(
            pqc_kem_encaps(
                pub_der.as_ptr(),
                pub_der.len(),
                &mut ct,
                &mut ctl,
                &mut ss,
                ptr::null_mut()
            ),
            0
        );
        assert_eq!(pqc_kem_encaps(pub_der.as_ptr(), 0, &mut ct, &mut ctl, &mut ss, &mut ssl), 0);
        assert_eq!(pqc_kem_encaps(pub_der.as_ptr(), 100, &mut ct, &mut ctl, &mut ss, &mut ssl), 0);
        assert_eq!(
            pqc_kem_encaps(pub_der.as_ptr(), pub_der.len(), &mut ct, &mut ctl, &mut ss, &mut ssl),
            1
        );
        let (ct_v, _ss) = (take(ct, ctl), take(ss, ssl));
        let (mut o, mut ol) = (ptr::null_mut(), 0);
        assert_eq!(pqc_kem_decaps(ptr::null(), 1, ct_v.as_ptr(), ct_v.len(), &mut o, &mut ol), 0);
        assert_eq!(
            pqc_kem_decaps(priv_der.as_ptr(), priv_der.len(), ptr::null(), 1, &mut o, &mut ol),
            0
        );
        assert_eq!(
            pqc_kem_decaps(
                priv_der.as_ptr(),
                priv_der.len(),
                ct_v.as_ptr(),
                ct_v.len(),
                ptr::null_mut(),
                &mut ol
            ),
            0
        );
        assert_eq!(
            pqc_kem_decaps(
                priv_der.as_ptr(),
                priv_der.len(),
                ct_v.as_ptr(),
                ct_v.len(),
                &mut o,
                ptr::null_mut()
            ),
            0
        );
        assert_eq!(
            pqc_kem_decaps(priv_der.as_ptr(), 100, ct_v.as_ptr(), ct_v.len(), &mut o, &mut ol),
            0
        );
        assert_eq!(
            pqc_kem_decaps(priv_der.as_ptr(), priv_der.len(), ct_v.as_ptr(), 0, &mut o, &mut ol),
            0
        );
        assert_eq!(
            pqc_kem_decaps(priv_der.as_ptr(), priv_der.len(), ct_v.as_ptr(), 1087, &mut o, &mut ol),
            0
        );
        let mut long_ct = ct_v.clone();
        long_ct.push(0);
        assert_eq!(
            pqc_kem_decaps(
                priv_der.as_ptr(),
                priv_der.len(),
                long_ct.as_ptr(),
                long_ct.len(),
                &mut o,
                &mut ol
            ),
            0
        );
    }
}

#[test]
fn c_security_code_format_and_properties() {
    unsafe {
        let a: &[u8] = b"alice-public-bundle-bytes";
        let b: &[u8] = b"bob-public-bundle-bytes!!";
        let mut out = [0u8; 64];
        assert_eq!(
            pqc_security_code(
                a.as_ptr(),
                a.len(),
                b.as_ptr(),
                b.len(),
                out.as_mut_ptr(),
                out.len()
            ),
            1
        );
        assert_eq!(out[35], 0);
        let code = std::str::from_utf8(&out[..35]).unwrap().to_string();
        let groups: Vec<&str> = code.split(' ').collect();
        assert_eq!(groups.len(), 6);
        for g in &groups {
            assert_eq!(g.len(), 5);
            assert!(g.bytes().all(|c| c.is_ascii_digit()), "group {g}");
        }
        let mut out2 = [0u8; 64];
        assert_eq!(
            pqc_security_code(
                b.as_ptr(),
                b.len(),
                a.as_ptr(),
                a.len(),
                out2.as_mut_ptr(),
                out2.len()
            ),
            1
        );
        assert_eq!(&out2[..36], &out[..36]);
        let mut out3 = [0u8; 36];
        assert_eq!(
            pqc_security_code(
                a.as_ptr(),
                a.len(),
                b.as_ptr(),
                b.len(),
                out3.as_mut_ptr(),
                out3.len()
            ),
            1
        );
        assert_eq!(&out3[..], &out[..36]);
        let c: &[u8] = b"carol-public-bundle-bytes";
        let mut out4 = [0u8; 64];
        assert_eq!(
            pqc_security_code(
                a.as_ptr(),
                a.len(),
                c.as_ptr(),
                c.len(),
                out4.as_mut_ptr(),
                out4.len()
            ),
            1
        );
        assert_ne!(&out4[..35], &out[..35]);
        assert_eq!(
            pqc_security_code(a.as_ptr(), a.len(), b.as_ptr(), b.len(), out.as_mut_ptr(), 35),
            0
        );
        assert_eq!(
            pqc_security_code(a.as_ptr(), a.len(), b.as_ptr(), b.len(), out.as_mut_ptr(), 0),
            0
        );
        assert_eq!(
            pqc_security_code(ptr::null(), a.len(), b.as_ptr(), b.len(), out.as_mut_ptr(), 64),
            0
        );
        assert_eq!(
            pqc_security_code(a.as_ptr(), a.len(), ptr::null(), b.len(), out.as_mut_ptr(), 64),
            0
        );
        assert_eq!(
            pqc_security_code(a.as_ptr(), a.len(), b.as_ptr(), b.len(), ptr::null_mut(), 64),
            0
        );
    }
}

#[test]
fn c_free_and_secure_zero() {
    unsafe {
        pqc_free(ptr::null_mut(), 0);
        pqc_free(ptr::null_mut(), 123);
        pqc_secure_zero(ptr::null_mut(), 10);
        let mut buf = [0xABu8; 8];
        pqc_secure_zero(buf.as_mut_ptr(), 0);
        assert_eq!(buf, [0xAB; 8]);
        pqc_secure_zero(buf.as_mut_ptr(), 3);
        assert_eq!(&buf[..3], &[0, 0, 0]);
        assert_eq!(&buf[3..], &[0xAB; 5]);
        pqc_secure_zero(buf.as_mut_ptr(), buf.len());
        assert_eq!(buf, [0; 8]);
        let (pub_der, _) = kem_pair();
        assert_eq!(pub_der.len(), 1206);
    }
}
