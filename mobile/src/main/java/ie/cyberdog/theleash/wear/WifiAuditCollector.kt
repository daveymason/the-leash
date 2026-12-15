package ie.cyberdog.theleash.wear

import android.content.Context
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditPermissionGroup
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.contract.DeviceFingerprinter
import ie.cyberdog.theleash.contract.WearCommandReceipt
import java.util.concurrent.TimeUnit

object WifiAuditCollector {
    private const val DUMMY_BSSID = "02:00:00:00:00:00"
    private val throttleTracker = WifiScanThrottleTracker()

    fun captureSnapshotIntoBaselineStore(context: Context) {
        val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java) ?: return
        val rawScanResults: List<ScanResult> = try {
            wifiManager.scanResults ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
        val snapshots = rawScanResults.toApSnapshots()
        if (snapshots.isNotEmpty()) {
            SiteSnapshotStore.recordWifi(snapshots.toBaselineMap())
        }
    }

    fun collect(context: Context, sourceNodeId: String): WearCommandReceipt {
        val receivedAtMillis = System.currentTimeMillis()

        if (!PhonePermissionGate.hasRequiredPermissions(context, AuditPermissionGroup.WIFI)) {
            return WearCommandReceipt(
                action = AuditAction.WIFI_DEEP_SCAN,
                sourceNodeId = sourceNodeId,
                receivedAtMillis = receivedAtMillis,
                statusHeadline = "Wi-Fi access required",
                statusDetail = "Grant phone Wi-Fi and location access to audit active and surrounding Wi-Fi posture.",
                evidenceLines = emptyList(),
                watchHighlights = listOf("Grant Wi-Fi + Location on phone"),
                requiredPermissionGroup = AuditPermissionGroup.WIFI,
                severity = AuditSeverity.LOW,
            )
        }

        val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java)
        val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
        val locationManager = context.getSystemService(LocationManager::class.java)

        if (wifiManager == null || connectivityManager == null) {
            return WearCommandReceipt.error(AuditAction.WIFI_DEEP_SCAN, sourceNodeId, receivedAtMillis, "Wi-Fi services unavailable", "This handset could not access the Android Wi-Fi or connectivity services.")
        }

