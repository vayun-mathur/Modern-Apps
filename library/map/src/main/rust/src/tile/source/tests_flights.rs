use super::*;
use crate::tile::cache::RangeCache;
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use tilecodec::proto::{err, Result};
use tilecodec::stream::RangeReader;

const URL: &str = BASEMAP_ARCHIVE_URL;

struct Fixture {
    dir: PathBuf,
}

impl Fixture {
    fn new(name: &str) -> Fixture {
        let dir = std::env::temp_dir().join(format!("rangeflights-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).expect("temp dir");
        Fixture { dir }
    }
}

impl Drop for Fixture {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.dir);
    }
}

/// Records every range asked for, and answers 206 with a canned body.
struct Fake {
    ranges: std::sync::Mutex<Vec<String>>,
}

impl RangeFetcher for Fake {
    fn fetch(&self, _url: &str, range: &str) -> Result<RangeResponse> {
        self.ranges.lock().unwrap().push(range.to_string());
        Ok(RangeResponse { status: 206, body: vec![7u8; 64] })
    }
}

fn reader(dir: &std::path::Path, clock: Arc<AtomicU64>, fetcher: Fake) -> CachingRangeReader<Fake> {
    let c = clock.clone();
    let cache = RangeCache::with_clock(
        dir,
        "v1|test",
        crate::tile::cache::DEFAULT_MAX_BYTES,
        Box::new(move || c.load(Ordering::SeqCst)),
    );
    CachingRangeReader::new(URL, cache, fetcher)
}

/// A fetcher with latency, so concurrent readers genuinely overlap in flight.
struct DelayedFake {
    delay_ms: u64,
    fail: std::sync::atomic::AtomicBool,
    calls: std::sync::atomic::AtomicU64,
}

impl RangeFetcher for DelayedFake {
    fn fetch(&self, _url: &str, _range: &str) -> Result<RangeResponse> {
        self.calls.fetch_add(1, Ordering::SeqCst);
        std::thread::sleep(std::time::Duration::from_millis(self.delay_ms));
        if self.fail.load(Ordering::SeqCst) {
            return err("no route to host");
        }
        Ok(RangeResponse { status: 206, body: vec![7u8; 64] })
    }
}

fn shared_reader(
    dir: &std::path::Path,
    clock: Arc<AtomicU64>,
    fetcher: DelayedFake,
    prefix_gate: Arc<std::sync::atomic::AtomicBool>,
    flights: Arc<crate::tile::source::RangeFlights>,
) -> CachingRangeReader<DelayedFake> {
    let c = clock.clone();
    let cache = RangeCache::with_clock(
        dir,
        "v1|test",
        crate::tile::cache::DEFAULT_MAX_BYTES,
        Box::new(move || c.load(Ordering::SeqCst)),
    );
    CachingRangeReader::new_shared(URL, cache, fetcher, prefix_gate, flights)
}

/// A cold range wanted by every worker at once is fetched once, not once per
/// worker: the eight readers of a surface share one leaf and often one body
/// range, and before single-flight each fetched its own copy (measured at 16
/// requests for 2 ranges from 8 readers).
#[test]
fn concurrent_readers_share_one_fetch_per_cold_range() {
    let f = Fixture::new("singleflight");
    let clock = Arc::new(AtomicU64::new(1_000_000));
    let prefix_gate = Arc::new(std::sync::atomic::AtomicBool::new(false));
    let flights = Arc::new(crate::tile::source::RangeFlights::new());
    let barrier = Arc::new(std::sync::Barrier::new(8));
    let total_calls = Arc::new(std::sync::atomic::AtomicU64::new(0));
    let mut handles = Vec::new();
    for _ in 0..8 {
        let dir = f.dir.clone();
        let clock = clock.clone();
        let barrier = barrier.clone();
        let prefix_gate = prefix_gate.clone();
        let flights = flights.clone();
        let total_calls = total_calls.clone();
        handles.push(std::thread::spawn(move || {
            let fetcher = DelayedFake {
                delay_ms: 100,
                fail: std::sync::atomic::AtomicBool::new(false),
                calls: std::sync::atomic::AtomicU64::new(0),
            };
            let r = shared_reader(&dir, clock, fetcher, prefix_gate, flights);
            barrier.wait();
            let out = read_batch(&r, &[(0, 16), (4096, 16)]);
            assert!(out.iter().all(|s| s.is_ok()), "every reader gets its ranges");
            total_calls.fetch_add(r.fetcher.calls.load(Ordering::SeqCst), Ordering::SeqCst);
        }));
    }
    for h in handles {
        h.join().unwrap();
    }
    assert_eq!(
        total_calls.load(Ordering::SeqCst),
        2,
        "one fetch per distinct cold range across all readers",
    );
}

