package com.vayunmathur.library.seccomp

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Capability flags and profile identifiers mirroring `library/seccomp/src/main/rust/src/policy.rs`.
 */
object SeccompPolicy {
    /** Standard Android application profile with capability-scoped `socket()` and namespace-blocked `clone()`. */
    const val PROFILE_APP: Int = 0

    /**
     * Ultra-tight worker profile: no `socket`/`openat`/`execve`/`clone`, Binder-only `ioctl`,
     * and W^X `mmap`/`mprotect`.
     */
    const val PROFILE_ISOLATED_WORKER: Int = 1

    /** Offline app baseline: `socket()` permits `AF_UNIX` only. */
    const val FLAG_OFFLINE: Int = 0

    /** Permit `AF_INET`, `AF_INET6`, and `AF_NETLINK` sockets (for apps declaring `INTERNET`). */
    const val FLAG_ALLOW_NET: Int = 1 shl 0

    /** Permit `AF_BLUETOOTH` sockets (for apps declaring any Bluetooth permission). */
    const val FLAG_ALLOW_BLUETOOTH: Int = 1 shl 1

    /** Permit `AF_NETLINK` sockets without granting `AF_INET`/`AF_INET6`. */
    const val FLAG_ALLOW_NETLINK: Int = 1 shl 2

    /** Terminate with `SECCOMP_RET_KILL_PROCESS` instead of `SECCOMP_RET_TRAP` on syscall violation. */
    const val FLAG_KILL_ON_VIOLATION: Int = 1 shl 3

    /** Permit `mlock`/`munlock` (merged automatically from `:library:room` for SQLCipher key pinning). */
    const val FLAG_ALLOW_MLOCK: Int = 1 shl 4

    /** Manifest `<meta-data>` boolean key authorizing [FLAG_ALLOW_MLOCK]. */
    const val META_ALLOW_MLOCK: String = "com.vayunmathur.seccomp.ALLOW_MLOCK"

    private const val PERM_INTERNET = "android.permission.INTERNET"

    private val BLUETOOTH_PERMISSIONS: Set<String> =
        setOf(
            "android.permission.BLUETOOTH",
            "android.permission.BLUETOOTH_ADMIN",
            "android.permission.BLUETOOTH_ADVERTISE",
            "android.permission.BLUETOOTH_CONNECT",
            "android.permission.BLUETOOTH_SCAN",
        )

    /**
     * Derive the narrowest [SeccompPolicy] flag mask from an app's manifest `requestedPermissions`
     * and optional `<meta-data>` capabilities.
     *
     * Offline apps receive [FLAG_OFFLINE] (`AF_UNIX` only, trimmed socket surface). Apps with
     * `INTERNET` gain [FLAG_ALLOW_NET]; apps with any Bluetooth permission gain
     * [FLAG_ALLOW_BLUETOOTH]; apps carrying `:library:room`'s [META_ALLOW_MLOCK] metadata gain
     * [FLAG_ALLOW_MLOCK].
     */
    fun fromPermissions(
        requestedPermissions: Collection<String>,
        allowMlock: Boolean = false,
    ): Int {
        var flags = FLAG_OFFLINE
        for (perm in requestedPermissions) {
            if (perm == PERM_INTERNET) {
                flags = flags or FLAG_ALLOW_NET
            } else if (perm in BLUETOOTH_PERMISSIONS) {
                flags = flags or FLAG_ALLOW_BLUETOOTH
            }
        }
        if (allowMlock) {
            flags = flags or FLAG_ALLOW_MLOCK
        }
        return flags
    }

    /**
     * Inspect the hosting app's own merged manifest permissions and application `<meta-data>` via
     * [PackageManager] and compute its capability bitmask. Fails closed to [FLAG_OFFLINE] if
     * package metadata is unavailable.
     */
    fun resolveForPackage(context: Context): Int =
        runCatching {
            val pm = context.packageManager
            val pkgName = context.packageName
            val queryFlags = PackageManager.GET_PERMISSIONS or PackageManager.GET_META_DATA
            val info =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        pkgName,
                        PackageManager.PackageInfoFlags.of(queryFlags.toLong()),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkgName, queryFlags)
                }
            val perms = info.requestedPermissions?.asList().orEmpty()
            val allowMlock = info.applicationInfo?.metaData?.getBoolean(META_ALLOW_MLOCK, false) == true
            fromPermissions(perms, allowMlock = allowMlock)
        }.getOrDefault(FLAG_OFFLINE)

    /** Human-readable summary of a policy bitmask for diagnostics and rageshake reports. */
    fun describeFlags(flags: Int): String {
        val parts =
            buildList {
                add("unix")
                if (flags and FLAG_ALLOW_NET != 0) add("net")
                if (flags and FLAG_ALLOW_NETLINK != 0 && flags and FLAG_ALLOW_NET == 0) add("netlink")
                if (flags and FLAG_ALLOW_BLUETOOTH != 0) add("bluetooth")
                if (flags and FLAG_ALLOW_MLOCK != 0) add("mlock")
                if (flags and FLAG_KILL_ON_VIOLATION != 0) add("kill") else add("trap")
            }
        return parts.joinToString(",")
    }
}
