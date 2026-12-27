//! Tier arithmetic tests: which KV-cache context tier a byte budget
//! and `maxStorageBufferRange` buy, ring-buffer arena sizing, and the ladder between tiers.

use super::{
    build, cache_bytes, cache_len, can_seek_ring, estimated_prefill_arena_bytes, next_tier,
    prefill_chunk_for, tier_for, tier_for_limits, Mode, CONTEXT_TIERS, MAX_PREFILL_CHUNK,
    SLIDING_CACHE_CAP, TENSORS_WITH_COMBINE, WINDOW,
};
use crate::nets::tests::Shapes;

#[test]
fn a_budget_buys_the_largest_tier_it_fully_fits() {
    // Nothing fits: the smallest tier is the floor, not zero.
    assert_eq!(tier_for(0), CONTEXT_TIERS[0]);
    assert_eq!(tier_for(cache_bytes(CONTEXT_TIERS[0]) - 1), CONTEXT_TIERS[0]);
    // An exact fit buys that tier; one byte short falls back.
    assert_eq!(tier_for(cache_bytes(2048)), 2048);
    assert_eq!(tier_for(cache_bytes(4096) - 1), 2048);
    assert_eq!(tier_for(cache_bytes(4096)), 4096);
    assert_eq!(tier_for(cache_bytes(8192)), 8192);
    // Past the top, the top is what you get.
    assert_eq!(tier_for(u64::MAX), *CONTEXT_TIERS.last().unwrap());
}

#[test]
fn the_next_tier_is_the_first_above_wherever_you_stand() {
    assert_eq!(next_tier(0), Some(CONTEXT_TIERS[0]));
    assert_eq!(next_tier(1024), Some(2048));
    assert_eq!(next_tier(1025), Some(2048));
    assert_eq!(next_tier(8192), Some(16_384));
    assert_eq!(next_tier(16_384), None);
    assert_eq!(next_tier(u32::MAX), None);
}

#[test]
fn every_tier_and_prefill_chunk_fits_inside_128_mib_adreno_storage_range() {
    // Regression: Adreno 6xx (e.g. OnePlus 9 Pro / Snapdragon 888 Adreno 660) reports
    // `maxStorageBufferRange = 128 MiB`. With flat sliding caches, loading the 6,502-position
    // prefix cache grew the arena to ~220 MiB > 128 MiB, zeroing every input/output above 128 MiB
    // and collapsing logits to tied 0.0 -> token IDs 0..63 (`<unused0..50>`).
    const MIB: u64 = 1024 * 1024;
    let source = Shapes::new(TENSORS_WITH_COMBINE);
    for max_range in [128 * MIB, 256 * MIB, 512 * MIB, 4096 * MIB] {
        let ceiling = tier_for_limits(u64::MAX, max_range);
        assert_eq!(ceiling, 16_384, "every tier up to 16k must fit in {max_range} bytes");
        for &tier in &CONTEXT_TIERS {
            let chunk = prefill_chunk_for(tier, max_range);
            assert!(
                (8..=MAX_PREFILL_CHUNK).contains(&chunk),
                "tier {tier} range {max_range}: chunk {chunk}"
            );
            assert!(
                estimated_prefill_arena_bytes(tier, chunk) <= max_range,
                "estimate for tier {tier} chunk {chunk} exceeded {max_range}"
            );
            for mode in [
                Mode::DecodeStep,
                Mode::Tail,
                Mode::Prefill { tokens: chunk },
                Mode::PrefillFresh { tokens: chunk },
            ] {
                let plan = build(&source, mode.at(tier)).expect("plan builds");
                let actual = ((plan.arena_elems as u64) * 2).div_ceil(8) * 8;
                assert!(
                    actual <= max_range,
                    "{mode:?} at tier {tier} needs {actual} B, past maxStorageBufferRange {max_range} B"
                );
            }
            // Pin sliding layers at SLIDING_CACHE_CAP while full layers track `tier`.
            assert_eq!(cache_len(0, tier), SLIDING_CACHE_CAP.min(tier));
            assert_eq!(cache_len(4, tier), tier);
        }
    }
}

#[test]
fn ring_seek_permits_in_window_rewinds_and_refuses_evicted_slots() {
    // Before wraparound, any rewind is safe.
    assert!(can_seek_ring(0, 500));
    assert!(can_seek_ring(100, SLIDING_CACHE_CAP));
    // Rewinding 64 tokens after a 6,502-position prefix (within 513-token headroom) stays intact.
    assert!(can_seek_ring(6502, 6566));
    // Exact boundary: oldest_live = 7015 - 1024 = 5991 == oldest_needed = 6502 - 511 = 5991.
    assert!(can_seek_ring(6502, 6502 + (SLIDING_CACHE_CAP - (WINDOW - 1))));
    // One position past the boundary evicts slot 5991 and must be refused.
    assert!(!can_seek_ring(6502, 6502 + (SLIDING_CACHE_CAP - (WINDOW - 1)) + 1));
    assert!(!can_seek_ring(0, SLIDING_CACHE_CAP + 1));
}
