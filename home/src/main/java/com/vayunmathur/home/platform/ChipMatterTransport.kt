package com.vayunmathur.home.platform

import android.content.Context
import chip.devicecontroller.ChipDeviceController
import chip.devicecontroller.CommissionParameters
import chip.devicecontroller.ControllerParams
import chip.devicecontroller.GetConnectedDeviceCallbackJni
import chip.devicecontroller.InvokeCallback
import chip.devicecontroller.model.InvokeElement
import chip.platform.AndroidBleManager
import chip.platform.AndroidChipPlatform
import chip.platform.AndroidNfcCommissioningManager
import chip.platform.ChipMdnsCallbackImpl
import chip.platform.DiagnosticDataProviderImpl
import chip.platform.NsdManagerServiceBrowser
import chip.platform.NsdManagerServiceResolver
import chip.platform.PreferencesConfigurationManager
import chip.platform.PreferencesKeyValueStoreManager
import com.vayunmathur.home.domain.HubDeviceState
import com.vayunmathur.home.domain.parseLevel
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OnOffCommand
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import matter.tlv.AnonymousTag
import matter.tlv.ContextSpecificTag
import matter.tlv.TlvWriter
import kotlin.coroutines.resume

/**
 * The production [MatterTransport]: the hub's own Matter fabric, driven by
 * the vendored connectedhomeip Android controller (see home/AGENTS.md for
 * provenance). The controller stack is initialised lazily on first use,
 * inside the guarded [ChipControllerNative] availability check, and every
 * native call is wrapped so a failure reports unavailability/failure
 * instead of crashing the hub.
 *
 * Fabric storage is the platform's preferences-backed store, which lives
 * in the app's private storage: the hub fabric survives restarts and is
 * never shared with any other fabric admin (no GMS, no cloud).
 *
 * Commissioning carries no network credentials in this build: it pairs
 * devices that are already reachable on the IP network (Matter-over-Wi-Fi
 * devices in commissioning mode on the LAN, or Thread devices reachable
 * through an external border router already on the network). Provisioning
 * Wi-Fi credentials or a Thread dataset to a device that is not yet on
 * the network is follow-up work.
 */
