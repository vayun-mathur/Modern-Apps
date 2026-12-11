//! Post-encode EXIF mux for already-encoded AVIF files (see
//! [`mux_avif_exif`]): splices a TIFF Exif item into a bare AVIF, e.g.
//! one produced by a hardware `image/avif` MediaCodec encoder.

use jni_bridge::jni_fn;

/// True when [exif] is a TIFF payload (`II*\0` / `MM\0*`) or an
/// already-framed HEIF Exif item (`[u32 offset][…][TIFF…]`).
pub(crate) fn looks_like_exif(exif: &[u8]) -> bool {
    if exif.starts_with(b"II\x2a\0") || exif.starts_with(b"MM\0\x2a") {
        return true;
    }
    let Some(offset) = exif.get(..4) else { return false };
    let Ok(offset) = <[u8; 4]>::try_from(offset) else { return false };
    let start = 4usize.checked_add(u32::from_be_bytes(offset) as usize);
    let Some(tiff) = start.and_then(|s| exif.get(s..)) else { return false };
    tiff.starts_with(b"II\x2a\0") || tiff.starts_with(b"MM\0\x2a")
}

/// One parsed ISOBMFF box: type plus absolute payload span in the file.
pub(crate) struct BoxSpan {
    pub(crate) typ: [u8; 4],
    pub(crate) start: usize,
    pub(crate) payload: std::ops::Range<usize>,
}

pub(crate) fn parse_boxes(bytes: &[u8], span: std::ops::Range<usize>) -> Vec<BoxSpan> {
    let mut out = Vec::new();
    let mut off = span.start;
    while off + 8 <= span.end && off + 8 <= bytes.len() {
        let size32 =
            u32::from_be_bytes([bytes[off], bytes[off + 1], bytes[off + 2], bytes[off + 3]]);
        let (size, header) = if size32 == 1 && off + 16 <= bytes.len() {
            (u64::from_be_bytes(bytes[off + 8..off + 16].try_into().unwrap()) as usize, 16usize)
        } else if size32 == 0 {
            (span.end.saturating_sub(off), 8usize)
        } else {
            (size32 as usize, 8usize)
        };
        if size < header || off + size > bytes.len() {
            break;
        }
        let typ: [u8; 4] = bytes[off + 4..off + 8].try_into().unwrap();
        let payload_start = if typ == *b"uuid" { off + header + 16 } else { off + header };
        out.push(BoxSpan { typ, start: off, payload: payload_start..off + size });
        off += size;
    }
    out
}

pub(crate) fn read_uint(bytes: &[u8], pos: &mut usize, size: usize) -> Option<u64> {
    let mut value = 0u64;
    for _ in 0..size {
        value = (value << 8) | *bytes.get(*pos)? as u64;
        *pos += 1;
    }
    Some(value)
}

/// Serialises one ISOBMFF box with a 32-bit size header.
fn box_bytes(typ: &[u8; 4], payload: &[u8]) -> Option<Vec<u8>> {
    let size = u32::try_from(payload.len().checked_add(8)?).ok()?;
    let mut out = Vec::with_capacity(size as usize);
    out.extend_from_slice(&size.to_be_bytes());
    out.extend_from_slice(typ);
    out.extend_from_slice(payload);
    Some(out)
}

#[derive(Clone, Copy, PartialEq)]
enum ItemKind {
    Exif,
    Xmp,
}

impl ItemKind {
    fn item_type(self) -> &'static [u8; 4] {
        match self {
            ItemKind::Exif => b"Exif",
            ItemKind::Xmp => b"mime",
        }
    }
}

/// Inserts [exif] (a TIFF payload) into an already-encoded AVIF file as
/// its Exif item, returning the rewritten file. This is the post-mux a
/// hardware `image/avif` MediaCodec encoder needs: such encoders emit a
/// bare AVIF with no way to attach EXIF at configure time, so the item
/// (`iinf`/`iloc`/`iref` entries plus the framed item data in a trailing
/// `mdat`) is spliced in here. Returns `None` for anything this splicer
/// does not understand — a file that already has an Exif item, no
/// primary item (`pitm`), an `iloc` using idat construction, oversized
/// boxes — so the caller falls back to the software encoder rather than
/// shipping a malformed or EXIF-less file.
pub fn mux_avif_exif(avif: &[u8], exif: &[u8]) -> Option<Vec<u8>> {
    mux_avif_item(avif, exif, ItemKind::Exif)
}

