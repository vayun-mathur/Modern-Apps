//! Insertion-order-preserving map implemented in 100% safe Rust.

use std::borrow::Borrow;
use std::collections::HashMap;
use std::hash::Hash;

/// Insertion-order-preserving map backed by a dense `Vec` and a `HashMap` key index.
///
/// Overwriting an existing key replaces its value in place without changing its position.
/// Removing a key via [`OrderedMap::shift_remove`] preserves the relative order of all remaining
/// entries, matching JavaScript own-property enumeration semantics.
#[derive(Debug, Clone)]
pub struct OrderedMap<K, V> {
    entries: Vec<(K, V)>,
    index: HashMap<K, usize>,
}

impl<K, V> Default for OrderedMap<K, V> {
    fn default() -> Self {
        Self::new()
    }
}

impl<K, V> OrderedMap<K, V> {
    /// Creates an empty `OrderedMap`.
    pub fn new() -> Self {
        Self { entries: Vec::new(), index: HashMap::new() }
    }

    /// Returns the number of key-value pairs in the map.
    pub fn len(&self) -> usize {
        self.entries.len()
    }

    /// Returns `true` if the map contains no entries.
    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    /// Returns an iterator over all keys in insertion order.
    pub fn keys(&self) -> impl Iterator<Item = &K> {
        self.entries.iter().map(|(k, _)| k)
    }

    /// Returns an iterator over all `(&K, &V)` pairs in insertion order.
    pub fn iter(&self) -> impl Iterator<Item = (&K, &V)> {
        self.entries.iter().map(|(k, v)| (k, v))
    }

    /// Drains and returns all values in insertion order, leaving the map empty.
    pub fn take_values(&mut self) -> Vec<V> {
        self.index.clear();
        self.entries.drain(..).map(|(_, v)| v).collect()
    }
}

impl<K: Eq + Hash, V> OrderedMap<K, V> {
    /// Returns `true` if the map contains a value for the specified `key`.
    pub fn contains_key<Q>(&self, key: &Q) -> bool
    where
        K: Borrow<Q>,
        Q: Hash + Eq + ?Sized,
    {
        self.index.contains_key(key)
    }

    /// Returns a shared reference to the value corresponding to `key`.
    pub fn get<Q>(&self, key: &Q) -> Option<&V>
    where
        K: Borrow<Q>,
        Q: Hash + Eq + ?Sized,
    {
        self.index.get(key).and_then(|&idx| self.entries.get(idx)).map(|(_, v)| v)
    }

    /// Returns a mutable reference to the value corresponding to `key`.
    pub fn get_mut<Q>(&mut self, key: &Q) -> Option<&mut V>
    where
        K: Borrow<Q>,
        Q: Hash + Eq + ?Sized,
    {
        self.index.get(key).copied().and_then(|idx| self.entries.get_mut(idx)).map(|(_, v)| v)
    }

    /// Removes `key` from the map and returns its value while preserving insertion order of
    /// all remaining entries.
    pub fn shift_remove<Q>(&mut self, key: &Q) -> Option<V>
    where
        K: Borrow<Q>,
        Q: Hash + Eq + ?Sized,
    {
        let idx = self.index.remove(key)?;
        if idx >= self.entries.len() {
            return None;
        }
        let (_, removed) = self.entries.remove(idx);
        for pos in self.index.values_mut() {
            if *pos > idx {
                *pos -= 1;
            }
        }
        Some(removed)
    }
}

impl<K: Eq + Hash + Clone, V> OrderedMap<K, V> {
    /// Inserts a key-value pair into the map.
    ///
    /// If `key` is already present, its value is replaced in place (preserving insertion order)
    /// and the previous value is returned. Otherwise the pair is appended at the end and `None`
    /// is returned.
    pub fn insert(&mut self, key: K, value: V) -> Option<V> {
        if let Some(&idx) = self.index.get(&key) {
            if let Some((_, existing)) = self.entries.get_mut(idx) {
                return Some(std::mem::replace(existing, value));
            }
        }
        let idx = self.entries.len();
        let _ = self.index.insert(key.clone(), idx);
        self.entries.push((key, value));
        None
    }
}

#[cfg(test)]
mod tests {
    use super::OrderedMap;

    #[test]
    fn empty_and_default() {
        let map: OrderedMap<String, i32> = OrderedMap::default();
        assert!(map.is_empty());
        assert_eq!(map.len(), 0);
        assert!(!map.contains_key("a"));
        assert_eq!(map.get("a"), None);
    }

    #[test]
    fn insertion_order_and_in_place_overwrite() {
        let mut map = OrderedMap::new();
        assert_eq!(map.insert("b".to_string(), 1), None);
        assert_eq!(map.insert("a".to_string(), 2), None);
        assert_eq!(map.insert("c".to_string(), 3), None);
        assert_eq!(map.insert("a".to_string(), 20), Some(2));

        let keys: Vec<&str> = map.keys().map(String::as_str).collect();
        assert_eq!(keys, vec!["b", "a", "c"]);

        let pairs: Vec<(&str, i32)> = map.iter().map(|(k, &v)| (k.as_str(), v)).collect();
        assert_eq!(pairs, vec![("b", 1), ("a", 20), ("c", 3)]);
        assert_eq!(map.len(), 3);
        assert!(!map.is_empty());
        assert_eq!(map.get("a"), Some(&20));

        if let Some(slot) = map.get_mut("c") {
            *slot = 30;
        }
        assert_eq!(map.get("c"), Some(&30));
    }

    #[test]
    fn shift_remove_preserves_order_and_reindexes() {
        let mut map = OrderedMap::new();
        for (k, v) in [("k0", 0), ("k1", 1), ("k2", 2), ("k3", 3), ("k4", 4)] {
            let _ = map.insert(k.to_string(), v);
        }

        // Remove middle element.
        assert_eq!(map.shift_remove("k2"), Some(2));
        assert_eq!(map.shift_remove("k2"), None);
        assert!(!map.contains_key("k2"));
        assert_eq!(map.get("k3"), Some(&3));
        assert_eq!(map.get("k4"), Some(&4));

        // Remove first and last elements.
        assert_eq!(map.shift_remove("k0"), Some(0));
        assert_eq!(map.shift_remove("k4"), Some(4));

        let keys: Vec<&str> = map.keys().map(String::as_str).collect();
        assert_eq!(keys, vec!["k1", "k3"]);
        assert_eq!(map.len(), 2);

        // Re-inserting a removed key appends it at the end.
        assert_eq!(map.insert("k0".to_string(), 100), None);
        let pairs: Vec<(&str, i32)> = map.iter().map(|(k, &v)| (k.as_str(), v)).collect();
        assert_eq!(pairs, vec![("k1", 1), ("k3", 3), ("k0", 100)]);
    }

    #[test]
    fn clone_is_independent() {
        let mut a = OrderedMap::new();
        let _ = a.insert("x".to_string(), 10);
        let mut b = a.clone();
        let _ = b.insert("x".to_string(), 99);
        let _ = b.insert("y".to_string(), 20);

        assert_eq!(a.len(), 1);
        assert_eq!(a.get("x"), Some(&10));
        assert_eq!(b.len(), 2);
        assert_eq!(b.get("x"), Some(&99));
        assert_eq!(b.get("y"), Some(&20));
    }
}
