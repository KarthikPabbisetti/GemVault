package com.example.gemvault

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.entity.StreakRecordEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
}
