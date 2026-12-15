package ie.cyberdog.theleash.presentation

import android.content.ComponentName
import android.content.Context
import androidx.core.content.edit
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import ie.cyberdog.theleash.complication.LeashComplicationService
import ie.cyberdog.theleash.complication.LeashInsightComplicationService
import ie.cyberdog.theleash.complication.LeashLinkComplicationService
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.tile.LeashTileService

data class PersistedWearStatus(
    val headline: String,
    val topInsight: String,
    val severity: AuditSeverity,
    val linked: Boolean,
    val leashSnapped: Boolean,
    val baselineLocked: Boolean,
    val updatedAtMillis: Long,
) {
    val riskScore: Float
        get() = when {
            leashSnapped -> 96f
            updatedAtMillis == 0L -> 0f
            severity == AuditSeverity.CRITICAL -> 100f
            severity == AuditSeverity.HIGH -> 92f
            severity == AuditSeverity.MEDIUM -> 58f
            severity == AuditSeverity.LOW -> 28f
            else -> 12f
        }
}

object WearStatusStore {
    private const val PREFS_NAME = "theleash_wear_status"
    private const val KEY_HEADLINE = "headline"
    private const val KEY_TOP_INSIGHT = "top_insight"
    private const val KEY_SEVERITY = "severity"
    private const val KEY_LINKED = "linked"
    private const val KEY_LEASH_SNAPPED = "leash_snapped"
    private const val KEY_BASELINE_LOCKED = "baseline_locked"
    private const val KEY_UPDATED_AT = "updated_at"

    fun read(context: Context): PersistedWearStatus {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val severity = AuditSeverity.fromWireValue(prefs.getString(KEY_SEVERITY, "info").orEmpty())
            ?: AuditSeverity.INFO
        val headline = prefs.getString(KEY_HEADLINE, "Ready for audit").orEmpty().ifBlank { "Ready for audit" }
        val topInsight = prefs.getString(KEY_TOP_INSIGHT, "").orEmpty().ifBlank { headline }
        return PersistedWearStatus(
            headline = headline,
            topInsight = topInsight,
            severity = severity,
            linked = prefs.getBoolean(KEY_LINKED, false),
            leashSnapped = prefs.getBoolean(KEY_LEASH_SNAPPED, false),
            baselineLocked = prefs.getBoolean(KEY_BASELINE_LOCKED, false),
            updatedAtMillis = prefs.getLong(KEY_UPDATED_AT, 0L),
        )
    }

    fun saveAndRefreshSurfaces(
        context: Context,
        headline: String,
        severity: AuditSeverity,
        linked: Boolean,
        topInsight: String? = null,
        baselineLocked: Boolean? = null,
        leashSnapped: Boolean = false,
    ) {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val effectiveBaseline = baselineLocked ?: prefs.getBoolean(KEY_BASELINE_LOCKED, false)
        val effectiveInsight = topInsight?.trim()?.takeIf { it.isNotBlank() } ?: headline

        prefs.edit {
            putString(KEY_HEADLINE, headline.take(80))
            putString(KEY_TOP_INSIGHT, effectiveInsight.take(96))
            putString(KEY_SEVERITY, severity.wireValue)
            putBoolean(KEY_LINKED, linked)
            putBoolean(KEY_LEASH_SNAPPED, leashSnapped)
            putBoolean(KEY_BASELINE_LOCKED, effectiveBaseline)
            putLong(KEY_UPDATED_AT, System.currentTimeMillis())
        }

        refreshSurfaces(appContext)
    }

    fun refreshSurfaces(context: Context) {
        val appContext = context.applicationContext
        runCatching {
            TileService.getUpdater(appContext).requestUpdate(LeashTileService::class.java)
        }
        listOf(
            LeashComplicationService::class.java,
            LeashInsightComplicationService::class.java,
            LeashLinkComplicationService::class.java,
        ).forEach { serviceClass ->
            runCatching {
                ComplicationDataSourceUpdateRequester.create(
                    appContext,
                    ComponentName(appContext, serviceClass),
                ).requestUpdateAll()
            }
        }
    }
}
