package ie.cyberdog.theleash.complication

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import ie.cyberdog.theleash.presentation.MainActivity
import ie.cyberdog.theleash.presentation.WearStatusStore

class LeashLinkComplicationService : ComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        if (type != ComplicationType.SHORT_TEXT) return null
        return ShortTextComplicationData.Builder(
            text = PlainComplicationText.Builder("ON").build(),
            contentDescription = PlainComplicationText.Builder("Phone connection status").build(),
        )
            .setTitle(PlainComplicationText.Builder("PHONE").build())
            .build()
    }

    override fun onComplicationRequest(
        request: ComplicationRequest,
        listener: ComplicationRequestListener,
    ) {
        if (request.complicationType != ComplicationType.SHORT_TEXT) {
            listener.onComplicationData(null)
            return
        }

        val status = WearStatusStore.read(this)
        val badge = when {
            status.leashSnapped -> "LOST"
            status.linked -> "ON"
            else -> "OFF"
        }
        val tapIntent = PendingIntent.getActivity(
            this,
            103,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val data = ShortTextComplicationData.Builder(
            text = PlainComplicationText.Builder(badge).build(),
            contentDescription = PlainComplicationText.Builder("Phone link: $badge").build(),
        )
            .setTitle(PlainComplicationText.Builder("PHONE").build())
            .setTapAction(tapIntent)
            .build()

        listener.onComplicationData(data)
    }
}