/// The `MicroVideoOffset` value (clip length, bytes from EOF) in [xmp].
fn micro_video_offset(xmp: &[u8]) -> Option<u64> {
    let text = String::from_utf8_lossy(xmp);
    if !text.contains("MicroVideo") {
        return None;
    }
    let marker = "MicroVideoOffset";
    let idx = text.find(marker)?;
    let rest = &text[idx + marker.len()..];
    let start = rest.find(|c: char| c.is_ascii_digit())?;
    let digits: String = rest[start..].chars().take_while(|c| c.is_ascii_digit()).collect();
    digits.parse().ok()
}

/// Muxes a motion-photo clip into an AVIF still: [xmp] (a GCamera packet
/// whose `MicroVideoOffset` equals [mp4]'s length) becomes the file's XMP
/// item (`mime` / `application/rdf+xml`, per ISO/IEC 23008-12) and [mp4]
/// is appended as a trailer, mirroring the JPEG MicroVideo layout our
/// Photos app extracts (clip length counted back from EOF). The still
/// image item is untouched, so plain AVIF decoders still render it.
/// `None` on any mismatch so the caller saves a plain AVIF still.
pub fn mux_avif_motion_photo(avif: &[u8], xmp: &[u8], mp4: &[u8]) -> Option<Vec<u8>> {
    if mp4.is_empty() || micro_video_offset(xmp)? != mp4.len() as u64 {
        return None;
    }
    let mut out = mux_avif_item(avif, xmp, ItemKind::Xmp)?;
    out.extend_from_slice(mp4);
    Some(out)
}

/// The embedded motion clip of a file built by [mux_avif_motion_photo]:
/// the trailing bytes declared by the XMP item's `MicroVideoOffset`.
#[cfg(test)]
pub fn avif_motion_video(bytes: &[u8]) -> Option<&[u8]> {
    let xmp = avif_item_data(bytes, b"mime", Some("application/rdf+xml"))?;
    let len = usize::try_from(micro_video_offset(&xmp)?).ok()?;
    if len == 0 || len > bytes.len() {
        return None;
    }
    bytes.get(bytes.len() - len..)
}

/// Item data located via `iinf` (item of [item_type], for `mime` items
/// also matching the content-type prefix) plus `iloc` extents.
#[cfg(test)]
pub(crate) fn avif_item_data(
    bytes: &[u8],
    item_type: &[u8; 4],
    content_type_prefix: Option<&str>,
) -> Option<Vec<u8>> {
    let top = parse_boxes(bytes, 0..bytes.len());
    let meta = top.iter().find(|b| &b.typ == b"meta")?;
    let children = parse_boxes(bytes, (meta.payload.start + 4)..meta.payload.end);
    let iinf = children.iter().find(|b| &b.typ == b"iinf")?;
    let infes = parse_boxes(
        bytes,
        (iinf.payload.start + 4 + if *bytes.get(iinf.payload.start)? == 1 { 4 } else { 2 })
            ..iinf.payload.end,
    );
    let mut wanted: Option<u32> = None;
    for infe in &infes {
        let p = infe.payload.start + 4;
        if bytes.get(p + 4..p + 8)? != item_type {
            continue;
        }
        if let Some(prefix) = content_type_prefix {
            // mime infe: type, null-terminated name, null-terminated type.
            let mut pos = p + 8;
            while *bytes.get(pos)? != 0 {
                pos += 1;
            }
            pos += 1;
            let start = pos;
            while *bytes.get(pos)? != 0 {
                pos += 1;
            }
            if !String::from_utf8_lossy(&bytes[start..pos]).starts_with(prefix) {
                continue;
            }
        }
        wanted = Some(u16::from_be_bytes(bytes.get(p..p + 2)?.try_into().ok()?) as u32);
        break;
    }
    let iloc = children.iter().find(|b| &b.typ == b"iloc")?;
    let items = parse_iloc(bytes, iloc)?;
    let item = items.iter().find(|i| Some(i.item_id) == wanted)?;
    let mut out = Vec::new();
    for &(offset, length) in &item.extents {
        out.extend_from_slice(bytes.get(offset as usize..(offset + length) as usize)?);
    }
    Some(out)
}

