// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.osfans.trime.data.prefs.AppPrefs

/** Signature-protected. No caller-controlled paths, data or configuration are accepted. */
class MergeRequest : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.osfans.trime.naslite.MERGE") return
        if (!context.getSystemService(UserManager::class.java).isUserUnlocked) return
        if (!AppPrefs.defaultInstance().profile.periodicBackgroundSync.getValue()) return
        try {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "nas-merge",
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<BackgroundSyncWork>().build(),
            )
        } catch (_: IllegalStateException) {
            // At cold start the regular job may still be initializing.
        }
    }
}
