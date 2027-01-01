package com.vayunmathur.fooddelivery.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Local delivery addresses / search locations backed by [FoodPrefs].
 *
 * Every accessor is `suspend` on a single-writer IO dispatcher so concurrent mutations
 * never clobber one another and main threads never touch disk.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object AddressStore {
    private const val KEY = "saved_addresses"
    private val json = Json { ignoreUnknownKeys = true }
    private val io = Dispatchers.IO.limitedParallelism(1)

    suspend fun getAll(context: Context): List<SavedAddress> = withContext(io) { read(context) }

    suspend fun save(
        context: Context,
        address: SavedAddress,
    ) = withContext(io) {
        val list = read(context).toMutableList()
        val idx = list.indexOfFirst { it.id == address.id }
        val toSave =
            if (address.isDefault) {
                list.map { it.copy(isDefault = false) }.toMutableList()
            } else {
                list
            }
        if (idx >= 0) toSave[idx] = address else toSave.add(address)
        write(context, toSave)
    }

    suspend fun delete(
        context: Context,
        id: String,
    ) = withContext(io) {
        val remaining = read(context).filter { it.id != id }
        val normalized =
            if (remaining.isNotEmpty() && remaining.none { it.isDefault }) {
                remaining.mapIndexed { i, addr -> addr.copy(isDefault = i == 0) }
            } else {
                remaining
            }
        write(context, normalized)
    }

    suspend fun setDefault(
        context: Context,
        id: String,
    ) = withContext(io) {
        write(context, read(context).map { it.copy(isDefault = it.id == id) })
    }

    suspend fun getDefault(context: Context): SavedAddress? =
        withContext(io) {
            val all = read(context)
            all.firstOrNull { it.isDefault } ?: all.firstOrNull()
        }

    private fun read(context: Context): List<SavedAddress> =
        FoodPrefs.getJson(FoodPrefs.addresses(context), KEY, json, emptyList())

    private fun write(
        context: Context,
        list: List<SavedAddress>,
    ) {
        FoodPrefs.putString(FoodPrefs.addresses(context), KEY, json.encodeToString(list))
    }
}
