use super::fetch::RangeFetcher;
use crate::tile::cache::RangeCache;
use tilecodec::proto::{err, Result};
use tilecodec::stream::RangeReader;

pub struct CachingRangeReader<F: RangeFetcher> {
    url: String,
    cache: RangeCache,
    // `pub(crate)` so the policy tests beside this module can count requests,
    // as they did when they were an inline `mod tests`. No logic change.
    pub(crate) fetcher: F,
    /// Set from Kotlin, which owns the `ConnectivityManager`. When offline the network is
    /// not attempted at all and a stale entry is served instead. Shared across all workers of a
    /// surface so live `setOnline` updates reach running workers immediately.
    online: std::sync::Arc<std::sync::atomic::AtomicBool>,
    /// False until the first read of the session has gone to the network.
    ///
    /// That read is the archive header, and it is the one entry the cache must not answer from
    /// itself — see the note in [`RangeReader::read`]. Shared across a surface's workers (see
    /// [`new_shared`](Self::new_shared)), so one cold start pays one revalidation, not one per
    /// worker: each reader used to carry its own flag, and four workers meant four forced
    /// network reads of the same prefix before any tile was fetched.
    prefix_checked: std::sync::Arc<std::sync::atomic::AtomicBool>,
    /// Ranges currently being fetched by any reader sharing this registry.
    ///
    /// Without it, a cold viewport's workers raced the same ranges: every worker's
    /// first tiles share one leaf (4096 tiles per leaf) and often one superblock
    /// body, and each of the eight workers fetched its own copy before the first
    /// copy reached the disk cache — measured at 16 fetcher requests for 2 ranges
    /// from 8 concurrent readers. Shared across a surface's workers (see
    /// [`new_shared`](Self::new_shared)), so a range in flight is fetched once and
    /// its followers take the leader's bytes (or its error) instead of issuing a
    /// duplicate request.
    flights: std::sync::Arc<RangeFlights>,
}

/// The shared in-flight registry behind [`CachingRangeReader`]'s single-flight
/// policy: one leader fetches a range, followers wait for its result.
///
/// The leader publishes its final policy result (post status/length checks), so
/// followers observe exactly what the leader's caller did, including errors.
/// Publication removes the claim first, so a later read after a failure retries
/// rather than joining a finished flight.
pub struct RangeFlights {
    flights: std::sync::Mutex<std::collections::HashMap<String, std::sync::Arc<Flight>>>,
}

struct Flight {
    state: std::sync::Mutex<Option<std::result::Result<Vec<u8>, String>>>,
    done: std::sync::Condvar,
}

enum Claim {
    Leader(std::sync::Arc<Flight>),
    Follower(std::sync::Arc<Flight>),
}

impl Default for RangeFlights {
    fn default() -> Self {
        Self::new()
    }
}

impl RangeFlights {
    pub fn new() -> RangeFlights {
        RangeFlights { flights: std::sync::Mutex::new(std::collections::HashMap::new()) }
    }

    fn claim(&self, key: &str) -> Claim {
        let mut flights = self.flights.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(flight) = flights.get(key) {
            return Claim::Follower(std::sync::Arc::clone(flight));
        }
        let flight = std::sync::Arc::new(Flight {
            state: std::sync::Mutex::new(None),
            done: std::sync::Condvar::new(),
        });
        flights.insert(key.to_string(), std::sync::Arc::clone(&flight));
        Claim::Leader(flight)
    }

    fn publish(
        &self,
        key: &str,
        flight: &std::sync::Arc<Flight>,
        result: std::result::Result<Vec<u8>, String>,
    ) {
        {
            let mut flights = self.flights.lock().unwrap_or_else(|e| e.into_inner());
            if flights.get(key).is_some_and(|f| std::sync::Arc::ptr_eq(f, flight)) {
                flights.remove(key);
            }
        }
        let mut state = flight.state.lock().unwrap_or_else(|e| e.into_inner());
        *state = Some(result);
        flight.done.notify_all();
    }
}

impl Flight {
    fn wait(&self) -> std::result::Result<Vec<u8>, String> {
        let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
        loop {
            if let Some(result) = &*state {
                return result.clone();
            }
            state = self.done.wait(state).unwrap_or_else(|e| e.into_inner());
        }
    }
}

