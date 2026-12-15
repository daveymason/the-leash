package ie.cyberdog.theleash.presentation

import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.contract.WearCommandContract

/**
 * Background Wear OS listener for:
 * 1. Real-time Active Guard attack/anomaly alerts pushed from the phone (/theleash/alert)
 * 2. "Leash Snapped" disconnect alerts when a previously linked handset drops out of range.
 */
class WearAlertListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != WearCommandContract.ALERT_PATH &&
            messageEvent.path != WearCommandContract.ACK_PATH
        ) {
            super.onMessageReceived(messageEvent)
            return
        }

        val ack = WearCommandContract.decodeAck(messageEvent.data) ?: return
        if (ack.headline.endsWith("running", ignoreCase = true)) return

        if (messageEvent.path == WearCommandContract.ALERT_PATH) {
            WearHapticTriage.vibrateForSeverity(this, ack.severity)
        }

        WearStatusStore.saveAndRefreshSurfaces(
            context = this,
            headline = ack.headline,
            severity = ack.severity,
            linked = true,
            topInsight = ack.highlights.firstOrNull() ?: ack.headline,
            leashSnapped = false,
        )
    }

    override fun onCapabilityChanged(capabilityInfo: CapabilityInfo) {
        if (capabilityInfo.name != WearCommandContract.CAPABILITY_HANDSET) return
        val current = WearStatusStore.read(this)
        val hasReachableHandset = capabilityInfo.nodes.isNotEmpty()

        if (!hasReachableHandset && current.linked) {
            // Leash snapped! Paired phone disconnected unexpectedly.
            WearHapticTriage.vibrateForSeverity(this, AuditSeverity.HIGH)
            WearStatusStore.saveAndRefreshSurfaces(
                context = this,
                headline = "Leash snapped",
                severity = AuditSeverity.HIGH,
                linked = false,
                topInsight = "Phone link lost!",
                leashSnapped = true,
            )
        } else if (hasReachableHandset && current.leashSnapped) {
            // Handset reconnected cleanly.
            WearHapticTriage.vibrateForSeverity(this, AuditSeverity.INFO)
            WearStatusStore.saveAndRefreshSurfaces(
                context = this,
                headline = "Phone relinked",
                severity = AuditSeverity.INFO,
                linked = true,
                topInsight = "Handset link restored",
                leashSnapped = false,
            )
        }
    }
}
