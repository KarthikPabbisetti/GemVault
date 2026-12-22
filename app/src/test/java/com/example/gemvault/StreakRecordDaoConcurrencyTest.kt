package com.example.gemvault

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.entity.FocusSessionEntity
import com.example.gemvault.data.local.entity.StreakRecordEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import com.example.gemvault.focus.FocusEngineCoordinator
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.time.LocalDate
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StreakRecordDaoConcurrencyTest {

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

    @Test
    fun focusRecalculation_preservesScheduleCount() = runTest {
        val dao = db.streakRecordDao()
        val dayKey = "2026-12-22"
        dao.insertIfAbsent(StreakRecordEntity(dayKey = dayKey, dailyGoalMinutes = 240))
        assertEquals(1, dao.incrementSchedulesCompleted(dayKey))
        assertEquals(1, dao.incrementSchedulesCompleted(dayKey))

        assertEquals(
            1,
            dao.updateFocusDerivedFields(
                dayKey = dayKey,
                focusMinutesLogged = 250,
                dailyGoalMinutes = 240,
                goalMet = true,
                currentStreakCount = 5
            )
        )
        val stored = dao.getByDay(dayKey)!!
        assertEquals(2, stored.schedulesCompleted)
        assertEquals(250, stored.focusMinutesLogged)
        assertTrue(stored.goalMet)
        assertEquals(5, stored.currentStreakCount)
    }

    @Test
    fun scheduleIncrement_preservesFreezeUsed() = runTest {
        val dao = db.streakRecordDao()
        val dayKey = "2026-12-22"
        dao.insertIfAbsent(
            StreakRecordEntity(
                dayKey = dayKey,
                dailyGoalMinutes = 240,
                freezeUsed = true
            )
        )
        assertEquals(1, dao.incrementSchedulesCompleted(dayKey))
        val stored = dao.getByDay(dayKey)!!
        assertEquals(1, stored.schedulesCompleted)
        assertTrue(stored.freezeUsed)
    }

    @Test
    fun scheduleIncrement_preservesWasResetByEmergency() = runTest {
        val dao = db.streakRecordDao()
        val dayKey = "2026-12-22"
        dao.insertIfAbsent(
            StreakRecordEntity(
                dayKey = dayKey,
                dailyGoalMinutes = 240,
                wasResetByEmergency = true
            )
        )
        assertEquals(1, dao.incrementSchedulesCompleted(dayKey))
        val stored = dao.getByDay(dayKey)!!
        assertEquals(1, stored.schedulesCompleted)
        assertTrue(stored.wasResetByEmergency)
    }

    @Test
    fun focusUpdate_preservesRepaired() = runTest {
        val dao = db.streakRecordDao()
        val dayKey = "2026-12-22"
        dao.insertIfAbsent(
            StreakRecordEntity(
                dayKey = dayKey,
                dailyGoalMinutes = 240,
                repaired = true
            )
        )
        assertEquals(
            1,
            dao.updateFocusDerivedFields(
                dayKey = dayKey,
                focusMinutesLogged = 120,
                dailyGoalMinutes = 240,
                goalMet = false,
                currentStreakCount = 3
            )
        )
        val stored = dao.getByDay(dayKey)!!
        assertTrue(stored.repaired)
        assertEquals(120, stored.focusMinutesLogged)
        assertEquals(3, stored.currentStreakCount)
    }

    @Test
    fun focusUpdate_preservesLimitsRespected() = runTest {
        val dao = db.streakRecordDao()
        val dayKey = "2026-12-22"
        dao.insertIfAbsent(
            StreakRecordEntity(
                dayKey = dayKey,
                dailyGoalMinutes = 240,
                limitsRespected = false
            )
        )
        assertEquals(
            1,
            dao.updateFocusDerivedFields(
                dayKey = dayKey,
                focusMinutesLogged = 260,
                dailyGoalMinutes = 240,
                goalMet = true,
                currentStreakCount = 4
            )
        )
        val stored = dao.getByDay(dayKey)!!
        assertFalse(stored.limitsRespected)
        assertEquals(260, stored.focusMinutesLogged)
        assertTrue(stored.goalMet)
    }

    @Test
    fun historicalFocusRecovery_updatesOriginalDayKey() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        FocusEngineCoordinator.resetForTest()
        GemVaultDatabase.resetForTest()
        try {
            val singletonDb = GemVaultDatabase.getInstance(context)
            val prefs = UserPreferencesRepository.create(context)
            // Current daily goal is much higher than the historical day's goal.
            prefs.setDailyFocusGoalMinutes(480)

            val today = LocalDate.now()
            val todayKey = today.toString()
            val historicalDayKey = today.minusDays(2).toString()

            singletonDb.streakRecordDao().insertIfAbsent(
                StreakRecordEntity(
                    dayKey = historicalDayKey,
                    focusMinutesLogged = 0,
                    dailyGoalMinutes = 120,
                    goalMet = false,
                    limitsRespected = false,
                    schedulesCompleted = 3,
                    currentStreakCount = 0,
                    freezeUsed = false,
                    repaired = true,
                    wasResetByEmergency = false
                )
            )
            singletonDb.focusSessionDao().insertNew(
                FocusSessionEntity(
                    mode = FocusMode.TIMER,
                    tagId = 1L,
                    targetDurationMs = 130 * 60_000L,
                    actualDurationMs = 130 * 60_000L,
                    status = FocusSessionStatus.COMPLETED,
                    dayKey = historicalDayKey,
                    startWallMs = 1_700_000_000_000L,
                    endWallMs = 1_700_007_800_000L
                )
            )

            FocusEngineCoordinator.getInstance(context).updateStreakRecordForDay(historicalDayKey)

            val historicalRecord = singletonDb.streakRecordDao().getByDay(historicalDayKey)!!
            assertEquals(130, historicalRecord.focusMinutesLogged)
            assertEquals(120, historicalRecord.dailyGoalMinutes)
            assertTrue(historicalRecord.goalMet)
            assertEquals(1, historicalRecord.currentStreakCount)
            // Non-focus flags must be preserved.
            assertEquals(3, historicalRecord.schedulesCompleted)
            assertFalse(historicalRecord.limitsRespected)
            assertTrue(historicalRecord.repaired)
            assertFalse(historicalRecord.freezeUsed)
            assertFalse(historicalRecord.wasResetByEmergency)
            // Today must NOT receive credit for the historical session.
            assertNull(singletonDb.streakRecordDao().getByDay(todayKey))
        } finally {
            FocusEngineCoordinator.resetForTest()
            GemVaultDatabase.resetForTest()
        }
    }
}
