// Parameterized Gemma 3/4 configuration (`GemmaConfig`) supporting E2B, distilled ~512M
// (`mini_512m_65k`), Gemma 3 270M, depth-pruned Gemma 3 510M, and arbitrary PLE-free or
// PLE-enabled decoder geometries without touching E2B's compile-time constants or graph IDs.

/// Complete decoder geometry and feature flags for a Gemma 3 / Gemma 4 `.maml` bundle.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct GemmaConfig {
    /// Model hidden width (`d_model`).
    pub d_model: u32,
    /// Query attention heads per layer.
    pub heads: u32,
    /// Key/value attention heads per cache-owning layer.
    pub kv_heads: u32,
    /// Head dimension on sliding-window layers.
    pub head_dim: u32,
    /// Head dimension on full-attention layers.
    pub global_head_dim: u32,
    /// Total decoder layers.
    pub layers: usize,
    /// Leading layers that project and own a KV cache; remaining layers share caches.
    pub owns_cache_layers: usize,
    /// Full-attention cadence: layer `i` is full when `full_every > 0 && i % full_every == full_every - 1`.
    pub full_every: usize,
    /// Feed-forward inner width on cache-owning layers.
    pub ffn: u32,
    /// Feed-forward inner width on shared-cache layers.
    pub ffn_slim: u32,
    /// Per-layer embedding width (`0` omits PLE inputs, gather, and branch completely).
    pub ple_dim: u32,
    /// Vocabulary size shared by embedding and logits head.
    pub vocab: u32,
    /// Sliding-window attention span in positions.
    pub window: u32,
    /// Maximum rotary/context positions the model supports.
    pub max_context: u32,
    /// RMSNorm epsilon.
    pub eps: f32,
    /// Final logit softcap (`0.0` disables softcapping).
    pub logit_cap: f32,
    /// Whether `q_norm` already folds `1 / sqrt(head_dim)` (true for E2B S10 export).
    pub q_norm_carries_scale: bool,
    /// Whether owning layers apply parameter-free all-ones RMSNorm to V (`ONE_SLIDING`/`ONE_FULL`).
    pub has_value_norm: bool,
    /// Whether each layer ends with a learned scalar `skip.scale` residual multiplier.
    pub has_skip_scale: bool,
    /// Whether attention ops apply E2B's S10 int8 activation round-trip quantization tables.
    pub has_s10_qint: bool,
    /// Number of chunked GPU logits head triples in the standalone head file.
    pub head_chunks: usize,
    /// Vocabulary classes per head chunk (`vocab / head_chunks`).
    pub classes_per_chunk: u32,
}

impl GemmaConfig {
    /// Exact bit-for-bit Gemma 4 E2B configuration (graph IDs 20 / 21 / 26).
    pub const fn e2b() -> Self {
        Self {
            d_model: D_MODEL,
            heads: HEADS,
            kv_heads: KV_HEADS,
            head_dim: HEAD_DIM,
            global_head_dim: GLOBAL_HEAD_DIM,
            layers: LAYERS,
            owns_cache_layers: OWNS_CACHE_LAYERS,
            full_every: 5,
            ffn: FFN,
            ffn_slim: FFN_SLIM,
            ple_dim: PER_LAYER,
            vocab: VOCAB,
            window: WINDOW,
            max_context: MAX_CONTEXT,
            eps: EPSILON,
            logit_cap: LOGIT_CAP,
            q_norm_carries_scale: Q_NORM_CARRIES_SCALE,
            has_value_norm: true,
            has_skip_scale: true,
            has_s10_qint: true,
            head_chunks: super::gemma4_head::HEAD_CHUNKS,
            classes_per_chunk: super::gemma4_head::CLASSES_PER_CHUNK,
        }
    }