impl<F: RangeFetcher> CachingRangeReader<F> {
    pub fn new(url: impl Into<String>, cache: RangeCache, fetcher: F) -> Self {
        CachingRangeReader {
            url: url.into(),
            cache,
            fetcher,
            online: std::sync::Arc::new(std::sync::atomic::AtomicBool::new(true)),
            prefix_checked: std::sync::Arc::new(std::sync::atomic::AtomicBool::new(false)),
            flights: std::sync::Arc::new(RangeFlights::new()),
        }
    }

    /// [`new`](Self::new) with the session-wide state shared by every worker of one
    /// surface: the revalidation gate (the first read across *all* readers sharing
    /// it goes to the network; the rest serve from cache per the usual freshness
    /// policy) and the in-flight registry (a range one worker is already fetching
    /// is not fetched again by another).
    pub fn new_shared(
        url: impl Into<String>,
        cache: RangeCache,
        fetcher: F,
        prefix_checked: std::sync::Arc<std::sync::atomic::AtomicBool>,
        flights: std::sync::Arc<RangeFlights>,
    ) -> Self {
        Self::new_shared_online(
            url,
            cache,
            fetcher,
            std::sync::Arc::new(std::sync::atomic::AtomicBool::new(true)),
            prefix_checked,
            flights,
        )
    }

    /// [`new_shared`](Self::new_shared) with a live shared `online` flag driven by
    /// the host's connectivity updates, so `setOnline` reaches running workers.
    pub fn new_shared_online(
        url: impl Into<String>,
        cache: RangeCache,
        fetcher: F,
        online: std::sync::Arc<std::sync::atomic::AtomicBool>,
        prefix_checked: std::sync::Arc<std::sync::atomic::AtomicBool>,
        flights: std::sync::Arc<RangeFlights>,
    ) -> Self {
        CachingRangeReader { url: url.into(), cache, fetcher, online, prefix_checked, flights }
    }

    pub fn set_online(&self, online: bool) {
        self.online.store(online, std::sync::atomic::Ordering::Relaxed);
    }

    fn is_online(&self) -> bool {
        self.online.load(std::sync::atomic::Ordering::Relaxed)
    }

    /// One range through the full policy: revalidation gate, disk cache, single fetch.
    ///
    /// The batch path inlines its own cache pass (so a wave costs one JNI crossing), and this
    /// is what serves sub-two-range batches plus the archive open prefix — same policy, one
    /// range at a time.
    fn read_single(&self, offset: u64, length: u32) -> Result<Vec<u8>> {
        if length == 0 {
            return Ok(Vec::new());
        }
        let Some(end) = offset.checked_add(u64::from(length) - 1) else {
            return err(format!("range offset overflow: {offset} + {length}"));
        };
        let range = format!("bytes={offset}-{end}");
        let key = RangeCache::key(&self.url, &range);

        // The archive header decides whether every other entry is still valid, so it cannot be
        // served from the cache it is meant to validate. Once per session the first read — which
        // is always the header, because nothing can be located without it — goes to the network.
        //
        // Without this the staleness is self-consistent: a cached prefix reports the *previous*
        // build's id, `basemap_origin` therefore matches, the cache is kept, and every leaf index
        // in it keeps addressing the previous build's byte offsets. The archive is republished
        // under a stable URL by design, so nothing else ever catches it, and the entry only
        // expires on the 24-hour refresh interval. Republishing twice in an afternoon meant a map
        // built from two different archives at once: bodies that would not inflate, and a
        // coastline drawn from offsets that had moved.
        //
        // One small request per app start, and only when online.
        let first = !self.prefix_checked.swap(true, std::sync::atomic::Ordering::Relaxed);
        let revalidate = first && self.is_online();

        let cached = self.cache.read(&key);
        if let Some(entry) = &cached {
            if !revalidate && (self.cache.is_fresh(entry) || !self.is_online()) {
                return Ok(entry.body.clone());
            }
        }

        // Single-flight: another reader may already be fetching this exact range
        // (the shared leaf or superblock of a cold viewport). Followers take the
        // leader's result; only the leader pays the request.
        match self.flights.claim(&key) {
            Claim::Follower(flight) => flight.wait().map_err(tilecodec::proto::Error),
            Claim::Leader(flight) => {
                let result = self.fetch_and_cache(&range, &key, length);
                self.flights.publish(
                    &key,
                    &flight,
                    result.as_ref().map(|b| b.clone()).map_err(|e| e.0.clone()),
                );
                result
            }
        }
    }

