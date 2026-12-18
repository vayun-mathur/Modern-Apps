// BinaryCMapReader (pdf.js binary_cmap.js), included inside `mod bcmap`.

struct BcReader<'a> {
    d: &'a [u8],
    pos: usize,
}

impl<'a> BcReader<'a> {
    fn get_byte(&mut self) -> Option<u8> {
        let b = *self.d.get(self.pos)?;
        self.pos += 1;
        Some(b)
    }

    fn read_number(&mut self) -> Option<u32> {
        let mut n = 0u32;
        loop {
            let b = self.get_byte()?;
            n = (n << 7) | (b & 0x7F) as u32;
            if b & 0x80 == 0 {
                return Some(n);
            }
        }
    }

    fn read_signed(&mut self) -> Option<i32> {
        let n = self.read_number()?;
        Some(if n & 1 != 0 { !((n >> 1) as i32) } else { (n >> 1) as i32 })
    }

    fn read_hex(&mut self, buf: &mut [u8], size: usize) -> Option<()> {
        let len = size + 1;
        let slice = self.d.get(self.pos..self.pos + len)?;
        buf[..len].copy_from_slice(slice);
        self.pos += len;
        Some(())
    }

    fn read_hex_number(&mut self, buf: &mut [u8], size: usize) -> Option<()> {
        let mut stack = [0u8; 24];
        let mut sp = 0usize;
        loop {
            let b = self.get_byte()?;
            if sp < stack.len() {
                stack[sp] = b & 0x7F;
                sp += 1;
            }
            if b & 0x80 == 0 {
                break;
            }
        }
        let mut i = size as isize;
        let mut bits: u32 = 0;
        let mut nbits: i32 = 0;
        while i >= 0 {
            while nbits < 8 && sp > 0 {
                sp -= 1;
                bits |= (stack[sp] as u32) << nbits;
                nbits += 7;
            }
            buf[i as usize] = (bits & 0xFF) as u8;
            i -= 1;
            bits >>= 8;
            nbits -= 8;
        }
        Some(())
    }

    fn read_hex_signed(&mut self, buf: &mut [u8], size: usize) -> Option<()> {
        self.read_hex_number(buf, size)?;
        let sign = if buf[size] & 1 != 0 { 0xFFu8 } else { 0u8 };
        let mut c = 0u16;
        for item in buf.iter_mut().take(size + 1) {
            c = ((c & 1) << 8) | (*item as u16);
            *item = ((c >> 1) as u8) ^ sign;
        }
        Some(())
    }

    fn read_string(&mut self, skip: bool) -> Option<String> {
        let n = self.read_number()? as usize;
        if skip {
            for _ in 0..n {
                self.read_number()?;
            }
            return Some(String::new());
        }
        let mut bytes = Vec::with_capacity(n.min(256));
        for _ in 0..n {
            bytes.push(self.read_number()? as u8);
        }
        Some(String::from_utf8_lossy(&bytes).into_owned())
    }
}

fn hex_to_u32(a: &[u8], size: usize) -> u32 {
    let mut n = 0u32;
    for &b in a.iter().take(size + 1) {
        n = (n << 8) | b as u32;
    }
    n
}

fn add_hex(a: &mut [u8], b: &[u8], size: usize) {
    let mut c = 0u16;
    for i in (0..=size).rev() {
        c += a[i] as u16 + b[i] as u16;
        a[i] = (c & 0xFF) as u8;
        c >>= 8;
    }
}

fn inc_hex(a: &mut [u8], size: usize) {
    let mut c = 1u16;
    for i in (0..=size).rev() {
        if c == 0 {
            break;
        }
        c += a[i] as u16;
        a[i] = (c & 0xFF) as u8;
        c >>= 8;
    }
}

fn utf16be_to_string(bytes: &[u8]) -> String {
    let mut units = Vec::with_capacity(bytes.len().div_ceil(2));
    let mut i = 0;
    if bytes.len() % 2 == 1 {
        units.push(bytes[0] as u16);
        i = 1;
    }
    while i + 1 < bytes.len() {
        units.push(((bytes[i] as u16) << 8) | bytes[i + 1] as u16);
        i += 2;
    }
    String::from_utf16_lossy(&units)
}

struct ParsedBcmap {
    vertical: bool,
    use_cmap: Option<String>,
    codespace: Vec<(u32, u32, u8)>,
    single: HashMap<u32, u32>,
    ranges: Vec<(u32, u32, u32)>,
    bf: HashMap<u32, String>,
}

