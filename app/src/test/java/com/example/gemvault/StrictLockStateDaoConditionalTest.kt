package com.example.gemvault

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.dao.deleteObserved
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StrictLockStateDaoConditionalTest {

    private lateinit var db: GemVaultDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, GemVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun sampleLock(
        lockId: String = "focus_active",
        sourceType: String = "FOCUS_SESSION",
        sourceId: String = "42",
        startWallMs: Long = 1_700_000_000_000L,
        startElapsedRealtimeMs: Long = 123_456L,
        durationMs: Long = 3_600_000L,
        bootCountAtStart: Int = 5,
        accumulatedPreRebootMs: Long = 60_000L,
        hideHomeScreen: Boolean = true,
        blockSplitScreen: Boolean = true,
        blockFloatingWindow: Boolean = false,
        uninstallProtected: Boolean = true
    ) = StrictLockStateEntity(
        lockId = lockId,
        sourceType = sourceType,
        sourceId = sourceId,
        startWallMs = startWallMs,
        startElapsedRealtimeMs = startElapsedRealtimeMs,
        durationMs = durationMs,
        bootCountAtStart = bootCountAtStart,
        accumulatedPreRebootMs = accumulatedPreRebootMs,
        hideHomeScreen = hideHomeScreen,
        blockSplitScreen = blockSplitScreen,
        blockFloatingWindow = blockFloatingWindow,
        uninstallProtected = uninstallProtected
    )

    @Test
    fun deleteIfOwnerMatches_requiresExactSourceAndStartWall() = runTest {
        val dao = db.strictLockStateDao()
        val lock = sampleLock()
        dao.upsert(lock)

        assertEquals(
            0,
            dao.deleteIfOwnerMatches(lock.lockId, lock.sourceType, "99", lock.startWallMs)
        )
        assertEquals(
            0,
            dao.deleteIfOwnerMatches(lock.lockId, lock.sourceType, lock.sourceId, lock.startWallMs + 1L)
        )
        assertNotNull(dao.getById(lock.lockId))

        assertEquals(
            1,
            dao.deleteIfOwnerMatches(lock.lockId, lock.sourceType, lock.sourceId, lock.startWallMs)
        )
        assertNull(dao.getById(lock.lockId))
    }

    @Test
    fun deleteIfClockMatches_andDeleteObserved_failOnAnyClockMismatch() = runTest {
        val dao = db.strictLockStateDao()
        val lock = sampleLock()
        dao.upsert(lock)

        // Mismatched accumulatedPreRebootMs
        assertEquals(
            0,
            dao.deleteIfClockMatches(
                lock.lockId, lock.sourceType, lock.sourceId, lock.startWallMs,
                lock.startElapsedRealtimeMs, lock.durationMs, lock.bootCountAtStart,
                lock.accumulatedPreRebootMs + 1_000L
            )
        )
        assertFalse(dao.deleteObserved(lock.copy(accumulatedPreRebootMs = lock.accumulatedPreRebootMs + 1_000L)))

        // Mismatched bootCountAtStart
        assertEquals(
            0,
            dao.deleteIfClockMatches(
                lock.lockId, lock.sourceType, lock.sourceId, lock.startWallMs,
                lock.startElapsedRealtimeMs, lock.durationMs, lock.bootCountAtStart + 1,
                lock.accumulatedPreRebootMs
            )
        )
        assertFalse(dao.deleteObserved(lock.copy(bootCountAtStart = lock.bootCountAtStart + 1)))

        // Mismatched startElapsedRealtimeMs
        assertEquals(
            0,
            dao.deleteIfClockMatches(
                lock.lockId, lock.sourceType, lock.sourceId, lock.startWallMs,
                lock.startElapsedRealtimeMs + 500L, lock.durationMs, lock.bootCountAtStart,
                lock.accumulatedPreRebootMs
            )
        )
        assertFalse(dao.deleteObserved(lock.copy(startElapsedRealtimeMs = lock.startElapsedRealtimeMs + 500L)))
        assertNotNull(dao.getById(lock.lockId))

        // Exact match deletes via deleteObserved
        assertTrue(dao.deleteObserved(lock))
        assertNull(dao.getById(lock.lockId))
        assertFalse(dao.deleteObserved(lock))
    }

    @Test
    fun updateClockIfUnchanged_updatesOnlyClockFieldsAndRejectsStaleObservation() = runTest {
        val dao = db.strictLockStateDao()
        val lock = sampleLock(
            hideHomeScreen = true,
            blockSplitScreen = true,
            blockFloatingWindow = false,
            uninstallProtected = true
        )
        dao.upsert(lock)

        // First update succeeds and preserves policy flags.
        val updated = dao.updateClockIfUnchanged(
            lockId = lock.lockId,
            sourceType = lock.sourceType,
            sourceId = lock.sourceId,
            expectedStartWallMs = lock.startWallMs,
            expectedStartElapsedMs = lock.startElapsedRealtimeMs,
            expectedDurationMs = lock.durationMs,
            expectedBootCount = lock.bootCountAtStart,
            expectedAccumulatedMs = lock.accumulatedPreRebootMs,
            newStartElapsedMs = 1_000L,
            newBootCount = lock.bootCountAtStart + 1,
            newAccumulatedMs = lock.accumulatedPreRebootMs + 120_000L
        )
        assertEquals(1, updated)

        val after = dao.getById(lock.lockId)!!
        assertEquals(1_000L, after.startElapsedRealtimeMs)
        assertEquals(lock.bootCountAtStart + 1, after.bootCountAtStart)
        assertEquals(lock.accumulatedPreRebootMs + 120_000L, after.accumulatedPreRebootMs)
        // Policy fields untouched
        assertTrue(after.hideHomeScreen)
        assertTrue(after.blockSplitScreen)
        assertFalse(after.blockFloatingWindow)
        assertTrue(after.uninstallProtected)

        // Stale observation affects 0 rows.
        val staleUpdate = dao.updateClockIfUnchanged(
            lockId = lock.lockId,
            sourceType = lock.sourceType,
            sourceId = lock.sourceId,
            expectedStartWallMs = lock.startWallMs,
            expectedStartElapsedMs = lock.startElapsedRealtimeMs,
            expectedDurationMs = lock.durationMs,
            expectedBootCount = lock.bootCountAtStart,
            expectedAccumulatedMs = lock.accumulatedPreRebootMs,
            newStartElapsedMs = 9_999L,
            newBootCount = 99,
            newAccumulatedMs = 999_999L
        )
        assertEquals(0, staleUpdate)
        assertEquals(after, dao.getById(lock.lockId))
    }

    @Test
    fun insertIfAbsent_returnsMinusOneAndPreservesExistingRow() = runTest {
        val dao = db.strictLockStateDao()
        val original = sampleLock(sourceId = "100", durationMs = 1_800_000L)
        val firstRowId = dao.insertIfAbsent(original)
        assertTrue(firstRowId > 0L)

        val conflicting = original.copy(sourceId = "200", durationMs = 7_200_000L, hideHomeScreen = false)
        val secondRowId = dao.insertIfAbsent(conflicting)
        assertEquals(-1L, secondRowId)
        assertEquals(original, dao.getById(original.lockId))
    }
}
