#![forbid(unsafe_code)]

//! Minimal pure-Rust ZIP reader and validator for Rageshake archives.
//!
//! Uses the Central Directory rather than Local File Header sizes so archives
//! produced by Java's `ZipOutputStream` (which sets data-descriptor bit 3 with
//! zeroed local sizes) parse reliably.

use miniz_oxide::inflate::decompress_to_vec;

const SIG_LFH: u32 = 0x0403_4b50;
const SIG_CDH: u32 = 0x0201_4b50;
const SIG_EOCD: u32 = 0x0605_4b50;

const METHOD_STORED: u16 = 0;
const METHOD_DEFLATED: u16 = 8;

/// Returns true if `data` starts with a ZIP local file header signature.
pub fn is_zip(data: &[u8]) -> bool {
    data.len() >= 4 && read_u32_le(data, 0) == Some(SIG_LFH)
}

#[derive(Debug, Clone)]
struct CdEntry {
    name: String,
    method: u16,
    comp_size: usize,
    uncomp_size: usize,
    local_offset: usize,
}

fn read_u16_le(buf: &[u8], off: usize) -> Option<u16> {
    let slice = buf.get(off..off.checked_add(2)?)?;
    Some(u16::from_le_bytes([slice[0], slice[1]]))
}

fn read_u32_le(buf: &[u8], off: usize) -> Option<u32> {
    let slice = buf.get(off..off.checked_add(4)?)?;
    Some(u32::from_le_bytes([slice[0], slice[1], slice[2], slice[3]]))
}

fn find_eocd(data: &[u8]) -> Result<usize, String> {
    if data.len() < 22 {
        return Err("ZIP too short for EOCD".to_string());
    }
    let min_off = data.len().saturating_sub(22 + 65_535);
    let mut pos = data.len() - 22;
    loop {
        if read_u32_le(data, pos) == Some(SIG_EOCD) {
            let comment_len = read_u16_le(data, pos + 20).unwrap_or(u16::MAX) as usize;
            if pos + 22 + comment_len == data.len() {
                return Ok(pos);
            }
        }
        if pos == min_off {
            break;
        }
        pos -= 1;
    }
    Err("ZIP End of Central Directory not found".to_string())
}

fn parse_central_directory(data: &[u8]) -> Result<Vec<CdEntry>, String> {
    let eocd = find_eocd(data)?;
    let entry_count = read_u16_le(data, eocd + 10)
        .ok_or_else(|| "truncated EOCD entry count".to_string())? as usize;
    let cd_size =
        read_u32_le(data, eocd + 12).ok_or_else(|| "truncated EOCD cd size".to_string())? as usize;
    let cd_offset = read_u32_le(data, eocd + 16)
        .ok_or_else(|| "truncated EOCD cd offset".to_string())? as usize;
    let cd_end = cd_offset
        .checked_add(cd_size)
        .ok_or_else(|| "central directory offset overflow".to_string())?;
    if cd_end > eocd {
        return Err("central directory extends past EOCD".to_string());
    }

    let mut entries = Vec::with_capacity(entry_count);
    let mut pos = cd_offset;
    for _ in 0..entry_count {
        if read_u32_le(data, pos) != Some(SIG_CDH) {
            return Err(format!("bad central directory signature at offset {pos}"));
        }
        let method =
            read_u16_le(data, pos + 10).ok_or_else(|| "truncated CD method".to_string())?;
        let comp_size = read_u32_le(data, pos + 20)
            .ok_or_else(|| "truncated CD compressed size".to_string())?
            as usize;
        let uncomp_size = read_u32_le(data, pos + 24)
            .ok_or_else(|| "truncated CD uncompressed size".to_string())?
            as usize;
        let name_len = read_u16_le(data, pos + 28)
            .ok_or_else(|| "truncated CD name len".to_string())? as usize;
        let extra_len = read_u16_le(data, pos + 30)
            .ok_or_else(|| "truncated CD extra len".to_string())? as usize;
        let comment_len = read_u16_le(data, pos + 32)
            .ok_or_else(|| "truncated CD comment len".to_string())?
            as usize;
        let local_offset = read_u32_le(data, pos + 42)
            .ok_or_else(|| "truncated CD local offset".to_string())?
            as usize;

        let name_start = pos + 46;
        let name_end =
            name_start.checked_add(name_len).ok_or_else(|| "CD name len overflow".to_string())?;
        let name_bytes =
            data.get(name_start..name_end).ok_or_else(|| "truncated CD entry name".to_string())?;
        let name = String::from_utf8(name_bytes.to_vec())
            .map_err(|e| format!("non-UTF-8 ZIP entry name: {e}"))?;

        entries.push(CdEntry { name, method, comp_size, uncomp_size, local_offset });
        pos = name_end
            .checked_add(extra_len)
            .and_then(|v| v.checked_add(comment_len))
            .ok_or_else(|| "CD advance overflow".to_string())?;
        if pos > cd_end {
            return Err("central directory entry overflows CD bounds".to_string());
        }
    }
    Ok(entries)
}

