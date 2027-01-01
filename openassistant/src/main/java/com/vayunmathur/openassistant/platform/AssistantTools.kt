package com.vayunmathur.openassistant.platform

import android.content.Context
import com.vayunmathur.library.ml.Gemma4Handle
import com.vayunmathur.library.util.IntentLauncher
import com.vayunmathur.library.util.IntentTargetStatus
import com.vayunmathur.openassistant.data.MemoryDao
import com.vayunmathur.openassistant.domain.ASSISTANT_TOOL_SPECS
import com.vayunmathur.openassistant.domain.InMemoryPendingToolCallStore
import com.vayunmathur.openassistant.domain.ParsedToolCall
import com.vayunmathur.openassistant.domain.PendingToolCall
import com.vayunmathur.openassistant.domain.PendingToolCallStore
import com.vayunmathur.openassistant.domain.ToolArgs
import com.vayunmathur.openassistant.domain.ToolArgsResult
import com.vayunmathur.openassistant.domain.ToolCallNormalizer
import com.vayunmathur.openassistant.domain.ToolRisk
import com.vayunmathur.openassistant.domain.ToolSpec
import com.vayunmathur.openassistant.domain.buildA2uiEnvelope
import com.vayunmathur.openassistant.domain.coerceToolArgs
import com.vayunmathur.openassistant.domain.pendingToolSummary
import com.vayunmathur.openassistant.network.AssistantWebTools
import com.vayunmathur.openassistant.platform.AssistantDeviceTools
import com.vayunmathur.openassistant.platform.AssistantToolIntents
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import com.vayunmathur.library.intents.shop.CartData as ShopCartData

fun ToolSpec.toDeclaration(): Gemma4Handle.ToolDeclaration =
    Gemma4Handle.ToolDeclaration(
        name = name,
        description = description,
        parameters =
            params.map {
                Gemma4Handle.ToolDeclaration.Parameter(it.name, it.description, it.type.gemmaName, it.required)
            },
    )

