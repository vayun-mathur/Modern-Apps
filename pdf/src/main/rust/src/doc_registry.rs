//! Bounded-size insertion-ordered document map backing the global LRU registry.
//!
//! Uses a small 100%-safe `Vec`-backed wrapper (the registry holds at most 8
//! documents in production and 256 in tests).

use lopdf::Document;

#[derive(Default)]
pub(crate) struct DocRegistry {
    entries: Vec<(i64, Document)>,
}

impl DocRegistry {
    pub(crate) fn new() -> Self {
        Self { entries: Vec::new() }
    }

    pub(crate) fn len(&self) -> usize {
        self.entries.len()
    }

    #[cfg_attr(not(test), allow(dead_code))]
    pub(crate) fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    pub(crate) fn get(&self, key: &i64) -> Option<&Document> {
        self.entries.iter().find_map(|(k, d)| (k == key).then_some(d))
    }

    pub(crate) fn get_mut(&mut self, key: &i64) -> Option<&mut Document> {
        self.entries.iter_mut().find_map(|(k, d)| (k == key).then_some(d))
    }

    #[cfg_attr(not(test), allow(dead_code))]
    pub(crate) fn contains_key(&self, key: &i64) -> bool {
        self.entries.iter().any(|(k, _)| k == key)
    }

    /// Insert `(key, doc)`. If `key` already exists, replace its document in-place
    /// while preserving its position in the LRU order and return the old document;
    /// otherwise append at the end (most recently used) and return `None`.
    pub(crate) fn insert(&mut self, key: i64, doc: Document) -> Option<Document> {
        if let Some((_, existing)) = self.entries.iter_mut().find(|(k, _)| *k == key) {
            Some(std::mem::replace(existing, doc))
        } else {
            self.entries.push((key, doc));
            None
        }
    }

    pub(crate) fn get_index_of(&self, key: &i64) -> Option<usize> {
        self.entries.iter().position(|(k, _)| k == key)
    }

    /// Move the entry at `from` to index `to`, shifting intermediate entries while
    /// preserving their relative order. Out-of-bounds indices are ignored safely.
    pub(crate) fn move_index(&mut self, from: usize, to: usize) {
        let len = self.entries.len();
        if from >= len || to >= len || from == to {
            return;
        }
        let entry = self.entries.remove(from);
        self.entries.insert(to, entry);
    }

    pub(crate) fn shift_remove(&mut self, key: &i64) -> Option<Document> {
        let idx = self.get_index_of(key)?;
        Some(self.entries.remove(idx).1)
    }

    pub(crate) fn shift_remove_index(&mut self, index: usize) -> Option<(i64, Document)> {
        if index < self.entries.len() {
            Some(self.entries.remove(index))
        } else {
            None
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn doc_tagged(ver: &str) -> Document {
        Document::with_version(ver)
    }

    #[test]
    fn insert_lookup_and_in_place_overwrite_preserve_order() {
        let mut reg = DocRegistry::new();
        assert!(reg.is_empty());
        assert_eq!(reg.len(), 0);
        assert!(!reg.contains_key(&1));
        assert!(reg.get(&1).is_none());
        assert!(reg.get_mut(&1).is_none());
        assert_eq!(reg.get_index_of(&1), None);

        assert!(reg.insert(10, doc_tagged("1.0")).is_none());
        assert!(reg.insert(20, doc_tagged("1.1")).is_none());
        assert!(reg.insert(30, doc_tagged("1.2")).is_none());
        assert!(!reg.is_empty());
        assert_eq!(reg.len(), 3);
        assert!(reg.contains_key(&20));
        assert_eq!(reg.get_index_of(&10), Some(0));
        assert_eq!(reg.get_index_of(&20), Some(1));
        assert_eq!(reg.get_index_of(&30), Some(2));

        // Overwriting an existing key keeps its index and returns the old document.
        let prev = reg.insert(20, doc_tagged("2.0")).expect("old doc returned");
        assert_eq!(prev.version, "1.1");
        assert_eq!(reg.len(), 3);
        assert_eq!(reg.get_index_of(&10), Some(0));
        assert_eq!(reg.get_index_of(&20), Some(1));
        assert_eq!(reg.get_index_of(&30), Some(2));
        assert_eq!(reg.get(&20).expect("present").version, "2.0");

        // get_mut mutates in place.
        reg.get_mut(&30).expect("present").version = "1.7".to_string();
        assert_eq!(reg.get(&30).expect("present").version, "1.7");
    }

    #[test]
    fn move_index_and_lru_eviction_order() {
        let mut reg = DocRegistry::new();
        reg.insert(1, doc_tagged("1.1"));
        reg.insert(2, doc_tagged("1.2"));
        reg.insert(3, doc_tagged("1.3"));
        reg.insert(4, doc_tagged("1.4"));

        // Touch oldest (index 0 -> end): order becomes [2, 3, 4, 1].
        let last = reg.len() - 1;
        reg.move_index(0, last);
        assert_eq!(reg.get_index_of(&2), Some(0));
        assert_eq!(reg.get_index_of(&3), Some(1));
        assert_eq!(reg.get_index_of(&4), Some(2));
        assert_eq!(reg.get_index_of(&1), Some(3));

        // Move backwards (index 3 -> index 1): order becomes [2, 1, 3, 4].
        reg.move_index(3, 1);
        assert_eq!(reg.get_index_of(&2), Some(0));
        assert_eq!(reg.get_index_of(&1), Some(1));
        assert_eq!(reg.get_index_of(&3), Some(2));
        assert_eq!(reg.get_index_of(&4), Some(3));

        // No-op and out-of-bounds calls do not panic or reorder.
        reg.move_index(1, 1);
        reg.move_index(0, 99);
        reg.move_index(99, 0);
        assert_eq!(reg.get_index_of(&2), Some(0));
        assert_eq!(reg.get_index_of(&4), Some(3));

        // Evict LRU at index 0: key 2 is evicted; order becomes [1, 3, 4].
        let (evicted_key, evicted_doc) = reg.shift_remove_index(0).expect("evicted");
        assert_eq!(evicted_key, 2);
        assert_eq!(evicted_doc.version, "1.2");
        assert!(!reg.contains_key(&2));
        assert_eq!(reg.len(), 3);
        assert_eq!(reg.get_index_of(&1), Some(0));
        assert_eq!(reg.get_index_of(&3), Some(1));
        assert_eq!(reg.get_index_of(&4), Some(2));
        assert!(reg.shift_remove_index(3).is_none());
    }

    #[test]
    fn shift_remove_preserves_remaining_order() {
        let mut reg = DocRegistry::new();
        reg.insert(10, doc_tagged("1.0"));
        reg.insert(20, doc_tagged("1.1"));
        reg.insert(30, doc_tagged("1.2"));

        assert!(reg.shift_remove(&999).is_none());
        let removed = reg.shift_remove(&20).expect("removed");
        assert_eq!(removed.version, "1.1");
        assert_eq!(reg.len(), 2);
        assert_eq!(reg.get_index_of(&10), Some(0));
        assert_eq!(reg.get_index_of(&30), Some(1));
        assert!(!reg.contains_key(&20));

        assert!(reg.shift_remove(&10).is_some());
        assert!(reg.shift_remove(&30).is_some());
        assert!(reg.is_empty());
        assert!(reg.shift_remove_index(0).is_none());
    }
}
