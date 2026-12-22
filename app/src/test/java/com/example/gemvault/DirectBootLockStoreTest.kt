package com.example.gemvault

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.DirectBootLockSnapshot
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.DirectBootReadResult
import com.example.gemvault.data.local.LockInstanceKey
import com.example.gemvault.data.local.LockOwnerKey
import com.example.gemvault.data.local.LockPersistenceException
import com.example.gemvault.data.local.LockTerminalReason
import org.json.JSONArray
import org.json.JSONObject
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
class DirectBootLockStoreTest {

    private lateinit var prefs: SharedPreferences

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("gemvault_direct_boot_locks_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    private fun sampleSnapshot(
        lockId: String = "active_focus_session",
        sourceType: String = "FOCUS_SESSION",
        sourceId: String = "42",
        startWallMs: Long = 1_700_000_000_000L,
        durationMs: Long = 3_600_000L,
        instanceId: String = "focus-42-1700000000000-a"
    ) = DirectBootLockSnapshot(
        lockId = lockId,
        sourceType = sourceType,
        sourceId = sourceId,
        startWallMs = startWallMs,
        startElapsedRealtimeMs = 10_000L,
        lastKnownElapsedRealtimeMs = 20_000L,
        lastKnownWallMs = startWallMs + 10_000L,
        durationMs = durationMs,
        bootCountAtStart = 3,
        accumulatedPreRebootMs = 0L,
        hideHomeScreen = true,
        blockSplitScreen = true,
        blockFloatingWindow = false,
        uninstallProtected = true,
        instanceId = instanceId
    )

    private fun legacyJson(vararg snaps: DirectBootLockSnapshot): String {
        val arr = JSONArray()
        snaps.forEach { lock ->
            arr.put(
                JSONObject().apply {
                    put("lockId", lock.lockId)
                    put("sourceType", lock.sourceType)
                    put("sourceId", lock.sourceId)
                    put("startWallMs", lock.startWallMs)
                    put("startElapsedRealtimeMs", lock.startElapsedRealtimeMs)
                    put("lastKnownElapsedRealtimeMs", lock.lastKnownElapsedRealtimeMs)
                    put("lastKnownWallMs", lock.lastKnownWallMs)
                    put("durationMs", lock.durationMs)
                    put("bootCountAtStart", lock.bootCountAtStart)
                    put("accumulatedPreRebootMs", lock.accumulatedPreRebootMs)
                    put("hideHomeScreen", lock.hideHomeScreen)
                    put("blockSplitScreen", lock.blockSplitScreen)
                    put("blockFloatingWindow", lock.blockFloatingWindow)
                    put("uninstallProtected", lock.uninstallProtected)
                }
            )
        }
        return arr.toString()
    }

    @Test
    fun legacyActiveJson_decodesAsValidWithoutTerminals() {
        val snap = sampleSnapshot(instanceId = "")
        prefs.edit().putString(DirectBootLockStore.KEY_LOCKS_JSON, legacyJson(snap)).commit()

        val result = DirectBootLockStore.readDocument(prefs)
        assertTrue(result is DirectBootReadResult.Valid)
        val doc = (result as DirectBootReadResult.Valid).document
        assertEquals(0L, doc.revision)
        assertEquals(1, doc.active.size)
        assertEquals(snap.lockId, doc.active.single().lockId)
        assertTrue(doc.terminals.isEmpty())
    }

    @Test
    fun emptyActiveArray_decodesAsValidWithZeroLocks() {
        prefs.edit().putString(DirectBootLockStore.KEY_LOCKS_JSON, "[]").commit()
        val result = DirectBootLockStore.readDocument(prefs)
        assertTrue(result is DirectBootReadResult.Valid)
        val doc = (result as DirectBootReadResult.Valid).document
        assertTrue(doc.active.isEmpty())
        assertTrue(doc.terminals.isEmpty())
    }

    @Test
    fun malformedActiveJson_returnsCorrupt() {
        prefs.edit()
            .putInt(DirectBootLockStore.KEY_METADATA_VERSION, DirectBootLockStore.METADATA_VERSION)
            .putString(DirectBootLockStore.KEY_LOCKS_JSON, "{not-valid-json")
            .putString(DirectBootLockStore.KEY_TERMINALS_JSON, "[]")
            .commit()

        assertTrue(DirectBootLockStore.readDocument(prefs) is DirectBootReadResult.Corrupt)
    }

