package app.calendarweather.android

import android.app.Activity
import android.content.Context
import android.content.IntentSender
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

const val CALENDAR_SCOPE = "https://www.googleapis.com/auth/calendar.events"

/** The calendar names list needs calendar.readonly as well; both scopes are requested together. */
private val request = AuthorizationRequest.builder()
    .setRequestedScopes(listOf(Scope(CALENDAR_SCOPE), Scope("https://www.googleapis.com/auth/calendar.calendarlist.readonly")))
    .build()

object Auth {
    /** Silent authorize. Returns the access token, or null when the user still has to consent. */
    suspend fun token(context: Context): String? = result(context)?.takeUnless { it.hasResolution() }?.accessToken

    /** Result for UI use: if [AuthorizationResult.hasResolution] the caller launches its pending intent. */
    suspend fun result(context: Context): AuthorizationResult? = suspendCancellableCoroutine { c ->
        Identity.getAuthorizationClient(context).authorize(request)
            .addOnSuccessListener { c.resume(it) }
            .addOnFailureListener { c.resume(null) }
    }

    fun launch(activity: Activity, sender: IntentSender, code: Int) =
        activity.startIntentSenderForResult(sender, code, null, 0, 0, 0)
}
