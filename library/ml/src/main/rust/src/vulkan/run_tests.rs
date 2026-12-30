//! Pure-logic tests inside `run`: the barrier formulation's stage and
//! access masks, the staging-batch splitter, binding accounting, the
//! push-block byte view, and the int8-widening layout. None of these
//! touch a device.

use super::{batches, binding_elems, push_bytes, widened_layout, Formulation, StepParams};
use crate::nets::{Binding, Push, Shape};
use crate::weights::{Blob, Dtype, Tensor};
use ash::vk;

#[test]
fn the_default_barrier_covers_compute_and_transfer_on_both_sides() {
    let (src, dst) = Formulation::Range.stages();
    assert!(src == vk::PipelineStageFlags::COMPUTE_SHADER | vk::PipelineStageFlags::TRANSFER);
    assert!(dst == src);
    let (src, dst) = Formulation::Range.accesses();
    assert!(src.contains(vk::AccessFlags::SHADER_WRITE | vk::AccessFlags::TRANSFER_WRITE));
    assert!(dst.contains(vk::AccessFlags::TRANSFER_READ));
    // The other correct spellings share the default masks.
    assert!(Formulation::Whole.stages() == Formulation::Range.stages());
    assert!(Formulation::Global.accesses() == Formulation::Range.accesses());
}

#[test]
fn the_narrow_formulations_name_only_the_compute_dependency() {
    for form in [Formulation::Narrow, Formulation::GlobalNarrow] {
        assert!(
            form.stages()
                == (vk::PipelineStageFlags::COMPUTE_SHADER, vk::PipelineStageFlags::COMPUTE_SHADER)
        );
        assert!(
            form.accesses()
                == (
                    vk::AccessFlags::SHADER_WRITE,
                    vk::AccessFlags::SHADER_READ | vk::AccessFlags::SHADER_WRITE
                )
        );
    }
    let all = vk::PipelineStageFlags::ALL_COMMANDS;
    assert!(Formulation::AllCommands.stages() == (all, all));
    assert!(
        Formulation::AllCommands.accesses()
            == (
                vk::AccessFlags::MEMORY_WRITE,
                vk::AccessFlags::MEMORY_READ | vk::AccessFlags::MEMORY_WRITE
            )
    );
    assert!(Formulation::None.stages() == Formulation::Range.stages());
}

#[test]
fn the_selected_formulation_defaults_to_range() {
    // No knob is set in the test process, and the choice is cached, so
    // this is the shipped default.
    assert_eq!(Formulation::selected(), Formulation::Range);
}

#[test]
fn batches_split_long_ranges_at_the_budget_and_pack_short_ones() {
    // Budget is in fp16 bytes: 8 bytes holds 4 elements per batch.
    assert_eq!(batches(&[(0, 10)], 8), vec![vec![(0, 4)], vec![(4, 4)], vec![(8, 2)]]);
    // Short ranges share a batch until the budget runs out.
    assert_eq!(batches(&[(0, 3), (10, 3)], 8), vec![vec![(0, 3), (10, 1)], vec![(11, 2)]]);
    // Nothing to move, and a zero-length range moves nothing.
    assert!(batches(&[], 8).is_empty());
    assert!(batches(&[(5, 0)], 8).is_empty());
    // A zero budget still makes progress one element at a time.
    assert_eq!(batches(&[(0, 2)], 0), vec![vec![(0, 1)], vec![(1, 1)]]);
}

#[test]
fn dirty_union_merges_ranges_and_sticks_at_unbounded() {
    use super::dirty_union;
    // The first write opens the range; later writes only extend it.
    assert_eq!(dirty_union(None, 16, 8, 1024), Some((16, 24)));
    assert_eq!(dirty_union(Some((16, 24)), 8, 4, 1024), Some((8, 24)));
    assert_eq!(dirty_union(Some((16, 24)), 100, 4, 1024), Some((16, 104)));
    // A zero-length or arena-overflowing write is unbounded, and stays so.
    assert_eq!(dirty_union(None, 0, 0, 1024), Some((0, u64::MAX)));
    assert_eq!(dirty_union(Some((16, 24)), 1000, 100, 1024), Some((0, u64::MAX)));
    assert_eq!(dirty_union(Some((0, u64::MAX)), 8, 4, 1024), Some((0, u64::MAX)));
}

