package ie.cyberdog.theleash.complication

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.presentation.MainActivity
import ie.cyberdog.theleash.presentation.WearStatusStore

class LeashInsightComplicationService : ComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? = when (type) {
        ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
            text = PlainComplicationText.Builder("Sniff").build(),
            contentDescription = PlainComplicationText.Builder("Sniff — open The Leash").build(),
        ).build()

        ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
            text = PlainComplicationText.Builder("Sniff").build(),
            contentDescription = PlainComplicationText.Builder("Sniff — open The Leash").build(),
        ).build()

        else -> null
    }

    override fun onComplicationRequest(
        request: ComplicationRequest,
        listener: ComplicationRequestListener,
    ) {
        val status = WearStatusStore.read(this)
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val tapIntent = PendingIntent.getActivity(
            this,
            102,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val message = when {
            status.leashSnapped -> "Phone disconnected"
            status.updatedAtMillis == 0L || status.severity == AuditSeverity.INFO -> "Sniff"
            else -> status.topInsight
                .replace(Regex("^(ALERT|WARN|RF TOOL|TRACKER|DIFF NEW):\\s*", RegexOption.IGNORE_CASE), "")
                .ifBlank { status.headline }
        }

        val data: ComplicationData? = when (request.complicationType) {
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
                text = PlainComplicationText.Builder(message).build(),
                contentDescription = PlainComplicationText.Builder(message).build(),
            )
                .setTapAction(tapIntent)
                .build()

            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                text = PlainComplicationText.Builder(message.take(12)).build(),
                contentDescription = PlainComplicationText.Builder(message).build(),
            )
                .setTapAction(tapIntent)
                .build()

            else -> null
        }

        listener.onComplicationData(data)
    }
}
