# Keep WorkManager worker and BootReceiver classes intact under R8
-keep class com.photodrivesync.app.sync.SyncWorker { *; }
-keep class com.photodrivesync.app.sync.BootReceiver { *; }
