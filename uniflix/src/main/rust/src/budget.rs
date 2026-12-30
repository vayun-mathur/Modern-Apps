//! Resource budget enforcement: wall-clock deadline, cancellation, heap cap, and call stack cap.

use std::cell::Cell;
use std::rc::Rc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use crate::error::{JsError, JsResult};

/// Default wall-clock evaluation timeout (30 seconds).
pub const DEFAULT_TIMEOUT_MS: u64 = 30_000;
/// Default heap memory cap (128 MiB).
pub const DEFAULT_MEMORY_LIMIT_BYTES: usize = 128 * 1024 * 1024;
/// Default stack budget in bytes (1 MiB -> ~512 JS frames).
pub const DEFAULT_MAX_STACK_BYTES: usize = 1024 * 1024;

/// How many steps between `Instant::now()` probes to keep tight loops fast.
const CLOCK_CHECK_INTERVAL: u32 = 128;

/// Thread-safe handle used by the host to interrupt an active evaluation.
#[derive(Debug, Clone, Default)]
pub struct CancelToken {
    flag: Arc<AtomicBool>,
}

impl CancelToken {
    /// Creates an uncancelled token.
    pub fn new() -> Self {
        Self { flag: Arc::new(AtomicBool::new(false)) }
    }

    /// Signals cancellation to the running engine.
    pub fn cancel(&self) {
        self.flag.store(true, Ordering::Release);
    }

    /// Returns true if cancellation has been requested.
    pub fn is_cancelled(&self) -> bool {
        self.flag.load(Ordering::Acquire)
    }
}

/// Live-allocation counter shared by tracked heap objects within one single-threaded runtime.
#[derive(Debug, Clone)]
pub struct MemTracker {
    used: Rc<Cell<usize>>,
    limit: usize,
}

impl MemTracker {
    /// Creates a new tracker bounded by `limit` bytes.
    pub fn new(limit: usize) -> Self {
        Self { used: Rc::new(Cell::new(0)), limit }
    }

    /// Checks whether `bytes` of additional memory fit within the cap without reserving them.
    pub fn check_available(&self, bytes: usize) -> JsResult<()> {
        let next = self.used.get().saturating_add(bytes);
        if next > self.limit {
            return Err(JsError::memory_limit(format!(
                "JS memory limit exceeded ({} bytes limit)",
                self.limit
            )));
        }
        Ok(())
    }

    /// Attempts to reserve `bytes` of live memory, failing cleanly before allocation if over cap.
    pub fn try_alloc(&self, bytes: usize) -> JsResult<()> {
        let cur = self.used.get();
        let next = cur.saturating_add(bytes);
        if next > self.limit {
            return Err(JsError::memory_limit(format!(
                "JS memory limit exceeded ({} bytes limit)",
                self.limit
            )));
        }
        self.used.set(next);
        Ok(())
    }

    /// Releases `bytes` when a tracked allocation is dropped or shrunk.
    pub fn free(&self, bytes: usize) {
        let cur = self.used.get();
        self.used.set(cur.saturating_sub(bytes));
    }

    /// Returns currently tracked live bytes.
    pub fn used(&self) -> usize {
        self.used.get()
    }

    /// Returns the configured byte limit.
    pub fn limit(&self) -> usize {
        self.limit
    }
}

/// Per-runtime resource limits and interruption state.
#[derive(Debug)]
pub struct Budget {
    deadline: Option<Instant>,
    timeout_ms: u64,
    cancel: CancelToken,
    mem: MemTracker,
    call_depth: usize,
    max_call_depth: usize,
    eval_depth: usize,
    max_eval_depth: usize,
    step_counter: u32,
}

impl Budget {
    /// Constructs a budget from wall-clock timeout, memory cap, stack cap, and cancel token.
    pub fn new(
        timeout_ms: Option<u64>,
        memory_limit_bytes: usize,
        max_stack_bytes: usize,
        cancel: CancelToken,
    ) -> Self {
        let eff_timeout = timeout_ms.unwrap_or(DEFAULT_TIMEOUT_MS);
        let deadline = timeout_ms.map(|ms| Instant::now() + Duration::from_millis(ms));
        // Each JS frame is modelled as ~1 KiB; clamp so debug builds never overflow native stack.
        let max_call_depth = (max_stack_bytes / 1024).clamp(16, 128);
        let max_eval_depth = max_call_depth.saturating_mul(3).clamp(96, 192);
        Self {
            deadline,
            timeout_ms: eff_timeout,
            cancel,
            mem: MemTracker::new(memory_limit_bytes.max(1024)),
            call_depth: 0,
            max_call_depth,
            eval_depth: 0,
            max_eval_depth,
            step_counter: 0,
        }
    }

    /// Shared live-memory tracker for allocating strings, arrays, objects, and buffers.
    pub fn mem(&self) -> &MemTracker {
        &self.mem
    }

    /// Checks cancellation and wall-clock deadline (amortised for hot loops).
    pub fn tick(&mut self) -> JsResult<()> {
        self.step_counter = self.step_counter.wrapping_add(1);
        if self.step_counter & (CLOCK_CHECK_INTERVAL - 1) == 0 {
            self.check_now()?;
        }
        Ok(())
    }

    /// Immediately checks cancellation and wall-clock deadline.
    pub fn check_now(&self) -> JsResult<()> {
        if self.cancel.is_cancelled() {
            return Err(JsError::cancelled("evaluation interrupted"));
        }
        if let Some(dl) = self.deadline {
            if Instant::now() >= dl {
                return Err(JsError::timeout(format!(
                    "evaluation timed out after {}ms",
                    self.timeout_ms
                )));
            }
        }
        Ok(())
    }

    /// Enters a JS function call frame, rejecting excessive recursion cleanly.
    pub fn enter_call(&mut self) -> JsResult<()> {
        self.check_now()?;
        if self.call_depth >= self.max_call_depth {
            return Err(JsError::stack_overflow("Maximum call stack size exceeded"));
        }
        self.call_depth += 1;
        Ok(())
    }

    /// Exits a JS function call frame.
    pub fn exit_call(&mut self) {
        self.call_depth = self.call_depth.saturating_sub(1);
    }

    /// Enters a recursive AST evaluation frame (statement, expression, or pattern binding).
    pub fn enter_eval(&mut self) -> JsResult<()> {
        if self.eval_depth >= self.max_eval_depth {
            return Err(JsError::stack_overflow("Maximum call stack size exceeded"));
        }
        self.eval_depth += 1;
        Ok(())
    }

    /// Exits a recursive AST evaluation frame.
    pub fn exit_eval(&mut self) {
        self.eval_depth = self.eval_depth.saturating_sub(1);
    }
}