class ChipMatterTransport(
    context: Context,
) : MatterTransport {
    private val appContext = context.applicationContext

    @Volatile
    private var controller: ChipDeviceController? = null

    /** The initialised controller, or null when the stack cannot start. */
    private fun controllerOrNull(): ChipDeviceController? {
        controller?.let { return it }
        if (!ChipControllerNative.available) return null
        return synchronized(this) {
            controller ?: runCatching {
                ChipDeviceController.loadJni()
                // The platform object registers itself with the native
                // stack on construction; it must exist before the
                // controller. BLE/NFC managers are inert carriers here:
                // this build commissions over the IP network only.
                AndroidChipPlatform(
                    AndroidBleManager(appContext),
                    AndroidNfcCommissioningManager(),
                    PreferencesKeyValueStoreManager(appContext),
                    PreferencesConfigurationManager(appContext),
                    NsdManagerServiceResolver(
                        appContext,
                        NsdManagerServiceResolver.NsdManagerResolverAvailState(),
                    ),
                    NsdManagerServiceBrowser(appContext),
                    ChipMdnsCallbackImpl(),
                    DiagnosticDataProviderImpl(appContext),
                )
                ChipDeviceController(
                    ControllerParams
                        .newBuilder()
                        .setControllerVendorId(CONTROLLER_VENDOR_ID)
                        .setEnableServerInteractions(false)
                        .build(),
                )
            }.getOrNull()?.also { controller = it }
        }
    }

    override suspend fun commission(
        nodeId: Long,
        setupCode: String,
    ): CommissionOutcome {
        val deviceController =
            controllerOrNull()
                ?: return CommissionOutcome(applied = false, detail = "Matter controller could not start on this hub.")
        return withTimeoutOrNull(COMMISSION_TIMEOUT_MS) {
            suspendCancellableCoroutine<CommissionOutcome> { continuation ->
                val listener =
                    object : ChipDeviceController.CompletionListener {
                        override fun onConnectDeviceComplete() = Unit

                        override fun onStatusUpdate(status: Int) = Unit

                        override fun onPairingComplete(errorCode: Long) = Unit

                        override fun onPairingDeleted(errorCode: Long) = Unit

                        override fun onCommissioningComplete(
                            commissionedNodeId: Long,
                            errorCode: Long,
                        ) {
                            if (!continuation.isActive) return
                            if (commissionedNodeId != nodeId) return
                            continuation.resume(
                                if (errorCode == 0L) {
                                    CommissionOutcome(applied = true)
                                } else {
                                    CommissionOutcome(
                                        applied = false,
                                        detail = "Commissioning failed (controller error $errorCode).",
                                    )
                                },
                            )
                        }

                        override fun onReadCommissioningInfo(
                            vendorId: Int,
                            productId: Int,
                            wifiEndpointId: Int,
                            threadEndpointId: Int,
                        ) = Unit

                        override fun onCommissioningStatusUpdate(
                            nodeId: Long,
                            stage: String?,
                            errorCode: Long,
                        ) = Unit

                        override fun onCommissioningStageStart(
                            nodeId: Long,
                            stage: String?,
                        ) = Unit

                        override fun onNotifyChipConnectionClosed() = Unit

                        override fun onCloseBleComplete() = Unit

                        override fun onError(error: Throwable) {
                            if (continuation.isActive) {
                                continuation.resume(
                                    CommissionOutcome(
                                        applied = false,
                                        detail = "Commissioning failed: ${error.message ?: "controller error"}",
                                    ),
                                )
                            }
                        }

                        override fun onOpCSRGenerationComplete(csr: ByteArray) = Unit

                        override fun onICDRegistrationInfoRequired() = Unit

                        override fun onICDRegistrationComplete(
                            errorCode: Long,
                            icdDeviceInfo: chip.devicecontroller.ICDDeviceInfo,
                        ) = Unit
                    }
                runCatching {
                    deviceController.setCompletionListener(listener)
                    deviceController.pairDeviceWithCode(
                        nodeId,
                        setupCode,
                        false,
                        true,
                        CommissionParameters.Builder().build(),
                    )
                }.onFailure { failure ->
                    if (continuation.isActive) {
                        continuation.resume(
                            CommissionOutcome(
                                applied = false,
                                detail = "Commissioning could not start: ${failure.message ?: "controller error"}",
                            ),
                        )
                    }
                }
                continuation.invokeOnCancellation {
                    runCatching { deviceController.unpairDevice(nodeId) }
                }
            }
        } ?: CommissionOutcome(applied = false, detail = "Commissioning timed out.")
    }

    override suspend fun invoke(
        device: HubDeviceState,
        endpointId: Int,
        clusterId: Int,
        commandId: Int,
        args: Map<String, String>,
    ): Boolean {
        val deviceController = controllerOrNull() ?: return false
        val tlv = commandTlv(clusterId, commandId, args) ?: return false
        val element =
            runCatching {
                InvokeElement.newInstance(endpointId, clusterId.toLong(), commandId.toLong(), tlv, null)
            }.getOrNull() ?: return false
        val devicePtr =
            withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                suspendCancellableCoroutine<Long> { continuation ->
                    runCatching {
                        deviceController.getConnectedDevicePointer(
                            device.nodeId,
                            object : GetConnectedDeviceCallbackJni.GetConnectedDeviceCallback {
                                override fun onDeviceConnected(devicePointer: Long) {
                                    if (continuation.isActive) continuation.resume(devicePointer)
                                }

                                override fun onConnectionFailure(
                                    nodeId: Long,
                                    error: Exception,
                                ) {
                                    if (continuation.isActive) continuation.resume(0L)
                                }
                            },
                        )
                    }.onFailure {
                        if (continuation.isActive) continuation.resume(0L)
                    }
                }
            } ?: return false
        if (devicePtr == 0L) return false
        return withTimeoutOrNull(INVOKE_TIMEOUT_MS) {
            suspendCancellableCoroutine<Boolean> { continuation ->
                runCatching {
                    deviceController.invoke(
                        object : InvokeCallback {
                            override fun onError(e: Exception?) {
                                if (continuation.isActive) continuation.resume(false)
                            }

                            override fun onResponse(
                                invokeElement: InvokeElement?,
                                successCode: Long,
                            ) {
                                if (continuation.isActive) continuation.resume(true)
                            }
                        },
                        devicePtr,
                        element,
                        0,
                        INVOKE_TIMEOUT_MS.toInt(),
                    )
                }.onFailure {
                    if (continuation.isActive) continuation.resume(false)
                }
            }
        } ?: false
    }

    /**
     * Command payload TLV for the clusters the hub drives. OnOff commands
     * take an empty struct; MoveToLevel carries the spec field ids
     * (0 Level, 1 TransitionTime, 2 OptionsMask, 3 OptionsOverride).
     */
    private fun commandTlv(
        clusterId: Int,
        commandId: Int,
        args: Map<String, String>,
    ): ByteArray? =
        when (clusterId) {
            ClusterId.ON_OFF -> {
                if (commandId !in setOf(OnOffCommand.OFF, OnOffCommand.ON, OnOffCommand.TOGGLE)) {
                    null
                } else {
                    TlvWriter()
                        .apply {
                            startStructure(AnonymousTag)
                            endStructure()
                        }.getEncoded()
                }
            }

            ClusterId.LEVEL_CONTROL -> {
                val level =
                    if (commandId == LevelCommand.MOVE_TO_LEVEL) {
                        args[LevelCommand.ARG_LEVEL]?.let { parseLevel(it) }
                    } else {
                        null
                    } ?: return null
                TlvWriter()
                    .apply {
                        startStructure(AnonymousTag)
                        put(ContextSpecificTag(FIELD_LEVEL), level.toUInt())
                        put(ContextSpecificTag(FIELD_OPTIONS_MASK), 0u)
                        put(ContextSpecificTag(FIELD_OPTIONS_OVERRIDE), 0u)
                        put(ContextSpecificTag(FIELD_TRANSITION_TIME), 0u)
                        endStructure()
                    }.getEncoded()
            }

            else -> null
        }

    private companion object {
        // MoveToLevel command field ids (Matter LevelControl cluster spec).
        const val FIELD_LEVEL: Int = 0
        const val FIELD_TRANSITION_TIME: Int = 1
        const val FIELD_OPTIONS_MASK: Int = 2
        const val FIELD_OPTIONS_OVERRIDE: Int = 3

        // Matter test vendor id (0xFFF1): this hub has no CSA-issued vendor
        // id; the same id CHIP's own reference controllers default to.
        const val CONTROLLER_VENDOR_ID: Int = 0xFFF1
        const val COMMISSION_TIMEOUT_MS: Long = 180_000L
        const val CONNECT_TIMEOUT_MS: Long = 30_000L
        const val INVOKE_TIMEOUT_MS: Long = 30_000L
    }
}
