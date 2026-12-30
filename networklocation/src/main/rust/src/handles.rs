//! Thread-safe handle registry mapping opaque non-zero JNI `jlong` IDs to
//! shared Rust objects without raw pointers or `unsafe`.

use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, OnceLock, RwLock};

/// Process-wide handle table mapping opaque positive `i64` IDs to `Arc<T>`.
///
/// Using an ID table instead of `Box::into_raw` / `Box::from_raw` keeps all
/// JNI entry points safe Rust and turns stale handles, invalid IDs, and
/// double-close calls into harmless no-ops rather than undefined behaviour.
pub(crate) struct HandleTable<T> {
    next_id: AtomicU64,
    entries: OnceLock<RwLock<HashMap<i64, Arc<T>>>>,
}

impl<T> HandleTable<T> {
    /// Create an empty, const-initializable handle table.
    pub(crate) const fn new() -> Self {
        Self { next_id: AtomicU64::new(1), entries: OnceLock::new() }
    }

    fn map(&self) -> &RwLock<HashMap<i64, Arc<T>>> {
        self.entries.get_or_init(|| RwLock::new(HashMap::new()))
    }

    /// Insert `value` and return its non-zero handle ID, or `0` if the lock is
    /// poisoned.
    pub(crate) fn insert(&self, value: T) -> i64 {
        let Ok(mut guard) = self.map().write() else {
            return 0;
        };
        let id = loop {
            let raw = self.next_id.fetch_add(1, Ordering::Relaxed);
            // Mask to positive `i64` range `[1, i64::MAX]`; skip `0`.
            let candidate = (raw & (u64::MAX >> 1)) as i64;
            if candidate > 0 && !guard.contains_key(&candidate) {
                break candidate;
            }
        };
        let _ = guard.insert(id, Arc::new(value));
        id
    }

    /// Look up `handle`, returning a cloned `Arc<T>` so the table lock is
    /// released before the caller performs work on `T`.
    pub(crate) fn get(&self, handle: i64) -> Option<Arc<T>> {
        if handle <= 0 {
            return None;
        }
        let guard = self.map().read().ok()?;
        guard.get(&handle).cloned()
    }

    /// Remove `handle` from the table. Zero, negative, or unknown handles are
    /// safe no-ops. The removed `Arc<T>` is dropped after releasing the lock.
    pub(crate) fn remove(&self, handle: i64) {
        if handle <= 0 {
            return;
        }
        let removed = self.map().write().ok().and_then(|mut g| g.remove(&handle));
        drop(removed);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn insert_get_remove_lifecycle() {
        let table = HandleTable::new();
        let h1 = table.insert(42u32);
        let h2 = table.insert(99u32);
        assert!(h1 > 0);
        assert!(h2 > 0);
        assert_ne!(h1, h2);
        assert_eq!(table.get(h1).map(|v| *v), Some(42));
        assert_eq!(table.get(h2).map(|v| *v), Some(99));

        table.remove(h1);
        assert!(table.get(h1).is_none());
        assert_eq!(table.get(h2).map(|v| *v), Some(99));

        // Double-remove and invalid handles are safe no-ops.
        table.remove(h1);
        table.remove(0);
        table.remove(-7);
        table.remove(i64::MAX);
        assert!(table.get(0).is_none());
        assert!(table.get(-7).is_none());

        table.remove(h2);
        assert!(table.get(h2).is_none());
    }
}
