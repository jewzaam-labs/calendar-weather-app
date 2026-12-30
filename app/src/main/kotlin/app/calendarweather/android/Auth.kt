package app.calendarweather.android

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

const val CALENDAR_SCOPE = "https://www.googleapis.com/auth/calendar.events"

/** The calendar names list needs calendar.calendarlist.readonly as well; both scopes are requested together. */
private val request = AuthorizationRequest.builder()
    .setRequestedScopes(listOf(Scope(CALENDAR_SCOPE), Scope("https://www.googleapis.com/auth/calendar.calendarlist.readonly")))
    .build()

sealed interface AuthState {
    class Token(val value: String) : AuthState
    /** The user has not granted access (yet): this one needs the consent screen. */
    class NeedsConsent(val result: AuthorizationResult) : AuthState
    /** Authorization itself failed (Play services, network): not the same as signed out, and worth a retry. */
    class Error(val cause: Exception) : AuthState
}

object Auth {
    suspend fun state(context: Context): AuthState = suspendCancellableCoroutine { c ->
        Identity.getAuthorizationClient(context).authorize(request)
            .addOnSuccessListener { r ->
                val t = r.accessToken
                c.resume(if (r.hasResolution() || t == null) AuthState.NeedsConsent(r) else AuthState.Token(t))
            }
            .addOnFailureListener { c.resume(AuthState.Error(it)) }
    }
}