fn mux_avif_item(avif: &[u8], payload: &[u8], kind: ItemKind) -> Option<Vec<u8>> {
    let valid = match kind {
        ItemKind::Exif => !payload.is_empty() && looks_like_exif(payload),
        ItemKind::Xmp => !payload.is_empty() && payload.windows(1).any(|w| w == b"<"),
    };
    if avif.len() < 12 || &avif[4..8] != b"ftyp" || !valid {
        return None;
    }
    let exif = payload;
    let top = parse_boxes(avif, 0..avif.len());
    let meta = top.iter().find(|b| &b.typ == b"meta")?;
    let meta_children_span = (meta.payload.start + 4)..meta.payload.end;
    let children = parse_boxes(avif, meta_children_span.clone());
    let raw_child = |b: &BoxSpan| avif[b.start..b.payload.end].to_vec();

    // Primary item id (for the cdsc reference) from `pitm`.
    let pitm = children.iter().find(|b| &b.typ == b"pitm")?;
    let pitm_version = *avif.get(pitm.payload.start)?;
    let primary_id: u32 = if pitm_version == 1 {
        u32::from_be_bytes(
            avif.get(pitm.payload.start + 4..pitm.payload.start + 8)?.try_into().ok()?,
        )
    } else {
        u16::from_be_bytes(
            avif.get(pitm.payload.start + 4..pitm.payload.start + 6)?.try_into().ok()?,
        ) as u32
    };

    // `iinf`: bump the entry count and append an Exif/XMP `infe` (v2).
    let iinf = children.iter().find(|b| &b.typ == b"iinf")?;
    let iinf_version = *avif.get(iinf.payload.start)?;
    let (count_len, entry_count) = if iinf_version == 1 {
        let c = u32::from_be_bytes(
            avif.get(iinf.payload.start + 4..iinf.payload.start + 8)?.try_into().ok()?,
        ) as usize;
        (4usize, c)
    } else {
        let c = u16::from_be_bytes(
            avif.get(iinf.payload.start + 4..iinf.payload.start + 6)?.try_into().ok()?,
        ) as usize;
        (2usize, c)
    };
    let infes = parse_boxes(avif, (iinf.payload.start + 4 + count_len)..iinf.payload.end);
    let mut max_id: u32 = primary_id;
    for infe in &infes {
        let p = infe.payload.start + 4;
        let id = u16::from_be_bytes(avif.get(p..p + 2)?.try_into().ok()?) as u32;
        max_id = max_id.max(id);
        if avif.get(p + 4..p + 8)? == kind.item_type() {
            return None; // already carries an item of this kind
        }
    }
    let new_id = max_id.checked_add(1)?;
    if new_id > u16::MAX as u32 {
        return None;
    }
    let mut infe_payload = vec![2, 0, 0, 0]; // version 2, flags 0 (FullBox header)
    infe_payload.extend_from_slice(&(new_id as u16).to_be_bytes());
    infe_payload.extend_from_slice(&0u16.to_be_bytes()); // protection index
    infe_payload.extend_from_slice(kind.item_type());
    infe_payload.push(0); // empty item name
    if kind == ItemKind::Xmp {
        infe_payload.extend_from_slice(b"application/rdf+xml");
        infe_payload.push(0); // content type terminator
        infe_payload.push(0); // empty content encoding
    }
    let infe_box = box_bytes(b"infe", &infe_payload)?;
    let mut iinf_payload = Vec::new();
    iinf_payload.extend_from_slice(avif.get(iinf.payload.start..iinf.payload.start + 4)?);
    if iinf_version == 1 {
        iinf_payload.extend_from_slice(&((entry_count + 1) as u32).to_be_bytes());
    } else {
        iinf_payload.extend_from_slice(&((entry_count + 1) as u16).to_be_bytes());
    }
    for infe in &infes {
        iinf_payload.extend_from_slice(&raw_child(infe));
    }
    iinf_payload.extend_from_slice(&infe_box);
    let iinf_box = box_bytes(b"iinf", &iinf_payload)?;

    // `iref`: add (or extend) with a `cdsc` reference Exif -> primary.
    let make_ref_box = |id_bytes: usize| -> Option<Vec<u8>> {
        // A SingleItemTypeReferenceBox has no version/flags of its own:
        // its payload is from_item_ID, reference_count, to_item_IDs. The
        // version/flags belong to the enclosing iref FullBox only.
        let mut payload = Vec::new();
        if id_bytes == 4 {
            payload.extend_from_slice(&new_id.to_be_bytes());
            payload.extend_from_slice(&1u16.to_be_bytes());
            payload.extend_from_slice(&primary_id.to_be_bytes());
        } else {
            payload.extend_from_slice(&(new_id as u16).to_be_bytes());
            payload.extend_from_slice(&1u16.to_be_bytes());
            payload.extend_from_slice(&(primary_id as u16).to_be_bytes());
        }
        box_bytes(b"cdsc", &payload)
    };
    let (iref_box, iref_is_new) = match children.iter().find(|b| &b.typ == b"iref") {
        Some(iref) => {
            let version = *avif.get(iref.payload.start)?;
            let id_bytes = if version == 1 { 4 } else { 2 };
            let mut payload = avif.get(iref.payload.start..iref.payload.end)?.to_vec();
            payload.extend_from_slice(&make_ref_box(id_bytes)?);
            (box_bytes(b"iref", &payload)?, false)
        }
        None => {
            let mut payload = Vec::new();
            payload.extend_from_slice(&0u32.to_be_bytes()); // iref version 0
            payload.extend_from_slice(&make_ref_box(2)?);
            (box_bytes(b"iref", &payload)?, true)
        }
    };

    // Rebuilt meta size decides how far every post-meta extent shifts.
    // `iloc` is rebuilt below at a fixed layout; compute its size first.
    let iloc_old = children.iter().find(|b| &b.typ == b"iloc")?;
    let iloc_items = parse_iloc(avif, iloc_old)?;
    // New iloc: version 1, offset/length 4 bytes, no base offset/index.
    // Each item costs 8 bytes of fields plus 8 per extent — an item with
    // two extents (ravif splits some items that way) must be counted in
    // full, or the rebuilt meta size, and with it every shifted extent
    // offset, lands short and the file's items point into wrong bytes.
    let iloc_payload_len =
        8usize + iloc_items.iter().map(|item| 8 + item.extents.len() * 8).sum::<usize>() + (8 + 8); // the new item, one extent
    let iloc_box_len = iloc_payload_len + 8;

    let mut meta_len = 4usize; // version/flags
    for child in &children {
        meta_len += match &child.typ {
            b"iinf" => iinf_box.len(),
            b"iloc" => iloc_box_len,
            b"iref" => iref_box.len(),
            _ => child.payload.end - child.start,
        };
    }
    if iref_is_new {
        meta_len += iref_box.len();
    }
    let new_meta_total = meta_len + 8;
    let old_meta_total = meta.payload.end - meta.start;
    let delta = new_meta_total as i64 - old_meta_total as i64;

    // Exif item: [u32 offset = 6]["Exif\0\0"][TIFF] for AOSP ItemTable/ExifInterface.
    let framed_len = if kind == ItemKind::Exif { 10 + exif.len() } else { exif.len() };
    let mdat_start = (avif.len() as i64 + delta) as usize;
    let exif_extent_offset = mdat_start + 8;

    // Rebuild `iloc` with shifted extents plus the new Exif item.
    let mut iloc_payload = Vec::new();
    iloc_payload.extend_from_slice(&[1u8, 0, 0, 0]); // version 1, flags 0
    iloc_payload.push((4 << 4) | 4); // offset_size=4, length_size=4
    iloc_payload.push(0); // base_offset_size=0, index_size=0
    iloc_payload.extend_from_slice(&((iloc_items.len() + 1) as u16).to_be_bytes());
    let shift = |offset: u64| -> Option<u32> {
        let adjusted =
            if offset as usize >= meta.payload.end { offset as i64 + delta } else { offset as i64 };
        u32::try_from(adjusted).ok()
    };
    for item in &iloc_items {
        if item.construction_method != 0 {
            return None; // idat-constructed items are not spliced
        }
        iloc_payload.extend_from_slice(&(item.item_id as u16).to_be_bytes());
        iloc_payload.extend_from_slice(&0u16.to_be_bytes()); // construction: file
        iloc_payload.extend_from_slice(&0u16.to_be_bytes()); // data reference
        iloc_payload.extend_from_slice(&(item.extents.len() as u16).to_be_bytes());
        for &(offset, length) in &item.extents {
            iloc_payload.extend_from_slice(&shift(offset)?.to_be_bytes());
            iloc_payload.extend_from_slice(&(length as u32).to_be_bytes());
        }
    }
    iloc_payload.extend_from_slice(&(new_id as u16).to_be_bytes());
    iloc_payload.extend_from_slice(&0u16.to_be_bytes());
    iloc_payload.extend_from_slice(&0u16.to_be_bytes());
    iloc_payload.extend_from_slice(&1u16.to_be_bytes()); // one extent
    iloc_payload.extend_from_slice(&(exif_extent_offset as u32).to_be_bytes());
    iloc_payload.extend_from_slice(&(framed_len as u32).to_be_bytes());
    let iloc_box = box_bytes(b"iloc", &iloc_payload)?;
    debug_assert_eq!(iloc_box.len(), iloc_box_len);

    // Reassemble: prefix, rebuilt meta, suffix, trailing mdat.
    let mut out = Vec::with_capacity(mdat_start + 8 + framed_len);
    out.extend_from_slice(&avif[..meta.start]);
    let meta_box = {
        let mut payload = Vec::with_capacity(meta_len);
        payload.extend_from_slice(avif.get(meta.payload.start..meta.payload.start + 4)?);
        for child in &children {
            match &child.typ {
                b"iinf" => payload.extend_from_slice(&iinf_box),
                b"iloc" => payload.extend_from_slice(&iloc_box),
                b"iref" => payload.extend_from_slice(&iref_box),
                _ => payload.extend_from_slice(&raw_child(child)),
            }
        }
        if iref_is_new {
            payload.extend_from_slice(&iref_box);
        }
        box_bytes(b"meta", &payload)?
    };
    out.extend_from_slice(&meta_box);
    out.extend_from_slice(&avif[meta.payload.end..]);
    debug_assert_eq!(out.len(), mdat_start);
    let mut mdat_payload = Vec::with_capacity(framed_len);
    if kind == ItemKind::Exif {
        mdat_payload.extend_from_slice(&6u32.to_be_bytes());
        mdat_payload.extend_from_slice(b"Exif\0\0");
    }
    mdat_payload.extend_from_slice(exif);
    out.extend_from_slice(&box_bytes(b"mdat", &mdat_payload)?);
    Some(out)
}

