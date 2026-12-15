@file:Suppress("DEPRECATION")

package ie.cyberdog.theleash.wear

import android.content.Context
import android.content.pm.PackageManager
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoCdma
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoTdscdma
import android.telephony.CellInfoWcdma
import android.telephony.ServiceState
import android.telephony.TelephonyManager
import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditPermissionGroup
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.contract.WearCommandReceipt
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object CellTowerAuditCollector {
    private val callbackExecutor = Executors.newSingleThreadExecutor()

    // TelephonyManager.NETWORK_TYPE_* -> (label, isLegacy2gOr3g)
    private val networkTypes = mapOf(
        TelephonyManager.NETWORK_TYPE_GPRS to ("GPRS" to true),
        TelephonyManager.NETWORK_TYPE_EDGE to ("EDGE" to true),
        TelephonyManager.NETWORK_TYPE_UMTS to ("UMTS" to true),
        TelephonyManager.NETWORK_TYPE_CDMA to ("CDMA" to true),
        TelephonyManager.NETWORK_TYPE_EVDO_0 to ("EVDO rev.0" to true),
        TelephonyManager.NETWORK_TYPE_EVDO_A to ("EVDO rev.A" to true),
        TelephonyManager.NETWORK_TYPE_1xRTT to ("1xRTT" to true),
        TelephonyManager.NETWORK_TYPE_HSDPA to ("HSDPA" to true),
        TelephonyManager.NETWORK_TYPE_HSUPA to ("HSUPA" to true),
        TelephonyManager.NETWORK_TYPE_HSPA to ("HSPA" to true),
        TelephonyManager.NETWORK_TYPE_IDEN to ("iDEN" to true),
        TelephonyManager.NETWORK_TYPE_EVDO_B to ("EVDO rev.B" to true),
        TelephonyManager.NETWORK_TYPE_EHRPD to ("eHRPD" to true),
        TelephonyManager.NETWORK_TYPE_HSPAP to ("HSPA+" to true),
        TelephonyManager.NETWORK_TYPE_GSM to ("GSM" to true),
        TelephonyManager.NETWORK_TYPE_TD_SCDMA to ("TD-SCDMA" to true),
        TelephonyManager.NETWORK_TYPE_LTE to ("LTE" to false),
        TelephonyManager.NETWORK_TYPE_IWLAN to ("IWLAN" to false),
        TelephonyManager.NETWORK_TYPE_NR to ("NR 5G" to false),
        TelephonyManager.NETWORK_TYPE_UNKNOWN to ("Unknown" to false),
    )

    fun collect(
        context: Context,
        sourceNodeId: String,
        publish: (WearCommandReceipt) -> Unit,
    ) {
        val receivedAtMillis = System.currentTimeMillis()
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            publish(WearCommandReceipt.error(AuditAction.CELL_TOWER_AUDIT, sourceNodeId, receivedAtMillis, "Cellular radio unavailable", "This handset does not report a telephony radio stack."))
            return
        }

        if (!PhonePermissionGate.hasRequiredPermissions(context, AuditPermissionGroup.CELLULAR)) {
            publish(
                WearCommandReceipt(
                    action = AuditAction.CELL_TOWER_AUDIT,
                    sourceNodeId = sourceNodeId,
                    receivedAtMillis = receivedAtMillis,
                    statusHeadline = "Cellular access required",
                    statusDetail = "Grant phone-state and location access to inspect tower posture and radio downgrade risk.",
                    requiredPermissionGroup = AuditPermissionGroup.CELLULAR,
                    severity = AuditSeverity.LOW,
                ),
            )
            return
        }

        val telephonyManager = context.getSystemService(TelephonyManager::class.java)
        if (telephonyManager == null) {
            publish(WearCommandReceipt.error(AuditAction.CELL_TOWER_AUDIT, sourceNodeId, receivedAtMillis, "Telephony service unavailable", "Android could not provide a TelephonyManager instance."))
            return
        }

        val published = AtomicBoolean(false)
        fun completeWithCells(cellInfos: List<CellInfo>, telemetrySource: String) {
            if (!published.compareAndSet(false, true)) return
            publish(buildReceipt(telephonyManager, cellInfos, telemetrySource, sourceNodeId, receivedAtMillis))
        }

        try {
            telephonyManager.requestCellInfoUpdate(
                callbackExecutor,
                object : TelephonyManager.CellInfoCallback() {
                    override fun onCellInfo(cellInfo: MutableList<CellInfo>) = completeWithCells(cellInfo, "fresh requestCellInfoUpdate")
                    override fun onError(errorCode: Int, detail: Throwable?) = completeWithCells(readCachedCellInfo(telephonyManager), "cached fallback (err $errorCode)")
                },
            )
        } catch (_: SecurityException) {
            completeWithCells(readCachedCellInfo(telephonyManager), "cached fallback (permission restricted)")
        } catch (_: RuntimeException) {
            completeWithCells(readCachedCellInfo(telephonyManager), "cached fallback")
        }
    }

    private fun buildReceipt(
        telephonyManager: TelephonyManager,
        cellInfos: List<CellInfo>,
        telemetrySource: String,
        sourceNodeId: String,
        receivedAtMillis: Long,
    ): WearCommandReceipt {
        val serviceState = try { telephonyManager.serviceState } catch (_: SecurityException) { null }
        val registeredCells = cellInfos.filter { it.isRegistered }
        val networkOperatorName = telephonyManager.networkOperatorName?.takeIf { it.isNotBlank() } ?: "Unknown operator"
        val simOperatorName = telephonyManager.simOperatorName?.takeIf { it.isNotBlank() } ?: "Unknown SIM"
        val networkOperatorPlmn = telephonyManager.networkOperator.orEmpty().trim()
        val simOperatorPlmn = telephonyManager.simOperator.orEmpty().trim()
        val dataNetworkType = try { telephonyManager.dataNetworkType } catch (_: SecurityException) { TelephonyManager.NETWORK_TYPE_UNKNOWN }
        val voiceNetworkType = try { telephonyManager.voiceNetworkType } catch (_: SecurityException) { TelephonyManager.NETWORK_TYPE_UNKNOWN }
        val registeredSummaries = registeredCells.take(3).map(::summarizeCell)

        val assessment = assessCellularPosture(
            CellularSnapshot(
                serviceStateAvailable = serviceState != null,
                serviceStateCode = serviceState?.state ?: ServiceState.STATE_OUT_OF_SERVICE,
                roaming = serviceState?.roaming == true,
                manualSelection = serviceState?.isManualSelection == true,
                dataNetworkType = dataNetworkType,
                voiceNetworkType = voiceNetworkType,
                networkOperatorPlmn = networkOperatorPlmn,
                simOperatorPlmn = simOperatorPlmn,
                visibleCellCount = cellInfos.size,
                registeredCellCount = registeredCells.size,
                cellFlags = registeredSummaries.flatMap { it.signals },
            ),
        )

        val evidenceLines = buildList {
            add("Telemetry source: $telemetrySource")
            add("Network operator: $networkOperatorName (${networkOperatorPlmn.ifBlank { "n/a" }})")
            add("SIM operator: $simOperatorName (${simOperatorPlmn.ifBlank { "n/a" }})")
            add("Data network: ${networkTypeLabel(dataNetworkType)}")
            add("Voice network: ${networkTypeLabel(voiceNetworkType)}")
            add("Visible cells: ${cellInfos.size} · Registered: ${registeredCells.size}")
            if (serviceState != null) {
                add("Roaming: ${if (serviceState.roaming) "Yes" else "No"}")
                add("Emergency only: ${if (serviceState.state == ServiceState.STATE_EMERGENCY_ONLY) "Yes" else "No"}")
            }
            registeredSummaries.forEachIndexed { index, summary -> add("Cell ${index + 1}: ${summary.summary}") }
            if (assessment.highRiskFlags.isNotEmpty()) add("High-risk flags: ${assessment.highRiskFlags.joinToString(", ")}")
            if (assessment.advisoryFlags.isNotEmpty()) add("Advisories: ${assessment.advisoryFlags.joinToString(", ")}")
            if (cellInfos.size <= 1) add("Note: Only ${cellInfos.size} cell visible (common indoors; informational only)")
            add("Assessment: heuristic radio-posture indicator, not definitive IMSI-catcher proof")
        }

        val watchHighlights = buildList {
            add("Radio: ${networkTypeLabel(dataNetworkType)} / ${networkTypeLabel(voiceNetworkType)}")
            assessment.highRiskFlags.take(2).forEach { add("ALERT: $it") }
            assessment.advisoryFlags.take(1).forEach { add(it) }
            if (assessment.highRiskFlags.isEmpty() && assessment.advisoryFlags.isEmpty()) {
                add("Operator: $networkOperatorName (${networkOperatorPlmn.ifBlank { "n/a" }})")
            }
        }

        return WearCommandReceipt(
            action = AuditAction.CELL_TOWER_AUDIT,
            sourceNodeId = sourceNodeId,
            receivedAtMillis = receivedAtMillis,
            statusHeadline = assessment.headline,
            statusDetail = assessment.detail,
            evidenceLines = evidenceLines,
            watchHighlights = watchHighlights.take(4),
            severity = assessment.severity,
        )
    }

    internal fun assessCellularPosture(snapshot: CellularSnapshot): CellularAssessment {
        val highRisk = linkedSetOf<String>()
        val advisories = linkedSetOf<String>()

        if (!snapshot.serviceStateAvailable) {
            advisories += "Service state unavailable"
        } else {
            if (snapshot.serviceStateCode == ServiceState.STATE_EMERGENCY_ONLY) highRisk += "Emergency-only service state"
            else if (snapshot.serviceStateCode != ServiceState.STATE_IN_SERVICE) advisories += "Radio not fully in service"
            if (snapshot.manualSelection) advisories += "Manual network selection enabled"
        }

        if (isLegacyNetwork(snapshot.dataNetworkType) || isLegacyNetwork(snapshot.voiceNetworkType)) {
            highRisk += "Legacy 2G/3G radio in use"
        }
        val hasBothPlmns = snapshot.simOperatorPlmn.length >= 5 && snapshot.networkOperatorPlmn.length >= 5
        if (hasBothPlmns && !snapshot.roaming && snapshot.simOperatorPlmn != snapshot.networkOperatorPlmn) {
            highRisk += "Non-roaming PLMN mismatch (${snapshot.networkOperatorPlmn} vs SIM ${snapshot.simOperatorPlmn})"
        }
        if (snapshot.registeredCellCount == 0 && snapshot.serviceStateCode == ServiceState.STATE_IN_SERVICE) {
            advisories += "No registered cell exposed by Android"
        }

        snapshot.cellFlags.forEach { flag ->
            if (flag.contains("Legacy 2G", true) || flag.contains("Legacy 3G", true)) highRisk += flag else advisories += flag
        }

        return when {
            highRisk.isNotEmpty() -> CellularAssessment("Cellular anomaly flagged", highRisk.take(2).joinToString(" | "), AuditSeverity.HIGH, highRisk.toList(), advisories.toList())
            advisories.isNotEmpty() -> CellularAssessment("Cellular advisories noted", advisories.take(2).joinToString(" | "), AuditSeverity.MEDIUM, emptyList(), advisories.toList())
            else -> CellularAssessment("Cellular posture normal", "Serving radio and operator parity look consistent from app-visible Android telemetry.", AuditSeverity.INFO, emptyList(), emptyList())
        }
    }

    private fun readCachedCellInfo(telephonyManager: TelephonyManager): List<CellInfo> =
        try { telephonyManager.allCellInfo ?: emptyList() } catch (_: SecurityException) { emptyList() }

    private fun summarizeCell(cellInfo: CellInfo): CellSummary = when (cellInfo) {
        is CellInfoLte -> {
            val id = cellInfo.cellIdentity
            CellSummary("LTE ci=${id.ci.safeId()} tac=${id.tac.safeId()} pci=${id.pci.safeId()}", suspiciousFromIdentity(id.ci, id.tac))
        }
        is CellInfoNr -> {
            val id = cellInfo.cellIdentity as? CellIdentityNr
            CellSummary("NR nci=${id?.nci?.safeLongId() ?: "Unknown"} tac=${id?.tac?.safeId() ?: "Unknown"} pci=${id?.pci?.safeId() ?: "Unknown"}", suspiciousFromIdentity(id?.nci?.toInt() ?: Int.MAX_VALUE, id?.tac ?: Int.MAX_VALUE))
        }
        is CellInfoWcdma -> {
            val id = cellInfo.cellIdentity
            CellSummary("WCDMA cid=${id.cid.safeId()} lac=${id.lac.safeId()} psc=${id.psc.safeId()}", suspiciousFromIdentity(id.cid, id.lac) + "Legacy 3G tower registered")
        }
        is CellInfoGsm -> {
            val id = cellInfo.cellIdentity
            CellSummary("GSM cid=${id.cid.safeId()} lac=${id.lac.safeId()} arfcn=${id.arfcn.safeId()}", suspiciousFromIdentity(id.cid, id.lac) + "Legacy 2G tower registered")
        }
        is CellInfoCdma -> {
            val id = cellInfo.cellIdentity
            CellSummary("CDMA bid=${id.basestationId.safeId()} nid=${id.networkId.safeId()} sid=${id.systemId.safeId()}", listOf("Legacy CDMA tower registered"))
        }
        is CellInfoTdscdma -> {
            val id = cellInfo.cellIdentity
            CellSummary("TD-SCDMA cid=${id.cid.safeId()} lac=${id.lac.safeId()} cpid=${id.cpid.safeId()}", suspiciousFromIdentity(id.cid, id.lac) + "Legacy 3G tower registered")
        }
        else -> CellSummary(cellInfo.javaClass.simpleName, emptyList())
    }

    private fun suspiciousFromIdentity(primaryId: Int, areaId: Int): List<String> = buildList {
        if (primaryId == Int.MAX_VALUE || primaryId <= 0) add("Missing or invalid cell identifier")
        if (areaId == Int.MAX_VALUE || areaId < 0) add("Missing tracking/location area code")
    }

    private fun networkTypeLabel(networkType: Int): String = networkTypes[networkType]?.first ?: "Type $networkType"

    internal fun isLegacyNetwork(networkType: Int): Boolean = networkTypes[networkType]?.second == true

    private fun Int.safeId(): String = if (this == Int.MAX_VALUE || this < 0) "Unknown" else toString()
    private fun Long.safeLongId(): String = if (this == Long.MAX_VALUE || this < 0L) "Unknown" else toString()

    private data class CellSummary(val summary: String, val signals: List<String>)

    internal data class CellularSnapshot(
        val serviceStateAvailable: Boolean,
        val serviceStateCode: Int,
        val roaming: Boolean,
        val manualSelection: Boolean,
        val dataNetworkType: Int,
        val voiceNetworkType: Int,
        val networkOperatorPlmn: String,
        val simOperatorPlmn: String,
        val visibleCellCount: Int,
        val registeredCellCount: Int,
        val cellFlags: List<String> = emptyList(),
    )

    internal data class CellularAssessment(
        val headline: String,
        val detail: String,
        val severity: AuditSeverity,
        val highRiskFlags: List<String>,
        val advisoryFlags: List<String>,
    )
}