    /// Design 1C: Minitron-pruned distilled Gemma 4 ~507M (`d=1024, 24L, 8Q/1KV, ple_dim=0, 65k`).
    pub const fn mini_512m_65k() -> Self {
        Self {
            d_model: 1024,
            heads: 8,
            kv_heads: 1,
            head_dim: 128,
            global_head_dim: 256,
            layers: 24,
            owns_cache_layers: 12,
            full_every: 5,
            ffn: 4096,
            ffn_slim: 6144,
            ple_dim: 0,
            vocab: 65_536,
            window: 512,
            max_context: 16_384,
            eps: 1e-6,
            logit_cap: 30.0,
            q_norm_carries_scale: false,
            has_value_norm: true,
            has_skip_scale: true,
            has_s10_qint: false,
            head_chunks: 4,
            classes_per_chunk: 16_384,
        }
    }

    /// Design 3A: Gemma 3 270M (`d=640, 18L, 4Q/1KV, hd=256, ffn=2048, ple_dim=0, 262k`).
    pub const fn gemma3_270m() -> Self {
        Self {
            d_model: 640,
            heads: 4,
            kv_heads: 1,
            head_dim: 256,
            global_head_dim: 256,
            layers: 18,
            owns_cache_layers: 18,
            full_every: 6,
            ffn: 2048,
            ffn_slim: 2048,
            ple_dim: 0,
            vocab: 262_144,
            window: 512,
            max_context: 16_384,
            eps: 1e-6,
            logit_cap: 30.0,
            q_norm_carries_scale: false,
            has_value_norm: false,
            has_skip_scale: false,
            has_s10_qint: false,
            head_chunks: 16,
            classes_per_chunk: 16_384,
        }
    }

    /// Depth-pruned Gemma 3 ~510M (`d=1152, 14L, 4Q/1KV, hd=256, ffn=6912, ple_dim=0, 65k`).
    pub const fn gemma3_510m_depth_pruned() -> Self {
        Self {
            d_model: 1152,
            heads: 4,
            kv_heads: 1,
            head_dim: 256,
            global_head_dim: 256,
            layers: 14,
            owns_cache_layers: 14,
            full_every: 5,
            ffn: 6912,
            ffn_slim: 6912,
            ple_dim: 0,
            vocab: 65_536,
            window: 512,
            max_context: 16_384,
            eps: 1e-6,
            logit_cap: 30.0,
            q_norm_carries_scale: false,
            has_value_norm: false,
            has_skip_scale: false,
            has_s10_qint: false,
            head_chunks: 4,
            classes_per_chunk: 16_384,
        }
    }

    /// Whether layer `index` uses full attention rather than a sliding window.
    pub const fn is_full_attention(&self, index: usize) -> bool {
        self.full_every > 0 && index % self.full_every == self.full_every - 1
    }

    /// Head dimension for layer `index`.
    pub const fn head_dim(&self, index: usize) -> u32 {
        if self.is_full_attention(index) {
            self.global_head_dim
        } else {
            self.head_dim
        }
    }

    /// Whether layer `index` owns its own K/V projections and cache.
    pub const fn owns_cache(&self, index: usize) -> bool {
        index < self.owns_cache_layers
    }

    /// Layer whose KV cache layer `index` reads: itself if owning, else the last owning layer of
    /// the same attention type.
    pub const fn cache_source(&self, index: usize) -> usize {
        if self.owns_cache(index) {
            return index;
        }
        let want_full = self.is_full_attention(index);
        let mut i = self.owns_cache_layers;
        while i > 0 {
            i -= 1;
            if self.is_full_attention(i) == want_full {
                return i;
            }
        }
        self.owns_cache_layers.saturating_sub(1)
    }

    /// Feed-forward inner width for layer `index`.
    pub const fn ffn(&self, index: usize) -> u32 {
        if self.owns_cache(index) {
            self.ffn
        } else {
            self.ffn_slim
        }
    }

    /// Ring-buffer slots held by each sliding-window KV cache (`2 * window`).
    pub const fn sliding_cache_cap(&self) -> u32 {
        self.window * 2
    }

