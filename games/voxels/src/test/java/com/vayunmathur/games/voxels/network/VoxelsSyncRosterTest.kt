package com.vayunmathur.games.voxels.network

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

/**
 * Roster verification ([VoxelsSync.verifiedRoster]): one malformed member record on the
 * members channel must not drop the legitimate, owner-signed records around it. The
 * signature check is injected (a record verifies iff its signature bytes are "good"
 * and it is bound to the world and member it claims), so no native PQC is needed.
 */
@OptIn(ExperimentalEncodingApi::class)
class VoxelsSyncRosterTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun member(id: String, sig: String): String =
        json.encodeToString(VoxelsSync.SignedMember(VoxelsSync.Member(id = id, role = VoxelsRoles.EDITOR), sig))

    @Test fun malformedSignatureDoesNotPoisonRoster() = kotlinx.coroutines.runBlocking {
        val worldId = "roster-test-world"
        val goodSig = Base64.encode("good".encodeToByteArray())
        // A member-shaped record whose signature is not Base64 at all (a corrupted or
        // crafted members-channel entry), placed before the legitimate record.
        val malformed = member("ghost", "!!!not-base64!!!")
        val valid = member("editor-1", goodSig)
        // Valid Base64 and a "good" signature, but the record replayed under another
        // world's id must not verify there (the fake binds world|id|role, as the real one does).
        val foreign = member("intruder", goodSig)

        val roster = VoxelsSync.verifiedRoster(worldId, listOf(malformed, "not json", valid)) { data, sig ->
            sig.contentEquals("good".encodeToByteArray()) &&
                data.decodeToString() == "$worldId|editor-1|${VoxelsRoles.EDITOR}"
        }
        assertEquals(mapOf("editor-1" to VoxelsRoles.EDITOR), roster)

        val foreignRoster = VoxelsSync.verifiedRoster(worldId, listOf(foreign)) { data, sig ->
            sig.contentEquals("good".encodeToByteArray()) &&
                data.decodeToString() == "other-world|intruder|${VoxelsRoles.EDITOR}"
        }
        assertEquals(emptyMap(), foreignRoster)
    }
}
