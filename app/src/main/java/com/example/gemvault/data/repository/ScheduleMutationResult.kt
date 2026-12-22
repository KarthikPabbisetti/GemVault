package com.example.gemvault.data.repository

sealed interface ScheduleMutationResult {
    data object Applied : ScheduleMutationResult
    data object Unchanged : ScheduleMutationResult
    data object NotFound : ScheduleMutationResult
    data object NotEligible : ScheduleMutationResult
    data object RepairPending : ScheduleMutationResult
    data class Invalid(val reason: String) : ScheduleMutationResult
}
