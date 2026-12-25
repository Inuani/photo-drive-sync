package com.photodrivesync.app.ui

import android.app.Application
import android.content.Intent
import android.content.IntentSender
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.photodrivesync.app.BuildConfig
import com.photodrivesync.app.auth.GoogleDriveAuthManager
import com.photodrivesync.app.data.SyncPreferences
import com.photodrivesync.app.data.SyncSettings
import com.photodrivesync.app.data.UploadedMediaStore
import com.photodrivesync.app.drive.DriveApiClient
import com.photodrivesync.app.sync.SyncNotifier
import com.photodrivesync.app.sync.SyncScheduler
import com.photodrivesync.app.sync.SyncWorker
import com.photodrivesync.app.update.ReleaseInfo
import com.photodrivesync.app.update.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SyncProgressInfo(
    val isRunning: Boolean = false,
    val currentFile: String? = null,
    val doneCount: Int = 0,
    val totalCount: Int = 0
)

data class MainUiState(
    val settings: SyncSettings = SyncSettings(),
    val hasMediaPermissions: Boolean = false,
    val uploadedCount: Int = 0,
    val isAuthenticating: Boolean = false,
    val progress: SyncProgressInfo = SyncProgressInfo(),
    val statusBanner: String? = null,
    val availableUpdate: ReleaseInfo? = null,
    val isCheckingUpdate: Boolean = false
)

sealed class UiEvent {
    data class LaunchConsent(val intentSender: IntentSender) : UiEvent()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val preferences = SyncPreferences(appContext)
    private val authManager = GoogleDriveAuthManager(appContext)
    private val driveClient = DriveApiClient()
    private val uploadedStore = UploadedMediaStore(appContext)
    private val updateChecker = UpdateChecker()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()

    private val _hasPermissions = MutableStateFlow(false)
    private val _uploadedCount = MutableStateFlow(0)
    private val _isAuthenticating = MutableStateFlow(false)
    private val _statusBanner = MutableStateFlow<String?>(null)
    private val _availableUpdate = MutableStateFlow<ReleaseInfo?>(null)
    private val _isCheckingUpdate = MutableStateFlow(false)

    private val workManager = WorkManager.getInstance(appContext)

    private val progressFlow = combine(
        workManager.getWorkInfosForUniqueWorkFlow(SyncScheduler.UNIQUE_MANUAL_WORK),
        workManager.getWorkInfosForUniqueWorkFlow(SyncScheduler.UNIQUE_WATCHER_WORK),
        workManager.getWorkInfosForUniqueWorkFlow(SyncScheduler.UNIQUE_PERIODIC_WORK),
        workManager.getWorkInfosForUniqueWorkFlow(SyncScheduler.UNIQUE_CONTINUATION_WORK)
    ) { manual, watcher, periodic, continuation ->
        val running = (manual + watcher + periodic + continuation)
            .firstOrNull { it.state == WorkInfo.State.RUNNING }

        if (running == null) {
            refreshUploadedCount()
            SyncProgressInfo(isRunning = false)
        } else {
            refreshUploadedCount()
            SyncProgressInfo(
                isRunning = true,
                currentFile = running.progress.getString(SyncWorker.KEY_CURRENT_FILE),
                doneCount = running.progress.getInt(SyncWorker.KEY_DONE_COUNT, 0),
                totalCount = running.progress.getInt(SyncWorker.KEY_TOTAL_COUNT, 0)
            )
        }
    }

    val uiState: StateFlow<MainUiState> = combine(
        preferences.settingsFlow,
        _hasPermissions,
        _uploadedCount,
        _isAuthenticating,
        progressFlow
    ) { settings, hasPerms, count, authLoading, progress ->
        MainUiState(
            settings = settings,
            hasMediaPermissions = hasPerms,
            uploadedCount = count,
            isAuthenticating = authLoading,
            progress = progress
        )
    }.combine(_statusBanner) { state, banner ->
        state.copy(statusBanner = banner)
    }.combine(_availableUpdate) { state, update ->
        state.copy(availableUpdate = update)
    }.combine(_isCheckingUpdate) { state, checking ->
        state.copy(isCheckingUpdate = checking)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState()
    )

    init {
        refreshPermissions()
        refreshUploadedCount()
    }

    fun refreshPermissions() {
        viewModelScope.launch {
            val includeVideos = preferences.current().includeVideos
            _hasPermissions.value = SyncWorker.hasMediaPermission(appContext, includeVideos)
        }
    }

