package com.vayunmathur.everysync.core.network

import java.io.File
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle
import java.nio.file.Files
import java.nio.file.Path

/**
 * JDK Panama Foreign Function & Memory (FFM) binding to the `e2ee_pqc` C ABI
 * (`c_bridge.rs`) — the same Rust core (`lib.rs`: ML-KEM-768 + ML-DSA-65)
 * that Android reaches via JNI.
 *
 * C ABI rules (see `c_bridge.rs` header): every buffer-returning fn writes
 * `*mut u8 + size_t len` into caller out-params and returns 1 on success / 0
 * on failure (`dsa_verify` returns 1 valid / 0 invalid / -1 parse error).
 * `size_t` is 64-bit on all 64-bit desktop hosts, bound via [SIZE_T]
 * ([ValueLayout.JAVA_LONG]). Every returned Rust buffer is freed via
 * `pqc_free`; private keys and shared secrets are additionally wiped via
 * `pqc_secure_zero` before freeing, and sensitive confined input buffers are
 * zeroed before closing their arena.
 *
 * `c_bridge.rs` rejects null input pointers even when `len == 0`, and Rust
 * `slice::from_raw_parts` requires a non-null aligned pointer for `len == 0`,
 * so empty [ByteArray] inputs pass a 1-byte confined segment with `len = 0L`.
 *
 * Library resolution: `pqc.library.path` sysprop -> `java.library.path` ->
 * system loader via [SymbolLookup.libraryLookup]. Gradle sets
 * `-Dpqc.library.path` (and `-Djava.library.path`) to the host shared library
 * built by `installHostPqcLib`.
 */