    /// Fetch one range, apply the status/length policy and cache a trusted body.
    fn fetch_and_cache(&self, range: &str, key: &str, length: u32) -> Result<Vec<u8>> {
        let response = self.fetcher.fetch(&self.url, range)?;

        if !(200..300).contains(&response.status) {
            return err(format!(
                "range request for {range} of {} failed with HTTP {}",
                self.url, response.status
            ));
        }
        // Only a body we trust: a 206 partial whose length matches the request.
        if response.status == 206 && response.body.len() == length as usize {
            self.cache.write(key, &response.body);
        }
        Ok(response.body)
    }
}

/// Read a batch of ranges, returning each range's bytes in order.
///
/// Thin forwarder to [`RangeReader::read_batch`]: one disk-cache pass, then one network
/// wave for every miss. Failures are per-range — a failed range is an error for that slot,
/// never a poisoned batch — and caching applies per range (fresh entries are served
/// without touching the network, exactly as in a single read).
pub fn read_batch<F: RangeFetcher>(
    reader: &CachingRangeReader<F>,
    requests: &[(u64, u32)],
) -> Vec<Result<Vec<u8>>> {
    reader.read_batch(requests)
}

impl<F: RangeFetcher> RangeReader for CachingRangeReader<F> {
    fn read(&self, offset: u64, length: u32) -> Result<Vec<u8>> {
        let out = self.read_batch(&[(offset, length)]);
        debug_assert_eq!(out.len(), 1);
        out.into_iter().next().unwrap_or_else(|| err("a range read left its slot unresolved"))
    }

    /// Order recently written ranges on disk, one pass per wave.
    ///
    /// Workers call this after each fetch wave: it drains the keys written since the last
    /// call and durability-flushes them together, instead of the fsync per range the old
    /// write path paid. Best-effort — a missed flush only risks a re-fetch.
    fn flush_pending(&self) {
        // One directory sync orders the whole wave's renames, instead of the two
        // fsyncs per entry (one per file of each `.meta`/`.data` pair) the old
        // per-entry flush paid on the worker before it could tessellate.
        if !self.cache.drain().is_empty() {
            self.cache.flush_dir();
        }
    }