    @Test
    fun malformedTerminalJson_returnsCorrupt_neverSilentEmptyList() {
        prefs.edit()
            .putInt(DirectBootLockStore.KEY_METADATA_VERSION, DirectBootLockStore.METADATA_VERSION)
            .putString(DirectBootLockStore.KEY_LOCKS_JSON, "[]")
            .putString(DirectBootLockStore.KEY_TERMINALS_JSON, "[{broken")
            .commit()

        assertTrue(DirectBootLockStore.readDocument(prefs) is DirectBootReadResult.Corrupt)
    }

    @Test
    fun wrongPrefType_returnsCorrupt() {
        prefs.edit()
            .putInt(DirectBootLockStore.KEY_METADATA_VERSION, DirectBootLockStore.METADATA_VERSION)
            .putInt(DirectBootLockStore.KEY_LOCKS_JSON, 12345)
            .putString(DirectBootLockStore.KEY_TERMINALS_JSON, "[]")
            .commit()

        assertTrue(DirectBootLockStore.readDocument(prefs) is DirectBootReadResult.Corrupt)
    }

    @Test
    fun unsupportedMetadataVersion_returnsUnsupportedVersion() {
        prefs.edit()
            .putInt(DirectBootLockStore.KEY_METADATA_VERSION, 99)
            .putString(DirectBootLockStore.KEY_LOCKS_JSON, "[]")
            .putString(DirectBootLockStore.KEY_TERMINALS_JSON, "[]")
            .commit()

        assertEquals(
            DirectBootReadResult.UnsupportedVersion(99),
            DirectBootLockStore.readDocument(prefs)
        )
    }

    @Test
    fun missingRequiredFields_orDuplicateConflictingIdentities_returnsCorrupt() {
        // Missing sourceId
        val missingField = JSONArray().put(
            JSONObject().apply {
                put("lockId", "a")
                put("sourceType", "FOCUS_SESSION")
                put("startWallMs", 10_000L)
                put("startElapsedRealtimeMs", 1_000L)
                put("lastKnownElapsedRealtimeMs", 2_000L)
                put("lastKnownWallMs", 11_000L)
                put("durationMs", 60_000L)
                put("bootCountAtStart", 1)
                put("accumulatedPreRebootMs", 0L)
            }
        )
        prefs.edit()
            .putInt(DirectBootLockStore.KEY_METADATA_VERSION, DirectBootLockStore.METADATA_VERSION)
            .putString(DirectBootLockStore.KEY_LOCKS_JSON, missingField.toString())
            .putString(DirectBootLockStore.KEY_TERMINALS_JSON, "[]")
            .commit()
        assertTrue(DirectBootLockStore.readDocument(prefs) is DirectBootReadResult.Corrupt)

        // Duplicate active lockId
        val s1 = sampleSnapshot(lockId = "dup", instanceId = "i1")
        val s2 = sampleSnapshot(lockId = "dup", instanceId = "i2")
        prefs.edit()
            .putInt(DirectBootLockStore.KEY_METADATA_VERSION, DirectBootLockStore.METADATA_VERSION)
            .putString(DirectBootLockStore.KEY_LOCKS_JSON, legacyJson(s1, s2))
            .putString(DirectBootLockStore.KEY_TERMINALS_JSON, "[]")
            .commit()
        assertTrue(DirectBootLockStore.readDocument(prefs) is DirectBootReadResult.Corrupt)
    }

    @Test
    fun terminateInstanceAtomic_removesActive_addsTerminal_advancesRevision_preservesUnrelated() {
        val focus = sampleSnapshot(lockId = "active_focus_session", sourceId = "1", instanceId = "inst-focus-1")
        val sched = sampleSnapshot(lockId = "schedule_7", sourceType = "SCHEDULE", sourceId = "7", instanceId = "inst-sched-7")
        val doc1 = DirectBootLockStore.upsertActiveAtomic(prefs, focus)
        val doc2 = DirectBootLockStore.upsertActiveAtomic(prefs, sched)
        assertEquals(doc1.revision + 1L, doc2.revision)

        val focusKey = LockInstanceKey(LockOwnerKey("active_focus_session", "FOCUS_SESSION", "1"), "inst-focus-1")
        val doc3 = DirectBootLockStore.terminateInstanceAtomic(
            prefs,
            focusKey,
            LockTerminalReason.COMPLETED,
            terminalWallMs = 1_700_000_999_000L
        )
        assertEquals(doc2.revision + 1L, doc3.revision)
        assertEquals(listOf("schedule_7"), doc3.active.map { it.lockId })
        assertEquals(1, doc3.terminals.size)
        assertEquals(focusKey, doc3.terminals.single().instance)
        assertEquals(LockTerminalReason.COMPLETED, doc3.terminals.single().reason)
    }

