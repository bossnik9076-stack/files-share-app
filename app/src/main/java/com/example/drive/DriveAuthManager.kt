package com.example.drive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.tasks.await

sealed interface DriveAuthOutcome {
    data class Authorized(val accessToken: String) : DriveAuthOutcome
    data class NeedsConsent(val pendingIntent: PendingIntent) : DriveAuthOutcome
    data class Error(val message: String) : DriveAuthOutcome
}

/**
 * Handles Google Drive OAuth 2.0 scope authorization via Google Play Services Identity
 * AuthorizationClient with the least-privilege drive.file scope.
 */
object DriveAuthManager {

    suspend fun requestDriveAuthorization(context: Context): DriveAuthOutcome {
        return try {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(GoogleDriveService.DRIVE_FILE_SCOPE)))
                .build()
            val result = Identity.getAuthorizationClient(context)
                .authorize(request)
                .await()

            when {
                result.hasResolution() && result.pendingIntent != null -> {
                    DriveAuthOutcome.NeedsConsent(result.pendingIntent!!)
                }
                !result.accessToken.isNullOrBlank() -> {
                    DriveAuthOutcome.Authorized(result.accessToken!!)
                }
                else -> {
                    DriveAuthOutcome.Error("Google Drive did not return an authorization token.")
                }
            }
        } catch (e: Exception) {
            DriveAuthOutcome.Error(
                e.localizedMessage ?: "Unable to connect to Google Drive. Check Play Services and try again."
            )
        }
    }

    fun parseConsentResult(context: Context, intent: Intent?): Result<String> {
        return try {
            val authResult = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(intent)
            val token = authResult.accessToken
            if (!token.isNullOrBlank()) {
                Result.success(token)
            } else {
                Result.failure(IllegalStateException("Google Drive permission was not granted."))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
