package com.example.gemvault

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.entity.FocusSessionEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FocusSessionDaoRecoveryTest {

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

    private suspend fun insertRunning(
        dayKey: String = "2026-12-20",
        startWallMs: Long = 1_700_000_000_000L,
        mode: FocusMode = FocusMode.POMODORO,
        tagId: Long = 2L
    ): Long = db.focusSessionDao().insertNew(
        FocusSessionEntity(
            mode = mode,
            tagId = tagId,
            targetDurationMs = 1_500_000L,
            actualDurationMs = 0L,
            status = FocusSessionStatus.RUNNING,
            dayKey = dayKey,
            startWallMs = startWallMs
        )
    )

    @Test
    fun finalizedSession_cannotBeFinalizedTwice() = runTest {
        val dao = db.focusSessionDao()
        val startWall = 1_700_000_000_000L
        val id = insertRunning(startWallMs = startWall)

        val first = dao.finalizeIfRunning(
            id = id,
            expectedStartWallMs = startWall,
            tagId = 3L,
            targetDurationMs = 1_500_000L,
            actualDurationMs = 1_500_000L,
            pauseCount = 1,
            completedPomodoroRounds = 1,
            isStrictMode = true,
            terminalStatus = FocusSessionStatus.COMPLETED,
            endWallMs = startWall + 1_500_000L
        )
        assertEquals(1, first)

        val second = dao.finalizeIfRunning(
            id = id,
            expectedStartWallMs = startWall,
            tagId = 4L,
            targetDurationMs = 999_000L,
            actualDurationMs = 100_000L,
            pauseCount = 9,
            completedPomodoroRounds = 5,
            isStrictMode = false,
            terminalStatus = FocusSessionStatus.ABANDONED,
            endWallMs = startWall + 9_999_999L
        )
        assertEquals(0, second)

        val stored = dao.getById(id)!!
        assertEquals(FocusSessionStatus.COMPLETED, stored.status)
        assertEquals(3L, stored.tagId)
        assertEquals(1_500_000L, stored.actualDurationMs)
        assertEquals(1, stored.pauseCount)
    }

    @Test
    fun discardIfRunning_repeatedCallReturnsZero() = runTest {
        val dao = db.focusSessionDao()
        val startWall = 1_700_000_000_000L
        val id = insertRunning(startWallMs = startWall)

        assertEquals(1, dao.discardIfRunning(id, startWall))
        assertNull(dao.getById(id))
        assertEquals(0, dao.discardIfRunning(id, startWall))
    }

    @Test
    fun discardIfRunning_doesNotDeleteCompletedSession() = runTest {
        val dao = db.focusSessionDao()
        val startWall = 1_700_000_000_000L
        val id = insertRunning(startWallMs = startWall)

        assertEquals(
            1,
            dao.finalizeIfRunning(
                id = id,
                expectedStartWallMs = startWall,
                tagId = 2L,
                targetDurationMs = 1_500_000L,
                actualDurationMs = 1_500_000L,
                pauseCount = 0,
                completedPomodoroRounds = 1,
                isStrictMode = false,
                terminalStatus = FocusSessionStatus.COMPLETED,
                endWallMs = startWall + 1_500_000L
            )
        )
        assertEquals(0, dao.discardIfRunning(id, startWall))
        assertNotNull(dao.getById(id))
        assertEquals(FocusSessionStatus.COMPLETED, dao.getById(id)?.status)
    }

    @Test
    fun finalizeIfRunning_wrongStartWallReturnsZero() = runTest {
        val dao = db.focusSessionDao()
        val startWall = 1_700_000_000_000L
        val id = insertRunning(startWallMs = startWall)

        val rows = dao.finalizeIfRunning(
            id = id,
            expectedStartWallMs = startWall + 1L,
            tagId = 2L,
            targetDurationMs = 1_500_000L,
            actualDurationMs = 1_500_000L,
            pauseCount = 0,
            completedPomodoroRounds = 1,
            isStrictMode = false,
            terminalStatus = FocusSessionStatus.COMPLETED,
            endWallMs = startWall + 1_500_000L
        )
        assertEquals(0, rows)
        assertEquals(FocusSessionStatus.RUNNING, dao.getById(id)?.status)
    }

    @Test
    fun finalizeIfRunning_preservesDayKey() = runTest {
        val dao = db.focusSessionDao()
        val startWall = 1_700_000_000_000L
        val id = insertRunning(dayKey = "2026-12-19", startWallMs = startWall)

        assertEquals(
            1,
            dao.finalizeIfRunning(
                id = id,
                expectedStartWallMs = startWall,
                tagId = 3L,
                targetDurationMs = 1_800_000L,
                actualDurationMs = 1_800_000L,
                pauseCount = 0,
                completedPomodoroRounds = 0,
                isStrictMode = false,
                terminalStatus = FocusSessionStatus.COMPLETED,
                endWallMs = startWall + 86_400_000L
            )
        )
        assertEquals("2026-12-19", dao.getById(id)?.dayKey)
    }

    @Test
    fun finalizeIfRunning_preservesOriginalStartWall() = runTest {
        val dao = db.focusSessionDao()
        val startWall = 1_700_000_123_456L
        val id = insertRunning(startWallMs = startWall)

        assertEquals(
            1,
            dao.finalizeIfRunning(
                id = id,
                expectedStartWallMs = startWall,
                tagId = 2L,
                targetDurationMs = 1_500_000L,
                actualDurationMs = 1_500_000L,
                pauseCount = 0,
                completedPomodoroRounds = 1,
                isStrictMode = false,
                terminalStatus = FocusSessionStatus.COMPLETED,
                endWallMs = startWall + 1_500_000L
            )
        )
        assertEquals(startWall, dao.getById(id)?.startWallMs)
        assertEquals(FocusMode.POMODORO, dao.getById(id)?.mode)
    }
}