        if (!wifiManager.isWifiEnabled) {
            return WearCommandReceipt.error(AuditAction.WIFI_DEEP_SCAN, sourceNodeId, receivedAtMillis, "Wi-Fi is disabled", "Enable Wi-Fi on the handset, then trigger Wi-Fi Audit again from the watch.")
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        val budgetStatus = if (throttleTracker.canTriggerFreshScan(nowElapsed)) {
            @Suppress("DEPRECATION")
            val started = runCatching { wifiManager.startScan() }.getOrDefault(false)
            if (started) {
                throttleTracker.recordAttempt(nowElapsed)
            } else {
                throttleTracker.status(nowElapsed)
            }
        } else {
            throttleTracker.status(nowElapsed)
        }

        val locationEnabled = locationManager?.isLocationEnabled != false
        val activeNetwork = connectivityManager.activeNetwork
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
        val wifiInfo = capabilities?.transportInfo as? WifiInfo ?: legacyWifiInfo(wifiManager)
        val isWifiTransport = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true && wifiInfo != null

        val rawScanResults: List<ScanResult> = try {
            wifiManager.scanResults ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }

        val apSnapshots = rawScanResults.toApSnapshots()
        val nearbyAnalysis = analyzeNearbyAps(apSnapshots)
        val scanAgeLabel = formatScanAge(apSnapshots)

        // Baseline & Diff evaluation
        val currentBaselineMap = apSnapshots.toBaselineMap()
        val activeBaseline = SiteSnapshotStore.currentBaseline()
        val wifiDiff = activeBaseline?.let { SiteSnapshotStore.diffWifi(it, currentBaselineMap) }
        SiteSnapshotStore.recordWifi(currentBaselineMap)

        if (!isWifiTransport && apSnapshots.isEmpty()) {
            val detail = if (!locationEnabled) {
                "Enable Android Location Services so the handset can read nearby Wi-Fi BSSIDs and SSIDs."
            } else {
                "No active Wi-Fi session or cached nearby access points were exposed by Android."
            }
            return WearCommandReceipt.error(
                action = AuditAction.WIFI_DEEP_SCAN,
                sourceNodeId = sourceNodeId,
                receivedAtMillis = receivedAtMillis,
                headline = if (!locationEnabled) "Location Services off" else "No Wi-Fi telemetry",
                detail = detail,
            )
        }

        var connectedSecurity = "Not connected"
        var connectedIsWeak = false
        val evidenceLines = mutableListOf<String>()
        val watchHighlights = mutableListOf<String>()

        if (!locationEnabled) {
            evidenceLines += "Warning: Android Location Services disabled (SSID/BSSID may be redacted)"
            watchHighlights += "Location toggle off (redacted)"
        }

        if (isWifiTransport) {
            val activeInfo = requireNotNull(wifiInfo)
            val ssid = sanitizeSsid(activeInfo.ssid)
            val bssid = activeInfo.bssid?.takeIf { it.isNotBlank() } ?: "Unavailable"
            val vendor = DeviceFingerprinter.describeMacVendor(bssid)?.let { " [$it]" }.orEmpty()
            val rssi = if (activeInfo.rssi in -127..0) "${activeInfo.rssi} dBm" else "Unavailable"
            val frequency = activeInfo.frequency.takeIf { it > 0 }?.let { "$it MHz" } ?: "Unavailable"
            val band = activeInfo.frequency.takeIf { it > 0 }?.let(::toBandLabel) ?: "Unavailable"
            val linkSpeed = activeInfo.linkSpeed.takeIf { it > 0 }?.let { "$it Mbps" } ?: "Unavailable"
            val wifiStandard = toWifiStandardLabel(activeInfo.wifiStandard)
            connectedSecurity = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                toSecurityLabel(activeInfo.currentSecurityType)
            } else {
                "Requires Android 12+"
            }
            connectedIsWeak = connectedSecurity == "Open" || connectedSecurity == "WEP"

            evidenceLines += "Connected SSID: $ssid"
            evidenceLines += "Connected BSSID: $bssid$vendor" + if (bssid == DUMMY_BSSID) " (Location off)" else ""
            evidenceLines += "Connected security: $connectedSecurity"
            evidenceLines += "Radio: $band ($frequency) · $wifiStandard · $rssi · $linkSpeed"
        } else {
            evidenceLines += "Active Wi-Fi session: Not connected (passive surrounding sweep)"
        }

        evidenceLines += "Scan cache: $scanAgeLabel · ${budgetStatus.summaryLabel()}"
        if (budgetStatus.isThrottled) {
            evidenceLines += "Tip: Disable 'Wi-Fi scan throttling' in Android Developer Options on dedicated audit phones"
        }
        evidenceLines += "Nearby APs: ${nearbyAnalysis.totalAps} (${nearbyAnalysis.openCount} Open, ${nearbyAnalysis.wepCount} WEP, ${nearbyAnalysis.wpa1Count} WPA1, ${nearbyAnalysis.wpsCount} WPS)"

        if (wifiDiff != null) {
            val diffSummary = if (wifiDiff.hasChanges) {
                "Baseline diff: +${wifiDiff.newAps.size} new APs (${wifiDiff.newSuspiciousAps.size} suspicious), -${wifiDiff.disappearedCount} gone"
            } else {
                "Baseline diff: No AP changes since baseline lock"
            }
            evidenceLines += diffSummary
            if (wifiDiff.newSuspiciousAps.isNotEmpty()) {
                val sample = wifiDiff.newSuspiciousAps.first()
                watchHighlights += "DIFF NEW: ${sample.ssid.ifBlank { "<Hidden>" }} (${sample.securityLabel})"
            } else if (wifiDiff.newAps.isNotEmpty()) {
                watchHighlights += "Diff: +${wifiDiff.newAps.size} new APs"
            }
        }

        if (nearbyAnalysis.mixedSecuritySsids.isNotEmpty()) {
            evidenceLines += "Potential Evil Twin / mixed-security SSIDs: ${nearbyAnalysis.mixedSecuritySsids.joinToString(", ")}"
            watchHighlights += "Evil Twin risk: ${nearbyAnalysis.mixedSecuritySsids.first()}"
        }

