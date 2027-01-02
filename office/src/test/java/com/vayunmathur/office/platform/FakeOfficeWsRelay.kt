package com.vayunmathur.office.platform

import com.vayunmathur.office.sync.OfficeWsConnection
import com.vayunmathur.office.sync.OfficeWsTransport
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** Offline stub transport that fails every connect immediately with [IOException]. */
internal fun offlineOfficeWsTransport(): OfficeWsTransport = OfficeWsTransport { _, _ ->
    throw IOException("offline test transport")
}

/**
 * In-memory mock `/office/ws` server speaking the shared JSON RPC-over-WS + live push protocol.
 *
 * Tests can pre-populate [rawChannels], override [fixedPullSeq] / [getKeyStatus] / [defaultBundle],
 * inspect [connectedUrls], [sentFrames], and [appended], or push unsolicited live frames via [pushToActive].
 */
internal class FakeOfficeWsRelay(
    private val defaultBundle: () -> String? = { null },
) {
    val connectedUrls = CopyOnWriteArrayList<String>()
    val sentFrames = CopyOnWriteArrayList<String>()
    val keys = LinkedHashMap<String, String>()
    val rawChannels = LinkedHashMap<String, List<String>>()
    val appended = CopyOnWriteArrayList<Pair<String, List<String>>>()
    var getKeyStatus: Int = 200
    var fixedPullSeq: Int? = null
    var customHandler: ((JsonObject) -> String?)? = null

    private val activeChannels = CopyOnWriteArrayList<Channel<String>>()
    private val json = Json { ignoreUnknownKeys = true }

    fun pushToActive(frame: String) {
        for (ch in activeChannels) {
            ch.trySend(frame)
        }
    }

    fun closeAll() {
        for (ch in activeChannels) {
            ch.close()
        }
        activeChannels.clear()
    }

    fun transport(): OfficeWsTransport = OfficeWsTransport { url, block ->
        connectedUrls.add(url)
        val incomingCh = Channel<String>(Channel.UNLIMITED)
        activeChannels.add(incomingCh)
        val conn = object : OfficeWsConnection {
            override val incoming: Flow<String> = incomingCh.receiveAsFlow()

            override suspend fun send(text: String) {
                sentFrames.add(text)
                val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                val custom = customHandler?.invoke(obj)
                if (custom != null) {
                    incomingCh.trySend(custom)
                    return
                }
                val op = obj["op"]?.jsonPrimitive?.content ?: return
                val reqId = obj["req_id"]?.jsonPrimitive?.content ?: return
                val reply = handleRpc(op, reqId, obj)
                if (reply != null) incomingCh.trySend(reply)
            }

            override suspend fun close() {
                activeChannels.remove(incomingCh)
                incomingCh.close()
            }
        }
        try {
            block(conn)
        } finally {
            activeChannels.remove(incomingCh)
            incomingCh.close()
        }
    }

    private fun handleRpc(op: String, reqId: String, obj: JsonObject): String? =
        when (op) {
            "register" -> handleRegister(reqId, obj)
            "getkey" -> handleGetKey(reqId, obj)
            "append" -> handleAppend(reqId, obj)
            "pull" -> handlePull(reqId, obj)
            else -> null
        }

    private fun handleRegister(reqId: String, obj: JsonObject): String {
        val id = obj["id"]?.jsonPrimitive?.content.orEmpty()
        val bundle = obj["bundle"]?.jsonPrimitive?.content.orEmpty()
        keys[id] = bundle
        return buildJsonObject {
            put("op", "resp")
            put("req_id", reqId)
            put("ok", true)
            put("status", 200)
        }.toString()
    }

    private fun handleGetKey(reqId: String, obj: JsonObject): String {
        val id = obj["id"]?.jsonPrimitive?.content.orEmpty()
        val bundle = keys[id] ?: defaultBundle()
        return if (getKeyStatus == 200 && bundle != null) {
            buildJsonObject {
                put("op", "resp")
                put("req_id", reqId)
                put("ok", true)
                put("status", 200)
                put("bundle", bundle)
            }.toString()
        } else {
            buildJsonObject {
                put("op", "resp")
                put("req_id", reqId)
                put("ok", false)
                put("status", if (getKeyStatus == 200) 404 else getKeyStatus)
            }.toString()
        }
    }

    private fun handleAppend(reqId: String, obj: JsonObject): String {
        val ch = obj["channel"]?.jsonPrimitive?.content.orEmpty()
        val ct = obj["ciphertext"]?.jsonPrimitive?.content.orEmpty()
        val expectedSeq = obj["expected_seq"]?.let {
            if (it is JsonPrimitive && !it.isString) it.intOrNull else null
        }
        val current = appended.count { it.first == ch }
        return if (expectedSeq != null && expectedSeq != current) {
            buildJsonObject {
                put("op", "resp")
                put("req_id", reqId)
                put("ok", false)
                put("status", 409)
                put("seq", current)
            }.toString()
        } else {
            appended.add(ch to listOf(ct))
            buildJsonObject {
                put("op", "resp")
                put("req_id", reqId)
                put("ok", true)
                put("status", 200)
                put("seq", appended.size)
            }.toString()
        }
    }

    private fun handlePull(reqId: String, obj: JsonObject): String {
        val ch = obj["channel"]?.jsonPrimitive?.content.orEmpty()
        val items = rawChannels[ch] ?: emptyList()
        val entries: JsonArray = buildJsonArray {
            items.forEachIndexed { idx, ct ->
                add(
                    buildJsonObject {
                        put("seq", idx + 1)
                        put("ciphertext", ct)
                    },
                )
            }
        }
        return buildJsonObject {
            put("op", "resp")
            put("req_id", reqId)
            put("ok", true)
            put("status", 200)
            put("entries", entries)
            fixedPullSeq?.let { put("seq", it) }
        }.toString()
    }
}
