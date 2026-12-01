/// Consecutive chunks one lane claims at a time.
///
/// **One, because dealing longer runs was tried and measured as nothing.** The reasoning for runs is
/// good and the measurement does not support it: single-chunk round-robin means each of sixteen
/// lanes walks the file in ~9 KB hops sixteen chunks apart, which is the pattern readahead exists to
/// defeat, and the spill was moving at 643 MB/s on hardware that does several gigabytes. Dealing
/// runs of 64 consecutive chunks — ~600 KB, a streaming read — changed north-america tiling from
/// 807.0 s to 813.1 s and the reader from 292.6 s to 298.4 s. Noise, and slightly the wrong way.
///
/// So the reads were never the problem, and the throughput figure was measuring something else: the
/// reader was not waiting on disk, it was busy discarding features (see [`ZoomReader::spawn`]). Kept
/// as a named constant of 1 rather than deleted, because the shape of the partition is worth being
/// explicit about and because the next person to look at a 643 MB/s number will have the same idea.
#[cfg_attr(not(test), allow(dead_code))]
const PREFETCH_RUN: usize = 1;

/// Chunks one lane may run ahead by.
///
/// Bounds the prefetch at `prefetch_lanes() * (PREFETCH_DEPTH + 1) * 64` features — about 34 K at
/// constants above, which is small against the 512 Ki *vertices* the tiler batches immediately
/// downstream. Depth is here to absorb a slow chunk, not to buffer.
#[cfg_attr(not(test), allow(dead_code))]
const PREFETCH_DEPTH: usize = 32;

/// Reads the chunks one zoom needs and seeks past the rest.
#[cfg_attr(not(test), allow(dead_code))]
pub struct ZoomReader {
    /// One receiver per lane. Wanted-chunk `k` is decoded by lane `(k / PREFETCH_RUN) % lanes.len()`,
    /// so walking the lanes a run at a time reproduces file order exactly. Empty when there is
    /// nothing to read.
    lanes: Vec<std::sync::mpsc::Receiver<Decoded>>,
    /// Joined on drop, after the receivers are dropped: a lane blocked on a full channel exits when
    /// its receiver goes, so the order of those two steps is what makes the join finite.
    lanes_running: Vec<std::thread::JoinHandle<()>>,
    /// Chunks taken so far, which is also what decides the lane to take the next one from.
    at: usize,
    total: usize,
    records: Vec<Feature>,
}

impl Drop for ZoomReader {
    fn drop(&mut self) {
        // Receivers first. A lane parked on `send` to a full channel wakes with an error the moment
        // its receiver is gone, and only then is the join below guaranteed to finish -- which
        // matters on the error path, where the tiler abandons a zoom with every lane backed up.
        self.lanes.clear();
        for lane in self.lanes_running.drain(..) {
            let _ = lane.join();
        }
    }
}

