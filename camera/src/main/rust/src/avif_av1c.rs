//! Minimal AV1 Sequence Header OBU parser to construct spec-exact `av1C`
//! boxes (AV1-ISOBMFF §2.3.3) from raw AV1 keyframe bitstreams emitted by
//! Android's OS `MediaCodec` (`video/av01`).

/// Parsed AV1 sequence metadata required to build `av1C`, `pixi`, and `colr`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Av1Config {
    pub seq_profile: u8,
    pub seq_level_idx_0: u8,
    pub seq_tier_0: u8,
    pub high_bitdepth: u8,
    pub twelve_bit: u8,
    pub monochrome: u8,
    pub chroma_subsampling_x: u8,
    pub chroma_subsampling_y: u8,
    pub chroma_sample_position: u8,
    pub color_primaries: u8,
    pub transfer_characteristics: u8,
    pub matrix_coefficients: u8,
    pub full_range: bool,
}

impl Av1Config {
    /// 4-byte `av1C` box payload (AV1-ISOBMFF §2.3.3, no trailing configOBUs).
    pub fn av1c_payload(self) -> [u8; 4] {
        let b0 = 0x81u8; // marker=1, version=1
        let b1 = ((self.seq_profile & 0x07) << 5) | (self.seq_level_idx_0 & 0x1F);
        let b2 = ((self.seq_tier_0 & 1) << 7)
            | ((self.high_bitdepth & 1) << 6)
            | ((self.twelve_bit & 1) << 5)
            | ((self.monochrome & 1) << 4)
            | ((self.chroma_subsampling_x & 1) << 3)
            | ((self.chroma_subsampling_y & 1) << 2)
            | (self.chroma_sample_position & 0x03);
        [b0, b1, b2, 0x00]
    }

    pub fn bit_depth(self) -> u8 {
        if self.twelve_bit != 0 {
            12
        } else if self.high_bitdepth != 0 {
            10
        } else {
            8
        }
    }

    pub fn channel_count(self) -> u8 {
        if self.monochrome != 0 {
            1
        } else {
            3
        }
    }
}

struct BitReader<'a> {
    data: &'a [u8],
    bit_pos: usize,
}

impl<'a> BitReader<'a> {
    fn new(data: &'a [u8]) -> Self {
        Self { data, bit_pos: 0 }
    }

    fn read_bits(&mut self, n: usize) -> Option<u32> {
        if n == 0 {
            return Some(0);
        }
        if n > 32 || self.bit_pos + n > self.data.len() * 8 {
            return None;
        }
        let mut out = 0u32;
        for _ in 0..n {
            let byte = self.data[self.bit_pos >> 3];
            let shift = 7 - (self.bit_pos & 7);
            out = (out << 1) | (((byte >> shift) & 1) as u32);
            self.bit_pos += 1;
        }
        Some(out)
    }

    fn skip(&mut self, n: usize) -> Option<()> {
        if self.bit_pos + n > self.data.len() * 8 {
            return None;
        }
        self.bit_pos += n;
        Some(())
    }

    fn read_uvlc(&mut self) -> Option<u32> {
        let mut leading_zeros = 0usize;
        while self.read_bits(1)? == 0 {
            leading_zeros += 1;
            if leading_zeros >= 32 {
                return Some(u32::MAX);
            }
        }
        let value = self.read_bits(leading_zeros)?;
        Some(value.wrapping_add((1u32 << leading_zeros) - 1))
    }
}

fn read_leb128(data: &[u8], pos: &mut usize) -> Option<usize> {
    let mut value = 0usize;
    for i in 0..8 {
        let byte = *data.get(*pos)?;
        *pos += 1;
        value |= ((byte & 0x7F) as usize) << (i * 7);
        if (byte & 0x80) == 0 {
            return Some(value);
        }
    }
    None
}

/// Locates the first `OBU_SEQUENCE_HEADER` in [stream] and parses its [Av1Config].
pub fn parse_av1c(stream: &[u8]) -> Option<Av1Config> {
    let mut pos = 0usize;
    while pos < stream.len() {
        let header = *stream.get(pos)?;
        pos += 1;
        if (header & 0x80) != 0 {
            return None; // obu_forbidden_bit must be 0
        }
        let obu_type = (header >> 3) & 0x0F;
        let has_extension = (header & 0x04) != 0;
        let has_size_field = (header & 0x02) != 0;
        if has_extension {
            pos = pos.checked_add(1)?;
            if pos > stream.len() {
                return None;
            }
        }
        let payload_len = if has_size_field {
            read_leb128(stream, &mut pos)?
        } else {
            stream.len().checked_sub(pos)?
        };
        let end = pos.checked_add(payload_len)?;
        let payload = stream.get(pos..end)?;
        if obu_type == 1 {
            return parse_sequence_header(payload);
        }
        pos = end;
    }
    None
}

