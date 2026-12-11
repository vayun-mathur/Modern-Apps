package com.vayunmathur.games.logicgate.data

import android.content.Context
import com.vayunmathur.games.logicgate.domain.model.Board
import com.vayunmathur.games.logicgate.domain.model.CustomChip
import com.vayunmathur.games.logicgate.domain.model.LevelIo
import com.vayunmathur.games.logicgate.domain.model.Pin
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException

/** Saved pin of a component's board. */
@Serializable
data class PinSpecDto(
    val name: String,
    val width: Int,
)

/** Saved sandbox component. */
@Serializable
data class ComponentDto(
    val id: String,
    val name: String,
    val group: String,
    val inputs: List<PinSpecDto>,
    val outputs: List<PinSpecDto>,
    val circuit: CircuitDto,
)

/**
 * The player's sandbox components, as one JSON list in the shared DataStore. Like [CircuitStore],
 * saves are debounced on the store's own scope so the last edit lands after the screen closes.
 */
class ComponentStore(
    context: Context,
    dispatcher: CoroutineDispatcher,
) {
    private val appContext = context.applicationContext
    private val ds by lazy { DataStoreUtils.getInstance(appContext) }
    private val exceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            Log.error(TAG, "Unexpected component persistence error", throwable)
        }
    private val scope = CoroutineScope(SupervisorJob() + dispatcher + exceptionHandler)
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var latest: List<ComponentDto>? = null
    private var pending: Job? = null

    suspend fun load(): List<CustomChip> =
        (synchronized(lock) { latest } ?: decode(ds.getStringAwait(KEY))).mapNotNull { it.toDomain() }

    fun save(components: List<CustomChip>) {
        val dto = components.map { it.toDto() }
        synchronized(lock) {
            latest = dto
            pending?.cancel()
            pending =
                scope.launch {
                    delay(SAVE_DEBOUNCE_MS)
                    writePending()
                }
        }
    }

    /** Flushes any debounced component save immediately, e.g. when the activity stops. */
    fun flushNow() {
        synchronized(lock) {
            if (latest == null) return
            pending?.cancel()
            pending =
                scope.launch {
                    writePending()
                }
        }
    }

    /** Flushes any pending component save and cancels the store's coroutine scope. */
    fun flushAndClose() {
        val hasPending = synchronized(lock) { latest != null }
        if (!hasPending) {
            scope.cancel()
            return
        }
        synchronized(lock) {
            pending?.cancel()
            pending =
                scope.launch {
                    try {
                        writePending()
                    } finally {
                        scope.cancel()
                    }
                }
        }
    }

    private suspend fun writePending() {
        val snapshot = synchronized(lock) { latest } ?: return
        var persisted = false
        withContext(NonCancellable) {
            try {
                ds.updateString(KEY) { json.encodeToString(snapshot) }
                persisted = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.error(TAG, "Failed to persist sandbox components", e)
            }
        }
        if (persisted) {
            synchronized(lock) {
                if (latest === snapshot) latest = null
            }
        }
    }

    private fun decode(raw: String?): List<ComponentDto> {
        if (raw.isNullOrEmpty()) return emptyList()
        return try {
            json.decodeFromString<List<ComponentDto>>(raw)
        } catch (e: SerializationException) {
            Log.error(TAG, "Failed to decode saved components; falling back to empty", e)
            emptyList()
        } catch (e: IllegalArgumentException) {
            Log.error(TAG, "Invalid saved components payload; falling back to empty", e)
            emptyList()
        }
    }

    private companion object {
        const val TAG = "ComponentStore"
        const val KEY = "logicgate2_components"
        const val SAVE_DEBOUNCE_MS = 400L
    }
}

private fun Pin.toDto() = PinSpecDto(name, width)

// Persisted widths are only ever 1/4/8 in-app; anything else is a
// corrupt or cross-version restore and falls back to a 1-bit pin.
private fun PinSpecDto.toDomain() = Pin(name, if (width in VALID_WIDTHS) width else 1)

private val VALID_WIDTHS = setOf(1, 4, 8)

private fun CustomChip.toDto() =
    ComponentDto(
        id = id,
        name = name,
        group = group,
        inputs = board.io.inputs.map { it.toDto() },
        outputs = board.io.outputs.map { it.toDto() },
        circuit = board.circuit.toDto(),
    )

private fun ComponentDto.toDomain(): CustomChip? {
    if (id.isBlank()) return null
    val safeName = name.trim().ifEmpty { id }
    val safeGroup = group.trim().ifEmpty { CustomChip.DEFAULT_GROUP }
    return CustomChip(
        id = id,
        name = safeName,
        group = safeGroup,
        board = Board(circuit.toDomain(), LevelIo(inputs.map { it.toDomain() }, outputs.map { it.toDomain() })),
    )
}