    fun refreshUploadedCount() {
        viewModelScope.launch(Dispatchers.IO) {
            _uploadedCount.value = uploadedStore.countUploaded()
        }
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun startGoogleSignIn() {
        viewModelScope.launch {
            _isAuthenticating.value = true
            _statusBanner.value = null
            when (val outcome = withContext(Dispatchers.IO) { authManager.authorize(null) }) {
                is GoogleDriveAuthManager.AuthOutcome.Authorized -> {
                    completeSignInWithToken(outcome.accessToken)
                }
                is GoogleDriveAuthManager.AuthOutcome.NeedsConsent -> {
                    _isAuthenticating.value = false
                    _events.tryEmit(UiEvent.LaunchConsent(outcome.intentSender))
                }
                is GoogleDriveAuthManager.AuthOutcome.Error -> {
                    _isAuthenticating.value = false
                    _statusBanner.value = outcome.message
                }
            }
        }
    }

    fun handleConsentResult(resultOk: Boolean, data: Intent?) {
        if (!resultOk) {
            _statusBanner.value = "Connexion Google annulée."
            return
        }
        val token = authManager.extractTokenFromIntent(data)
        if (token.isNullOrBlank()) {
            _statusBanner.value = "Impossible de récupérer l'autorisation Google Drive."
            return
        }
        viewModelScope.launch {
            _isAuthenticating.value = true
            completeSignInWithToken(token)
        }
    }

    private suspend fun completeSignInWithToken(accessToken: String) {
        try {
            val userInfo = withContext(Dispatchers.IO) {
                driveClient.getUserInfo(accessToken)
            }
            val email = userInfo.email ?: "Compte Google connecté"
            preferences.setAccount(email = email, displayName = userInfo.displayName)
            SyncNotifier.clearAuthNotification(appContext)

            val currentSettings = preferences.current()
            if (!currentSettings.autoSyncEnabled && SyncWorker.hasMediaPermission(appContext, currentSettings.includeVideos)) {
                preferences.setAutoSyncEnabled(true)
            }
            SyncScheduler.applySettings(appContext, preferences.current())
            _statusBanner.value = "Connecté à Google Drive ($email)"
        } catch (e: Exception) {
            _statusBanner.value = "Erreur Google Drive : ${e.localizedMessage ?: "vérifie l'ID client OAuth"}"
        } finally {
            _isAuthenticating.value = false
        }
    }

    fun signOut() {
        viewModelScope.launch(Dispatchers.IO) {
            preferences.setAutoSyncEnabled(false)
            preferences.setAccount(null, null)
            SyncScheduler.cancelAutoSync(appContext)
            _statusBanner.value = "Déconnecté de Google Drive."
        }
    }

    fun setAutoSync(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setAutoSyncEnabled(enabled)
            val updated = preferences.current()
            SyncScheduler.applySettings(appContext, updated)
            if (enabled) {
                SyncScheduler.enqueueManualSync(appContext)
            }
        }
    }

    fun setWifiOnly(wifiOnly: Boolean) {
        viewModelScope.launch {
            preferences.setWifiOnly(wifiOnly)
            SyncScheduler.applySettings(appContext, preferences.current())
        }
    }

    fun setIncludeVideos(includeVideos: Boolean) {
        viewModelScope.launch {
            preferences.setIncludeVideos(includeVideos)
            refreshPermissions()
            SyncScheduler.applySettings(appContext, preferences.current())
        }
    }

    fun setCameraOnly(cameraOnly: Boolean) {
        viewModelScope.launch {
            preferences.setCameraOnly(cameraOnly)
        }
    }

    fun setOrganizeByMonth(organizeByMonth: Boolean) {
        viewModelScope.launch {
            preferences.setOrganizeByMonth(organizeByMonth)
        }
    }

    fun setSyncFromDateIso(isoDate: String) {
        viewModelScope.launch {
            SyncScheduler.cancelActiveSyncs(appContext)
            preferences.setSyncFromDateIso(isoDate)
            val updated = preferences.current()
            SyncScheduler.applySettings(appContext, updated)
            _statusBanner.value = if (isoDate.isBlank()) {
                "Filtre de date retiré : toutes les photos et vidéos seront synchronisées."
            } else {
                "Synchronisation limitée à partir du ${updated.formattedSyncFromDate()}."
            }
        }
    }

    fun stopCurrentSync() {
        viewModelScope.launch {
            SyncScheduler.cancelActiveSyncs(appContext)
            val updated = preferences.current()
            SyncScheduler.applySettings(appContext, updated)
            preferences.setLastSyncStatus(
                System.currentTimeMillis(),
                "Synchronisation interrompue"
            )
            _statusBanner.value = "Synchronisation en cours arrêtée."
        }
    }

    fun updateDriveFolderName(folderName: String) {
        viewModelScope.launch {
            preferences.setDriveFolderName(folderName)
            _statusBanner.value = "Dossier cible enregistré : ${folderName.trim().ifBlank { "Phone Backup" }}"
        }
    }

    fun triggerManualSync() {
        viewModelScope.launch {
            val settings = preferences.current()
            if (!settings.isSignedIn) {
                _statusBanner.value = "Connecte d'abord ton compte Google."
                return@launch
            }
            if (!SyncWorker.hasMediaPermission(appContext, settings.includeVideos)) {
                _statusBanner.value = "Accorde d'abord l'accès aux photos et vidéos."
                return@launch
            }
            SyncScheduler.enqueueManualSync(appContext)
            _statusBanner.value = "Synchronisation lancée…"
        }
    }

    fun resetLocalHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            uploadedStore.clearAll()
            preferences.setDriveFolderId(null)
            _uploadedCount.value = 0
            _statusBanner.value = "Historique local réinitialisé (les fichiers déjà sur Drive seront détectés automatiquement)."
        }
    }

    fun saveGithubRepo(repo: String) {
        viewModelScope.launch {
            preferences.setGithubRepo(repo)
        }
    }

    fun checkForUpdates(repoInput: String) {
        viewModelScope.launch {
            val cleaned = repoInput.trim()
            if (cleaned.isBlank()) {
                _statusBanner.value = "Indique ton dépôt GitHub (ex. utilisateur/photo-drive-sync)."
                return@launch
            }
            preferences.setGithubRepo(cleaned)
            _isCheckingUpdate.value = true
            _availableUpdate.value = null
            val release = withContext(Dispatchers.IO) {
                runCatching { updateChecker.fetchLatestRelease(cleaned) }.getOrNull()
            }
            _isCheckingUpdate.value = false

            if (release == null) {
                _statusBanner.value = "Aucune release trouvée pour $cleaned (ou dépôt privé)."
            } else if (updateChecker.isNewerVersion(release.tagName, BuildConfig.VERSION_NAME)) {
                _availableUpdate.value = release
                _statusBanner.value = "Nouvelle version disponible : ${release.tagName}"
            } else {
                _statusBanner.value = "L'application est déjà à jour (v${BuildConfig.VERSION_NAME})."
            }
        }
    }
}