/// One `iloc` item before rewriting: id, construction method, extents.
struct IlocItem {
    item_id: u32,
    construction_method: u16,
    extents: Vec<(u64, u64)>,
}

/// Parses the items of an `iloc` box (versions 0-2) into absolute
/// (offset, length) extents. `None` on any layout surprise.
fn parse_iloc(bytes: &[u8], iloc: &BoxSpan) -> Option<Vec<IlocItem>> {
    let mut pos = iloc.payload.start + 4; // version/flags
    let version = *bytes.get(iloc.payload.start)?;
    let sizes = *bytes.get(pos)?;
    pos += 1;
    let offset_size = (sizes >> 4) as usize;
    let length_size = (sizes & 0x0F) as usize;
    let base_sizes = *bytes.get(pos)?;
    pos += 1;
    let base_offset_size = (base_sizes >> 4) as usize;
    let index_size = (base_sizes & 0x0F) as usize;
    let item_count = if version == 2 {
        read_uint(bytes, &mut pos, 4)? as usize
    } else {
        read_uint(bytes, &mut pos, 2)? as usize
    };
    let mut items = Vec::with_capacity(item_count);
    for _ in 0..item_count {
        let id_bytes = if version == 2 { 4 } else { 2 };
        let item_id = read_uint(bytes, &mut pos, id_bytes)? as u32;
        let construction =
            if version == 1 || version == 2 { read_uint(bytes, &mut pos, 2)? as u16 } else { 0 };
        read_uint(bytes, &mut pos, 2)?; // data_reference_index
        let base_offset = read_uint(bytes, &mut pos, base_offset_size)?;
        let extent_count = read_uint(bytes, &mut pos, 2)? as usize;
        let mut extents = Vec::with_capacity(extent_count);
        for _ in 0..extent_count {
            if (version == 1 || version == 2) && index_size > 0 {
                read_uint(bytes, &mut pos, index_size)?;
            }
            let offset = read_uint(bytes, &mut pos, offset_size)?;
            let length = read_uint(bytes, &mut pos, length_size)?;
            extents.push((base_offset + offset, length));
        }
        items.push(IlocItem { item_id, construction_method: construction, extents });
    }
    Some(items)
}

