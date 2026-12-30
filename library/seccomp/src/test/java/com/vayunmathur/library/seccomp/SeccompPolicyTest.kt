package com.vayunmathur.library.seccomp

import com.vayunmathur.library.log.RageshakeContributors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class SeccompPolicyTest {
    @Test
    fun offlineAppGetsOfflineFlags() {
        val flags =
            SeccompPolicy.fromPermissions(
                listOf(
                    "android.permission.VIBRATE",
                    "android.permission.POST_NOTIFICATIONS",
                    "android.permission.WAKE_LOCK",
                ),
            )
        assertEquals(SeccompPolicy.FLAG_OFFLINE, flags)
        assertEquals("unix,trap", SeccompPolicy.describeFlags(flags))
    }

    @Test
    fun cameraPermissionGrantsCameraFlag() {
        val flags =
            SeccompPolicy.fromPermissions(
                listOf("android.permission.CAMERA", "android.permission.RECORD_AUDIO"),
            )
        assertEquals(SeccompPolicy.FLAG_ALLOW_CAMERA, flags)
        assertEquals("unix,camera,trap", SeccompPolicy.describeFlags(flags))
    }

    @Test
    fun vpnServicePermissionOrMetadataGrantsVpnFlag() {
        val fromService =
            SeccompPolicy.fromPackageCapabilities(
                SeccompPolicy.PackageCapabilities(
                    requestedPermissions = listOf("android.permission.INTERNET"),
                    servicePermissions = listOf("android.permission.BIND_VPN_SERVICE"),
                    allowMlock = true,
                ),
            )
        assertEquals(
            SeccompPolicy.FLAG_ALLOW_NET or SeccompPolicy.FLAG_ALLOW_MLOCK or SeccompPolicy.FLAG_ALLOW_VPN,
            fromService,
        )
        assertEquals("unix,net,mlock,vpn,trap", SeccompPolicy.describeFlags(fromService))

        val fromMeta =
            SeccompPolicy.fromPackageCapabilities(
                SeccompPolicy.PackageCapabilities(allowVpn = true),
            )
        assertEquals(SeccompPolicy.FLAG_ALLOW_VPN, fromMeta)
        assertEquals("unix,vpn,trap", SeccompPolicy.describeFlags(fromMeta))
    }

    @Test
    fun usbFeaturePermissionOrMetadataGrantsUsbFlag() {
        val fromHostFeature =
            SeccompPolicy.fromPackageCapabilities(
                SeccompPolicy.PackageCapabilities(
                    requestedPermissions = listOf("android.permission.INTERNET", "android.permission.CAMERA"),
                    requestedFeatures = listOf("android.hardware.usb.host"),
                ),
            )
        assertEquals(
            SeccompPolicy.FLAG_ALLOW_NET or SeccompPolicy.FLAG_ALLOW_USB or SeccompPolicy.FLAG_ALLOW_CAMERA,
            fromHostFeature,
        )
        assertEquals("unix,net,usb,camera,trap", SeccompPolicy.describeFlags(fromHostFeature))

        val fromAccessoryFeature =
            SeccompPolicy.fromPackageCapabilities(
                SeccompPolicy.PackageCapabilities(
                    requestedFeatures = listOf("android.hardware.usb.accessory"),
                ),
            )
        assertEquals(SeccompPolicy.FLAG_ALLOW_USB, fromAccessoryFeature)

        val fromManageUsb =
            SeccompPolicy.fromPermissions(listOf("android.permission.MANAGE_USB"))
        assertEquals(SeccompPolicy.FLAG_ALLOW_USB, fromManageUsb)

        val fromMeta =
            SeccompPolicy.fromPackageCapabilities(
                SeccompPolicy.PackageCapabilities(allowUsb = true),
            )
        assertEquals(SeccompPolicy.FLAG_ALLOW_USB, fromMeta)
        assertEquals("unix,usb,trap", SeccompPolicy.describeFlags(fromMeta))
    }

    @Test
    fun internetAppGetsAllowNetFlags() {
        val flags =
            SeccompPolicy.fromPermissions(
                listOf(
                    "android.permission.INTERNET",
                    "android.permission.ACCESS_NETWORK_STATE",
                ),
            )
        assertEquals(SeccompPolicy.FLAG_ALLOW_NET, flags)
        assertEquals("unix,net,trap", SeccompPolicy.describeFlags(flags))
    }

    @Test
    fun bluetoothPermissionsGrantBluetoothFlag() {
        for (perm in listOf(
            "android.permission.BLUETOOTH",
            "android.permission.BLUETOOTH_CONNECT",
            "android.permission.BLUETOOTH_SCAN",
            "android.permission.BLUETOOTH_ADVERTISE",
        )) {
            val flags = SeccompPolicy.fromPermissions(listOf(perm))
            assertEquals(SeccompPolicy.FLAG_ALLOW_BLUETOOTH, flags)
        }
    }

    @Test
    fun internetAndBluetoothCombineCleanly() {
        val flags =
            SeccompPolicy.fromPermissions(
                listOf(
                    "android.permission.INTERNET",
                    "android.permission.BLUETOOTH_CONNECT",
                    "android.permission.BLUETOOTH_SCAN",
                ),
            )
        assertEquals(SeccompPolicy.FLAG_ALLOW_NET or SeccompPolicy.FLAG_ALLOW_BLUETOOTH, flags)
        assertEquals("unix,net,bluetooth,trap", SeccompPolicy.describeFlags(flags))
    }

    @Test
    fun roomMetadataGrantsMlockFlagOnlyWhenPresent() {
        val offlineWithMlock = SeccompPolicy.fromPermissions(emptyList(), allowMlock = true)
        assertEquals(SeccompPolicy.FLAG_ALLOW_MLOCK, offlineWithMlock)
        assertEquals("unix,mlock,trap", SeccompPolicy.describeFlags(offlineWithMlock))

        val netWithMlock =
            SeccompPolicy.fromPermissions(
                listOf("android.permission.INTERNET"),
                allowMlock = true,
            )
        assertEquals(SeccompPolicy.FLAG_ALLOW_NET or SeccompPolicy.FLAG_ALLOW_MLOCK, netWithMlock)
        assertEquals("unix,net,mlock,trap", SeccompPolicy.describeFlags(netWithMlock))
    }

    @Test
    fun hostJvmSkipsNativeInstallGracefully() {
        assertFalse(SeccompNative.isAndroidRuntime)
        assertFalse(SeccompNative.available)
        val status = SeccompSandbox.installProfile(SeccompPolicy.PROFILE_APP, SeccompPolicy.FLAG_OFFLINE)
        assertEquals(SeccompInstallStatus.SkippedNonAndroid, status)
        assertEquals("state=skipped_non_android", SeccompSandbox.formatDiagnostic(status))
    }

    @Test
    fun diagnosticFormattingCoversAllStates() {
        val active =
            SeccompInstallStatus.Active(
                profile = SeccompPolicy.PROFILE_APP,
                flags = SeccompPolicy.FLAG_ALLOW_NET or SeccompPolicy.FLAG_KILL_ON_VIOLATION,
                arch = "aarch64",
                instructionCount = 132,
                alreadyInstalled = false,
            )
        val diag = SeccompSandbox.formatDiagnostic(active)
        assertTrue(diag.contains("state=active"))
        assertTrue(diag.contains("arch=aarch64"))
        assertTrue(diag.contains("caps=unix,net,kill"))
        assertTrue(diag.contains("insns=132"))
        assertFalse(diag.contains("last_trap="))
    }

    @Test
    fun diagnosticFormattingIncludesLastTrapWhenPresentAndOmitsWhenAbsent() {
        val active =
            SeccompInstallStatus.Active(
                profile = SeccompPolicy.PROFILE_APP,
                flags = SeccompPolicy.FLAG_OFFLINE,
                arch = "aarch64",
                instructionCount = 120,
                alreadyInstalled = false,
            )
        val trapLine =
            "arch=aarch64 syscall=198 si_arch=0xc00000b7 arg0=0x11 arg1=0x3 pc=0x7f1234 profile=0 flags=0x0"

        val withTrap = SeccompSandbox.formatDiagnostic(active, lastTrap = "$trapLine\n")
        assertTrue(withTrap.contains("state=active arch=aarch64 profile=0 caps=unix,trap insns=120"))
        assertTrue(withTrap.contains("\nlast_trap=$trapLine"))

        val withoutTrap = SeccompSandbox.formatDiagnostic(active, lastTrap = "   \n ")
        assertFalse(withoutTrap.contains("last_trap="))
    }

    @Test
    fun readLastTrapReadsCapsAndHandlesMissingFile() {
        val dir = createTempDirectory("seccomp-trap-read").toFile()
        try {
            val missing = File(dir, SeccompSandbox.TRAP_FILE_NAME)
            assertNull(SeccompSandbox.readLastTrap(missing))

            missing.writeText("   \n")
            assertNull(SeccompSandbox.readLastTrap(missing))

            missing.writeText("arch=x86_64\nsyscall=41\targ0=0x11\n")
            assertEquals("arch=x86_64 syscall=41 arg0=0x11", SeccompSandbox.readLastTrap(missing))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rageshakeContributorSurfacesStatusAndLastTrapFile() {
        val dir = createTempDirectory("seccomp-contributor").toFile()
        try {
            val trapFile = SeccompSandbox.trapFile(dir)
            trapFile.parentFile?.mkdirs()
            val active =
                SeccompInstallStatus.Active(
                    profile = SeccompPolicy.PROFILE_APP,
                    flags = SeccompPolicy.FLAG_ALLOW_NET,
                    arch = "aarch64",
                    instructionCount = 128,
                    alreadyInstalled = false,
                )

            SeccompSandbox.registerRageshakeDiagnostic(
                statusProvider = { active },
                trapFileProvider = { trapFile },
            )
            val beforeTrap = RageshakeContributors.collectAll()["seccomp"] ?: ""
            assertTrue(beforeTrap.contains("state=active arch=aarch64"))
            assertFalse(beforeTrap.contains("last_trap="))

            val record =
                "arch=aarch64 syscall=198 si_arch=0xc00000b7 arg0=0x11 arg1=0x3 pc=0xabcd profile=0 flags=0x1"
            trapFile.writeText("$record\n")

            val afterTrap = RageshakeContributors.collectAll()["seccomp"] ?: ""
            assertTrue(afterTrap.contains("state=active arch=aarch64"))
            assertTrue(afterTrap.contains("last_trap=$record"))
        } finally {
            RageshakeContributors.unregister("seccomp")
            dir.deleteRecursively()
        }
    }
}