#[cfg_attr(not(test), allow(dead_code))]
impl ZoomReader {
    /// Start a lane per [`prefetch_lanes`] over `wanted`, dealt round-robin.
    ///
    /// # Why dedicated threads and not the pool
    ///
    /// This decode is 62.6 s of a 175 s us-west build, all of it on one thread, and
    /// [`NormalizedChunks::read_into`] is an obvious candidate for the pool: it takes `&self`, reads
    /// its own byte range positionally, and is pure. Decoding 512 chunks at a time across the pool
    /// was tried and made the map phase **62% slower** — 102.4 s to 165.5 s — for byte-identical
    /// output.
    ///
    /// The reason is what this reader is: it feeds the clipping workers through a channel. Handing
    /// the refill to the same pool queues it *behind* the clipping tasks it exists to supply, so the
    /// reader blocks waiting on a pool that is busy with work only the reader can extend. The
    /// overlap between reading and clipping — the entire point of the arrangement — disappears, and
    /// both halves get slower.
    ///
    /// So: threads of their own, outside the pool, which is what [`crate::tiler`] does for the
    /// reader itself and for the same reason.
    ///
    /// # Why the lanes drop features rather than hand them over
    ///
    /// A feature below `z`'s own floor is dropped **here**, and that is not tidiness — it is most of
    /// what this reader costs. The chunk index skips a chunk only when *every* feature in it is too
    /// deep, and a chunk is 64 features in file order with no relationship between their
    /// `min_zoom`s, so at a shallow zoom nearly every chunk survives the index while holding almost
    /// nothing that zoom draws. z5 of north-america reads 590,002 chunks — 37.8 M features — to
    /// produce 156 tiles.
    ///
    /// Left to the consumer, as it was, that is roughly **1.06 billion features across the build**
    /// pulled one `next()` at a time and then discarded. No lane count fixes it, because it is not
    /// the lanes' work: raising lanes from 4 to 16 took the reader 496.8 s to 292.6 s and then
    /// stopped, and dealing sequential runs instead of strided chunks changed nothing at all. The
    /// filter is per-feature and order-preserving, so moving it up here removes exactly the features
    /// the tiler removed, in a place where sixteen threads share the cost.
    ///
    /// # Why the order cannot move
    ///
    /// Lane `j` takes wanted-chunks `j`, `j + n`, `j + 2n`, ... and a lane's own channel is FIFO, so
    /// the `k`th chunk out of lane `k % n` is wanted-chunk `k`. Reading the lanes round-robin is
    /// therefore the wanted list in order, which is the file in order, which is what the archive's
    /// feature ordering rests on. Nothing here depends on which lane finishes first; a lane that
    /// races ahead fills its channel and parks.
    fn spawn(inner: NormalizedChunks, wanted: Vec<usize>, z: u8) -> Result<ZoomReader> {
        let total = wanted.len();
        if total == 0 {
            return Ok(ZoomReader {
                lanes: Vec::new(),
                lanes_running: Vec::new(),
                at: 0,
                total: 0,
                records: Vec::new(),
            });
        }
        // One handle shared rather than one file open per lane: `read_into` is positional and
        // documented to serve every thread from one handle.
        let inner = std::sync::Arc::new(inner);
        // No more lanes than there are runs to deal, or the tail lanes are threads started to do
        // nothing.
        let count = prefetch_lanes().min(total.div_ceil(PREFETCH_RUN));
        let mut lanes = Vec::with_capacity(count);
        let mut lanes_running = Vec::with_capacity(count);
        for lane in 0..count {
            let (send, receive) = std::sync::mpsc::sync_channel::<Decoded>(PREFETCH_DEPTH);
            let inner = std::sync::Arc::clone(&inner);
            // This lane's runs, flattened back into the chunks it will read: sequential within a
            // run, which is the whole point of dealing runs rather than chunks.
            let mine: Vec<usize> = wanted
                .chunks(PREFETCH_RUN)
                .skip(lane)
                .step_by(count)
                .flatten()
                .copied()
                .collect();
            let running = std::thread::Builder::new()
                .name(format!("mamaps-spill-{lane}"))
                .spawn(move || {
                    // One byte buffer and one record buffer for the lane, reused across its
                    // chunks. What is sent is a third `Vec`, allocated per chunk -- one allocation
                    // per 64 features, against the per-feature geometry the decode allocates
                    // anyway.
                    let mut scratch = Vec::new();
                    let mut records = Vec::new();
                    for chunk in mine {
                        let decoded = inner
                            .read_into(chunk, &mut scratch, &mut records)
                            .map_err(|e| osm_ingest::proto::Error(e.to_string()))
                            // Reversed here rather than by the consumer, which takes from the
                            // back: same reason as everything else in this closure, it is work and
                            // it does not have to be the reader's.
                            .and_then(|()| {
                                let mut out = Vec::with_capacity(records.len());
                                for record in records.drain(..).rev() {
                                    let feature = feature_of(record)?;
                                    // The zoom window, applied where the work is spread. See this
                                    // function's docs: at a shallow zoom this is nearly the whole
                                    // Floor is the feature's own `min_zoom`; ceiling is the
                                    // layer cap (`MAX_ZOOM_PER_LAYER`) — boundaries stop at
                                    // z13, everything else tiles to the archive max.
                                    if z >= feature.class.min_zoom
                                        && z <= crate::schema::max_zoom_for_layer(feature.class.layer)
                                    {
                                        out.push(feature);
                                    }
                                }
                                Ok(out)
                            });
                        // Stop on the first error: the consumer surfaces it and abandons the zoom,
                        // and carrying on would only queue work behind a build that is already
                        // failing.
                        let stop = decoded.is_err();
                        if send.send(decoded).is_err() || stop {
                            return;
                        }
                    }
                })
                .map_err(|e| {
                    osm_ingest::proto::Error(format!("cannot start spill prefetch lane {lane}: {e}"))
                })?;
            lanes.push(receive);
            lanes_running.push(running);
        }
        Ok(ZoomReader { lanes, lanes_running, at: 0, total, records: Vec::new() })
    }

    /// How many spill chunks this zoom will read, and how many it has.
    ///
    /// Exposed so the tiler can show progress: the map phase is the longest in the build and was
    /// silent for all of it, which on a continent is forty minutes of no output at all.
    #[allow(dead_code)]
    pub fn chunks(&self) -> (usize, usize) {
        (self.at.min(self.total), self.total)
    }