/** The assistant's tools: [ASSISTANT_TOOL_SPECS] bound to the intent and device back ends. */
class AssistantTools(
    private val context: Context,
    private val memoryDao: MemoryDao?,
    private val pendingStore: PendingToolCallStore = InMemoryPendingToolCallStore(),
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val webTools: AssistantWebTools = AssistantWebTools(),
) {
    private val intents = AssistantToolIntents(context)
    private val device = AssistantDeviceTools(context)

    /** Exposed for tests / host code that need the web tool's stored results. */
    fun webTools(): AssistantWebTools = webTools

    private val specs = ASSISTANT_TOOL_SPECS.associateBy { it.name }

    val declarations: List<Gemma4Handle.ToolDeclaration> = ASSISTANT_TOOL_SPECS.map { it.toDeclaration() }

    /**
     * Envelope JSON stashed by the last successful `render_ui` call. AssistantTools cannot
     * write the DB, so [MamlChatEngine] consumes this after the loop and appends it to the
     * reply as an a2ui fence, which the normal split/persist path then stores.
     */
    private val renderUiStash = PendingRenderUi()

    var pendingRenderUi: String?
        get() = renderUiStash.value
        set(value) {
            renderUiStash.value = value
        }

    private val handlers: Map<String, suspend (ToolArgs) -> String> =
        assistantToolHandlers(
            intents = intents,
            device = device,
            webTools = webTools,
            memoryDao = memoryDao,
            renderUiStash = renderUiStash,
            renderUi = ::renderUi,
            renderShopCart = ::renderShopCart,
            shopCartLineText = ::shopCartLineText,
        )

    init {
        check(handlers.keys == specs.keys) { "tool handlers and specs disagree" }
    }

    fun specFor(name: String): ToolSpec? = specs[ToolCallNormalizer.normalizeToolName(name)]

    /**
     * Checks whether the companion app and explicit intent activity required for a
     * `WRITE_CONFIRM` tool call can resolve before prompting the user to confirm.
     * Returns a friendly missing/outdated-app message when unavailable, or null when
     * available (or when the tool does not launch a companion app).
     */
    fun unavailableTargetMessage(call: ParsedToolCall): String? {
        val canonicalName = ToolCallNormalizer.normalizeToolName(call.name)
        val spec = specs[canonicalName] ?: return null
        if (spec.risk != ToolRisk.WRITE_CONFIRM) return null
        if (coerceToolArgs(spec, call.arguments) is ToolArgsResult.Invalid) return null
        val (pkg, cls) = AssistantToolIntents.WRITE_CONFIRM_INTENT_TARGETS[spec.name] ?: return null
        return when (IntentLauncher.resolveTargetStatus(context.packageManager, pkg, cls)) {
            IntentTargetStatus.AVAILABLE -> null
            IntentTargetStatus.APP_NOT_INSTALLED -> intents.handleMissingApp(pkg, needsUpdate = false)
            IntentTargetStatus.ACTIVITY_MISSING -> intents.handleMissingApp(pkg, needsUpdate = true)
        }
    }

    /** Creates a pending call for a WRITE_CONFIRM tool, or null if not gated/invalid. */
    fun createPending(call: ParsedToolCall): PendingToolCall? {
        val canonicalName = ToolCallNormalizer.normalizeToolName(call.name)
        val spec = specs[canonicalName] ?: return null
        if (spec.risk != ToolRisk.WRITE_CONFIRM) return null
        if (coerceToolArgs(spec, call.arguments) is ToolArgsResult.Invalid) return null
        val now = nowMillis()
        val pending =
            PendingToolCall(
                id = idGenerator(),
                name = spec.name,
                args = call.arguments,
                summary = pendingToolSummary(spec.name, call.arguments),
                createdAtMillis = now,
            )
        pendingStore.put(pending)
        return pending
    }

    fun pendingById(id: String): PendingToolCall? = pendingStore.get(id)

    fun restorePending(pending: PendingToolCall) = pendingStore.put(pending)

    fun removePending(id: String) = pendingStore.remove(id)

    /** Runs [call]. Never throws: unknown tools and bad arguments come back as an error string. */
    suspend fun invoke(call: ParsedToolCall): String {
        val canonicalName = ToolCallNormalizer.normalizeToolName(call.name)
        val spec = specs[canonicalName] ?: return "Error: unknown tool '${call.name}'"
        return when (val coerced = coerceToolArgs(spec, call.arguments)) {
            is ToolArgsResult.Invalid -> coerced.message
            is ToolArgsResult.Ok -> {
                if (spec.risk == ToolRisk.WRITE_CONFIRM) {
                    return "Error: confirmation required for ${spec.name}"
                }
                execute(spec.name, coerced.args)
            }
        }
    }

    /**
     * Executes a pending call exactly once. Unknown, expired or consumed ids
     * return an error and never execute the handler.
     */
    suspend fun invokeConfirmed(pendingId: String): String {
        val pending =
            pendingStore.get(pendingId)
                ?: return "Error: pending tool call not found"
        val spec = specs[pending.name]
        val coerced = spec?.let { coerceToolArgs(it, pending.args) }
        return when {
            pending.consumed -> "Error: pending tool call already consumed"
            pending.isExpired(nowMillis()) -> "Error: pending tool call expired"
            spec == null -> "Error: unknown tool '${pending.name}'"
            coerced is ToolArgsResult.Invalid -> coerced.message
            !pendingStore.markConsumed(pendingId) ->
                "Error: pending tool call already consumed"
            else -> execute(spec.name, (coerced as ToolArgsResult.Ok).args)
        }
    }

    /** Takes and clears the stashed [pendingRenderUi] envelope, if any. */
    fun consumePendingRenderUi(): String? {
        val pending = pendingRenderUi
        pendingRenderUi = null
        return pending
    }

    /**
     * Validates a `render_ui` payload and stashes it in [pendingRenderUi] for the engine
     * to attach to the current assistant message. Never throws; bad UI comes back as an
     * error string so the model can fix it.
     */
    private fun renderUi(
        componentsJson: String,
        dataJson: String,
    ): String {
        if (componentsJson.isBlank()) return "Error: render_ui needs components_json"
        val combined =
            buildRenderUiJson(componentsJson, dataJson)
                ?: return "Error: invalid A2UI: components_json/data_json is not valid JSON"
        if (combined.length > MAX_RENDER_UI_CHARS) {
            return "Error: render_ui payload too large (${combined.length} chars, max $MAX_RENDER_UI_CHARS)"
        }
        if (buildA2uiEnvelope(TEMP_SURFACE_ID, AssistantCatalog.ID, combined) == null) {
            return "Error: invalid A2UI: no usable components"
        }
        pendingRenderUi = combined
        return "UI rendered"
    }

    /** Merges components_json (+ optional data_json object) into one {"components","data"} string. */
    private fun buildRenderUiJson(
        componentsJson: String,
        dataJson: String,
    ): String? {
        val componentsRoot = runCatching { Json.parseToJsonElement(componentsJson) }.getOrNull() ?: return null
        val dataOverride =
            if (dataJson.isBlank()) {
                null
            } else {
                runCatching { Json.parseToJsonElement(dataJson) }.getOrNull() as? JsonObject ?: return null
            }
        return when (componentsRoot) {
            is JsonArray ->
                JsonObject(
                    buildMap {
                        put("components", componentsRoot)
                        if (dataOverride != null) put("data", dataOverride)
                    },
                ).toString()
            is JsonObject -> {
                if (componentsRoot["components"] !is JsonArray) return null
                val merged = LinkedHashMap(componentsRoot)
                if (dataOverride != null) merged["data"] = dataOverride
                JsonObject(merged).toString()
            }
            else -> null
        }
    }

    private fun renderShopCart(cart: ShopCartData) {
        pendingRenderUi =
            A2uiTemplates.shopCart(
                cart.stores.map { store ->
                    store.storeName to
                        store.lines.map { line ->
                            shopCartLineText(
                                line.title,
                                line.variantTitle,
                                line.quantity,
                                line.price,
                                line.currency,
                            )
                        }
                },
                cart.totalItems,
            )
    }

    private fun shopCartLineText(
        title: String,
        variantTitle: String,
        quantity: Int,
        price: Long,
        currency: String,
    ): String =
        "$title $variantTitle × $quantity — " +
            formatMoney(price * quantity, currency)

    private suspend fun execute(
        name: String,
        args: ToolArgs,
    ): String =
        try {
            handlers.getValue(name)(args)
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            "Error: ${expected.message}"
        }

    private companion object {
        const val TEMP_SURFACE_ID = "temp"
        const val MAX_RENDER_UI_CHARS = 12_000
    }
}
