package com.mygymapp.data.sync

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** When the phone was last compared with the server, and how many problems that found. */
data class BackupCheckStatus(val checkedAtMillis: Long, val problems: Int)

/**
 * Outcome of the last completed full backup check, manual or at app open. Disposable UI state:
 * losing it only means Options shows no date and one notification may repeat.
 */
@Singleton
class BackupCheckStatusRepository @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("backup_check", Context.MODE_PRIVATE)

    fun last(): BackupCheckStatus? {
        val at = prefs.getLong("checkedAt", 0L)
        return if (at == 0L) null else BackupCheckStatus(at, prefs.getInt("problems", 0))
    }

    fun record(problems: Int, atMillis: Long = System.currentTimeMillis()) = prefs.edit {
        putLong("checkedAt", atMillis)
        putInt("problems", problems)
    }

    /** Fingerprint of the problems already notified, so opening the app again doesn't repeat them. */
    fun notifiedProblems(): String = prefs.getString("notified", "") ?: ""

    fun setNotifiedProblems(fingerprint: String) = prefs.edit { putString("notified", fingerprint) }
}