fn parse_sequence_header(payload: &[u8]) -> Option<Av1Config> {
    let mut br = BitReader::new(payload);
    let seq_profile = br.read_bits(3)? as u8;
    let _still_picture = br.read_bits(1)?;
    let reduced = br.read_bits(1)? != 0;

    let (seq_level_idx_0, seq_tier_0) = if reduced {
        (br.read_bits(5)? as u8, 0u8)
    } else {
        let timing_info = br.read_bits(1)? != 0;
        let mut decoder_model = false;
        let mut buffer_delay_len_m1 = 0usize;
        if timing_info {
            br.skip(64)?; // num_units_in_display_tick + time_scale
            if br.read_bits(1)? != 0 {
                br.read_uvlc()?; // num_ticks_per_picture_minus_1
            }
            decoder_model = br.read_bits(1)? != 0;
            if decoder_model {
                buffer_delay_len_m1 = br.read_bits(5)? as usize;
                br.skip(32 + 5 + 5)?;
            }
        }
        let initial_delay = br.read_bits(1)? != 0;
        let op_count = br.read_bits(5)? as usize + 1;
        let mut level0 = 0u8;
        let mut tier0 = 0u8;
        for i in 0..op_count {
            br.skip(12)?; // operating_point_idc
            let level = br.read_bits(5)? as u8;
            let tier = if level > 7 { br.read_bits(1)? as u8 } else { 0u8 };
            if i == 0 {
                level0 = level;
                tier0 = tier;
            }
            if decoder_model && br.read_bits(1)? != 0 {
                br.skip(2 * (buffer_delay_len_m1 + 1) + 1)?;
            }
            if initial_delay && br.read_bits(1)? != 0 {
                br.skip(4)?;
            }
        }
        (level0, tier0)
    };

    let width_bits = br.read_bits(4)? as usize + 1;
    let height_bits = br.read_bits(4)? as usize + 1;
    br.skip(width_bits + height_bits)?;
    if !reduced && br.read_bits(1)? != 0 {
        br.skip(7)?; // frame_id_numbers
    }
    br.skip(3)?; // superblock, filter_intra, intra_edge_filter
    if !reduced {
        br.skip(4)?; // interintra, masked, warped, dual_filter
        let order_hint = br.read_bits(1)? != 0;
        if order_hint {
            br.skip(2)?; // jnt_comp, ref_frame_mvs
        }
        let force_screen = if br.read_bits(1)? != 0 { 2 } else { br.read_bits(1)? };
        if force_screen > 0 && br.read_bits(1)? == 0 {
            br.skip(1)?; // seq_force_integer_mv
        }
        if order_hint {
            br.skip(3)?; // order_hint_bits_minus_1
        }
    }
    br.skip(3)?; // superres, cdef, restoration

    // color_config()
    let high_bitdepth = br.read_bits(1)? as u8;
    let twelve_bit =
        if seq_profile == 2 && high_bitdepth != 0 { br.read_bits(1)? as u8 } else { 0u8 };
    let monochrome = if seq_profile == 1 { 0u8 } else { br.read_bits(1)? as u8 };
    let (color_primaries, transfer_characteristics, matrix_coefficients) = if br.read_bits(1)? != 0
    {
        (br.read_bits(8)? as u8, br.read_bits(8)? as u8, br.read_bits(8)? as u8)
    } else {
        (2u8, 2u8, 2u8)
    };
    let (full_range, sub_x, sub_y, chroma_pos) = if monochrome != 0 {
        (br.read_bits(1)? != 0, 1u8, 1u8, 0u8)
    } else if color_primaries == 1 && transfer_characteristics == 13 && matrix_coefficients == 0 {
        (true, 0u8, 0u8, 0u8)
    } else {
        let range = br.read_bits(1)? != 0;
        let (sx, sy) = match seq_profile {
            0 => (1u8, 1u8),
            1 => (0u8, 0u8),
            _ if twelve_bit != 0 => {
                let x = br.read_bits(1)? as u8;
                let y = if x != 0 { br.read_bits(1)? as u8 } else { 0u8 };
                (x, y)
            }
            _ => (1u8, 0u8),
        };
        let pos = if sx != 0 && sy != 0 { br.read_bits(2)? as u8 } else { 0u8 };
        (range, sx, sy, pos)
    };

    Some(Av1Config {
        seq_profile,
        seq_level_idx_0,
        seq_tier_0,
        high_bitdepth,
        twelve_bit,
        monochrome,
        chroma_subsampling_x: sub_x,
        chroma_subsampling_y: sub_y,
        chroma_sample_position: chroma_pos,
        color_primaries,
        transfer_characteristics,
        matrix_coefficients,
        full_range,
    })
}
