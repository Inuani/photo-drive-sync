package com.photodrivesync.app

import android.app.Application
import com.photodrivesync.app.data.SyncPreferences
import com.photodrivesync.app.sync.SyncNotifier
import com.photodrivesync.app.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PhotoDriveSyncApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        SyncNotifier.ensureChannel(this)
        appScope.launch {
            val settings = SyncPreferences(this@PhotoDriveSyncApp).current()
            SyncScheduler.applySettings(this@PhotoDriveSyncApp, settings)
        }
    }
}