fn read_entry_bytes(data: &[u8], entry: &CdEntry) -> Result<Vec<u8>, String> {
    let off = entry.local_offset;
    if read_u32_le(data, off) != Some(SIG_LFH) {
        return Err(format!("bad local file header for '{}' at offset {off}", entry.name));
    }
    let lfh_name_len =
        read_u16_le(data, off + 26).ok_or_else(|| "truncated LFH name len".to_string())? as usize;
    let lfh_extra_len =
        read_u16_le(data, off + 28).ok_or_else(|| "truncated LFH extra len".to_string())? as usize;
    let payload_start = off
        .checked_add(30)
        .and_then(|v| v.checked_add(lfh_name_len))
        .and_then(|v| v.checked_add(lfh_extra_len))
        .ok_or_else(|| "LFH payload offset overflow".to_string())?;
    let payload_end = payload_start
        .checked_add(entry.comp_size)
        .ok_or_else(|| "LFH payload end overflow".to_string())?;
    let comp = data
        .get(payload_start..payload_end)
        .ok_or_else(|| format!("truncated payload for '{}'", entry.name))?;

    let plain = match entry.method {
        METHOD_STORED => comp.to_vec(),
        METHOD_DEFLATED => decompress_to_vec(comp)
            .map_err(|e| format!("deflate error in '{}': {e:?}", entry.name))?,
        other => {
            return Err(format!("unsupported ZIP method {other} for '{}'", entry.name));
        }
    };
    if plain.len() != entry.uncomp_size {
        return Err(format!(
            "uncompressed size mismatch for '{}': got {}, expected {}",
            entry.name,
            plain.len(),
            entry.uncomp_size
        ));
    }
    Ok(plain)
}

/// Extract a single named entry from `zip_bytes`.
pub fn extract_entry(zip_bytes: &[u8], target_name: &str) -> Result<Vec<u8>, String> {
    let entries = parse_central_directory(zip_bytes)?;
    let entry = entries
        .iter()
        .find(|e| e.name == target_name)
        .ok_or_else(|| format!("ZIP does not contain '{target_name}'"))?;
    read_entry_bytes(zip_bytes, entry)
}

/// Validate every entry in `zip_bytes` and return their names in archive order.
pub fn validate_zip(zip_bytes: &[u8]) -> Result<Vec<String>, String> {
    if !is_zip(zip_bytes) {
        return Err("output is not a valid ZIP (missing PK header)".to_string());
    }
    let entries = parse_central_directory(zip_bytes)?;
    let mut names = Vec::with_capacity(entries.len());
    for entry in &entries {
        let _ = read_entry_bytes(zip_bytes, entry)?;
        names.push(entry.name.clone());
    }
    Ok(names)
}