    /// Widest batched `Attend::Cache` prefill chunk that cannot overwrite query 0's sliding window.
    pub const fn max_prefill_chunk(&self) -> u32 {
        self.sliding_cache_cap() - self.window
    }

    /// Total pinned KV cache tensors (`owns_cache_layers * 2`).
    pub const fn cache_tensors(&self) -> usize {
        self.owns_cache_layers * 2
    }

    /// Physical row count allocated for owning layer `index` at `context`.
    pub const fn cache_len(&self, index: usize, context: u32) -> u32 {
        let cap = self.sliding_cache_cap();
        if self.is_full_attention(index) || context < cap {
            context
        } else {
            cap
        }
    }

    /// Count of cache-owning layers that use full attention.
    pub const fn owning_full_layers(&self) -> usize {
        let mut count = 0;
        let mut i = 0;
        while i < self.owns_cache_layers {
            if self.is_full_attention(i) {
                count += 1;
            }
            i += 1;
        }
        count
    }

    /// Device bytes occupied by all KV caches at `context`.
    pub const fn cache_bytes(&self, context: u32) -> u64 {
        let n_full = self.owning_full_layers() as u64;
        let n_slide = (self.owns_cache_layers as u64) - n_full;
        let cap = self.sliding_cache_cap() as u64;
        let ctx = context as u64;
        let slide_len = if ctx < cap { ctx } else { cap };
        let slide_row = 4 * (self.kv_heads as u64) * (self.head_dim as u64);
        let full_row = 4 * (self.kv_heads as u64) * (self.global_head_dim as u64);
        n_slide * slide_row * slide_len + n_full * full_row * ctx
    }

    /// Linear `GKV1` prefix-file bytes per position across all owning layers.
    pub const fn bytes_per_position(&self) -> u32 {
        let n_full = self.owning_full_layers() as u32;
        let n_slide = (self.owns_cache_layers as u32) - n_full;
        n_slide * 4 * self.kv_heads * self.head_dim
            + n_full * 4 * self.kv_heads * self.global_head_dim
    }

    /// Conservative upper bound on arena bytes for `Mode::Prefill { tokens: chunk }.at(context)`.
    pub const fn estimated_prefill_arena_bytes(&self, context: u32, chunk: u32) -> u64 {
        let c = chunk as u64;
        let ctx = context as u64;
        let attn_scratch = 4 * (self.heads as u64) * c * ctx;
        let max_ffn = if self.ffn_slim > self.ffn { self.ffn_slim } else { self.ffn } as u64;
        let max_hd = if self.global_head_dim > self.head_dim {
            self.global_head_dim
        } else {
            self.head_dim
        } as u64;
        let ple_elems = (self.ple_dim as u64) * (self.layers as u64);
        let per_tok_bytes = (4 * (self.d_model as u64)
            + 2 * max_ffn
            + 2 * (self.heads as u64) * max_hd
            + 2 * ple_elems
            + 1024)
            * 2;
        self.cache_bytes(context) + attn_scratch + per_tok_bytes * c + 2 * 1024 * 1024
    }

    /// Widest prefill chunk (`<= 256` and `<= max_prefill_chunk`) fitting `max_storage_range`.
    pub const fn prefill_chunk_for(&self, context: u32, max_storage_range: u64) -> u32 {
        const CANDIDATES: [u32; 6] = [256, 128, 64, 32, 16, 8];
        let cap = self.max_prefill_chunk();
        let mut i = 0;
        while i < CANDIDATES.len() {
            let chunk = CANDIDATES[i];
            if chunk <= context
                && chunk <= cap
                && self.estimated_prefill_arena_bytes(context, chunk) <= max_storage_range
            {
                return chunk;
            }
            i += 1;
        }
        1
    }

