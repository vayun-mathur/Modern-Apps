/// Decrypt a standard-encrypted document (RC4 or AES, V=1..5, R=2..6) in place
/// with `password`, using our own spec-compliant handler directly rather than
/// `lopdf`'s handler (which corrupts `/Identity` filters, R2–R4 owner keys,
/// SASLprep keys, stream dict strings, and array `/Crypt` filters).
pub(crate) fn decrypt_in_place(doc: &mut Document, password: &[u8]) -> DecryptStatus {
    decrypt_in_place_with_meta(doc, password).0
}

/// Read a string entry from `enc`, resolving indirect references.
fn enc_bytes(doc: &Document, enc: &Dictionary, key: &[u8]) -> Vec<u8> {
    enc.get(key)
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_str().ok())
        .map(|s| s.to_vec())
        .unwrap_or_default()
}

/// Decrypt `doc` in place and return the preserved [`SavedEncryptMeta`] (when
/// a file encryption key was derived) so incremental updates can re-encrypt
/// modified objects cleanly.
pub(crate) fn decrypt_in_place_with_meta(
    doc: &mut Document,
    password: &[u8],
) -> (DecryptStatus, Option<SavedEncryptMeta>) {
    let encrypt_entry = match doc.trailer.get(b"Encrypt").ok().cloned() {
        Some(e) => e,
        None => return (DecryptStatus::Ok, None),
    };
    let enc_id = encrypt_entry.as_reference().ok();
    let enc_dict = match &encrypt_entry {
        Object::Reference(id) => match doc.get_dictionary(*id) {
            Ok(d) => d.clone(),
            Err(_) => return (DecryptStatus::Unsupported, None),
        },
        Object::Dictionary(d) => d.clone(),
        _ => return (DecryptStatus::Unsupported, None),
    };

    let filter = enc_dict
        .get(b"Filter")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_name().ok());
    if filter != Some(b"Standard".as_ref()) {
        return (DecryptStatus::Unsupported, None);
    }

    let v = enc_dict
        .get(b"V")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(num)
        .unwrap_or(0.0) as i64;
    let r = enc_dict
        .get(b"R")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(num)
        .unwrap_or(0.0) as i64;
    if !(1..=5).contains(&v) {
        return (DecryptStatus::Unsupported, None);
    }

    let cf_dict_opt = enc_dict
        .get(b"CF")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_dict().ok())
        .cloned();

    let (stm_name, str_name, eff_name, stm_method, str_method, eff_method) = if v >= 4 {
        let stm_n = enc_dict
            .get(b"StmF")
            .ok()
            .and_then(|o| deref(doc, o).or(Some(o)))
            .and_then(|o| o.as_name().ok())
            .unwrap_or(b"Identity")
            .to_vec();
        let str_n = enc_dict
            .get(b"StrF")
            .ok()
            .and_then(|o| deref(doc, o).or(Some(o)))
            .and_then(|o| o.as_name().ok())
            .unwrap_or(b"Identity")
            .to_vec();
        let eff_n = enc_dict
            .get(b"EFF")
            .ok()
            .and_then(|o| deref(doc, o).or(Some(o)))
            .and_then(|o| o.as_name().ok())
            .map(|s| s.to_vec())
            .unwrap_or_else(|| stm_n.clone());
        let cf = cf_dict_opt.as_ref();
        let Ok(stm_m) = crypt_filter_method(doc, cf, &stm_n, v) else {
            return (DecryptStatus::Unsupported, None);
        };
        let Ok(str_m) = crypt_filter_method(doc, cf, &str_n, v) else {
            return (DecryptStatus::Unsupported, None);
        };
        let Ok(eff_m) = crypt_filter_method(doc, cf, &eff_n, v) else {
            return (DecryptStatus::Unsupported, None);
        };
        (stm_n, str_n, eff_n, stm_m, str_m, eff_m)
    } else {
        (
            b"StdCF".to_vec(),
            b"StdCF".to_vec(),
            b"StdCF".to_vec(),
            Some(CryptMethod::Rc4),
            Some(CryptMethod::Rc4),
            Some(CryptMethod::Rc4),
        )
    };

    let o = enc_bytes(doc, &enc_dict, b"O");
    let u = enc_bytes(doc, &enc_dict, b"U");
    let ue = enc_bytes(doc, &enc_dict, b"UE");
    let oe = enc_bytes(doc, &enc_dict, b"OE");
    let p = permissions_p(doc, &enc_dict);

    let encrypt_metadata = if v == 4 || v == 5 {
        !matches!(
            enc_dict.get(b"EncryptMetadata").ok().and_then(|o| deref(doc, o).or(Some(o))),
            Some(Object::Boolean(false))
        )
    } else {
        true
    };

    let key_bits: usize = if v == 5 {
        256
    } else if v == 1 {
        40
    } else {
        let mut bits = enc_dict
            .get(b"Length")
            .ok()
            .and_then(|o| deref(doc, o).or(Some(o)))
            .and_then(num)
            .map(|x| x as usize)
            .or_else(|| {
                if v == 4 {
                    cf_dict_opt.as_ref().and_then(|cf| {
                        for name in [stm_name.as_slice(), str_name.as_slice(), b"StdCF"] {
                            if let Some(len) = cf
                                .get(name)
                                .ok()
                                .and_then(|o| deref(doc, o).or(Some(o)))
                                .and_then(|o| o.as_dict().ok())
                                .and_then(|d| d.get(b"Length").ok())
                                .and_then(|o| deref(doc, o).or(Some(o)))
                                .and_then(num)
                            {
                                return Some(len as usize);
                            }
                        }
                        None
                    })
                } else {
                    None
                }
            })
            .unwrap_or(if v == 4 { 128 } else { 40 });
        if bits > 0 && bits < 40 {
            bits <<= 3;
        }
        bits.clamp(40, 128)
    };
    let n_auth = if v >= 5 { 32 } else { (key_bits / 8).clamp(5, 16) };
    let id0 = trailer_id0(doc);

    let key_opt: Option<Vec<u8>> = if v >= 5 {
        let candidates = crypto::password_candidates_v5(password, r as u8);
        candidates.iter().find_map(|cand| {
            crypto::authenticate_v5_user(cand, &u, &ue, r as u8)
                .or_else(|| crypto::authenticate_v5_owner(cand, &o, &oe, &u, r as u8))
        })
    } else {
        let candidates = crypto::password_candidates_r4(password);
        candidates.iter().find_map(|cand| {
            let params = crypto::AuthParams {
                pw: cand,
                o: &o,
                u: &u,
                p,
                id0: &id0,
                n: n_auth,
                rev: r as u8,
                encrypt_metadata,
            };
            crypto::authenticate(&params).or_else(|| crypto::authenticate_owner_fallback(&params))
        })
    };

    let mut key = match key_opt {
        Some(k) => k,
        None => {
            if password.is_empty() && v >= 4 && stm_method.is_none() && str_method.is_none() {
                let auth_event = cf_dict_opt
                    .as_ref()
                    .and_then(|cf| cf.get(&eff_name).ok())
                    .and_then(|o| deref(doc, o).or(Some(o)))
                    .and_then(|o| o.as_dict().ok())
                    .and_then(|d| d.get(b"AuthEvent").ok())
                    .and_then(|o| deref(doc, o).or(Some(o)))
                    .and_then(|o| o.as_name().ok());
                if auth_event == Some(b"EFOpen".as_ref()) {
                    expand_object_streams(doc);
                    doc.trailer.remove(b"Encrypt");
                    return (DecryptStatus::Ok, None);
                }
            }
            return (DecryptStatus::NeedPassword, None);
        }
    };

    if v == 4 && key.len() < 16 {
        key.resize(16, 0);
    }
    let n_cipher = key.len();

    let ids: Vec<ObjectId> = doc.objects.keys().copied().collect();
    let mut plan: Vec<(ObjectId, Option<CryptMethod>)> = Vec::with_capacity(ids.len());
    for id in ids {
        if enc_id == Some(id) {
            continue;
        }
        if let Some(Object::Stream(st)) = doc.objects.get(&id) {
            if st.dict.has_type(b"XRef") {
                continue;
            }
            let eff_stm = if !encrypt_metadata && st.dict.has_type(b"Metadata") {
                None
            } else if let Some(ov) = stream_crypt_override(doc, st, cf_dict_opt.as_ref(), v) {
                ov
            } else if st.dict.has_type(b"EmbeddedFile") {
                eff_method
            } else {
                stm_method
            };
            plan.push((id, eff_stm));
        } else {
            plan.push((id, stm_method));
        }
    }

    for (id, this_stm_method) in plan {
        let str_apply = str_method.map(|m| object_cipher(m, &key, id, n_cipher));
        let stm_apply = this_stm_method.map(|m| object_cipher(m, &key, id, n_cipher));
        if let Some(obj) = doc.objects.get_mut(&id) {
            crypt_object_split(
                obj,
                str_apply.as_ref().map(|f| f.as_ref() as &dyn Fn(&[u8]) -> Vec<u8>),
                stm_apply.as_ref().map(|f| f.as_ref() as &dyn Fn(&[u8]) -> Vec<u8>),
            );
        }
    }

    let id_entry = doc.trailer.get(b"ID").ok().cloned();
    expand_object_streams(doc);
    doc.trailer.remove(b"Encrypt");

    let saved = SavedEncryptMeta {
        encrypt_entry,
        enc_id,
        id_entry,
        key,
        n: n_cipher,
        v,
        cf: cf_dict_opt,
        stm_method,
        str_method,
        eff_method,
        encrypt_metadata,
    };
    (DecryptStatus::Ok, Some(saved))
}