/// A failed flight is shared as an error, once, rather than one failing
/// fetch per reader. (The claim is dropped on publish, so a later read
/// retries — that is the `publish` contract in `caching.rs`.)
#[test]
fn a_failed_flight_is_shared_once_not_once_per_reader() {
    let f = Fixture::new("singleflight_fail");
    let clock = Arc::new(AtomicU64::new(1_000_000));
    let prefix_gate = Arc::new(std::sync::atomic::AtomicBool::new(false));
    let flights = Arc::new(crate::tile::source::RangeFlights::new());
    let barrier = Arc::new(std::sync::Barrier::new(4));
    let total_calls = Arc::new(std::sync::atomic::AtomicU64::new(0));
    let mut handles = Vec::new();
    for _ in 0..4 {
        let dir = f.dir.clone();
        let clock = clock.clone();
        let barrier = barrier.clone();
        let prefix_gate = prefix_gate.clone();
        let flights = flights.clone();
        let total_calls = total_calls.clone();
        handles.push(std::thread::spawn(move || {
            let fetcher = DelayedFake {
                delay_ms: 100,
                fail: std::sync::atomic::AtomicBool::new(true),
                calls: std::sync::atomic::AtomicU64::new(0),
            };
            let r = shared_reader(&dir, clock, fetcher, prefix_gate, flights);
            barrier.wait();
            assert!(r.read(0, 16).is_err(), "every follower sees the failure");
            total_calls.fetch_add(r.fetcher.calls.load(Ordering::SeqCst), Ordering::SeqCst);
        }));
    }
    for h in handles {
        h.join().unwrap();
    }
    assert_eq!(total_calls.load(Ordering::SeqCst), 1, "one fetch for the whole flight");
}

/// A range repeated inside one batch is fetched once and answers both slots.
#[test]
fn a_range_repeated_in_one_batch_is_fetched_once() {
    let f = Fixture::new("batch_dup");
    let clock = Arc::new(AtomicU64::new(1_000_000));
    let r = reader(&f.dir, clock, Fake { ranges: std::sync::Mutex::new(Vec::new()) });
    let out = read_batch(&r, &[(0, 8), (0, 8), (100, 8)]);
    assert_eq!(out.len(), 3);
    assert!(out.iter().all(|s| s.is_ok()));
    let mut logged = r.fetcher.ranges.lock().unwrap().clone();
    logged.sort();
    assert_eq!(logged, vec!["bytes=0-7", "bytes=100-107"], "no duplicate range in the wave");
}

/// A shared online atomic updates running workers immediately, and an overflowing offset fails cleanly.
#[test]
fn shared_online_flag_updates_live_and_overflow_range_errors() {
    let f = Fixture::new("live_online");
    let clock = Arc::new(AtomicU64::new(1_000_000));
    let online = Arc::new(std::sync::atomic::AtomicBool::new(true));
    let prefix_gate = Arc::new(std::sync::atomic::AtomicBool::new(true));
    let flights = Arc::new(RangeFlights::new());
    let cache = RangeCache::with_clock(
        &f.dir,
        "test-origin",
        crate::tile::cache::DEFAULT_MAX_BYTES,
        Box::new({
            let c = Arc::clone(&clock);
            move || c.load(Ordering::SeqCst)
        }),
    );
    let r = CachingRangeReader::new_shared_online(
        URL,
        cache,
        Fake { ranges: std::sync::Mutex::new(Vec::new()) },
        Arc::clone(&online),
        prefix_gate,
        flights,
    );
    assert!(r.read(0, 64).is_ok());
    // Advance past refresh interval and flip shared flag offline: cached stale entry serves with no fetch.
    clock.fetch_add(crate::tile::cache::REFRESH_INTERVAL_MS + 1000, Ordering::SeqCst);
    online.store(false, Ordering::SeqCst);
    assert!(r.read(0, 64).is_ok());
    assert_eq!(r.fetcher.ranges.lock().unwrap().len(), 1);
    assert!(r.read(u64::MAX, 64).is_err());
}
