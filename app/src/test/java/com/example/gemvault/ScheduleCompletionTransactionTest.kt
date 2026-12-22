package com.example.gemvault

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.StreakRecordEntity
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.scheduler.completeScheduleInTransaction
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
import java.io.IOException
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScheduleCompletionTransactionTest {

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

    private suspend fun insertSchedule(
        title: String = "Morning Focus",
        type: ScheduleType = ScheduleType.RECURRING,
        status: ScheduleStatus = ScheduleStatus.ACTIVE,
        isEnabled: Boolean = true,
        snoozedUntilMs: Long? = null,
        startMinuteOfDay: Int = 540,
        endMinuteOfDay: Int = 600,
        oneTimeDateKey: String? = null
    ): ScheduleEntity {
        val dao = db.scheduleDao()
        val id = dao.upsert(
            ScheduleEntity(
                title = title,
                emoji = "📚",
                type = type,
                daysOfWeekBitmask = 127,
                oneTimeDateKey = oneTimeDateKey,
                startMinuteOfDay = startMinuteOfDay,
                endMinuteOfDay = endMinuteOfDay,
                isEnabled = isEnabled,
                status = status,
                snoozedUntilMs = snoozedUntilMs
            )
        )
        return dao.getById(id)!!
    }

    @Test
    fun recurringSchedule_cannotCompleteTwice() = runTest {
        val schedule = insertSchedule(type = ScheduleType.RECURRING, status = ScheduleStatus.ACTIVE)
        val day = LocalDate.of(2026, 12, 22)
        val nowMs = 1_700_000_000_000L

        assertTrue(completeScheduleInTransaction(db, schedule.id, nowMs, day, goalMinutes = 240))
        assertFalse(completeScheduleInTransaction(db, schedule.id, nowMs + 1_000L, day, goalMinutes = 240))

        val stored = db.scheduleDao().getById(schedule.id)!!
        assertEquals(ScheduleStatus.SCHEDULED, stored.status)
        assertTrue(stored.isEnabled)
        assertNull(stored.snoozedUntilMs)
        assertEquals(1, db.streakRecordDao().getByDay(day.toString())?.schedulesCompleted)
    }

    @Test
    fun oneTimeCompletion_disablesInSameStatement() = runTest {
        val schedule = insertSchedule(
            type = ScheduleType.ONE_TIME,
            status = ScheduleStatus.ACTIVE,
            isEnabled = true,
            oneTimeDateKey = "2026-12-22"
        )
        val day = LocalDate.of(2026, 12, 22)
        val nowMs = 1_700_000_000_000L

        assertEquals(1, db.scheduleDao().completeOneTimeIfActive(schedule.id, nowMs))
        val stored = db.scheduleDao().getById(schedule.id)!!
        assertEquals(ScheduleStatus.ENDED, stored.status)
        assertFalse(stored.isEnabled)
        assertNull(stored.snoozedUntilMs)

        // Repeated call affects 0 rows
        assertEquals(0, db.scheduleDao().completeOneTimeIfActive(schedule.id, nowMs))
    }

    @Test
    fun completionFailure_rollsBackScheduleStatus() = runTest {
        val schedule = insertSchedule(type = ScheduleType.RECURRING, status = ScheduleStatus.ACTIVE)
        val day = LocalDate.of(2026, 12, 22)
        val nowMs = 1_700_000_000_000L

        var caught: IOException? = null
        try {
            db.withTransaction {
                assertEquals(1, db.scheduleDao().completeRecurringIfActive(schedule.id, nowMs))
                throw IOException("simulated streak write failure")
            }
        } catch (e: IOException) {
            caught = e
        }

        assertNotNull(caught)
        val stored = db.scheduleDao().getById(schedule.id)!!
        assertEquals(ScheduleStatus.ACTIVE, stored.status)
        assertTrue(stored.isEnabled)
        assertNull(db.streakRecordDao().getByDay(day.toString()))
    }

    @Test
    fun futureSnooze_preventsActivation() = runTest {
        val nowMs = 1_700_000_000_000L
        val snoozeUntil = nowMs + 600_000L
        val schedule = insertSchedule(
            type = ScheduleType.RECURRING,
            status = ScheduleStatus.PAUSED,
            isEnabled = true,
            snoozedUntilMs = snoozeUntil
        )

        val rows = db.scheduleDao().activateIfEligible(schedule.id, ScheduleStatus.PAUSED, nowMs)
        assertEquals(0, rows)

        val stored = db.scheduleDao().getById(schedule.id)!!
        assertEquals(ScheduleStatus.PAUSED, stored.status)
        assertEquals(snoozeUntil, stored.snoozedUntilMs)

        // Once snooze expires, activation succeeds and clears snoozedUntilMs
        assertEquals(1, db.scheduleDao().activateIfEligible(schedule.id, ScheduleStatus.PAUSED, snoozeUntil))
        val activated = db.scheduleDao().getById(schedule.id)!!
        assertEquals(ScheduleStatus.ACTIVE, activated.status)
        assertNull(activated.snoozedUntilMs)
    }

    @Test
    fun snoozedSchedule_doesNotReceiveCompletionCredit() = runTest {
        val nowMs = 1_700_000_000_000L
        val snoozeUntil = nowMs + 300_000L
        val schedule = insertSchedule(
            type = ScheduleType.RECURRING,
            status = ScheduleStatus.ACTIVE,
            isEnabled = true,
            snoozedUntilMs = snoozeUntil
        )
        val day = LocalDate.of(2026, 12, 22)

        assertFalse(completeScheduleInTransaction(db, schedule.id, nowMs, day, goalMinutes = 240))
        val stored = db.scheduleDao().getById(schedule.id)!!
        assertEquals(ScheduleStatus.ACTIVE, stored.status)
        assertEquals(snoozeUntil, stored.snoozedUntilMs)
        assertNull(db.streakRecordDao().getByDay(day.toString()))
    }

    @Test
    fun disabledSchedule_doesNotReceiveCompletionCredit() = runTest {
        val nowMs = 1_700_000_000_000L
        val schedule = insertSchedule(
            type = ScheduleType.RECURRING,
            status = ScheduleStatus.ACTIVE,
            isEnabled = false
        )
        val day = LocalDate.of(2026, 12, 22)

        assertFalse(completeScheduleInTransaction(db, schedule.id, nowMs, day, goalMinutes = 240))
        val stored = db.scheduleDao().getById(schedule.id)!!
        assertEquals(ScheduleStatus.ACTIVE, stored.status)
        assertFalse(stored.isEnabled)
        assertNull(db.streakRecordDao().getByDay(day.toString()))
    }

    @Test
    fun duplicateDelivery_incrementsStreakExactlyOnce() = runTest {
        val day = LocalDate.of(2026, 12, 22)
        val yesterday = day.minusDays(1)
        val nowMs = 1_700_000_000_000L

        db.streakRecordDao().insertIfAbsent(
            StreakRecordEntity(
                dayKey = yesterday.toString(),
                focusMinutesLogged = 240,
                dailyGoalMinutes = 240,
                goalMet = true,
                currentStreakCount = 4
            )
        )
        val schedule = insertSchedule(type = ScheduleType.ONE_TIME, status = ScheduleStatus.ACTIVE, oneTimeDateKey = day.toString())

        val first = completeScheduleInTransaction(db, schedule.id, nowMs, day, goalMinutes = 240)
        val second = completeScheduleInTransaction(db, schedule.id, nowMs, day, goalMinutes = 240)
        val third = completeScheduleInTransaction(db, schedule.id, nowMs + 5_000L, day, goalMinutes = 240)

        assertTrue(first)
        assertFalse(second)
        assertFalse(third)

        val record = db.streakRecordDao().getByDay(day.toString())!!
        assertEquals(1, record.schedulesCompleted)
        assertEquals(4, record.currentStreakCount)
        assertEquals(ScheduleStatus.ENDED, db.scheduleDao().getById(schedule.id)?.status)
        assertFalse(db.scheduleDao().getById(schedule.id)!!.isEnabled)
    }

    @Test
    fun editedSchedule_staleObservationCannotRestoreOldStatus() = runTest {
        val day = LocalDate.of(2026, 12, 22)
        val nowMs = 1_700_000_000_000L
        val observedActive = insertSchedule(
            type = ScheduleType.RECURRING,
            status = ScheduleStatus.ACTIVE,
            startMinuteOfDay = 540,
            endMinuteOfDay = 600
        )

        // Simulate user editing the schedule window after it was read.
        db.scheduleDao().update(
            observedActive.copy(
                startMinuteOfDay = 840,
                endMinuteOfDay = 960
            )
        )

        // Stale observation must not transition or grant completion credit.
        assertFalse(
            completeScheduleInTransaction(
                db = db,
                scheduleId = observedActive.id,
                nowMs = nowMs,
                accountingDay = day,
                goalMinutes = 240,
                expectedSchedule = observedActive
            )
        )

        val stored = db.scheduleDao().getById(observedActive.id)!!
        assertEquals(840, stored.startMinuteOfDay)
        assertEquals(960, stored.endMinuteOfDay)
        assertEquals(ScheduleStatus.ACTIVE, stored.status)
        assertNull(db.streakRecordDao().getByDay(day.toString()))

        // Also verify stale status-conditional delete/setEnabled cannot affect modified row.
        db.scheduleDao().update(stored.copy(status = ScheduleStatus.PAUSED, isEnabled = false))
        assertEquals(0, db.scheduleDao().deleteIfCurrent(observedActive.id, ScheduleStatus.ACTIVE, true))
        assertEquals(0, db.scheduleDao().setEnabledIfCurrent(observedActive.id, true, false, ScheduleStatus.PAUSED))
        assertNotNull(db.scheduleDao().getById(observedActive.id))
    }
}