class PqcPanamaLib private constructor(
    private val lookup: SymbolLookup,
) {
    private val linker: Linker = Linker.nativeLinker()

    private val kemKeygenHandle: MethodHandle = bind(
        "pqc_kem_keygen",
        FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        ),
    )

    private val kemEncapsHandle: MethodHandle = bind(
        "pqc_kem_encaps",
        FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            SIZE_T,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        ),
    )

    private val kemDecapsHandle: MethodHandle = bind(
        "pqc_kem_decaps",
        FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            SIZE_T,
            ValueLayout.ADDRESS,
            SIZE_T,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        ),
    )

    private val dsaKeygenHandle: MethodHandle = bind(
        "pqc_dsa_keygen",
        FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        ),
    )

    private val dsaSignHandle: MethodHandle = bind(
        "pqc_dsa_sign",
        FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            SIZE_T,
            ValueLayout.ADDRESS,
            SIZE_T,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        ),
    )

    private val dsaVerifyHandle: MethodHandle = bind(
        "pqc_dsa_verify",
        FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            SIZE_T,
            ValueLayout.ADDRESS,
            SIZE_T,
            ValueLayout.ADDRESS,
            SIZE_T,
        ),
    )

    private val bundleBuildHandle: MethodHandle = bind(
        "pqc_bundle_build",
        FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            SIZE_T,
            ValueLayout.ADDRESS,
            SIZE_T,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        ),
    )

    private val bundleSplitHandle: MethodHandle = bind(
        "pqc_bundle_split",
        FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            SIZE_T,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        ),
    )

    private val freeHandle: MethodHandle = bind(
        "pqc_free",
        FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, SIZE_T),
    )

    private val secureZeroHandle: MethodHandle = bind(
        "pqc_secure_zero",
        FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, SIZE_T),
    )

    /** Generates an ML-KEM-768 keypair `(publicDer, privateDer)`. */
    fun kemKeygen(): Pair<ByteArray, ByteArray> = Arena.ofConfined().use { arena ->
        val pubOut = arena.allocate(ValueLayout.ADDRESS)
        val pubLen = arena.allocate(SIZE_T)
        val privOut = arena.allocate(ValueLayout.ADDRESS)
        val privLen = arena.allocate(SIZE_T)
        val rc = kemKeygenHandle.invokeExact(pubOut, pubLen, privOut, privLen) as Int
        check(rc == 1) { "ML-KEM keygen failed" }
        takePair(
            first = readOut(pubOut, pubLen, sensitive = false),
            second = readOut(privOut, privLen, sensitive = true),
        )
    }

    /** Encapsulates to an ML-KEM-768 public DER, returning `(ciphertext, sharedSecret)`. */
    fun kemEncaps(kemPub: ByteArray): Pair<ByteArray, ByteArray> = Arena.ofConfined().use { arena ->
        val pubSeg = allocateInput(arena, kemPub)
        val ctOut = arena.allocate(ValueLayout.ADDRESS)
        val ctLen = arena.allocate(SIZE_T)
        val ssOut = arena.allocate(ValueLayout.ADDRESS)
        val ssLen = arena.allocate(SIZE_T)
        val rc = kemEncapsHandle.invokeExact(
            pubSeg,
            kemPub.size.toLong(),
            ctOut,
            ctLen,
            ssOut,
            ssLen,
        ) as Int
        check(rc == 1) { "ML-KEM encaps failed" }
        takePair(
            first = readOut(ctOut, ctLen, sensitive = false),
            second = readOut(ssOut, ssLen, sensitive = true),
        )
    }

    /** Decapsulates an ML-KEM-768 ciphertext using `kemPriv`, returning the 32-byte shared secret. */
    fun kemDecaps(kemPriv: ByteArray, ct: ByteArray): ByteArray = Arena.ofConfined().use { arena ->
        val privSeg = allocateInput(arena, kemPriv)
        try {
            val ctSeg = allocateInput(arena, ct)
            val ssOut = arena.allocate(ValueLayout.ADDRESS)
            val ssLen = arena.allocate(SIZE_T)
            val rc = kemDecapsHandle.invokeExact(
                privSeg,
                kemPriv.size.toLong(),
                ctSeg,
                ct.size.toLong(),
                ssOut,
                ssLen,
            ) as Int
            check(rc == 1) { "ML-KEM decaps failed" }
            takeOne(ssOut, ssLen, sensitive = true)
        } finally {
            zeroInput(privSeg, kemPriv.size.toLong())
        }
    }

    /** Generates an ML-DSA-65 keypair `(publicDer, privateDer)`. */
    fun dsaKeygen(): Pair<ByteArray, ByteArray> = Arena.ofConfined().use { arena ->
        val pubOut = arena.allocate(ValueLayout.ADDRESS)
        val pubLen = arena.allocate(SIZE_T)
        val privOut = arena.allocate(ValueLayout.ADDRESS)
        val privLen = arena.allocate(SIZE_T)
        val rc = dsaKeygenHandle.invokeExact(pubOut, pubLen, privOut, privLen) as Int
        check(rc == 1) { "ML-DSA keygen failed" }
        takePair(
            first = readOut(pubOut, pubLen, sensitive = false),
            second = readOut(privOut, privLen, sensitive = true),
        )
    }

    /** Signs `msg` with an ML-DSA-65 private DER. */
    fun dsaSign(dsaPriv: ByteArray, msg: ByteArray): ByteArray = Arena.ofConfined().use { arena ->
        val privSeg = allocateInput(arena, dsaPriv)
        try {
            val msgSeg = allocateInput(arena, msg)
            val sigOut = arena.allocate(ValueLayout.ADDRESS)
            val sigLen = arena.allocate(SIZE_T)
            val rc = dsaSignHandle.invokeExact(
                privSeg,
                dsaPriv.size.toLong(),
                msgSeg,
                msg.size.toLong(),
                sigOut,
                sigLen,
            ) as Int
            check(rc == 1) { "ML-DSA sign failed" }
            takeOne(sigOut, sigLen, sensitive = false)
        } finally {
            zeroInput(privSeg, dsaPriv.size.toLong())
        }
    }

    /** Verifies `sig` over `msg` using `dsaPub`. Returns 1 valid, 0 invalid, -1 parse error. */
    fun dsaVerify(dsaPub: ByteArray, msg: ByteArray, sig: ByteArray): Int = Arena.ofConfined().use { arena ->
        val pubSeg = allocateInput(arena, dsaPub)
        val msgSeg = allocateInput(arena, msg)
        val sigSeg = allocateInput(arena, sig)
        dsaVerifyHandle.invokeExact(
            pubSeg,
            dsaPub.size.toLong(),
            msgSeg,
            msg.size.toLong(),
            sigSeg,
            sig.size.toLong(),
        ) as Int
    }

    /** Builds a length-prefixed public PQC bundle from `kemPub` and `dsaPub` via `pqc_bundle_build`. */
    fun bundleBuild(kemPub: ByteArray, dsaPub: ByteArray): ByteArray = Arena.ofConfined().use { arena ->
        val kemSeg = allocateInput(arena, kemPub)
        val dsaSeg = allocateInput(arena, dsaPub)
        val out = arena.allocate(ValueLayout.ADDRESS)
        val outLen = arena.allocate(SIZE_T)
        val rc = bundleBuildHandle.invokeExact(
            kemSeg,
            kemPub.size.toLong(),
            dsaSeg,
            dsaPub.size.toLong(),
            out,
            outLen,
        ) as Int
        check(rc == 1) { "PQC bundle build failed" }
        takeOne(out, outLen, sensitive = false)
    }

    /** Splits a public PQC bundle via `pqc_bundle_split`, returning `null` if malformed. */
    fun bundleSplit(bundle: ByteArray): Pair<ByteArray, ByteArray>? = Arena.ofConfined().use { arena ->
        val bundleSeg = allocateInput(arena, bundle)
        val kemOut = arena.allocate(ValueLayout.ADDRESS)
        val kemLen = arena.allocate(SIZE_T)
        val dsaOut = arena.allocate(ValueLayout.ADDRESS)
        val dsaLen = arena.allocate(SIZE_T)
        val rc = bundleSplitHandle.invokeExact(
            bundleSeg,
            bundle.size.toLong(),
            kemOut,
            kemLen,
            dsaOut,
            dsaLen,
        ) as Int
        if (rc != 1) return null
        takePair(
            first = readOut(kemOut, kemLen, sensitive = false),
            second = readOut(dsaOut, dsaLen, sensitive = false),
        )
    }

    private fun pqcFree(ptr: MemorySegment, len: Long) {
        if (ptr == MemorySegment.NULL) return
        freeHandle.invokeExact(ptr, len)
    }

    private fun pqcSecureZero(ptr: MemorySegment, len: Long) {
        if (ptr == MemorySegment.NULL || len <= 0L) return
        secureZeroHandle.invokeExact(ptr, len)
    }

    private fun bind(name: String, descriptor: FunctionDescriptor): MethodHandle {
        val symbol = lookup.find(name).orElseThrow {
            UnsatisfiedLinkError("Missing symbol '$name' in native library '$LIB_NAME'")
        }
        return linker.downcallHandle(symbol, descriptor)
    }

    private fun allocateInput(arena: Arena, bytes: ByteArray): MemorySegment {
        if (bytes.isEmpty()) {
            return arena.allocate(1L)
        }
        val seg = arena.allocate(bytes.size.toLong())
        MemorySegment.copy(bytes, 0, seg, ValueLayout.JAVA_BYTE, 0L, bytes.size)
        return seg
    }

    private fun zeroInput(seg: MemorySegment, len: Long) {
        if (len > 0L) {
            pqcSecureZero(seg, len)
        } else {
            seg.fill(0)
        }
    }

    private fun readOut(ptrOut: MemorySegment, lenOut: MemorySegment, sensitive: Boolean): NativeBuf =
        NativeBuf(
            ptr = ptrOut.get(ValueLayout.ADDRESS, 0L),
            len = lenOut.get(SIZE_T, 0L),
            sensitive = sensitive,
        )

    private fun copyNative(buf: NativeBuf): ByteArray {
        check(buf.ptr != MemorySegment.NULL) { "native returned null buffer" }
        check(buf.len in 0L..Int.MAX_VALUE.toLong()) { "native returned invalid length: ${buf.len}" }
        return if (buf.len == 0L) {
            ByteArray(0)
        } else {
            buf.ptr.reinterpret(buf.len).toArray(ValueLayout.JAVA_BYTE)
        }
    }

    private fun releaseNative(buf: NativeBuf) {
        if (buf.ptr == MemorySegment.NULL) return
        try {
            if (buf.sensitive && buf.len > 0L) {
                pqcSecureZero(buf.ptr, buf.len)
            }
        } finally {
            pqcFree(buf.ptr, buf.len)
        }
    }

    private fun takeOne(ptrOut: MemorySegment, lenOut: MemorySegment, sensitive: Boolean): ByteArray {
        val buf = readOut(ptrOut, lenOut, sensitive)
        return try {
            copyNative(buf)
        } finally {
            releaseNative(buf)
        }
    }

    private fun takePair(first: NativeBuf, second: NativeBuf): Pair<ByteArray, ByteArray> =
        try {
            val a = try {
                copyNative(first)
            } finally {
                releaseNative(first)
            }
            val b = copyNative(second)
            a to b
        } finally {
            releaseNative(second)
        }

    private data class NativeBuf(
        val ptr: MemorySegment,
        val len: Long,
        val sensitive: Boolean,
    )

    /** Factory and library-resolution helpers for [PqcPanamaLib]. */
    companion object {
        private const val LIB_NAME = "e2ee_pqc"
        private const val PQC_LIBRARY_PATH_PROP = "pqc.library.path"
        private const val JAVA_LIBRARY_PATH_PROP = "java.library.path"
        private val SIZE_T: ValueLayout.OfLong = ValueLayout.JAVA_LONG

        /** Loads `e2ee_pqc` (`.so`/`.dylib`/`.dll`); throws [UnsatisfiedLinkError] when absent. */
        fun load(): PqcPanamaLib {
            val mappedName = System.mapLibraryName(LIB_NAME)
            val searched = mutableListOf<String>()
            var lastError: Throwable? = null

            val pqcCandidates = candidatePaths(
                System.getProperty(PQC_LIBRARY_PATH_PROP),
                mappedName,
                allowDirectFile = true,
            )
            val javaCandidates = candidatePaths(
                System.getProperty(JAVA_LIBRARY_PATH_PROP),
                mappedName,
                allowDirectFile = false,
            )

            for (candidate in pqcCandidates + javaCandidates) {
                searched += candidate.toString()
                if (!Files.isRegularFile(candidate)) continue
                val loaded = tryLookupPath(candidate.toAbsolutePath()) { lastError = it }
                if (loaded != null) return PqcPanamaLib(loaded)
            }

            searched += "system:$mappedName"
            val fallback = tryLookupName(mappedName) { lastError = it }
            if (fallback != null) return PqcPanamaLib(fallback)

            val err = UnsatisfiedLinkError(
                "Unable to load native library '$mappedName'. Searched: ${searched.joinToString(", ")}",
            )
            lastError?.let { err.initCause(it) }
            throw err
        }

        private fun candidatePaths(
            propValue: String?,
            mappedName: String,
            allowDirectFile: Boolean,
        ): List<Path> {
            if (propValue.isNullOrBlank()) return emptyList()
            return propValue.split(File.pathSeparatorChar)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { raw ->
                    val path = Path.of(raw)
                    if (allowDirectFile && Files.isRegularFile(path)) path else path.resolve(mappedName)
                }
        }

        private fun tryLookupPath(path: Path, onError: (Throwable) -> Unit): SymbolLookup? =
            try {
                SymbolLookup.libraryLookup(path, Arena.global())
            } catch (e: IllegalArgumentException) {
                onError(e)
                null
            } catch (e: UnsatisfiedLinkError) {
                onError(e)
                null
            }

        private fun tryLookupName(name: String, onError: (Throwable) -> Unit): SymbolLookup? =
            try {
                SymbolLookup.libraryLookup(name, Arena.global())
            } catch (e: IllegalArgumentException) {
                onError(e)
                null
            } catch (e: UnsatisfiedLinkError) {
                onError(e)
                null
            }
    }
}
