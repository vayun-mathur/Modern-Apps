use crate::*;

/// Per-object encrypt/decrypt transform.
type CryptFn = Box<dyn Fn(&[u8]) -> Vec<u8>>;
/// Builds the [`CryptFn`] for a given object id.
type CryptFnFactory = Box<dyn Fn(ObjectId) -> CryptFn>;

/// Preserved encryption parameters from an opened encrypted document so that
/// incremental updates can re-encrypt modified/new objects with the exact same
/// key and `/Encrypt` dictionary without re-prompting for the password.
#[derive(Clone)]
pub(crate) struct SavedEncryptMeta {
    pub(crate) encrypt_entry: Object,
    pub(crate) enc_id: Option<ObjectId>,
    pub(crate) id_entry: Option<Object>,
    pub(crate) key: Vec<u8>,
    pub(crate) n: usize,
    pub(crate) v: i64,
    pub(crate) cf: Option<Dictionary>,
    pub(crate) stm_method: Option<CryptMethod>,
    pub(crate) str_method: Option<CryptMethod>,
    pub(crate) eff_method: Option<CryptMethod>,
    pub(crate) encrypt_metadata: bool,
}

impl SavedEncryptMeta {
    /// Re-encrypt a single modified/new object for an incremental update.
    pub(crate) fn encrypt_object(&self, doc: &Document, id: ObjectId, obj: &mut Object) {
        if self.enc_id == Some(id) {
            return;
        }
        let stream_method = if let Object::Stream(st) = &*obj {
            if st.dict.has_type(b"XRef") {
                return;
            }
            if !self.encrypt_metadata && st.dict.has_type(b"Metadata") {
                None
            } else if let Some(ov) = stream_crypt_override(doc, st, self.cf.as_ref(), self.v) {
                ov
            } else if st.dict.has_type(b"EmbeddedFile") {
                self.eff_method
            } else {
                self.stm_method
            }
        } else {
            self.stm_method
        };
        let seed = self
            .id_entry
            .as_ref()
            .and_then(|o| o.as_array().ok())
            .and_then(|a| a.first())
            .and_then(|o| o.as_str().ok())
            .unwrap_or(&self.key);
        let str_apply = self.str_method.map(|m| object_encrypt_cipher(m, &self.key, id, self.n, seed));
        let stm_apply = stream_method.map(|m| object_encrypt_cipher(m, &self.key, id, self.n, seed));
        crypt_object_split(
            obj,
            str_apply.as_ref().map(|f| f.as_ref() as &dyn Fn(&[u8]) -> Vec<u8>),
            stm_apply.as_ref().map(|f| f.as_ref() as &dyn Fn(&[u8]) -> Vec<u8>),
        );
    }
}

/// Whether `bytes` is a standard-encrypted PDF that needs a (non-empty) password
/// the empty password does not satisfy. Returns: 0 no, 1 needs password, 2
/// unsupported encryption (e.g. public-key).
pub(crate) fn pdf_password_state(bytes: &[u8]) -> i32 {
    pdf_password_state_capped(bytes, true)
}

/// As [`pdf_password_state`] with no size ceiling, for the descriptor
/// (mmap) path whose bytes were never materialised as a heap copy.
pub(crate) fn pdf_password_state_unbounded(bytes: &[u8]) -> i32 {
    pdf_password_state_capped(bytes, false)
}

fn pdf_password_state_capped(bytes: &[u8], capped: bool) -> i32 {
    if capped && bytes.len() > crate::registry::MAX_PDF_BYTES {
        return 0;
    }
    let mut doc = match crate::registry::load_document_lenient(bytes) {
        Some(d) => d,
        None => return 0,
    };
    if doc.trailer.get(b"Encrypt").is_err() {
        return 0;
    }
    let no_password: Vec<u8> = Vec::new();
    match decrypt_in_place(&mut doc, &no_password) {
        DecryptStatus::Ok => 0,
        DecryptStatus::NeedPassword => 1,
        DecryptStatus::Unsupported => 2,
    }
}

#[derive(PartialEq, Debug)]
pub(crate) enum DecryptStatus {
    Ok,
    NeedPassword,
    Unsupported,
}

/// Apply a cipher (`apply`) to every string and stream inside `obj`.
pub(crate) fn crypt_object(obj: &mut Object, apply: &dyn Fn(&[u8]) -> Vec<u8>) {
    crypt_object_split(obj, Some(apply), Some(apply));
}

/// A byte transform applied to strings or stream bodies during (de)cryption.
type ByteTransform<'a> = &'a dyn Fn(&[u8]) -> Vec<u8>;