        if (nearbyAnalysis.highInterestHardwareAps.isNotEmpty()) {
            evidenceLines += "High-interest AP hardware (ESP32/Pi/Audit): ${nearbyAnalysis.highInterestHardwareAps.size}"
            nearbyAnalysis.highInterestHardwareAps.take(2).forEach { ap ->
                val label = ap.snapshot.ssid.ifBlank { "<Hidden>" }
                watchHighlights += "${ap.vendorLabel}: $label (${ap.snapshot.rssi} dBm)"
            }
        }

        nearbyAnalysis.flaggedAps.take(6).forEachIndexed { index, flagged ->
            val label = flagged.snapshot.ssid.ifBlank { "<Hidden SSID>" }
            val band = toBandLabel(flagged.snapshot.frequencyMhz)
            val vendorTag = flagged.vendorLabel?.let { " [$it]" }.orEmpty()
            evidenceLines += "Flag ${index + 1}: $label$vendorTag | ${flagged.snapshot.bssid} | ${flagged.posture.label} | ${flagged.snapshot.rssi} dBm ($band)"
            if (watchHighlights.size < 4) {
                watchHighlights += "$label (${flagged.posture.label}, ${flagged.snapshot.rssi} dBm)"
            }
        }

        if (watchHighlights.size < 4) {
            watchHighlights += "Cache: $scanAgeLabel (${budgetStatus.remainingScans}/${budgetStatus.maxScansPerWindow} scans)"
        }

        val hasNewSuspiciousDiff = wifiDiff?.newSuspiciousAps?.isNotEmpty() == true
        val severity = when {
            connectedIsWeak || nearbyAnalysis.mixedSecuritySsids.isNotEmpty() || nearbyAnalysis.wepCount > 0 || hasNewSuspiciousDiff -> AuditSeverity.HIGH
            nearbyAnalysis.openCount > 0 || nearbyAnalysis.wpa1Count > 0 || nearbyAnalysis.wpsCount > 0 || nearbyAnalysis.highInterestHardwareAps.isNotEmpty() -> AuditSeverity.MEDIUM
            !locationEnabled -> AuditSeverity.LOW
            else -> AuditSeverity.INFO
        }

        val headline = when {
            hasNewSuspiciousDiff -> "+${wifiDiff!!.newSuspiciousAps.size} new rogue/weak APs"
            connectedIsWeak -> "Weak active Wi-Fi ($connectedSecurity)"
            nearbyAnalysis.mixedSecuritySsids.isNotEmpty() -> "Mixed-security SSID detected"
            nearbyAnalysis.highInterestHardwareAps.isNotEmpty() -> "${nearbyAnalysis.highInterestHardwareAps.first().vendorLabel} AP spotted"
            nearbyAnalysis.flaggedAps.isNotEmpty() -> "${nearbyAnalysis.flaggedAps.size} insecure APs of ${nearbyAnalysis.totalAps}"
            isWifiTransport -> "${sanitizeSsid(requireNotNull(wifiInfo).ssid)} posture clean"
            else -> "${nearbyAnalysis.totalAps} nearby APs audited"
        }

        val detail = buildString {
            if (isWifiTransport) {
                append("Active: $connectedSecurity · ")
            }
            append("${nearbyAnalysis.totalAps} APs · $scanAgeLabel")
            if (budgetStatus.isThrottled) {
                append(" · wait ${budgetStatus.secondsUntilNextSlot}s")
            }
        }

