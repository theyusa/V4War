package io.nekohasekai.sagernet.byedpi

import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.outbound.types.ByeDpi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProfileChangeTest {
    private fun strategy(command: String) = ByeDpi().apply { name = "ByeDPI · Auto"; args = command }

    @Test fun separateProfileHasUniqueNameAndUndoRemovesOnlyThatProfile() = runBlocking {
        val profiles = mutableMapOf<Long, ProxyEntity>()
        val change = ProfileChange.save(strategy("-s1"), null, listOf("ByeDPI · Auto", "byedpi · auto (2)"),
            create = { ProxyEntity(id = 9, groupId = 3).putOutbound(it).also { row -> profiles[row.id] = row } },
            update = { fail("Should create") })
        assertEquals("ByeDPI · Auto (3)", change.profile.name)
        ProfileChange.undo(change.snapshot(7, true), profiles.getValue(9), 9,
            update = { fail("Should delete") }, remove = { profiles.remove(it.id) })
        assertTrue(profiles.isEmpty())
    }

    @Test fun currentProfileKeepsIdAndUndoRestoresOriginalCommand() = runBlocking {
        var saved = ProxyEntity(id = 4, groupId = 2).putOutbound(strategy("-s2"))
        val change = ProfileChange.save(strategy("-s1"), saved, emptyList(),
            create = { error("Should update") }, update = { saved = it })
        assertEquals("-s1", (saved.outbound as ByeDpi).args)
        ProfileChange.undo(change.snapshot(4, true), saved, 4,
            update = { saved = it }, remove = { fail("Should restore") })
        assertEquals(4L, saved.id)
        assertEquals("-s2", (saved.outbound as ByeDpi).args)
    }

    @Test fun undoProtectsModifiedMovedAndUnselectedProfiles() = runBlocking {
        val row = ProxyEntity(id = 9, groupId = 3).putOutbound(strategy("-s1"))
        val data = ProfileChange(row, null).snapshot(7, false)
        for (candidate in listOf(row.copy(groupId = 8), row.copy(id = 10), row.copy().putOutbound(strategy("-s2")), row)) {
            val result = runCatching {
                ProfileChange.undo(data, candidate, if (candidate === row) 7 else candidate.id,
                    update = { fail() }, remove = { fail() })
            }
            assertTrue(result.exceptionOrNull() is IllegalStateException)
        }
        data.remove("created")
        ProfileChange.undo(data, row, 9, update = { fail() }, remove = { fail() })
    }
}
