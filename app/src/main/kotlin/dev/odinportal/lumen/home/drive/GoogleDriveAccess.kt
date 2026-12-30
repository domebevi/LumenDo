package dev.odinportal.lumen.home.drive

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import dev.odinportal.lumen.core.drive.DriveAccess
import dev.odinportal.lumen.core.drive.DriveException
import dev.odinportal.lumen.core.drive.DriveSaves
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * LumenDo (user, 2026-12-29): the player's leave to use their Google Drive, through Google Play services. Google knows the
 * app by its id and signature, so there is no client id or secret here, and Play services keeps the sign-in.
 */
class GoogleDriveAccess(context: Context) : DriveAccess {
    private val client = Identity.getAuthorizationClient(context.applicationContext)

    override suspend fun token(): String? = authorize().takeUnless { it.hasResolution() }?.accessToken

    override suspend fun refused(token: String) {
        client.clearToken(ClearTokenRequest.builder().setToken(token).build()).answer()
    }

    /** Google's own screen, where the player picks the account and agrees; null when they already did. */
    suspend fun signIn(): PendingIntent? = authorize().takeIf { it.hasResolution() }?.pendingIntent

    /** Whether the player agreed, from what Google's screen gave back (null: they left it). */
    fun agreed(data: Intent?): Boolean {
        if (data == null) return false
        return try {
            client.getAuthorizationResultFromIntent(data).accessToken != null
        } catch (e: ApiException) {
            if (e.statusCode == CommonStatusCodes.CANCELED) false else throw problem(e)
        }
    }

    /** Gives the leave back for [email]'s Drive, so the next sign-in asks again; offline, Google keeps it. */
    suspend fun revoke(email: String) {
        try {
            client.revokeAccess(
                RevokeAccessRequest.builder().setAccount(Account(email, GOOGLE_ACCOUNT)).setScopes(listOf(Scope(DriveSaves.SCOPE))).build(),
            ).answer()
        } catch (_: DriveException) {
            // LumenDo no longer uses it either way
        }
    }

    private suspend fun authorize(): AuthorizationResult =
        client.authorize(AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DriveSaves.SCOPE))).build()).answer()

    private suspend fun <T> Task<T>.answer(): T = suspendCancellableCoroutine { waiting ->
        addOnSuccessListener { waiting.resume(it) }
        addOnFailureListener { waiting.resumeWithException(problem(it)) }
        addOnCanceledListener { waiting.cancel() }
    }

    /** Google's own code says what is wrong (10: the app isn't registered in the Google project). */
    private fun problem(e: Exception) = DriveException("Google sign-in failed (${(e as? ApiException)?.statusCode ?: "no answer"}).")

    private companion object {
        const val GOOGLE_ACCOUNT = "com.google"
    }
}