#[test]
fn binding_elems_sums_the_binding_shapes() {
    let bindings = [
        Binding { at: 0, shape: Shape::new(2, 3, 4) },
        Binding { at: 24, shape: Shape::new(1, 1, 5) },
    ];
    assert_eq!(binding_elems(&bindings), 29);
    assert_eq!(binding_elems(&[]), 0);
}

#[test]
fn push_bytes_is_exactly_the_push_block() {
    let a = Push { weight: 1, ..Push::default() };
    let b = Push { weight: 2, ..Push::default() };
    assert_eq!(push_bytes(&a).len(), std::mem::size_of::<Push>());
    assert_eq!(std::mem::size_of::<Push>(), 128);
    assert_ne!(push_bytes(&a), push_bytes(&b));
    assert_eq!(StepParams::default().prefix, 0);

    // Every field must serialise at its exact `repr(C)` offset in little-endian order.
    let sentinel = Push {
        in0: 0x0102_0301,
        in1: 0x0102_0302,
        out: 0x0102_0303,
        weight: 0x0102_0304,
        bias: 0x0102_0305,
        in_c: 0x0102_0306,
        in_h: 0x0102_0307,
        in_w: 0x0102_0308,
        out_c: 0x0102_0309,
        out_h: 0x0102_030a,
        out_w: 0x0102_030b,
        kh: 0x0102_030c,
        kw: 0x0102_030d,
        stride_h: 0x0102_030e,
        stride_w: 0x0102_030f,
        dil_h: 0x0102_0310,
        dil_w: 0x0102_0311,
        pad_t: 0x0102_0312,
        pad_l: 0x0102_0313,
        pad_edge: 0x0102_0314,
        group: 0x0102_0315,
        act: 0x0102_0316,
        act_weight: 0x0102_0317,
        param0_bits: 0x0102_0318,
        param1_bits: 0x0102_0319,
        count: 0x0102_031a,
        dyn_keys: 0x0102_031b,
        kv_heads: 0x0102_031c,
        sliding: 0x0102_031d,
        rope_axes: 0x0102_031e,
        res: 0x0102_031f,
        shift: 0x0102_0320,
    };
    let raw = push_bytes(&sentinel);
    let checks: &[(usize, u32)] = &[
        (std::mem::offset_of!(Push, in0), sentinel.in0),
        (std::mem::offset_of!(Push, in1), sentinel.in1),
        (std::mem::offset_of!(Push, out), sentinel.out),
        (std::mem::offset_of!(Push, weight), sentinel.weight),
        (std::mem::offset_of!(Push, bias), sentinel.bias),
        (std::mem::offset_of!(Push, in_c), sentinel.in_c),
        (std::mem::offset_of!(Push, in_h), sentinel.in_h),
        (std::mem::offset_of!(Push, in_w), sentinel.in_w),
        (std::mem::offset_of!(Push, out_c), sentinel.out_c),
        (std::mem::offset_of!(Push, out_h), sentinel.out_h),
        (std::mem::offset_of!(Push, out_w), sentinel.out_w),
        (std::mem::offset_of!(Push, kh), sentinel.kh),
        (std::mem::offset_of!(Push, kw), sentinel.kw),
        (std::mem::offset_of!(Push, stride_h), sentinel.stride_h),
        (std::mem::offset_of!(Push, stride_w), sentinel.stride_w),
        (std::mem::offset_of!(Push, dil_h), sentinel.dil_h),
        (std::mem::offset_of!(Push, dil_w), sentinel.dil_w),
        (std::mem::offset_of!(Push, pad_t), sentinel.pad_t),
        (std::mem::offset_of!(Push, pad_l), sentinel.pad_l),
        (std::mem::offset_of!(Push, pad_edge), sentinel.pad_edge),
        (std::mem::offset_of!(Push, group), sentinel.group),
        (std::mem::offset_of!(Push, act), sentinel.act),
        (std::mem::offset_of!(Push, act_weight), sentinel.act_weight),
        (std::mem::offset_of!(Push, param0_bits), sentinel.param0_bits),
        (std::mem::offset_of!(Push, param1_bits), sentinel.param1_bits),
        (std::mem::offset_of!(Push, count), sentinel.count),
        (std::mem::offset_of!(Push, dyn_keys), sentinel.dyn_keys),
        (std::mem::offset_of!(Push, kv_heads), sentinel.kv_heads),
        (std::mem::offset_of!(Push, sliding), sentinel.sliding),
        (std::mem::offset_of!(Push, rope_axes), sentinel.rope_axes),
        (std::mem::offset_of!(Push, res), sentinel.res),
        (std::mem::offset_of!(Push, shift), sentinel.shift),
    ];
    for (idx, &(offset, expected)) in checks.iter().enumerate() {
        assert_eq!(offset, idx * 4, "field {idx} offset");
        assert_eq!(&raw[offset..offset + 4], &expected.to_le_bytes(), "field {idx} bytes");
    }
}