/// §7.6.5 gives streams and strings SEPARATE crypt filters (`/StmF`, `/StrF`), and
/// either may be `/Identity`, so the two cannot share one transform. `None` leaves
/// that class of data untouched.
fn crypt_object_split(
    obj: &mut Object,
    strings: Option<ByteTransform<'_>>,
    streams: Option<ByteTransform<'_>>,
) {
    match obj {
        Object::String(s, fmt) => {
            if let Some(apply) = strings {
                *s = apply(s);
                *fmt = lopdf::StringFormat::Hexadecimal;
            }
        }
        Object::Array(a) => {
            for o in a.iter_mut() {
                crypt_object_split(o, strings, streams);
            }
        }
        Object::Dictionary(d) => {
            let keys: Vec<Vec<u8>> = d.iter().map(|(k, _)| k.clone()).collect();
            for k in keys {
                if let Ok(v) = d.get_mut(&k) {
                    crypt_object_split(v, strings, streams);
                }
            }
        }
        Object::Stream(st) => {
            let keys: Vec<Vec<u8>> = st.dict.iter().map(|(k, _)| k.clone()).collect();
            for k in keys {
                if let Ok(v) = st.dict.get_mut(&k) {
                    crypt_object_split(v, strings, streams);
                }
            }
            if let Some(apply) = streams {
                st.content = apply(&st.content);
            }
        }
        _ => {}
    }
}

/// First `/ID` element bytes from the trailer, or empty if absent.
pub(crate) fn trailer_id0(doc: &Document) -> Vec<u8> {
    if let Some(Object::Array(a)) =
        doc.trailer.get(b"ID").ok().and_then(|o| deref(doc, o).or(Some(o)))
    {
        if let Some(Object::String(s, _)) =
            a.first().and_then(|o| deref(doc, o).or(Some(o)))
        {
            return s.clone();
        }
    }
    Vec::new()
}

/// Ensure the document trailer has an `/ID` array (two entries), generating
/// a random one if missing. Returns the first ID bytes for key derivation.
pub(crate) fn ensure_trailer_id(doc: &mut Document, seed: &[u8]) -> Vec<u8> {
    let existing = trailer_id0(doc);
    if !existing.is_empty() {
        return existing;
    }
    let h = rand_bytes::<16>(seed).to_vec();
    doc.trailer.set(
        "ID",
        Object::Array(vec![
            Object::String(h.clone(), lopdf::StringFormat::Hexadecimal),
            Object::String(h.clone(), lopdf::StringFormat::Hexadecimal),
        ]),
    );
    h
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub(crate) enum CryptMethod {
    Rc4,
    AesV2,
    AesV3,
}

/// §7.6.5: resolve a `/StmF`, `/StrF`, `/EFF`, or `/Crypt` filter name to the
/// cipher method it selects.
///
/// Matches ISO 32000 §7.6.5 Table 20/25 and pdf.js (`crypto.js:1306-1352`):
/// - `/Identity`, a missing `/CF` entry, or `/CFM /None` -> `Ok(None)` (unencrypted).
/// - `v >= 5` or `/CFM /AESV3` -> `Ok(Some(AesV3))` (even if a V=5 producer
///   wrongly wrote `/CFM /AESV2`).
/// - `/CFM /AESV2` -> `Ok(Some(AesV2))`.
/// - `/CFM /V2` -> `Ok(Some(Rc4))`.
/// - Any other `/CFM` name -> `Err(())` (unsupported).
fn crypt_filter_method(
    doc: &Document,
    cf: Option<&Dictionary>,
    name: &[u8],
    v: i64,
) -> Result<Option<CryptMethod>, ()> {
    if name == b"Identity" {
        return Ok(None);
    }
    let cfm = cf
        .and_then(|d| d.get(name).ok())
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_dict().ok())
        .and_then(|d| d.get(b"CFM").ok())
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_name().ok());
    match cfm {
        None => Ok(None),
        Some(b"None") => Ok(None),
        Some(b"AESV3") => Ok(Some(CryptMethod::AesV3)),
        Some(b"AESV2") if v >= 5 => Ok(Some(CryptMethod::AesV3)),
        Some(b"AESV2") => Ok(Some(CryptMethod::AesV2)),
        Some(b"V2") if v >= 5 => Ok(Some(CryptMethod::AesV3)),
        Some(b"V2") => Ok(Some(CryptMethod::Rc4)),
        Some(_) => Err(()),
    }
}

