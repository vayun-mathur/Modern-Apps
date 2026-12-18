/// Expand `/Type /ObjStm` containers into their contained objects.
///
/// Item 17: consult `doc.reference_table` (`XrefEntry::Compressed { container, .. }`)
/// so a stale/superseded `/ObjStm` from an earlier revision cannot overwrite or
/// resurrect objects that the active xref assigns to a different container (or
/// to a top-level normal entry). When the xref table has no `Compressed` entries
/// (e.g. after a rebuilt classic xref), expand all `/ObjStm`s newest-id-first.
pub(crate) fn expand_object_streams(doc: &mut Document) {
    let mut expected_container: HashMap<u32, u32> = HashMap::new();
    for (&obj_num, entry) in &doc.reference_table.entries {
        if let lopdf::xref::XrefEntry::Compressed { container, .. } = entry {
            expected_container.insert(obj_num, *container);
        }
    }
    let use_xref_filter = !expected_container.is_empty();

    let mut obj_stms: Vec<(u32, Stream)> = Vec::new();
    for (&(stm_num, _), object) in &doc.objects {
        let Ok(stream) = object.as_stream() else {
            continue;
        };
        if !stream.dict.has_type(b"ObjStm") {
            continue;
        }
        obj_stms.push((stm_num, stream.clone()));
    }
    // Highest container object id first so incremental updates win when there is
    // no Compressed xref map.
    obj_stms.sort_by(|a, b| b.0.cmp(&a.0));

    let mut recovered: Vec<(ObjectId, Object)> = Vec::new();
    for (stm_num, stream) in obj_stms {
        if let Ok(obj_stream) = lopdf::ObjectStream::new(&stream) {
            for (id, obj) in obj_stream.objects {
                if use_xref_filter {
                    if expected_container.get(&id.0) != Some(&stm_num) {
                        continue;
                    }
                }
                recovered.push((id, obj));
            }
        }
    }
    // Only add, never replace: a top-level definition supersedes one inside an ObjStm.
    for (id, obj) in recovered {
        doc.objects.entry(id).or_insert(obj);
    }
}

/// Which standard-security-handler algorithm to write on save.
#[allow(dead_code)]
#[derive(Clone, Copy, PartialEq)]
pub(crate) enum EncryptAlgo {
    /// RC4-128, revision 3 (V2/R3).
    Rc4_128,
    /// AES-128, revision 4 (V4/R4, AESV2).
    Aes128,
    /// AES-256, revision 6 (V5/R6, AESV3).
    Aes256,
}

/// Cryptographically-secure random bytes for salts/IVs, sourced from the OS
/// CSPRNG. Falls back to md5-based mixing (seed + wall clock) only if the OS
/// RNG is unavailable, preserving the no-panic invariant.
fn rand_bytes<const N: usize>(seed: &[u8]) -> [u8; N] {
    use rand_core::TryRng;
    let mut out = [0u8; N];
    if rand::rngs::SysRng.try_fill_bytes(&mut out).is_ok() {
        return out;
    }
    use md5::{Digest, Md5};
    let t = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let mut ctr: u64 = 0;
    let mut filled = 0;
    while filled < N {
        let mut m = Md5::new();
        m.update(seed);
        m.update(t.to_le_bytes());
        m.update(ctr.to_le_bytes());
        let d: [u8; 16] = m.finalize().into();
        let take = d.len().min(N - filled);
        out[filled..filled + take].copy_from_slice(&d[..take]);
        filled += take;
        ctr += 1;
    }
    out
}

/// Serialize `handle` encrypted with the given passwords, defaulting to AES-256
/// (V5/R6) per ISO 32000-2.
pub(crate) fn save_encrypted(handle: i64, user_pw: &[u8], owner_pw: &[u8]) -> Option<Vec<u8>> {
    let bytes = save_document(handle)?;
    encrypt_doc_bytes(&bytes, user_pw, owner_pw, EncryptAlgo::Aes256)
}

