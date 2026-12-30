//! Safe typed JNI handle tables replacing raw `Box::into_raw` / `Box::from_raw` pointers.
//!
//! Each model handle family owns a `static HandleTable<T>`, so an opaque `jlong` handed to
//! Kotlin can only ever resolve to the exact Rust type that created it, double-destroys are
//! harmless no-ops, and concurrent calls on one handle are serialised by its per-handle `Mutex`.

use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

use jni::sys::jlong;

/// Process-wide handle id generator, starting at `1` and skipping `0` (reserved for null/failure).
static NEXT_ID: AtomicI64 = AtomicI64::new(1);

fn next_id() -> jlong {
    loop {
        let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
        if id != 0 {
            return id;
        }
    }
}

/// Zero-`unsafe` handle table mapping opaque JNI `jlong` ids to per-handle mutex-guarded values.
#[allow(dead_code)]
pub(crate) struct HandleTable<T> {
    entries: OnceLock<Mutex<HashMap<jlong, Arc<Mutex<T>>>>>,
}

#[allow(dead_code)]
impl<T> HandleTable<T> {
    /// Create an empty, lazily initialised table suitable for `static` storage.
    pub(crate) const fn new() -> Self {
        Self { entries: OnceLock::new() }
    }

    /// Store `value` and return its non-zero JNI handle id.
    pub(crate) fn insert(&self, value: T) -> jlong {
        let id = next_id();
        let map = self.entries.get_or_init(|| Mutex::new(HashMap::new()));
        map.lock().unwrap_or_else(|e| e.into_inner()).insert(id, Arc::new(Mutex::new(value)));
        id
    }

    /// Run `f` with exclusive access to the value registered under `id`.
    ///
    /// Releases the table lock before locking the per-handle mutex so long-running inferences on
    /// one handle never block lookups, inserts, or destroys on other handles. Returns `None` for
    /// `0` or any unknown/already-removed id.
    pub(crate) fn with<R>(&self, id: jlong, f: impl FnOnce(&mut T) -> R) -> Option<R> {
        if id == 0 {
            return None;
        }
        let entry = {
            let map = self.entries.get()?.lock().unwrap_or_else(|e| e.into_inner());
            Arc::clone(map.get(&id)?)
        };
        let mut guard = entry.lock().unwrap_or_else(|e| e.into_inner());
        Some(f(&mut guard))
    }

    /// Remove and drop the value registered under `id`.
    ///
    /// Returns `true` if an entry was present, `false` for `0` or an unknown/already-removed id.
    /// The entry is dropped after releasing the table lock.
    pub(crate) fn remove(&self, id: jlong) -> bool {
        if id == 0 {
            return false;
        }
        let removed = {
            let Some(cell) = self.entries.get() else {
                return false;
            };
            let mut map = cell.lock().unwrap_or_else(|e| e.into_inner());
            map.remove(&id)
        };
        removed.is_some()
    }
}

#[cfg(test)]
mod tests {
    use super::HandleTable;

    #[test]
    fn insert_with_and_remove_lifecycle() {
        let table: HandleTable<u32> = HandleTable::new();
        assert_eq!(table.with(0, |v| *v), None);
        assert_eq!(table.with(999_999, |v| *v), None);
        assert!(!table.remove(0));
        assert!(!table.remove(999_999));

        let a = table.insert(10);
        let b = table.insert(20);
        assert_ne!(a, 0);
        assert_ne!(b, 0);
        assert_ne!(a, b);

        assert_eq!(
            table.with(a, |v| {
                *v += 5;
                *v
            }),
            Some(15)
        );
        assert_eq!(table.with(b, |v| *v), Some(20));

        assert!(table.remove(a));
        assert!(!table.remove(a), "second remove is a no-op");
        assert_eq!(table.with(a, |v| *v), None);
        assert_eq!(table.with(b, |v| *v), Some(20));
        assert!(table.remove(b));
    }

    #[test]
    fn table_lock_is_not_held_while_closure_runs() {
        let table: HandleTable<u32> = HandleTable::new();
        let a = table.insert(1);
        let b = table.insert(2);
        let sum = table.with(a, |va| {
            let vb =
                table.with(b, |vb| *vb).expect("second handle reachable while first is locked");
            *va + vb
        });
        assert_eq!(sum, Some(3));
        assert!(table.remove(a));
        assert!(table.remove(b));
    }

    #[test]
    fn recovers_from_poisoned_entry_mutex() {
        let table: HandleTable<u32> = HandleTable::new();
        let id = table.insert(7);
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            table.with(id, |v| {
                *v = 42;
                panic!("simulated panic while holding handle");
            });
        }));
        assert_eq!(table.with(id, |v| *v), Some(42));
        assert!(table.remove(id));
    }
}
