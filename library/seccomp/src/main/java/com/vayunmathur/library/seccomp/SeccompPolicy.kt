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

    /** Permit `TUN*` (`0x54C8..=0x54E5`) ioctls (for apps declaring a `BIND_VPN_SERVICE` service). */
    const val FLAG_ALLOW_VPN: Int = 1 shl 4

    /** Permit `USBDEVFS` (`'U'`, `0x55`) ioctls (for apps declaring USB host/accessory features or `MANAGE_USB`). */
    const val FLAG_ALLOW_USB: Int = 1 shl 5

    /** Permit V4L2 `VIDIOC_*` (`'V'`, `0x56`) ioctls (for apps declaring `CAMERA`). */
    const val FLAG_ALLOW_CAMERA: Int = 1 shl 6

    /**
     * Permit Landlock access to shared storage (`/storage`, `/sdcard`, `/mnt`) for apps declaring
     * external-storage / media permissions or [META_ALLOW_SHARED_STORAGE].
     */
    const val FLAG_ALLOW_SHARED_STORAGE: Int = 1 shl 7

    /** Manifest `<meta-data>` boolean key authorizing [FLAG_ALLOW_VPN]. */
    const val META_ALLOW_VPN: String = "com.vayunmathur.seccomp.ALLOW_VPN"

    /** Manifest `<meta-data>` boolean key authorizing [FLAG_ALLOW_USB]. */
    const val META_ALLOW_USB: String = "com.vayunmathur.seccomp.ALLOW_USB"

    /** Manifest `<meta-data>` boolean key authorizing [FLAG_ALLOW_SHARED_STORAGE]. */
    const val META_ALLOW_SHARED_STORAGE: String = "com.vayunmathur.seccomp.ALLOW_SHARED_STORAGE"

    private const val PERM_INTERNET = "android.permission.INTERNET"
    private const val PERM_CAMERA = "android.permission.CAMERA"
    private const val PERM_MANAGE_USB = "android.permission.MANAGE_USB"
    private const val PERM_BIND_VPN_SERVICE = "android.permission.BIND_VPN_SERVICE"

    private val BLUETOOTH_PERMISSIONS: Set<String> =
        setOf(
            "android.permission.BLUETOOTH",
            "android.permission.BLUETOOTH_ADMIN",
            "android.permission.BLUETOOTH_ADVERTISE",
            "android.permission.BLUETOOTH_CONNECT",
            "android.permission.BLUETOOTH_SCAN",
        )

    private val USB_FEATURES: Set<String> =
        setOf(
            "android.hardware.usb.host",
            "android.hardware.usb.accessory",
        )

    private val SHARED_STORAGE_PERMISSIONS: Set<String> =
        setOf(
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.MANAGE_EXTERNAL_STORAGE",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_MEDIA_AUDIO",
            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
            "android.permission.ACCESS_MEDIA_LOCATION",
            "android.permission.MANAGE_MEDIA",
        )

    /** Manifest-derived capability inputs for [fromPackageCapabilities]. */
    data class PackageCapabilities(
        val requestedPermissions: Collection<String> = emptyList(),
        val requestedFeatures: Collection<String> = emptyList(),
        val servicePermissions: Collection<String> = emptyList(),
        val allowVpn: Boolean = false,
        val allowUsb: Boolean = false,
        val allowSharedStorage: Boolean = false,
    )

    /**
     * Derive the narrowest [SeccompPolicy] flag mask from an app's manifest `requestedPermissions`.
     */
    fun fromPermissions(requestedPermissions: Collection<String>): Int =
        fromPackageCapabilities(
            PackageCapabilities(
                requestedPermissions = requestedPermissions,
            ),
        )

    /**
     * Derive the narrowest [SeccompPolicy] flag mask from an app's merged manifest permissions,
     * hardware features, declared service permissions, and `<meta-data>` capabilities.
     */
    fun fromPackageCapabilities(capabilities: PackageCapabilities): Int {
        var flags = FLAG_OFFLINE
        for (perm in capabilities.requestedPermissions) {
            when (perm) {
                PERM_INTERNET -> flags = flags or FLAG_ALLOW_NET
                in BLUETOOTH_PERMISSIONS -> flags = flags or FLAG_ALLOW_BLUETOOTH
                PERM_CAMERA -> flags = flags or FLAG_ALLOW_CAMERA
                PERM_MANAGE_USB -> flags = flags or FLAG_ALLOW_USB
                in SHARED_STORAGE_PERMISSIONS -> flags = flags or FLAG_ALLOW_SHARED_STORAGE
            }
        }
        if (capabilities.allowVpn || capabilities.servicePermissions.any { it == PERM_BIND_VPN_SERVICE }) {
            flags = flags or FLAG_ALLOW_VPN
        }
        if (capabilities.allowUsb || capabilities.requestedFeatures.any { it in USB_FEATURES }) {
            flags = flags or FLAG_ALLOW_USB
        }
        if (capabilities.allowSharedStorage) {
            flags = flags or FLAG_ALLOW_SHARED_STORAGE
        }
        return flags
    }

    /**
     * Whether an app's resolved policy flags require Landlock access to shared external storage
     * (`/storage`, `/sdcard`, `/mnt`) for media, file-manager, or camera capture workflows.
     */
    fun allowsSharedStorage(flags: Int): Boolean = (flags and (FLAG_ALLOW_SHARED_STORAGE or FLAG_ALLOW_CAMERA)) != 0

    /**
     * Inspect the hosting app's own merged manifest permissions, hardware features, services, and
     * application `<meta-data>` via [PackageManager] and compute its capability bitmask. Fails
     * closed to [FLAG_OFFLINE] if package metadata is unavailable.
     */
    fun resolveForPackage(context: Context): Int =
        runCatching {
            val pm = context.packageManager
            val pkgName = context.packageName
            val queryFlags =
                PackageManager.GET_PERMISSIONS or
                    PackageManager.GET_META_DATA or
                    PackageManager.GET_SERVICES or
                    PackageManager.GET_CONFIGURATIONS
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
            val features = info.reqFeatures?.mapNotNull { it.name }.orEmpty()
            val servicePerms = info.services?.mapNotNull { it.permission }.orEmpty()
            val metaData = info.applicationInfo?.metaData
            fromPackageCapabilities(
                PackageCapabilities(
                    requestedPermissions = perms,
                    requestedFeatures = features,
                    servicePermissions = servicePerms,
                    allowVpn = metaData?.getBoolean(META_ALLOW_VPN, false) == true,
                    allowUsb = metaData?.getBoolean(META_ALLOW_USB, false) == true,
                    allowSharedStorage = metaData?.getBoolean(META_ALLOW_SHARED_STORAGE, false) == true,
                ),
            )
        }.getOrDefault(FLAG_OFFLINE)

    /** Human-readable summary of a policy bitmask for diagnostics and rageshake reports. */
    fun describeFlags(flags: Int): String {
        val parts =
            buildList {
                add("unix")
                if (flags and FLAG_ALLOW_NET != 0) add("net")
                if (flags and FLAG_ALLOW_NETLINK != 0 && flags and FLAG_ALLOW_NET == 0) add("netlink")
                if (flags and FLAG_ALLOW_BLUETOOTH != 0) add("bluetooth")
                if (flags and FLAG_ALLOW_VPN != 0) add("vpn")
                if (flags and FLAG_ALLOW_USB != 0) add("usb")
                if (flags and FLAG_ALLOW_CAMERA != 0) add("camera")
                if (flags and FLAG_ALLOW_SHARED_STORAGE != 0) add("storage")
                if (flags and FLAG_KILL_ON_VIOLATION != 0) add("kill") else add("trap")
            }
        return parts.joinToString(",")
    }
}
