package com.example.gemvault.data.local

import com.example.gemvault.data.local.entity.StrictLockStateEntity
import kotlinx.coroutines.flow.StateFlow

data class EffectiveLockProjection(
    val generation: Long,
    val ready: Boolean,
    val locks: List<StrictLockStateEntity>
)

interface EffectiveLockStateSource {
    val effectiveLocks: StateFlow<EffectiveLockProjection>
}