    /// The batch policy: one cache pass, then one network wave for every miss.
    ///
    /// This is what makes the archive's two-wave batch (`tiles`) cost two network round
    /// trips instead of 2N: each wave arrives here as one `read_batch`, the fresh/miss split
    /// is decided per range from the disk cache (no I/O beyond the cache reads themselves),
    /// and every miss goes out in a single [`fetch_batch`](RangeFetcher::fetch_batch) — one
    /// JNI crossing and one OkHttp dispatcher wave, not one crossing per range.
    ///
    /// The first-read revalidation gate (see `read_single`) applies per wave rather than
    /// per range: the first wave of a session revalidates its misses, exactly as the first
    /// read used to.
    fn read_batch(&self, requests: &[(u64, u32)]) -> Vec<Result<Vec<u8>>> {
        if requests.len() < 2 {
            return requests.iter().map(|&(o, l)| self.read_single(o, l)).collect();
        }
        // Pass 1: every range against the disk cache. Fresh hits (or offline hits) answer
        // immediately; everything else queues for the network wave. No I/O here beyond the
        // cache reads themselves.
        let first = !self.prefix_checked.swap(true, std::sync::atomic::Ordering::Relaxed);
        let revalidate = first && self.is_online();
        let mut out: Vec<Option<Result<Vec<u8>>>> = Vec::with_capacity(requests.len());
        let mut miss_slots: Vec<usize> = Vec::new();
        let mut miss_ranges: Vec<String> = Vec::new();
        let mut miss_keys: Vec<String> = Vec::new();
        let mut miss_lengths: Vec<u32> = Vec::new();
        for _ in requests {
            out.push(None);
        }
        for (slot, &(offset, length)) in requests.iter().enumerate() {
            if length == 0 {
                out[slot] = Some(Ok(Vec::new()));
                continue;
            }
            let Some(end) = offset.checked_add(u64::from(length) - 1) else {
                out[slot] = Some(err(format!("range offset overflow: {offset} + {length}")));
                continue;
            };
            let range = format!("bytes={offset}-{end}");
            let key = RangeCache::key(&self.url, &range);
            match self.cache.read(&key) {
                Some(entry)
                    if !revalidate && (self.cache.is_fresh(&entry) || !self.is_online()) =>
                {
                    out[slot] = Some(Ok(entry.body.clone()));
                }
                _ => {
                    miss_slots.push(slot);
                    miss_ranges.push(range);
                    miss_keys.push(key);
                    miss_lengths.push(length);
                }
            }
        }
        // Wave: every distinct miss in one `fetch_batch` — one JNI crossing, one
        // dispatcher wave. A range repeated in this batch, or already in flight
        // under another reader sharing the registry, is fetched once: this
        // reader either leads its fetch or follows the leader's result.
        if !miss_slots.is_empty() {
            let mut distinct_of: Vec<usize> = Vec::with_capacity(miss_slots.len());
            let mut distinct_keys: Vec<String> = Vec::new();
            for key in &miss_keys {
                match distinct_keys.iter().position(|k| k == key) {
                    Some(pos) => distinct_of.push(pos),
                    None => {
                        distinct_of.push(distinct_keys.len());
                        distinct_keys.push(key.clone());
                    }
                }
            }
            let mut distinct_results: Vec<Option<Result<Vec<u8>>>> =
                distinct_keys.iter().map(|_| None).collect();
            let mut leader_positions: Vec<usize> = Vec::new();
            let mut leader_flights: Vec<std::sync::Arc<Flight>> = Vec::new();
            let mut follower_flights: Vec<(usize, std::sync::Arc<Flight>)> = Vec::new();
            for (pos, key) in distinct_keys.iter().enumerate() {
                match self.flights.claim(key) {
                    Claim::Leader(flight) => {
                        leader_positions.push(pos);
                        leader_flights.push(flight);
                    }
                    Claim::Follower(flight) => follower_flights.push((pos, flight)),
                }
            }
            if !leader_positions.is_empty() {
                let leader_ranges: Vec<String> = leader_positions
                    .iter()
                    .map(|&pos| {
                        miss_ranges[distinct_of.iter().position(|&p| p == pos).unwrap()].clone()
                    })
                    .collect();
                let fetched = self.fetcher.fetch_batch(&self.url, &leader_ranges);
                for (i, &pos) in leader_positions.iter().enumerate() {
                    let key = &distinct_keys[pos];
                    let miss = distinct_of.iter().position(|&p| p == pos).unwrap();
                    let range = &miss_ranges[miss];
                    let length = miss_lengths[miss];
                    let result = match fetched.get(i) {
                        Some(Ok(response)) => {
                            if !(200..300).contains(&response.status) {
                                err(format!(
                                    "range request for {range} of {} failed with HTTP {}",
                                    self.url, response.status
                                ))
                            } else {
                                // Only a body we trust: a 206 partial whose length matches.
                                if response.status == 206 && response.body.len() == length as usize
                                {
                                    self.cache.write(key, &response.body);
                                }
                                Ok(response.body.clone())
                            }
                        }
                        Some(Err(e)) => Err(tilecodec::proto::Error(e.0.clone())),
                        None => err(format!(
                            "range request for {range} of {} left its slot unresolved",
                            self.url
                        )),
                    };
                    self.flights.publish(
                        key,
                        &leader_flights[i],
                        result.as_ref().map(|b| b.clone()).map_err(|e| e.0.clone()),
                    );
                    distinct_results[pos] = Some(result);
                }
            }
            // Leaders all published above (and other readers' leaders publish on
            // their own threads), so following here cannot deadlock.
            for (pos, flight) in follower_flights {
                distinct_results[pos] = Some(flight.wait().map_err(tilecodec::proto::Error));
            }
            for (i, slot) in miss_slots.iter().enumerate() {
                out[*slot] = Some(match &distinct_results[distinct_of[i]] {
                    Some(Ok(body)) => Ok(body.clone()),
                    Some(Err(e)) => Err(tilecodec::proto::Error(e.0.clone())),
                    None => err("a range batch left a slot unresolved"),
                });
            }
        }
        out.into_iter()
            .map(|slot| slot.unwrap_or_else(|| err("a range batch left a slot unresolved")))
            .collect()
    }
}