    /// The next feature, or `None` once this zoom's chunks are exhausted.
    pub fn next(&mut self) -> Result<Option<Feature>> {
        loop {
            // From the back, which is why the lane reversed the chunk before sending it.
            if let Some(feature) = self.records.pop() {
                return Ok(Some(feature));
            }
            if self.at >= self.total {
                return Ok(None);
            }
            let lane = self.at % self.lanes.len();
            self.at += 1;
            // A lane that hung up before delivering all of its chunks panicked: it returns only
            // after sending every one of them or after sending an error, and an error arrives as a
            // value rather than a hangup.
            let decoded = self.lanes[lane].recv().map_err(|_| {
                osm_ingest::proto::Error(format!("spill prefetch lane {lane} stopped early"))
            })?;
            self.records = decoded?;
        }
    }
}

#[cfg_attr(not(test), allow(dead_code))]
pub struct Reader {
    inner: NormalizedReader,
}

impl Reader {
    /// The next feature, or `None` at the end of the file.
    ///
    /// A record whose class property is missing or is not an integer is a corrupt file rather than a
    /// feature to skip: everything in here was written by [`Sink::push`] one run ago, so anything
    /// else means the file is not the one we wrote.
    #[cfg_attr(not(test), allow(dead_code))]
    pub fn next(&mut self) -> Result<Option<Feature>> {
        let Some(record) =
            self.inner.next().map_err(|e| osm_ingest::proto::Error(e.to_string()))?
        else {
            return Ok(None);
        };
        Ok(Some(feature_of(record)?))
    }
}

/// Classified ways on disk: the second row of the table above, and the second thing stage A no
/// longer holds.
///
/// # Why a file rather than the `HashMap<i64, Way>` this replaces
///
/// The map cost ~2.7 GB on California, nearly all of it node refs, and every read of it was
/// sequential in ascending id order — [`crate::extract`] sorted the keys precisely so the archive
/// would not depend on hash order. It was a map only because a relation reaches its member ways by
/// id, in whatever order it lists them, and that one random access is served far more cheaply by
/// keeping *only* the relation members resident: California has 63 156 relations against several
/// million classified ways.
///
/// # Why nothing has to be sorted on the way back
///
/// A `.osm.pbf` stores ways sorted by id, and [`osm_ingest::pbf::run_pass_sink`] hands finished
/// chunks to its sink in file order. Appending as pass 1 goes therefore produces a file already in
/// the order materialisation wants, and the sort disappears along with the map.
///
/// [`push`] **enforces** that ordering rather than trusting it. An id that does not advance would
/// silently reorder the archive, and a byte-identical rebuild is the only evidence this pipeline has
/// that a change to stage A preserved its meaning — so a file that is not sorted is an error here,
/// where it is one line of output, rather than a diff in a 655 MB archive.
///
/// # The encoding
///
/// One record per way, every field a varint, nothing aligned:
///
/// | field | encoding |
/// |---|---|
/// | id | zigzag varint of the gap from the previous record's id |
/// | class | unsigned varint of [`pack`]'s integer |
/// | ref count | unsigned varint |
/// | refs | zigzag varint of each ref's gap from the one before it, the first from zero |
/// | name | unsigned varint byte length, then that many UTF-8 bytes (zero when nameless) |
/// | lane count | unsigned varint |
/// | turn masks | a count then each `u16`, forward then backward |
/// | carriageway | unsigned varint of the packed forward/backward/divider word |
/// | building | a presence byte, then three packed varints when set |
///
/// Delta coding earns its keep rather than being a flourish. The refs are ~150 M ids on California
/// and the file is read twice — once to collect the node ids pass 3 must resolve, once to build
/// geometry — so a flat 8 bytes each would be 1.2 GB read twice. Consecutive nodes of a way were
/// almost always created in one editing session and so have near-consecutive ids, which is exactly
/// what a delta collapses to one or two bytes.
///
/// [`push`]: WaySink::push
pub struct WaySink {
    out: WayOut,
    /// One record's bytes, reused. Several million records, so a `Vec` per record would be several
    /// million allocations for a buffer that is dead a line later.
    record: Vec<u8>,
    last_id: i64,
    count: u64,
    refs: u64,
    max_ref: i64,
    /// Bytes staged so far: the next record's offset, for the block index.
    at: u64,
    /// The block index over the stream. See [`WayBlockLoc`].
    blocks: Vec<WayBlockLoc>,
}

/// Where a [`WaySink`] stages its bytes: a file, or anonymous memory.
enum WayOut {
    File(BufWriter<File>),
    Anon(tile_build::anon::AnonStore),
}

include!("store_part3_s1.rs");
