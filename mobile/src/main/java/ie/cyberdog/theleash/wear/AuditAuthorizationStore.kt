package ie.cyberdog.theleash.wear

import android.content.Context
import androidx.core.content.edit

data class AuditAuthorizationState(
    val isActiveScopeAuthorized: Boolean,
    val engagementReference: String,
    val confirmedAtMillis: Long,
) {
    val displayScopeLabel: String
        get() = engagementReference.trim().ifBlank { "Self-audit mode" }
}

object AuditAuthorizationStore {
    private const val PREFS_NAME = "theleash_roe_authorization"
    private const val KEY_AUTHORIZED = "active_scope_authorized"
    private const val KEY_ENGAGEMENT_REF = "engagement_reference"
    private const val KEY_CONFIRMED_AT = "confirmed_at_millis"

    fun currentState(context: Context): AuditAuthorizationState {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AuditAuthorizationState(
            isActiveScopeAuthorized = prefs.getBoolean(KEY_AUTHORIZED, false),
            engagementReference = prefs.getString(KEY_ENGAGEMENT_REF, "").orEmpty(),
            confirmedAtMillis = prefs.getLong(KEY_CONFIRMED_AT, 0L),
        )
    }

    fun isActiveScopeAuthorized(context: Context): Boolean =
        currentState(context).isActiveScopeAuthorized

    fun update(
        context: Context,
        authorized: Boolean,
        engagementReference: String,
    ): AuditAuthorizationState {
        val cleanRef = engagementReference.trim().take(80)
        val now = if (authorized) System.currentTimeMillis() else 0L
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putBoolean(KEY_AUTHORIZED, authorized)
                putString(KEY_ENGAGEMENT_REF, cleanRef)
                putLong(KEY_CONFIRMED_AT, now)
            }

        return AuditAuthorizationState(
            isActiveScopeAuthorized = authorized,
            engagementReference = cleanRef,
            confirmedAtMillis = now,
        )
    }
}