        return WearCommandReceipt(
            action = AuditAction.WIFI_DEEP_SCAN,
            sourceNodeId = sourceNodeId,
            receivedAtMillis = receivedAtMillis,
            statusHeadline = headline,
            statusDetail = detail,
            evidenceLines = evidenceLines,
            watchHighlights = watchHighlights.take(4),
            severity = severity,
        )
    }

    private fun List<ScanResult>.toApSnapshots(): List<ApSnapshot> = map { result ->
        @Suppress("DEPRECATION")
        val apSsid = result.SSID.orEmpty().trim()
        ApSnapshot(
            ssid = apSsid,
            bssid = result.BSSID.orEmpty().ifBlank { "Unknown" },
            rssi = result.level,
            frequencyMhz = result.frequency,
            capabilities = result.capabilities.orEmpty(),
            timestampMicros = result.timestamp,
        )
    }

    private fun List<ApSnapshot>.toBaselineMap(): Map<String, BaselineApRecord> = associate { ap ->
        val posture = classifyScanCapabilities(ap.capabilities)
        ap.bssid.uppercase() to BaselineApRecord(
            bssid = ap.bssid.uppercase(),
            ssid = ap.ssid,
            isWeakSecurity = posture.isOpen || posture.isWep,
            securityLabel = posture.label,
        )
    }

    internal fun classifyScanCapabilities(capabilities: String): ApSecurityPosture {
        val upper = capabilities.uppercase()
        val hasWps = upper.contains("WPS")
        val hasWep = upper.contains("WEP")
        val hasWpa3 = upper.contains("SAE") || upper.contains("WPA3") || upper.contains("SUITE_B_192")
        val hasWpa2 = upper.contains("WPA2") || upper.contains("RSN")
        val hasWpa1 = upper.contains("WPA-") || upper.contains("[WPA]") || upper.contains("TKIP")
        val hasOwe = upper.contains("OWE")
        val hasEap = upper.contains("EAP")

        val suite = when {
            hasWep -> "WEP"
            hasWpa3 && hasEap -> "WPA3 Enterprise"
            hasWpa3 -> "WPA3"
            hasWpa2 && hasWpa1 -> "WPA/WPA2 Mixed (TKIP)"
            hasWpa2 && hasEap -> "WPA2 Enterprise"
            hasWpa2 -> "WPA2"
            hasWpa1 -> "WPA1/TKIP"
            hasOwe -> "OWE"
            else -> "Open"
        }

        val isInsecure = suite == "Open" || suite == "WEP" || suite == "WPA1/TKIP" || suite == "WPA/WPA2 Mixed (TKIP)" || hasWps
        val label = if (hasWps) "$suite + WPS" else suite
        return ApSecurityPosture(
            suite = suite,
            label = label,
            isOpen = suite == "Open",
            isWep = suite == "WEP",
            isWpa1OrTkip = suite == "WPA1/TKIP" || suite == "WPA/WPA2 Mixed (TKIP)",
            hasWps = hasWps,
            isInsecure = isInsecure,
        )
    }

    internal fun analyzeNearbyAps(aps: List<ApSnapshot>): NearbyWifiAnalysis {
        if (aps.isEmpty()) {
            return NearbyWifiAnalysis(
                totalAps = 0,
                openCount = 0,
                wepCount = 0,
                wpa1Count = 0,
                wpsCount = 0,
                mixedSecuritySsids = emptyList(),
                flaggedAps = emptyList(),
                highInterestHardwareAps = emptyList(),
            )
        }

        val classified = aps.map { ap ->
            val oui = DeviceFingerprinter.lookupOuiVendor(ap.bssid)
            val vendorLabel = oui?.vendor ?: if (DeviceFingerprinter.isRandomizedMac(ap.bssid)) "Randomized MAC" else null
            ClassifiedAp(
                snapshot = ap,
                posture = classifyScanCapabilities(ap.capabilities),
                vendorLabel = vendorLabel,
                isHighInterestHardware = oui?.isHighInterest == true,
            )
        }

        val mixedSecuritySsids = classified
            .filter { it.snapshot.ssid.isNotBlank() }
            .groupBy { it.snapshot.ssid }
            .filter { (_, group) ->
                val hasStrong = group.any { !it.posture.isOpen && !it.posture.isWep }
                val hasWeak = group.any { it.posture.isOpen || it.posture.isWep }
                hasStrong && hasWeak
            }
            .keys
            .sorted()

        val flaggedAps = classified
            .filter { it.posture.isInsecure }
            .sortedByDescending { it.snapshot.rssi }

        val highInterestHardware = classified
            .filter { it.isHighInterestHardware }
            .sortedByDescending { it.snapshot.rssi }

        return NearbyWifiAnalysis(
            totalAps = classified.size,
            openCount = classified.count { it.posture.isOpen },
            wepCount = classified.count { it.posture.isWep },
            wpa1Count = classified.count { it.posture.isWpa1OrTkip },
            wpsCount = classified.count { it.posture.hasWps },
            mixedSecuritySsids = mixedSecuritySsids,
            flaggedAps = flaggedAps,
            highInterestHardwareAps = highInterestHardware,
        )
    }

    private fun formatScanAge(aps: List<ApSnapshot>): String {
        val newestMicros = aps.maxOfOrNull { it.timestampMicros } ?: return "unavailable"
        if (newestMicros <= 0L) return "unknown"
        val elapsedMicros = SystemClock.elapsedRealtimeNanos() / 1_000L
        val ageSeconds = TimeUnit.MICROSECONDS.toSeconds((elapsedMicros - newestMicros).coerceAtLeast(0L))
        return when {
            ageSeconds < 5 -> "fresh (<5s)"
            ageSeconds < 60 -> "${ageSeconds}s ago"
            else -> "${ageSeconds / 60}m ago (cached)"
        }
    }

    @Suppress("DEPRECATION")
    private fun legacyWifiInfo(wifiManager: WifiManager): WifiInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) null else wifiManager.connectionInfo

    internal fun sanitizeSsid(rawSsid: String?): String {
        if (rawSsid.isNullOrBlank() || rawSsid == WifiManager.UNKNOWN_SSID) {
            return "Unknown SSID"
        }
        return rawSsid.removePrefix("\"").removeSuffix("\"")
    }

    internal fun toBandLabel(frequency: Int): String {
        return when {
            frequency in 2400..2500 -> "2.4 GHz"
            frequency in 4900..5900 -> "5 GHz"
            frequency in 5925..7125 -> "6 GHz"
            else -> "Unknown band"
        }
    }

    private fun toWifiStandardLabel(standard: Int): String {
        return when (standard) {
            ScanWifiStandard.WIFI_4 -> "802.11n"
            ScanWifiStandard.WIFI_5 -> "802.11ac"
            ScanWifiStandard.WIFI_6 -> "802.11ax"
            ScanWifiStandard.WIFI_6E -> "802.11ax 6E"
            ScanWifiStandard.WIFI_7 -> "802.11be"
            ScanWifiStandard.LEGACY -> "Legacy"
            else -> "Unknown"
        }
    }

    private fun toSecurityLabel(securityType: Int): String {
        return when (securityType) {
            WifiInfo.SECURITY_TYPE_OPEN -> "Open"
            WifiInfo.SECURITY_TYPE_WEP -> "WEP"
            WifiInfo.SECURITY_TYPE_PSK -> "WPA/WPA2 Personal"
            WifiInfo.SECURITY_TYPE_EAP -> "WPA/WPA2 Enterprise"
            WifiInfo.SECURITY_TYPE_SAE -> "WPA3 Personal"
            WifiInfo.SECURITY_TYPE_OWE -> "OWE"
            WifiInfo.SECURITY_TYPE_WAPI_PSK -> "WAPI PSK"
            WifiInfo.SECURITY_TYPE_WAPI_CERT -> "WAPI Cert"
            WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE -> "WPA3 Enterprise"
            WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT -> "WPA3 Enterprise 192-bit"
            WifiInfo.SECURITY_TYPE_PASSPOINT_R1_R2 -> "Passpoint R1/R2"
            WifiInfo.SECURITY_TYPE_PASSPOINT_R3 -> "Passpoint R3"
            WifiInfo.SECURITY_TYPE_DPP -> "DPP"
            else -> "Unknown"
        }
    }

    private object ScanWifiStandard {
        const val LEGACY = 1
        const val WIFI_4 = 4
        const val WIFI_5 = 5
        const val WIFI_6 = 6
        const val WIFI_6E = 7
        const val WIFI_7 = 8
    }

    internal data class ApSnapshot(
        val ssid: String,
        val bssid: String,
        val rssi: Int,
        val frequencyMhz: Int,
        val capabilities: String,
        val timestampMicros: Long = 0L,
    )

    internal data class ApSecurityPosture(
        val suite: String,
        val label: String,
        val isOpen: Boolean,
        val isWep: Boolean,
        val isWpa1OrTkip: Boolean,
        val hasWps: Boolean,
        val isInsecure: Boolean,
    )

    internal data class ClassifiedAp(
        val snapshot: ApSnapshot,
        val posture: ApSecurityPosture,
        val vendorLabel: String? = null,
        val isHighInterestHardware: Boolean = false,
    )

    internal data class NearbyWifiAnalysis(
        val totalAps: Int,
        val openCount: Int,
        val wepCount: Int,
        val wpa1Count: Int,
        val wpsCount: Int,
        val mixedSecuritySsids: List<String>,
        val flaggedAps: List<ClassifiedAp>,
        val highInterestHardwareAps: List<ClassifiedAp>,
    )
}
