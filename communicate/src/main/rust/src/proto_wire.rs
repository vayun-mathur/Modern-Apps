#![forbid(unsafe_code)]
//! Minimal panic-free proto2 wire encoder/decoder helpers shared by `signal_call` and `signal_dc`.

pub(crate) fn write_varint(out: &mut Vec<u8>, mut v: u64) {
    loop {
        let byte = (v & 0x7F) as u8;
        v >>= 7;
        if v == 0 {
            out.push(byte);
            break;
        }
        out.push(byte | 0x80);
    }
}

pub(crate) fn write_varint_field(out: &mut Vec<u8>, field_num: u32, v: u64) {
    write_varint(out, u64::from(field_num) << 3);
    write_varint(out, v);
}

pub(crate) fn write_bytes_field(out: &mut Vec<u8>, field_num: u32, bytes: &[u8]) {
    write_varint(out, (u64::from(field_num) << 3) | 2);
    write_varint(out, bytes.len() as u64);
    out.extend_from_slice(bytes);
}

pub(crate) fn write_fixed32_field(out: &mut Vec<u8>, field_num: u32, v: u32) {
    write_varint(out, (u64::from(field_num) << 3) | 5);
    out.extend_from_slice(&v.to_le_bytes());
}

pub(crate) fn read_fixed32(buf: &[u8], pos: &mut usize) -> Result<u32, String> {
    let end = pos.checked_add(4).ok_or_else(|| "protobuf fixed32 overflow".to_owned())?;
    let slice = buf.get(*pos..end).ok_or_else(|| "truncated protobuf fixed32".to_owned())?;
    let arr: [u8; 4] = slice.try_into().map_err(|_| "truncated protobuf fixed32".to_owned())?;
    *pos = end;
    Ok(u32::from_le_bytes(arr))
}

pub(crate) fn read_varint(buf: &[u8], pos: &mut usize) -> Result<u64, String> {
    let mut val = 0u64;
    let mut shift = 0u32;
    for _ in 0..10 {
        let byte = *buf.get(*pos).ok_or_else(|| "truncated protobuf varint".to_owned())?;
        *pos = pos.saturating_add(1);
        val |= u64::from(byte & 0x7F) << shift;
        if (byte & 0x80) == 0 {
            return Ok(val);
        }
        shift = shift.saturating_add(7);
    }
    Err("malformed protobuf varint (>10 bytes)".to_owned())
}

pub(crate) fn read_tag(buf: &[u8], pos: &mut usize) -> Result<(u32, u8), String> {
    let tag = read_varint(buf, pos)?;
    let wire_type = (tag & 0x07) as u8;
    let field_num =
        u32::try_from(tag >> 3).map_err(|_| "protobuf field tag overflow".to_owned())?;
    if field_num == 0 {
        return Err("invalid protobuf field number 0".to_owned());
    }
    Ok((field_num, wire_type))
}

pub(crate) fn read_len_delimited<'a>(buf: &'a [u8], pos: &mut usize) -> Result<&'a [u8], String> {
    let len_u64 = read_varint(buf, pos)?;
    let len = usize::try_from(len_u64).map_err(|_| "protobuf length overflow".to_owned())?;
    let end = pos.checked_add(len).ok_or_else(|| "protobuf slice overflow".to_owned())?;
    let slice = buf.get(*pos..end).ok_or_else(|| "truncated protobuf bytes field".to_owned())?;
    *pos = end;
    Ok(slice)
}

pub(crate) fn skip_field(buf: &[u8], pos: &mut usize, wire_type: u8) -> Result<(), String> {
    match wire_type {
        0 => {
            let _ = read_varint(buf, pos)?;
            Ok(())
        }
        1 => {
            let end = pos.checked_add(8).ok_or_else(|| "protobuf 64-bit overflow".to_owned())?;
            if end > buf.len() {
                return Err("truncated protobuf 64-bit field".to_owned());
            }
            *pos = end;
            Ok(())
        }
        2 => {
            let _ = read_len_delimited(buf, pos)?;
            Ok(())
        }
        5 => {
            let end = pos.checked_add(4).ok_or_else(|| "protobuf 32-bit overflow".to_owned())?;
            if end > buf.len() {
                return Err("truncated protobuf 32-bit field".to_owned());
            }
            *pos = end;
            Ok(())
        }
        _ => Err(format!("unsupported protobuf wire type {wire_type}")),
    }
}
