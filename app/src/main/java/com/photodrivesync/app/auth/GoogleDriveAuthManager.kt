package com.photodrivesync.app.auth

import android.accounts.Account
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.tasks.await

class GoogleDriveAuthManager(private val context: Context) {

    sealed class AuthOutcome {
        data class Authorized(val accessToken: String) : AuthOutcome()
        data class NeedsConsent(val intentSender: IntentSender) : AuthOutcome()
        data class Error(val message: String, val cause: Throwable? = null) : AuthOutcome()
    }

    suspend fun authorize(accountEmail: String? = null): AuthOutcome {
        return try {
            val builder = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))

            if (!accountEmail.isNullOrBlank()) {
                builder.setAccount(Account(accountEmail, GOOGLE_ACCOUNT_TYPE))
            }

            val result = Identity.getAuthorizationClient(context.applicationContext)
                .authorize(builder.build())
                .await()

            if (result.hasResolution()) {
                val intentSender = result.pendingIntent?.intentSender
                if (intentSender != null) {
                    AuthOutcome.NeedsConsent(intentSender)
                } else {
                    AuthOutcome.Error("Autorisation requise mais aucun écran de consentement disponible.")
                }
            } else {
                val token = result.accessToken
                if (!token.isNullOrBlank()) {
                    AuthOutcome.Authorized(token)
                } else {
                    AuthOutcome.Error("Aucun jeton d'accès reçu de Google Play Services.")
                }
            }
        } catch (e: Exception) {
            AuthOutcome.Error(e.localizedMessage ?: "Échec de l'authentification Google", e)
        }
    }

    fun extractTokenFromIntent(data: Intent?): String? {
        if (data == null) return null
        return runCatching {
            Identity.getAuthorizationClient(context.applicationContext)
                .getAuthorizationResultFromIntent(data)
                .accessToken
        }.getOrNull()
    }

    suspend fun clearToken(token: String) {
        if (token.isBlank()) return
        runCatching {
            val clearRequest = ClearTokenRequest.builder()
                .setToken(token)
                .build()
            Identity.getAuthorizationClient(context.applicationContext)
                .clearToken(clearRequest)
                .await()
        }
    }

    suspend fun getSilentAccessToken(
        accountEmail: String?,
        expiredTokenToClear: String? = null
    ): String? {
        if (!expiredTokenToClear.isNullOrBlank()) {
            clearToken(expiredTokenToClear)
        }
        return when (val outcome = authorize(accountEmail)) {
            is AuthOutcome.Authorized -> outcome.accessToken
            is AuthOutcome.NeedsConsent, is AuthOutcome.Error -> null
        }
    }

    companion object {
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val GOOGLE_ACCOUNT_TYPE = "com.google"
    }
}
