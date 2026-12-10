package com.vayunmathur.office.domain

import com.vayunmathur.office.util.OfficeNative
/**
 * Thin handle wrapper over the native `office_engine` document-tree CRDT.
 *
 * The CRDT algorithm (hierarchical tree over flat-ODF XML, RGA text merge, LWW
 * attributes) lives in the Rust crate; this class only owns a native handle and
 * forwards calls. The native serialization is byte-identical to the previous
 * Kotlin serializer, so the signed collaboration wire format is unchanged.
 *
 * Call [close] to release the native handle when the CRDT is no longer needed.
 */
class DocumentTreeCrdt(device: String) {
    private var handle: Long = if (OfficeNative.isAvailable) OfficeNative.crdtNew(device) else 0L

    fun loadState(json: String) {
        if (handle != 0L) OfficeNative.crdtLoadState(handle, json)
    }

    fun serialize(): String = if (handle != 0L) OfficeNative.crdtSerialize(handle) else ""

    /** Merge a batch of remote ops (a JSON array of Node). */
    fun applyJson(opsJson: String) {
        if (handle != 0L) OfficeNative.crdtApply(handle, opsJson)
    }

    /** Reconcile toward [xml]; returns produced ops as a JSON array (or "[]"). */
    fun updateJson(xml: String): String = if (handle != 0L) OfficeNative.crdtUpdate(handle, xml) else "[]"

    fun render(): String = if (handle != 0L) OfficeNative.crdtRender(handle) else ""

    /** JSON array of the current state's nodes (for re-baseline snapshots). */
    fun toStateNodesJson(): String = if (handle != 0L) OfficeNative.crdtToStateNodesJson(handle) else "[]"

    fun close() {
        val h = handle
        handle = 0L
        if (h != 0L) OfficeNative.crdtFree(h)
    }
}