/// An in-memory `Blob` over raw bytes, for the widening fill.
struct Bytes(Vec<u8>);

impl Blob for Bytes {
    fn data_len(&self) -> u64 {
        self.0.len() as u64
    }
    fn tensors(&self) -> &[Tensor] {
        &[]
    }
    fn read_at(&self, offset: u64, into: &mut [u8]) -> Result<(), String> {
        let start = usize::try_from(offset).map_err(|_| "offset overflow")?;
        let from = self.0.get(start..start + into.len()).ok_or("past the end")?;
        into.copy_from_slice(from);
        Ok(())
    }
}

fn tensor(offset: u32, len: u32, dtype: Dtype) -> Tensor {
    Tensor { rank: 1, dims: [len, 0, 0, 0], offset, len, dtype }
}

#[test]
fn widened_layout_packs_only_whole_aligned_int8_tensors_in_the_window() {
    // [int8 16B @0][f16 @16][int8 8B @32]
    let tensors = [tensor(0, 16, Dtype::I8), tensor(16, 8, Dtype::F16), tensor(32, 8, Dtype::I8)];
    // Word 0 -> byte 0 (int8, in window), word 4 -> byte 16 (fp16: skip),
    // word 8 -> byte 32 (int8 but past a 0..16 window: skip), word 0 again (dup: skip).
    let laid = widened_layout(&[0, 4, 8, 0], &tensors, (0, 16), 100);
    assert_eq!(laid.len(), 1);
    assert_eq!((laid[0].src, laid[0].bytes, laid[0].dst), (0, 16, 100));
    // A full window packs both int8 tensors back to back, fp16 copies
    // twice the int8 size.
    let laid = widened_layout(&[0, 8], &tensors, (0, 64), 0);
    assert_eq!(laid.len(), 2);
    assert_eq!((laid[1].src, laid[1].dst), (32, 32));
}

#[test]
fn fill_widened_converts_int8_bytes_to_fp16_in_place() {
    // Widen the 4-byte int8 tensor at 0 to fp16 at dst 0, over a 8-byte out.
    let laid = widened_layout(&[0], &[tensor(0, 8, Dtype::I8)], (0, 8), 0);
    assert_eq!(laid.len(), 1);
    let blob = Bytes(vec![1u8, 0xFF, 2, 0, 0, 0, 0, 0]); // 1, -1, 2, 0, ... as int8
    let mut out = vec![0u8; 16];
    let mut scratch = Vec::new();
    super::fill_widened(&laid, &blob, 0, &mut out, &mut scratch).expect("fills");
    let halves: Vec<u16> = out.chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect();
    let decoded: Vec<f32> = halves.iter().map(|&h| crate::preprocess::f16_to_f32(h)).collect();
    assert_eq!(decoded, vec![1.0, -1.0, 2.0, 0.0, 0.0, 0.0, 0.0, 0.0]);
    // A window past the widened copy writes nothing.
    let mut out = vec![0u8; 4];
    super::fill_widened(&laid, &blob, 100, &mut out, &mut scratch).expect("fills nothing");
    assert_eq!(out, vec![0u8; 4]);
}

#[test]
fn validate_finite_f16_bytes_rejects_nan_and_inf() {
    let ok = [0x00u8, 0x3c, 0x00, 0x00, 0x00, 0xbc]; // 1.0, 0.0, -1.0
    assert!(super::validate_finite_f16_bytes(&ok, 0).is_ok());
    let pos_inf = [0x00u8, 0x7c];
    assert!(super::validate_finite_f16_bytes(&pos_inf, 1).is_err());
    let neg_inf = [0x00u8, 0xfc];
    assert!(super::validate_finite_f16_bytes(&neg_inf, 2).is_err());
    let nan = [0x01u8, 0x7e];
    assert!(super::validate_finite_f16_bytes(&nan, 3).is_err());
}