    @Test
    fun upsertActiveAtomic_refusesToResurrectTerminatedInstance() {
        val snap = sampleSnapshot(instanceId = "inst-dead")
        DirectBootLockStore.upsertActiveAtomic(prefs, snap)
        val key = LockInstanceKey(LockOwnerKey(snap.lockId, snap.sourceType, snap.sourceId), "inst-dead")
        val afterTerm = DirectBootLockStore.terminateInstanceAtomic(
            prefs,
            key,
            LockTerminalReason.CANCELLED,
            terminalWallMs = snap.startWallMs + 5_000L
        )

        val afterRetry = DirectBootLockStore.upsertActiveAtomic(prefs, snap)
        assertEquals(afterTerm.revision, afterRetry.revision)
        assertTrue(afterRetry.active.isEmpty())
        assertEquals(1, afterRetry.terminals.size)

        // Distinct new instance for same owner IS allowed.
        val newInstance = snap.copy(instanceId = "inst-new", startWallMs = snap.startWallMs + 60_000L)
        val afterNew = DirectBootLockStore.upsertActiveAtomic(prefs, newInstance)
        assertEquals(listOf("inst-new"), afterNew.active.map { it.instanceId })
    }

    @Test
    fun failedCommit_throwsLockPersistenceException() {
        val failingPrefs = FailingCommitSharedPreferences(prefs)
        val result = runCatching {
            DirectBootLockStore.upsertActiveAtomic(failingPrefs, sampleSnapshot())
        }
        assertTrue(result.exceptionOrNull() is LockPersistenceException)
    }

    @Test
    fun terminalRecords_containNoSensitiveMetadata() {
        val snap = sampleSnapshot(instanceId = "inst-minimal")
        val key = LockInstanceKey(LockOwnerKey(snap.lockId, snap.sourceType, snap.sourceId), "inst-minimal")
        DirectBootLockStore.terminateInstanceAtomic(
            prefs,
            key,
            LockTerminalReason.POLICY_REMOVED,
            terminalWallMs = 1_700_000_050_000L
        )

        val raw = prefs.getString(DirectBootLockStore.KEY_TERMINALS_JSON, null)!!
        val obj = JSONArray(raw).getJSONObject(0)
        val keys = obj.keys().asSequence().toSet()
        assertEquals(
            setOf("lockId", "sourceType", "sourceId", "instanceId", "reason", "terminalWallMs", "terminalRevision"),
            keys
        )
        assertFalse(raw.contains("package", ignoreCase = true))
        assertFalse(raw.contains("url", ignoreCase = true))
        assertFalse(raw.contains("channel", ignoreCase = true))
        assertFalse(raw.contains("tagName", ignoreCase = true))
    }

    private class FailingCommitSharedPreferences(
        private val delegate: SharedPreferences
    ) : SharedPreferences by delegate {
        override fun edit(): SharedPreferences.Editor = FailingCommitEditor(delegate.edit())
    }

    private class FailingCommitEditor(
        private val delegate: SharedPreferences.Editor
    ) : SharedPreferences.Editor {
        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { delegate.putString(key, value) }
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply { delegate.putStringSet(key, values) }
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { delegate.putInt(key, value) }
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { delegate.putLong(key, value) }
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { delegate.putFloat(key, value) }
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { delegate.putBoolean(key, value) }
        override fun remove(key: String?): SharedPreferences.Editor = apply { delegate.remove(key) }
        override fun clear(): SharedPreferences.Editor = apply { delegate.clear() }
        override fun commit(): Boolean = false
        override fun apply() = delegate.apply()
    }
}
