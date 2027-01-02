package com.vayunmathur.games.voxels.network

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
internal fun offlineVoxelsWsTransport(): VoxelsWsTransport = VoxelsWsTransport { _, _ ->
    throw IOException("offline test transport")
}

/**
 * In-memory mock `/voxels/ws` server speaking the shared JSON RPC-over-WS + live push protocol.
 */
internal class FakeVoxelsWsRelay {
    val connectedUrls = CopyOnWriteArrayList<String>()
    val sentFrames = CopyOnWriteArrayList<String>()
    val keys = LinkedHashMap<String, String>()
    val channels = LinkedHashMap<String, MutableList<String>>()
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

    fun transport(): VoxelsWsTransport = VoxelsWsTransport { url, block ->
        connectedUrls.add(url)
        val incomingCh = Channel<String>(Channel.UNLIMITED)
        activeChannels.add(incomingCh)
        val conn = object : VoxelsWsConnection {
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
        val bundle = keys[id]
        return if (bundle != null) {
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
                put("status", 404)
            }.toString()
        }
    }

    private fun handleAppend(reqId: String, obj: JsonObject): String {
        val ch = obj["channel"]?.jsonPrimitive?.content.orEmpty()
        val ct = obj["ciphertext"]?.jsonPrimitive?.content.orEmpty()
        val expectedSeq = obj["expected_seq"]?.let {
            if (it is JsonPrimitive && !it.isString) it.intOrNull else null
        }
        val list = channels.getOrPut(ch) { mutableListOf() }
        return if (expectedSeq != null && expectedSeq != list.size) {
            buildJsonObject {
                put("op", "resp")
                put("req_id", reqId)
                put("ok", false)
                put("status", 409)
                put("seq", list.size)
            }.toString()
        } else {
            list.add(ct)
            buildJsonObject {
                put("op", "resp")
                put("req_id", reqId)
                put("ok", true)
                put("status", 200)
                put("seq", list.size)
            }.toString()
        }
    }

    private fun handlePull(reqId: String, obj: JsonObject): String {
        val ch = obj["channel"]?.jsonPrimitive?.content.orEmpty()
        val since = obj["since"]?.jsonPrimitive?.intOrNull ?: 0
        val list = channels[ch].orEmpty()
        val entries: JsonArray = buildJsonArray {
            for (idx in since until list.size) {
                add(
                    buildJsonObject {
                        put("seq", idx + 1)
                        put("ciphertext", list[idx])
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
        }.toString()
    }
}