/// Encrypt a serialized PDF (`bytes`) with `algo` and the given passwords,
/// returning the re-serialized encrypted document. Testable without the registry.
pub(crate) fn encrypt_doc_bytes(
    bytes: &[u8],
    user_pw: &[u8],
    owner_pw: &[u8],
    algo: EncryptAlgo,
) -> Option<Vec<u8>> {
    let mut doc = Document::load_mem(bytes).ok()?;
    let id0 = ensure_trailer_id(&mut doc, bytes);
    let owner_raw = if owner_pw.is_empty() { user_pw } else { owner_pw };
    let p: i32 = -4; // allow all operations

    let (enc, make_apply): (Dictionary, CryptFnFactory) = match algo {
        EncryptAlgo::Rc4_128 => {
            let u_enc = crypto::encode_password_r4(user_pw);
            let o_enc = crypto::encode_password_r4(owner_raw);
            let (n, rev) = (16usize, 3u8);
            let o = crypto::compute_o(&o_enc, &u_enc, n, rev);
            let key = crypto::compute_key(&u_enc, &o, p, &id0, n, rev, true);
            let u = crypto::compute_u(&key, &id0, rev);
            let mut enc = Dictionary::new();
            enc.set("Filter", name_obj("Standard"));
            enc.set("V", Object::Integer(2));
            enc.set("R", Object::Integer(3));
            enc.set("Length", Object::Integer(128));
            enc.set("P", Object::Integer(p as i64));
            enc.set("O", Object::String(o, lopdf::StringFormat::Hexadecimal));
            enc.set("U", Object::String(u, lopdf::StringFormat::Hexadecimal));
            let key2 = key.clone();
            let make = move |id: ObjectId| -> CryptFn {
                let okey = crypto::object_key(&key2, id.0, id.1, n);
                Box::new(move |d: &[u8]| crypto::rc4(&okey, d))
            };
            (enc, Box::new(make))
        }
        EncryptAlgo::Aes128 => {
            let u_enc = crypto::encode_password_r4(user_pw);
            let o_enc = crypto::encode_password_r4(owner_raw);
            let (n, rev) = (16usize, 4u8);
            let o = crypto::compute_o(&o_enc, &u_enc, n, rev);
            let key = crypto::compute_key(&u_enc, &o, p, &id0, n, rev, true);
            let u = crypto::compute_u(&key, &id0, rev);
            let mut cf = Dictionary::new();
            let mut stdcf = Dictionary::new();
            stdcf.set("CFM", name_obj("AESV2"));
            stdcf.set("Length", Object::Integer(16));
            cf.set("StdCF", Object::Dictionary(stdcf));
            let mut enc = Dictionary::new();
            enc.set("Filter", name_obj("Standard"));
            enc.set("V", Object::Integer(4));
            enc.set("R", Object::Integer(4));
            enc.set("Length", Object::Integer(128));
            enc.set("P", Object::Integer(p as i64));
            enc.set("CF", Object::Dictionary(cf));
            enc.set("StmF", name_obj("StdCF"));
            enc.set("StrF", name_obj("StdCF"));
            enc.set("O", Object::String(o, lopdf::StringFormat::Hexadecimal));
            enc.set("U", Object::String(u, lopdf::StringFormat::Hexadecimal));
            let key2 = key.clone();
            let seed = id0.clone();
            let make = move |id: ObjectId| -> CryptFn {
                let okey = crypto::object_key_aes(&key2, id.0, id.1, n);
                let seed = seed.clone();
                Box::new(move |d: &[u8]| {
                    let iv = rand_bytes::<16>(&[&seed[..], d.get(..8).unwrap_or(d)].concat());
                    crypto::aes_cbc_encrypt(&okey, &iv, d).unwrap_or_default()
                })
            };
            (enc, Box::new(make))
        }
        EncryptAlgo::Aes256 => {
            let rev = 6u8;
            let u_prep = crypto::password_candidates_v5(user_pw, rev)
                .into_iter()
                .next()
                .unwrap_or_default();
            let o_prep = crypto::password_candidates_v5(owner_raw, rev)
                .into_iter()
                .next()
                .unwrap_or_default();
            let file_key = rand_bytes::<32>(&id0);
            let salt_bytes = rand_bytes::<32>(&[&id0[..], b"salts"].concat());
            let salts: [[u8; 8]; 4] = std::array::from_fn(|i| {
                let mut s = [0u8; 8];
                s.copy_from_slice(&salt_bytes[i * 8..i * 8 + 8]);
                s
            });
            let (u, ue, o, oe) = crypto::compute_v5(&u_prep, &o_prep, &file_key, &salts, rev)?;
            let perms = crypto::compute_perms_v5(&file_key, p)?;
            let mut cf = Dictionary::new();
            let mut stdcf = Dictionary::new();
            stdcf.set("CFM", name_obj("AESV3"));
            stdcf.set("Length", Object::Integer(32));
            cf.set("StdCF", Object::Dictionary(stdcf));
            let mut enc = Dictionary::new();
            enc.set("Filter", name_obj("Standard"));
            enc.set("V", Object::Integer(5));
            enc.set("R", Object::Integer(6));
            enc.set("Length", Object::Integer(256));
            enc.set("P", Object::Integer(p as i64));
            enc.set("CF", Object::Dictionary(cf));
            enc.set("StmF", name_obj("StdCF"));
            enc.set("StrF", name_obj("StdCF"));
            enc.set("O", Object::String(o, lopdf::StringFormat::Hexadecimal));
            enc.set("U", Object::String(u, lopdf::StringFormat::Hexadecimal));
            enc.set("OE", Object::String(oe, lopdf::StringFormat::Hexadecimal));
            enc.set("UE", Object::String(ue, lopdf::StringFormat::Hexadecimal));
            enc.set("Perms", Object::String(perms, lopdf::StringFormat::Hexadecimal));
            let fk = file_key;
            let seed = id0.clone();
            let make = move |_id: ObjectId| -> CryptFn {
                let seed = seed.clone();
                Box::new(move |d: &[u8]| {
                    let iv = rand_bytes::<16>(&[&seed[..], d.get(..8).unwrap_or(d)].concat());
                    crypto::aes_cbc_encrypt(&fk, &iv, d).unwrap_or_default()
                })
            };
            (enc, Box::new(make))
        }
    };

    let enc_id = doc.add_object(enc);
    let ids: Vec<ObjectId> = doc.objects.keys().copied().collect();
    for id in ids {
        if id == enc_id {
            continue;
        }
        // ISO 32000 §7.5.8.2: /Type /XRef streams shall not be encrypted.
        if let Some(Object::Stream(st)) = doc.objects.get(&id) {
            if st.dict.has_type(b"XRef") {
                continue;
            }
        }
        let apply = make_apply(id);
        if let Some(obj) = doc.objects.get_mut(&id) {
            crypt_object(obj, &apply);
        }
    }
    doc.trailer.set("Encrypt", Object::Reference(enc_id));

    let mut out = Vec::new();
    doc.save_to(&mut out).ok()?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn permissions_p_reads_both_spellings_of_the_same_flags() {
        let doc = Document::new();
        let signed = dictionary! { "P" => Object::Integer(-3904) };
        let unsigned = dictionary! { "P" => Object::Integer(4_294_963_392) };
        assert_eq!(permissions_p(&doc, &signed), -3904);
        assert_eq!(permissions_p(&doc, &unsigned), -3904);
        assert_eq!(
            (permissions_p(&doc, &unsigned) as u32).to_le_bytes(),
            (permissions_p(&doc, &signed) as u32).to_le_bytes()
        );
        assert_eq!(permissions_p(&doc, &Dictionary::new()), 0);
    }

    #[test]
    fn identity_and_missing_crypt_filters_select_no_cipher() {
        let doc = Document::new();
        let mut cf = Dictionary::new();
        cf.set("StdCF", dictionary! { "CFM" => name_obj("AESV2") });
        cf.set("NoneCF", dictionary! { "CFM" => name_obj("None") });
        cf.set("Rc4CF", dictionary! { "CFM" => name_obj("V2") });
        let cf = Some(&cf);

        assert_eq!(crypt_filter_method(&doc, cf, b"Identity", 4), Ok(None));
        assert_eq!(crypt_filter_method(&doc, cf, b"NoneCF", 4), Ok(None));
        assert_eq!(crypt_filter_method(&doc, cf, b"StdCF", 4), Ok(Some(CryptMethod::AesV2)));
        assert_eq!(crypt_filter_method(&doc, cf, b"Rc4CF", 4), Ok(Some(CryptMethod::Rc4)));
        // Missing /CF entry maps to NullCipher (None) per §7.6.5 & pdf.js.
        assert_eq!(crypt_filter_method(&doc, cf, b"MissingCF", 4), Ok(None));
        assert_eq!(crypt_filter_method(&doc, None, b"StdCF", 4), Ok(None));
        // V=5 with /CFM /AESV2 still uses AESV3 (pdf.js bug 2046659).
        assert_eq!(crypt_filter_method(&doc, cf, b"StdCF", 5), Ok(Some(CryptMethod::AesV3)));
    }

    #[test]
    fn a_stream_identity_filter_leaves_the_body_but_not_the_strings() {
        let flip = |d: &[u8]| d.iter().map(|b| b ^ 0xFF).collect::<Vec<u8>>();
        let mut obj = Object::Stream(Stream::new(
            dictionary! { "Author" => Object::String(b"abc".to_vec(), lopdf::StringFormat::Literal) },
            b"body".to_vec(),
        ));
        crypt_object_split(&mut obj, Some(&flip), None);
        let Object::Stream(s) = &obj else { panic!("expected a stream") };
        assert_eq!(s.content, b"body", "an /Identity /StmF must not touch the body");
        let Ok(Object::String(a, _)) = s.dict.get(b"Author") else {
            panic!("expected a string")
        };
        assert_eq!(a, &flip(b"abc"), "/StrF still applies to the dictionary strings");

        let mut obj = Object::Stream(Stream::new(
            dictionary! { "Author" => Object::String(b"abc".to_vec(), lopdf::StringFormat::Literal) },
            b"body".to_vec(),
        ));
        crypt_object_split(&mut obj, None, Some(&flip));
        let Object::Stream(s) = &obj else { panic!("expected a stream") };
        assert_eq!(s.content, flip(b"body"));
        let Ok(Object::String(a, _)) = s.dict.get(b"Author") else {
            panic!("expected a string")
        };
        assert_eq!(a, b"abc", "an /Identity /StrF must not touch the strings");
    }

    #[test]
    fn crypt_object_still_applies_to_strings_and_streams_alike() {
        let flip = |d: &[u8]| d.iter().map(|b| b ^ 0xFF).collect::<Vec<u8>>();
        let mut obj = Object::Array(vec![
            Object::String(b"s".to_vec(), lopdf::StringFormat::Literal),
            Object::Stream(Stream::new(Dictionary::new(), b"c".to_vec())),
        ]);
        crypt_object(&mut obj, &flip);
        let Object::Array(a) = &obj else { panic!() };
        assert_eq!(a[0], Object::String(flip(b"s"), lopdf::StringFormat::Hexadecimal));
        let Object::Stream(s) = &a[1] else { panic!() };
        assert_eq!(s.content, flip(b"c"));
    }

    #[test]
    fn lenient_aes_keeps_decrypted_bytes_on_bad_padding() {
        let key = [0x11u8; 16];
        let iv = [0x22u8; 16];
        // Encrypt a raw 16-byte block with invalid PKCS#7 padding byte 0x00.
        let raw_plain = *b"0123456789abcde\x00";
        let ct = crate::pdf_cbc::aes128_cbc_enc_nopad(&key, &iv, &raw_plain).expect("enc");
        let mut payload = iv.to_vec();
        payload.extend_from_slice(&ct);
        assert!(crypto::aes_cbc_decrypt(&key, &payload).is_err());
        let got = crypto::aes_cbc_decrypt_lenient(&key, &payload).expect("lenient");
        assert_eq!(got, raw_plain);
    }

    #[test]
    fn stream_crypt_array_filter_and_decode_parms_are_resolved() {
        let mut doc = Document::new();
        let parms_id = doc.add_object(dictionary! { "Name" => name_obj("Identity") });
        let st = Stream::new(
            dictionary! {
                "Filter" => Object::Array(vec![name_obj("Crypt"), name_obj("FlateDecode")]),
                "DecodeParms" => Object::Array(vec![Object::Reference(parms_id), Object::Null]),
            },
            b"plaintext".to_vec(),
        );
        let cf = dictionary! { "StdCF" => dictionary! { "CFM" => name_obj("AESV2") } };
        // /Filter [/Crypt /FlateDecode] with /DecodeParms [<< /Name /Identity >> null] -> Some(None)
        assert_eq!(stream_crypt_override(&doc, &st, Some(&cf), 4), Some(None));
    }
}
