package ie.cyberdog.theleash.complication

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.presentation.MainActivity
import ie.cyberdog.theleash.presentation.WearStatusStore

class LeashComplicationService : ComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? = when (type) {
        ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(
            value = 12f,
            min = 0f,
            max = 100f,
            contentDescription = PlainComplicationText.Builder("The Leash shield status").build(),
        )
            .setText(PlainComplicationText.Builder("OK").build())
            .setTitle(PlainComplicationText.Builder("SHIELD").build())
            .build()

        ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
            text = PlainComplicationText.Builder("OK").build(),
            contentDescription = PlainComplicationText.Builder("The Leash shield status").build(),
        )
            .setTitle(PlainComplicationText.Builder("SHIELD").build())
            .build()

        else -> null
    }

    override fun onComplicationRequest(
        request: ComplicationRequest,
        listener: ComplicationRequestListener,
    ) {
        val status = WearStatusStore.read(this)
        val badgeText = when {
            status.leashSnapped -> "LOST"
            status.severity == AuditSeverity.HIGH || status.severity == AuditSeverity.CRITICAL -> "ALERT"
            status.severity == AuditSeverity.MEDIUM -> "WARN"
            else -> "OK"
        }
        val tapIntent = PendingIntent.getActivity(
            this,
            101,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val data: ComplicationData? = when (request.complicationType) {
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(
                value = status.riskScore,
                min = 0f,
                max = 100f,
                contentDescription = PlainComplicationText.Builder("Shield: ${status.headline}").build(),
            )
                .setText(PlainComplicationText.Builder(badgeText).build())
                .setTitle(PlainComplicationText.Builder("SHIELD").build())
                .setTapAction(tapIntent)
                .build()

            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                text = PlainComplicationText.Builder(badgeText).build(),
                contentDescription = PlainComplicationText.Builder("Shield: ${status.headline}").build(),
            )
                .setTitle(PlainComplicationText.Builder("SHIELD").build())
                .setTapAction(tapIntent)
                .build()

            else -> null
        }

        listener.onComplicationData(data)
    }
}
