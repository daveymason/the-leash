package ie.cyberdog.theleash.wear

import android.os.SystemClock
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.contract.WearCommandContract
import ie.cyberdog.theleash.contract.WearCommandReceipt
import java.util.concurrent.ConcurrentHashMap

class PhoneCommandListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != WearCommandContract.COMMAND_PATH) {
            super.onMessageReceived(messageEvent)
            return
        }

        val action = AuditAction.fromWireValue(String(messageEvent.data, Charsets.UTF_8)) ?: run {
            super.onMessageReceived(messageEvent)
            return
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        val previousElapsed = lastAcceptedElapsedByAction[action]
        if (previousElapsed != null && nowElapsed - previousElapsed < COMMAND_COOLDOWN_MS) {
            PhoneCommandCoordinator.sendAck(
                context = this,
                action = action,
                sourceNodeId = messageEvent.sourceNodeId,
                receipt = WearCommandReceipt.error(
                    action = action,
                    sourceNodeId = messageEvent.sourceNodeId,
                    receivedAtMillis = System.currentTimeMillis(),
                    headline = "${action.title} throttled",
                    detail = "Wait a moment before re-triggering ${action.title}.",
                    severity = AuditSeverity.INFO,
                ),
            )
            return
        }
        lastAcceptedElapsedByAction[action] = nowElapsed

        if (AuditForegroundService.startSweep(this, action, messageEvent.sourceNodeId)) {
            return
        }

        PhoneCommandStore.ensureHydrated(this)
        PhoneCommandCoordinator.handleCommand(this, action, messageEvent.sourceNodeId) { receipt ->
            PhoneCommandStore.update(receipt, this)
            PhoneCommandCoordinator.sendAck(this, action, messageEvent.sourceNodeId, receipt)
        }
    }

    companion object {
        private const val COMMAND_COOLDOWN_MS = 2_500L
        private val lastAcceptedElapsedByAction = ConcurrentHashMap<AuditAction, Long>()
    }
}
