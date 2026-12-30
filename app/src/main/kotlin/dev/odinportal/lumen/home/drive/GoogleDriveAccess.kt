package dev.odinportal.lumen.home.drive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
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

    /** Whether the player agreed, from what Google's screen gave back. */
    fun agreed(data: Intent?): Boolean = try {
        client.getAuthorizationResultFromIntent(data).accessToken != null
    } catch (_: ApiException) {
        false
    }

    private suspend fun authorize(): AuthorizationResult =
        client.authorize(AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DriveSaves.SCOPE))).build()).answer()

    private suspend fun <T> Task<T>.answer(): T = suspendCancellableCoroutine { waiting ->
        addOnSuccessListener { waiting.resume(it) }
        addOnFailureListener { waiting.resumeWithException(DriveException("Google sign-in couldn't be used (${(it as? ApiException)?.statusCode ?: it.javaClass.simpleName}).")) }
        addOnCanceledListener { waiting.cancel() }
    }
}