    /// Largest context tier whose KV cache fits `budget` and minimal prefill fits `max_storage_range`.
    pub const fn tier_for_limits(&self, budget: u64, max_storage_range: u64) -> u32 {
        let mut best = CONTEXT_TIERS[0];
        let mut index = 0;
        while index < CONTEXT_TIERS.len() {
            let tier = CONTEXT_TIERS[index];
            if tier <= self.max_context
                && self.cache_bytes(tier) <= budget
                && self.estimated_prefill_arena_bytes(tier, 8) <= max_storage_range
            {
                best = tier;
            }
            index += 1;
        }
        best
    }

    /// Whether seeking the KV cache back to `target` preserves all live sliding-window slots.
    pub const fn can_seek_ring(&self, target: u32, high_water: u32) -> bool {
        let oldest_live = high_water.saturating_sub(self.sliding_cache_cap());
        let oldest_needed = target.saturating_sub(self.window.saturating_sub(1));
        oldest_live <= oldest_needed
    }

    /// Shared leading tensors before layer 0.
    pub const fn shared_tensors(&self) -> usize {
        if self.has_value_norm {
            5
        } else {
            3
        }
    }

    /// Quantised projections per cache-owning layer (7 base + 2 PLE when `ple_dim > 0`).
    pub const fn owning_projections(&self) -> usize {
        if self.ple_dim > 0 {
            9
        } else {
            7
        }
    }

    /// Quantised projections per shared-cache layer (owning minus K and V).
    pub const fn shared_projections(&self) -> usize {
        self.owning_projections() - 2
    }

    /// Unquantised tensors per cache-owning layer.
    pub const fn owning_plain(&self) -> usize {
        6 + if self.ple_dim > 0 { 1 } else { 0 } + if self.has_skip_scale { 1 } else { 0 }
    }

    /// Unquantised tensors per shared-cache layer (owning minus `k_norm`).
    pub const fn shared_plain(&self) -> usize {
        self.owning_plain() - 1
    }

    /// Tensors contributed by one cache-owning layer.
    pub const fn owning_layer_tensors(&self) -> usize {
        self.owning_plain() + self.owning_projections() * PROJECTION_TENSORS
    }

    /// Tensors contributed by one shared-cache layer.
    pub const fn shared_layer_tensors(&self) -> usize {
        self.shared_plain() + self.shared_projections() * PROJECTION_TENSORS
    }

    /// First tensor index of layer `index`.
    pub const fn layer_at(&self, index: usize) -> usize {
        let owning = if index < self.owns_cache_layers { index } else { self.owns_cache_layers };
        let shared = index.saturating_sub(self.owns_cache_layers);
        self.shared_tensors()
            + owning * self.owning_layer_tensors()
            + shared * self.shared_layer_tensors()
    }

    /// Total tensors in a text `.maml` for this config (without appended in-plan PLE combine).
    pub const fn tensors(&self) -> usize {
        self.layer_at(self.layers)
    }

    /// Total tensors when an in-plan PLE combine triple + norm is appended (`ple_dim > 0` only).
    pub const fn tensors_with_combine(&self) -> usize {
        if self.ple_dim > 0 {
            self.tensors() + PROJECTION_TENSORS + 1
        } else {
            self.tensors()
        }
    }

    /// Number of plan inputs: 4 with PLE (`x, per_layer_in, local, global`), 3 without PLE.
    pub const fn inputs_count(&self) -> usize {
        if self.ple_dim > 0 {
            4
        } else {
            3
        }
    }

    /// Whether `context` is an allowed cache length for this config.
    pub fn valid_context(&self, context: u32) -> bool {
        if self.max_context >= CONTEXT_TIERS[0] {
            CONTEXT_TIERS.contains(&context) && context <= self.max_context
        } else {
            context > 0 && context <= self.max_context
        }
    }

    /// Apply final logit softcapping when enabled (`logit_cap > 0.0`).
    pub fn softcap(&self, raw: f32) -> f32 {
        if self.logit_cap > 0.0 {
            self.logit_cap * (raw / self.logit_cap).tanh()
        } else {
            raw
        }
    }
}