fn decode_raw_bcmap(data: &[u8]) -> Option<ParsedBcmap> {
    let mut r = BcReader { d: data, pos: 0 };
    let header = r.get_byte()?;
    let vertical = (header & 1) != 0;
    let mut use_cmap = None;
    let mut codespace = Vec::new();
    let mut single = HashMap::new();
    let mut ranges = Vec::new();
    let mut bf = HashMap::new();

    let mut start = [0u8; 16];
    let mut end = [0u8; 16];
    let mut ch = [0u8; 16];
    let mut char_code = [0u8; 16];
    let mut tmp = [0u8; 16];

    while let Some(b) = r.get_byte() {
        let kind = b >> 5;
        if kind == 7 {
            match b & 0x1F {
                0 => {
                    let _ = r.read_string(true)?;
                }
                1 => {
                    use_cmap = Some(r.read_string(false)?);
                }
                _ => {}
            }
            continue;
        }
        let seq = (b & 0x10) != 0;
        let dsz = (b & 0x0F) as usize;
        if dsz + 1 > 16 {
            return None;
        }
        let count = r.read_number()? as usize;
        if count == 0 {
            continue;
        }
        match kind {
            0 => {
                r.read_hex(&mut start, dsz)?;
                r.read_hex_number(&mut end, dsz)?;
                add_hex(&mut end, &start, dsz);
                codespace.push((hex_to_u32(&start, dsz), hex_to_u32(&end, dsz), (dsz + 1) as u8));
                for _ in 1..count {
                    inc_hex(&mut end, dsz);
                    r.read_hex_number(&mut start, dsz)?;
                    add_hex(&mut start, &end, dsz);
                    r.read_hex_number(&mut end, dsz)?;
                    add_hex(&mut end, &start, dsz);
                    codespace.push((
                        hex_to_u32(&start, dsz),
                        hex_to_u32(&end, dsz),
                        (dsz + 1) as u8,
                    ));
                }
            }
            1 => {
                r.read_hex(&mut start, dsz)?;
                r.read_hex_number(&mut end, dsz)?;
                add_hex(&mut end, &start, dsz);
                r.read_number()?;
                for _ in 1..count {
                    inc_hex(&mut end, dsz);
                    r.read_hex_number(&mut start, dsz)?;
                    add_hex(&mut start, &end, dsz);
                    r.read_hex_number(&mut end, dsz)?;
                    add_hex(&mut end, &start, dsz);
                    r.read_number()?;
                }
            }
            2 => {
                r.read_hex(&mut ch, dsz)?;
                let mut cid = r.read_number()?;
                single.insert(hex_to_u32(&ch, dsz), cid);
                for _ in 1..count {
                    inc_hex(&mut ch, dsz);
                    if !seq {
                        r.read_hex_number(&mut tmp, dsz)?;
                        add_hex(&mut ch, &tmp, dsz);
                    }
                    cid = (r.read_signed()? as i64 + cid as i64 + 1).max(0) as u32;
                    single.insert(hex_to_u32(&ch, dsz), cid);
                }
            }
            3 => {
                r.read_hex(&mut start, dsz)?;
                r.read_hex_number(&mut end, dsz)?;
                add_hex(&mut end, &start, dsz);
                let cid = r.read_number()?;
                ranges.push((hex_to_u32(&start, dsz), hex_to_u32(&end, dsz), cid));
                for _ in 1..count {
                    inc_hex(&mut end, dsz);
                    if !seq {
                        r.read_hex_number(&mut start, dsz)?;
                        add_hex(&mut start, &end, dsz);
                    } else {
                        start[..=dsz].copy_from_slice(&end[..=dsz]);
                    }
                    r.read_hex_number(&mut end, dsz)?;
                    add_hex(&mut end, &start, dsz);
                    let cid = r.read_number()?;
                    ranges.push((hex_to_u32(&start, dsz), hex_to_u32(&end, dsz), cid));
                }
            }
            4 => {
                r.read_hex(&mut ch, 1)?;
                r.read_hex(&mut char_code, dsz)?;
                bf.insert(hex_to_u32(&ch, 1), utf16be_to_string(&char_code[..=dsz]));
                for _ in 1..count {
                    inc_hex(&mut ch, 1);
                    if !seq {
                        r.read_hex_number(&mut tmp, 1)?;
                        add_hex(&mut ch, &tmp, 1);
                    }
                    inc_hex(&mut char_code, dsz);
                    r.read_hex_signed(&mut tmp, dsz)?;
                    add_hex(&mut char_code, &tmp, dsz);
                    bf.insert(hex_to_u32(&ch, 1), utf16be_to_string(&char_code[..=dsz]));
                }
            }
            5 => {
                r.read_hex(&mut start, 1)?;
                r.read_hex_number(&mut end, 1)?;
                add_hex(&mut end, &start, 1);
                r.read_hex(&mut char_code, dsz)?;
                let s_i = hex_to_u32(&start, 1);
                let e_i = hex_to_u32(&end, 1).min(s_i.saturating_add(super::MAX_CID));
                for k in s_i..=e_i {
                    bf.insert(k, utf16be_to_string(&char_code[..=dsz]));
                    inc_hex(&mut char_code, dsz);
                }
                for _ in 1..count {
                    inc_hex(&mut end, 1);
                    if !seq {
                        r.read_hex_number(&mut start, 1)?;
                        add_hex(&mut start, &end, 1);
                    } else {
                        start[..=1].copy_from_slice(&end[..=1]);
                    }
                    r.read_hex_number(&mut end, 1)?;
                    add_hex(&mut end, &start, 1);
                    r.read_hex(&mut char_code, dsz)?;
                    let s_i = hex_to_u32(&start, 1);
                    let e_i = hex_to_u32(&end, 1).min(s_i.saturating_add(super::MAX_CID));
                    for k in s_i..=e_i {
                        bf.insert(k, utf16be_to_string(&char_code[..=dsz]));
                        inc_hex(&mut char_code, dsz);
                    }
                }
            }
            _ => return None,
        }
    }
    Some(ParsedBcmap { vertical, use_cmap, codespace, single, ranges, bf })
}
