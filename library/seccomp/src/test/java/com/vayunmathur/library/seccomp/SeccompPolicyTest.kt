package com.vayunmathur.library.seccomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeccompPolicyTest {
    @Test
    fun offlineAppGetsOfflineFlags() {
        val flags =
            SeccompPolicy.fromPermissions(
                listOf(
                    "android.permission.VIBRATE",
                    "android.permission.POST_NOTIFICATIONS",
                    "android.permission.CAMERA",
                ),
            )
        assertEquals(SeccompPolicy.FLAG_OFFLINE, flags)
        assertEquals("unix,trap", SeccompPolicy.describeFlags(flags))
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
    }
}
