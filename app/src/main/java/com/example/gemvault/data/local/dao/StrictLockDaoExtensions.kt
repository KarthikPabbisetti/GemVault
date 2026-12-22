package com.example.gemvault.data.local.dao

import com.example.gemvault.data.local.entity.StrictLockStateEntity

internal suspend fun StrictLockStateDao.deleteObserved(observed: StrictLockStateEntity): Boolean =
    deleteIfClockMatches(
        lockId = observed.lockId,
        sourceType = observed.sourceType,
        sourceId = observed.sourceId,
        startWallMs = observed.startWallMs,
        startElapsedRealtimeMs = observed.startElapsedRealtimeMs,
        durationMs = observed.durationMs,
        bootCountAtStart = observed.bootCountAtStart,
        accumulatedPreRebootMs = observed.accumulatedPreRebootMs
    ) == 1
