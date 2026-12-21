package com.example.gemvault.data.local

import android.content.Context
import android.os.UserManager

/**
 * Fail-closed check for Credential Encrypted (CE) storage availability.
 * Returns `true` only when [UserManager] is present and reports the user is unlocked.
 */
object UserStorageAvailability {
    fun isCredentialStorageAvailable(context: Context): Boolean =
        context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
}