/// Check whether a stream explicitly carries a `/Crypt` filter in `/Filter`
/// (single name or array, possibly indirect) with corresponding `/DecodeParms`
/// (single dict or array, possibly indirect). Returns `Some(method_opt)` if a
/// `/Crypt` filter overrides the default stream cipher, or `None` if no `/Crypt`
/// filter is declared on this stream.
fn stream_crypt_override(
    doc: &Document,
    st: &Stream,
    cf: Option<&Dictionary>,
    v: i64,
) -> Option<Option<CryptMethod>> {
    let filter_obj = st.dict.get(b"Filter").ok().and_then(|o| deref(doc, o).or(Some(o)))?;
    let (crypt_idx, is_array) = match filter_obj {
        Object::Name(n) if n == b"Crypt" => (0usize, false),
        Object::Array(arr) => {
            let pos = arr.iter().position(|el| {
                deref(doc, el)
                    .or(Some(el))
                    .and_then(|o| o.as_name().ok())
                    == Some(b"Crypt".as_ref())
            })?;
            (pos, true)
        }
        _ => return None,
    };
    let parms_dict = st
        .dict
        .get(b"DecodeParms")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|p| match p {
            Object::Dictionary(d) => Some(d),
            Object::Array(arr) if is_array => arr
                .get(crypt_idx)
                .and_then(|el| deref(doc, el).or(Some(el)))
                .and_then(|o| o.as_dict().ok()),
            Object::Array(arr) => arr
                .first()
                .and_then(|el| deref(doc, el).or(Some(el)))
                .and_then(|o| o.as_dict().ok()),
            _ => None,
        });
    // §7.4.10 Table 14: /Crypt without /Name defaults to /Identity.
    let name = parms_dict
        .and_then(|d| d.get(b"Name").ok())
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_name().ok())
        .unwrap_or(b"Identity");
    Some(crypt_filter_method(doc, cf, name, v).ok().flatten())
}

/// The `/P` permission flags as the 32-BIT quantity §7.6.3.3 Algorithm 2 step (d)
/// feeds to the key hash.
fn permissions_p(doc: &Document, enc: &Dictionary) -> i32 {
    enc.get(b"P")
        .ok()
        .and_then(|o| deref(doc, o).or(Some(o)))
        .and_then(|o| o.as_i64().ok().or_else(|| num(o).map(|v| v as i64)))
        .unwrap_or(0) as u32 as i32
}

/// The per-object decryption transform for one object under `method`.
fn object_cipher(method: CryptMethod, key: &[u8], id: ObjectId, n: usize) -> CryptFn {
    match method {
        CryptMethod::Rc4 => {
            let okey = crypto::object_key(key, id.0, id.1, n);
            Box::new(move |d: &[u8]| crypto::rc4(&okey, d))
        }
        CryptMethod::AesV2 => {
            let okey = crypto::object_key_aes(key, id.0, id.1, n);
            Box::new(move |d: &[u8]| crypto::aes_cbc_decrypt_lenient(&okey, d).unwrap_or_default())
        }
        // §7.6.5.3: AESV3 uses the file encryption key directly, with no per-object key.
        CryptMethod::AesV3 => {
            let k = key.to_vec();
            Box::new(move |d: &[u8]| crypto::aes_cbc_decrypt_lenient(&k, d).unwrap_or_default())
        }
    }
}

/// The per-object encryption transform for incremental updates on an encrypted doc.
fn object_encrypt_cipher(
    method: CryptMethod,
    key: &[u8],
    id: ObjectId,
    n: usize,
    seed: &[u8],
) -> CryptFn {
    match method {
        CryptMethod::Rc4 => {
            let okey = crypto::object_key(key, id.0, id.1, n);
            Box::new(move |d: &[u8]| crypto::rc4(&okey, d))
        }
        CryptMethod::AesV2 => {
            let okey = crypto::object_key_aes(key, id.0, id.1, n);
            let seed = seed.to_vec();
            Box::new(move |d: &[u8]| {
                let iv = rand_bytes::<16>(&[&seed[..], d.get(..8).unwrap_or(d)].concat());
                crypto::aes_cbc_encrypt(&okey, &iv, d).unwrap_or_default()
            })
        }
        CryptMethod::AesV3 => {
            let k = key.to_vec();
            let seed = seed.to_vec();
            Box::new(move |d: &[u8]| {
                let iv = rand_bytes::<16>(&[&seed[..], d.get(..8).unwrap_or(d)].concat());
                crypto::aes_cbc_encrypt(&k, &iv, d).unwrap_or_default()
            })
        }
    }
}

include!("decrypt_part1.rs");
include!("decrypt_part2.rs");
