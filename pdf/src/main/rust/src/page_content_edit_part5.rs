// Page content + resources snapshot/restore for exact Undo/Redo.

const SNAPSHOT_MAGIC: &[u8; 4] = b"PCS1";

/// Capture a page's raw decoded `/Contents` stream bytes and `/Resources` entry
/// into a self-contained byte snapshot for exact Undo/Redo restoration.
pub(crate) fn snapshot_page_content(handle: i64, page_idx: usize) -> Option<Vec<u8>> {
    let pidx = i32::try_from(page_idx).ok()?;
    let reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let doc = reg.get(&handle)?;
    let page_id = nth_page_id(doc, pidx)?;
    let content_bytes = crate::content::page_content_bytes(doc, page_id);
    let page_dict = doc.get_dictionary(page_id).ok()?;
    let res_opt = page_dict.get(b"Resources").ok();

    let mut out = Vec::with_capacity(16 + content_bytes.len());
    out.extend_from_slice(SNAPSHOT_MAGIC);
    out.extend_from_slice(&(content_bytes.len() as u32).to_le_bytes());
    out.extend_from_slice(&content_bytes);
    match res_opt {
        Some(res_obj) => {
            out.push(1);
            encode_snapshot_obj(res_obj, &mut out, 0)?;
        }
        None => out.push(0),
    }
    Some(out)
}

/// Restore a page's `/Contents` stream and `/Resources` dictionary from a
/// snapshot previously produced by [`snapshot_page_content`].
pub(crate) fn restore_page_content(handle: i64, page_idx: usize, snapshot: &[u8]) -> bool {
    let Ok(pidx) = i32::try_from(page_idx) else {
        return false;
    };
    if snapshot.len() < 9 || &snapshot[0..4] != SNAPSHOT_MAGIC {
        return false;
    }
    let content_len =
        u32::from_le_bytes([snapshot[4], snapshot[5], snapshot[6], snapshot[7]]) as usize;
    let content_end = match 8usize.checked_add(content_len) {
        Some(end) if end < snapshot.len() => end,
        _ => return false,
    };
    let content_bytes = &snapshot[8..content_end];
    let has_res = snapshot[content_end];
    let mut off = content_end + 1;
    let res_obj = match has_res {
        0 => None,
        1 => {
            let Some(obj) = decode_snapshot_obj(snapshot, &mut off, 0) else {
                return false;
            };
            Some(obj)
        }
        _ => return false,
    };

    let mut reg = registry().lock().unwrap_or_else(|e| e.into_inner());
    let Some(doc) = reg.get_mut(&handle) else {
        return false;
    };
    let Some(page_id) = nth_page_id(doc, pidx) else {
        return false;
    };
    if !replace_page_content_bytes(doc, page_id, content_bytes) {
        return false;
    }
    if let Ok(page_dict) = doc.get_dictionary_mut(page_id) {
        match res_obj {
            Some(r) => page_dict.set("Resources", r),
            None => {
                page_dict.remove(b"Resources");
            }
        }
        true
    } else {
        false
    }
}

fn encode_snapshot_obj(obj: &Object, out: &mut Vec<u8>, depth: u32) -> Option<()> {
    if depth > 32 {
        return None;
    }
    match obj {
        Object::Null => out.push(0),
        Object::Boolean(b) => {
            out.push(1);
            out.push(u8::from(*b));
        }
        Object::Integer(i) => {
            out.push(2);
            out.extend_from_slice(&i.to_le_bytes());
        }
        Object::Real(r) => {
            out.push(3);
            out.extend_from_slice(&r.to_le_bytes());
        }
        Object::Name(n) => {
            out.push(4);
            out.extend_from_slice(&(n.len() as u32).to_le_bytes());
            out.extend_from_slice(n);
        }
        Object::String(bytes, fmt) => {
            out.push(5);
            out.push(match fmt {
                lopdf::StringFormat::Literal => 0,
                lopdf::StringFormat::Hexadecimal => 1,
            });
            out.extend_from_slice(&(bytes.len() as u32).to_le_bytes());
            out.extend_from_slice(bytes);
        }
        Object::Array(arr) => {
            out.push(6);
            out.extend_from_slice(&(arr.len() as u32).to_le_bytes());
            for item in arr {
                encode_snapshot_obj(item, out, depth + 1)?;
            }
        }
        Object::Dictionary(dict) => {
            out.push(7);
            out.extend_from_slice(&(dict.len() as u32).to_le_bytes());
            for (k, v) in dict.iter() {
                out.extend_from_slice(&(k.len() as u32).to_le_bytes());
                out.extend_from_slice(k);
                encode_snapshot_obj(v, out, depth + 1)?;
            }
        }
        Object::Reference((num, gen)) => {
            out.push(8);
            out.extend_from_slice(&num.to_le_bytes());
            out.extend_from_slice(&gen.to_le_bytes());
        }
        Object::Stream(_) => return None,
    }
    Some(())
}

fn read_u32_le(data: &[u8], off: &mut usize) -> Option<u32> {
    let end = off.checked_add(4)?;
    let slice: [u8; 4] = data.get(*off..end)?.try_into().ok()?;
    *off = end;
    Some(u32::from_le_bytes(slice))
}

fn read_bytes<'a>(data: &'a [u8], off: &mut usize, len: usize) -> Option<&'a [u8]> {
    let end = off.checked_add(len)?;
    let slice = data.get(*off..end)?;
    *off = end;
    Some(slice)
}

fn decode_snapshot_obj(data: &[u8], off: &mut usize, depth: u32) -> Option<Object> {
    if depth > 32 {
        return None;
    }
    let tag = *data.get(*off)?;
    *off += 1;
    match tag {
        0 => Some(Object::Null),
        1 => {
            let b = *data.get(*off)?;
            *off += 1;
            Some(Object::Boolean(b != 0))
        }
        2 => {
            let s: [u8; 8] = read_bytes(data, off, 8)?.try_into().ok()?;
            Some(Object::Integer(i64::from_le_bytes(s)))
        }
        3 => {
            let s: [u8; 4] = read_bytes(data, off, 4)?.try_into().ok()?;
            Some(Object::Real(f32::from_le_bytes(s)))
        }
        4 => {
            let len = read_u32_le(data, off)? as usize;
            Some(Object::Name(read_bytes(data, off, len)?.to_vec()))
        }
        5 => {
            let f = *data.get(*off)?;
            *off += 1;
            let fmt = if f == 1 {
                lopdf::StringFormat::Hexadecimal
            } else {
                lopdf::StringFormat::Literal
            };
            let len = read_u32_le(data, off)? as usize;
            Some(Object::String(read_bytes(data, off, len)?.to_vec(), fmt))
        }
        6 => {
            let len = read_u32_le(data, off)? as usize;
            let mut arr = Vec::with_capacity(len.min(1024));
            for _ in 0..len {
                arr.push(decode_snapshot_obj(data, off, depth + 1)?);
            }
            Some(Object::Array(arr))
        }
        7 => {
            let len = read_u32_le(data, off)? as usize;
            let mut dict = Dictionary::new();
            for _ in 0..len {
                let klen = read_u32_le(data, off)? as usize;
                let k = read_bytes(data, off, klen)?.to_vec();
                let v = decode_snapshot_obj(data, off, depth + 1)?;
                dict.set(k, v);
            }
            Some(Object::Dictionary(dict))
        }
        8 => {
            let num = read_u32_le(data, off)?;
            let gs: [u8; 2] = read_bytes(data, off, 2)?.try_into().ok()?;
            Some(Object::Reference((num, u16::from_le_bytes(gs))))
        }
        _ => None,
    }
}