#[test]
fn plan_ring_prefix_writes_folds_long_gkv1_tail_into_modular_slots() {
    // Cache 0: sliding ring of cap 4, width 2 at arena offset 100.
    // Cache 1: full linear cache of cap 8, width 2 at arena offset 200.
    let caches = [
        Binding { at: 100, shape: Shape::new(4, 1, 2) },
        Binding { at: 200, shape: Shape::new(8, 1, 2) },
    ];
    // Linear GKV1 with 6 positions: rows 0..6, each row p holds [p, p + 10] as fp16.
    let f16_bytes = |v: f32| crate::preprocess::f32_to_f16(v).to_le_bytes();
    let mut payload = Vec::new();
    for _cache in 0..2 {
        for pos in 0..6u32 {
            payload.extend_from_slice(&f16_bytes(pos as f32));
            payload.extend_from_slice(&f16_bytes((pos + 10) as f32));
        }
    }
    let (ranges, staged) =
        super::plan_ring_prefix_writes(&caches, 6, &payload, |i| i == 0).expect("plans");
    // Ring cache (positions=6, cap=4): tail is rows 2..6.
    // start_pos=2 -> start_slot=2: rows 2,3 land at slots 2,3 (offset 100 + 2*2 = 104, 4 elems);
    // rows 4,5 land at slots 0,1 (offset 100, 4 elems).
    // Full cache: all 6 rows land linearly at offset 200 (12 elems).
    assert_eq!(ranges, vec![(104, 4), (100, 4), (200, 12)]);
    let vals: Vec<f32> = staged
        .chunks_exact(2)
        .map(|c| crate::preprocess::f16_to_f32(u16::from_le_bytes([c[0], c[1]])))
        .collect();
    assert_eq!(
        vals,
        vec![
            2.0, 12.0, 3.0, 13.0, // ring slots 2, 3
            4.0, 14.0, 5.0, 15.0, // ring slots 0, 1
            0.0, 10.0, 1.0, 11.0, 2.0, 12.0, 3.0, 13.0, 4.0, 14.0, 5.0, 15.0, // full 0..6
        ]
    );
    // Non-ring cache past its capacity is refused.
    assert!(super::plan_ring_prefix_writes(&caches, 9, &[0u8; 9 * 2 * 2 * 2], |i| i == 0).is_err());
    // NaN inside the imported tail is refused.
    let mut poisoned = payload.clone();
    let tail_byte = 5 * 4; // row 5 of cache 0
    poisoned[tail_byte] = 0x01;
    poisoned[tail_byte + 1] = 0x7e;
    assert!(super::plan_ring_prefix_writes(&caches, 6, &poisoned, |i| i == 0).is_err());
}

#[test]
fn the_step_params_block_matches_the_shader_layout() {
    assert_eq!(std::mem::size_of::<StepParams>(), 2 * 4, "two u32 fields, no padding");
    assert_eq!(std::mem::align_of::<StepParams>(), 4);
    assert_eq!(StepParams::default().to_le_bytes().len(), std::mem::size_of::<StepParams>());
    assert!(
        (std::mem::size_of::<StepParams>() as vk::DeviceSize) <= StepParams::BYTES,
        "the allocation must cover the struct",
    );
}

#[test]
fn the_step_params_fields_are_in_the_declared_order() {
    let params = StepParams { prefix: 0x1111_1111, window_start: 0x2222_2222 };
    let bytes = params.to_le_bytes();
    assert_eq!(bytes.get(0..4), Some(&0x1111_1111u32.to_le_bytes()[..]), "prefix first");
    assert_eq!(bytes.get(4..8), Some(&0x2222_2222u32.to_le_bytes()[..]), "window_start second");
}

#[test]
fn op_submit_chunks_keeps_small_plans_single_submit_and_splits_large_plans_evenly() {
    assert_eq!(super::op_submit_chunks(0).as_slice(), std::slice::from_ref(&(0..0)));
    assert_eq!(super::op_submit_chunks(1).as_slice(), std::slice::from_ref(&(0..1)));
    assert_eq!(
        super::op_submit_chunks(super::MAX_OPS_PER_SUBMIT).as_slice(),
        std::slice::from_ref(&(0..256))
    );
    for total in [257usize, 390, 515, 906, 1500] {
        let chunks = super::op_submit_chunks(total);
        assert!(chunks.len() >= 2, "total {total} should split");
        assert_eq!(chunks.first().map(|r| r.start), Some(0));
        assert_eq!(chunks.last().map(|r| r.end), Some(total));
        for pair in chunks.windows(2) {
            assert_eq!(pair[0].end, pair[1].start, "chunks must be contiguous");
        }
        for r in &chunks {
            assert!(!r.is_empty() && r.len() <= super::MAX_OPS_PER_SUBMIT, "chunk {r:?}");
        }
    }
}