jni_fn! { /// JNI entry for `StitchNative.muxAvifExif`: splices a TIFF Exif item
/// into an already-encoded (e.g. hardware-encoded) AVIF file. Null on
/// any failure so Kotlin falls back to the software encoder.
Java_com_vayunmathur_camera_platform_StitchNative_muxAvifExif -> jni::sys::jbyteArray; (_class: jni::objects::JClass<'l>, avif: jni::objects::JByteArray<'l>, exif: jni::objects::JByteArray<'l>) |env| {
        let null = std::ptr::null_mut();
        let bytes = match env.convert_byte_array(&avif) {
            Ok(b) => b,
            Err(_) => return Ok(null),
        };
        let exif_bytes = match env.convert_byte_array(&exif) {
            Ok(b) => b,
            Err(_) => return Ok(null),
        };
        let muxed = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            mux_avif_exif(&bytes, &exif_bytes)
        }))
        .unwrap_or(None);
        match muxed {
            Some(b) => match env.byte_array_from_slice(&b) {
                Ok(arr) => Ok(arr.into_raw()),
                Err(_) => Ok(null),
            },
            None => Ok(null),
        }
    } }

jni_fn! { /// JNI entry for `StitchNative.muxAvifMotionPhoto`: muxes a
/// GCamera XMP item plus MP4 trailer into an AVIF still. Null on failure.
Java_com_vayunmathur_camera_platform_StitchNative_muxAvifMotionPhoto -> jni::sys::jbyteArray; (_class: jni::objects::JClass<'l>, avif: jni::objects::JByteArray<'l>, xmp: jni::objects::JByteArray<'l>, mp4: jni::objects::JByteArray<'l>) |env| {
        let null = std::ptr::null_mut();
        let convert = |a: &jni::objects::JByteArray<'l>| env.convert_byte_array(a);
        let (bytes, xmp_bytes, mp4_bytes) = match (convert(&avif), convert(&xmp), convert(&mp4)) {
            (Ok(a), Ok(b), Ok(c)) => (a, b, c),
            _ => return Ok(null),
        };
        let muxed = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            mux_avif_motion_photo(&bytes, &xmp_bytes, &mp4_bytes)
        }))
        .unwrap_or(None);
        match muxed {
            Some(b) => match env.byte_array_from_slice(&b) {
                Ok(arr) => Ok(arr.into_raw()),
                Err(_) => Ok(null),
            },
            None => Ok(null),
        }
    } }
