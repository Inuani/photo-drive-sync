package com.photodrivesync.app.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.photodrivesync.app.data.SyncPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                    SyncScheduler.cancelActiveSyncs(appContext)
                }
                val settings = SyncPreferences(appContext).current()
                SyncScheduler.applySettings(appContext, settings)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
