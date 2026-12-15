package ie.cyberdog.theleash.wear

import android.content.Context
import com.google.android.gms.wearable.Wearable
import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditPermissionGroup
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.contract.WearCommandContract
import ie.cyberdog.theleash.contract.WearCommandReceipt

object PhoneCommandCoordinator {
    fun handleCommand(
        context: Context,
        action: AuditAction,
        sourceNodeId: String,
        publish: (WearCommandReceipt) -> Unit,
    ) {
        if (action.requiresActiveScopeConfirmation && !AuditAuthorizationStore.isActiveScopeAuthorized(context)) {
            publish(
                WearCommandReceipt(
                    action = action,
                    sourceNodeId = sourceNodeId,
                    receivedAtMillis = System.currentTimeMillis(),
                    statusHeadline = "Authorization required",
                    statusDetail = "Confirm Rules of Engagement scope on the handset before running ${action.title}.",
                    evidenceLines = listOf("Guardrail: active network discovery is locked until written authorization or self-audit scope is confirmed on the phone."),
                    watchHighlights = listOf("Open phone app -> confirm RoE scope"),
                    severity = AuditSeverity.MEDIUM,
                    requiresAuthorization = true,
                ),
            )
            return
        }

        when (action) {
            AuditAction.WIFI_DEEP_SCAN -> publish(WifiAuditCollector.collect(context, sourceNodeId))
            AuditAction.BT_RECON -> BluetoothAuditCollector.collect(context, sourceNodeId, publish)
            AuditAction.DEVICE_CENSUS -> DeviceCensusCollector.collect(context, sourceNodeId, publish)
            AuditAction.CELL_TOWER_AUDIT -> CellTowerAuditCollector.collect(context, sourceNodeId, publish)
            AuditAction.BASELINE_SNAPSHOT -> publish(lockBaselineSnapshot(context, sourceNodeId))
            AuditAction.ACTIVE_GUARD -> {
                val nextEnabled = !ActiveGuardMonitor.isEnabled(context)
                ActiveGuardMonitor.setEnabled(context, nextEnabled)
                publish(
                    WearCommandReceipt(
                        action = AuditAction.ACTIVE_GUARD,
                        sourceNodeId = sourceNodeId,
                        receivedAtMillis = System.currentTimeMillis(),
                        statusHeadline = if (nextEnabled) "Active Guard armed" else "Active Guard paused",
                        statusDetail = if (nextEnabled) {
                            "Monitoring Wi-Fi downgrade, Evil Twin, captive portal & 2G drops in real time."
                        } else {
                            "Real-time RF/link watchdog paused on handset."
                        },
                        watchHighlights = listOf(if (nextEnabled) "Guard armed (Wi-Fi + 2G)" else "Guard paused"),
                        severity = AuditSeverity.INFO,
                    ),
                )
            }
        }
    }

    fun sendAck(context: Context, action: AuditAction, sourceNodeId: String, receipt: WearCommandReceipt) {
        if (sourceNodeId == AuditForegroundService.HANDSET_LOCAL_NODE) return
        val payload = WearCommandContract.encodeAck(
            action = action,
            headline = receipt.statusHeadline,
            detail = receipt.statusDetail,
            severity = receipt.severity,
            highlights = receipt.watchHighlights,
        )
        Wearable.getMessageClient(context.applicationContext)
            .sendMessage(sourceNodeId, WearCommandContract.ACK_PATH, payload)
    }

    fun lockBaselineSnapshot(context: Context, sourceNodeId: String): WearCommandReceipt {
        if (PhonePermissionGate.hasRequiredPermissions(context, AuditPermissionGroup.WIFI)) {
            WifiAuditCollector.captureSnapshotIntoBaselineStore(context)
        }

        val baseline = SiteSnapshotStore.lockBaseline()
        EncryptedAuditStore.saveBaseline(context, baseline)
        val wifiCount = baseline.wifiAps.size
        val bleCount = baseline.bleDevices.size
        val subnetCount = baseline.subnetHosts.size

        return WearCommandReceipt(
            action = AuditAction.BASELINE_SNAPSHOT,
            sourceNodeId = sourceNodeId,
            receivedAtMillis = baseline.lockedAtMillis,
            statusHeadline = "Site baseline locked",
            statusDetail = "Wi-Fi: $wifiCount APs · BLE: $bleCount · Subnet: $subnetCount hosts",
            evidenceLines = listOf(
                "Mode: Baseline & Diff active (subsequent sweeps report only delta & persistent trackers)",
                "Wi-Fi APs locked: $wifiCount" + if (wifiCount == 0) " (auto-locks on next Wi-Fi Audit)" else "",
                "BLE devices locked: $bleCount" + if (bleCount == 0) " (auto-locks on next BLE Sweep)" else "",
                "Subnet hosts locked: $subnetCount" + if (subnetCount == 0) " (auto-locks on next Subnet Census)" else "",
            ),
            watchHighlights = buildList {
                add("Diff Mode active")
                add("Wi-Fi baseline: $wifiCount APs")
                add("BLE baseline: $bleCount devices")
                if (subnetCount > 0) add("Subnet baseline: $subnetCount hosts")
            },
            severity = AuditSeverity.INFO,
        )
    }
}
