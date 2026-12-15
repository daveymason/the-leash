package ie.cyberdog.theleash.contract

import org.junit.Assert.assertTrue
import org.junit.Test

class SiteAuditRemediationEngineTest {

    @Test
    fun mapsWifiEvilTwinAndWepToCisControl12() {
        val receipt = WearCommandReceipt(
            action = AuditAction.WIFI_DEEP_SCAN,
            sourceNodeId = "watch-1",
            receivedAtMillis = 1_000L,
            statusHeadline = "Mixed-security SSID detected",
            statusDetail = "Active: WPA2 · 4 APs",
            evidenceLines = listOf(
                "Potential Evil Twin / mixed-security SSIDs: CorpOffice",
                "Nearby APs: 4 (1 Open, 1 WEP, 0 WPA1, 1 WPS)",
            ),
            severity = AuditSeverity.HIGH,
        )

        val guidance = SiteAuditRemediationEngine.evaluate(receipt)
        assertTrue(guidance.any { it.controlRef.contains("CIS 12.1") })
        assertTrue(guidance.any { it.controlRef.contains("CIS 12.6") })
        assertTrue(guidance.any { it.controlRef.contains("CIS 4.1") })
    }

    @Test
    fun mapsFlipperZeroAndPersistentTrackerToRfAndPhysicalHygiene() {
        val receipt = WearCommandReceipt(
            action = AuditAction.BT_RECON,
            sourceNodeId = "watch-1",
            receivedAtMillis = 2_000L,
            statusHeadline = "Flipper Zero detected",
            statusDetail = "1 RF · 1 tracker",
            evidenceLines = listOf(
                "ALERT — Persistent tracker across baseline: Apple AirTag / Find My",
                "1. Flipper Zero [RF Tool] | -52 dBm",
            ),
            severity = AuditSeverity.HIGH,
        )

        val guidance = SiteAuditRemediationEngine.evaluate(receipt)
        assertTrue(guidance.any { it.title.contains("Flipper Zero") })
        assertTrue(guidance.any { it.title.contains("persistent BLE tracker") })
    }

    @Test
    fun mapsExposedSubnetPortsToCis4And12() {
        val receipt = WearCommandReceipt(
            action = AuditAction.DEVICE_CENSUS,
            sourceNodeId = "watch-1",
            receivedAtMillis = 3_000L,
            statusHeadline = "+2 new host(s) (5 total)",
            statusDetail = "Scanned 253 addresses; 2 expose admin ports.",
            evidenceLines = listOf(
                "1. 192.168.1.10 | open: 22,445 | 4 ms",
            ),
            severity = AuditSeverity.HIGH,
        )

        val guidance = SiteAuditRemediationEngine.evaluate(receipt)
        assertTrue(guidance.any { it.controlRef.contains("CIS 4.8") })
        assertTrue(guidance.any { it.controlRef.contains("CIS 1.2") })
    }

    @Test
    fun maps2GDowngradeToMobileRfHygiene() {
        val receipt = WearCommandReceipt(
            action = AuditAction.CELL_TOWER_AUDIT,
            sourceNodeId = "watch-1",
            receivedAtMillis = 4_000L,
            statusHeadline = "Cellular anomaly flagged",
            statusDetail = "Legacy 2G/3G radio in use",
            evidenceLines = listOf("High-risk flags: Legacy 2G/3G radio in use"),
            severity = AuditSeverity.HIGH,
        )

        val guidance = SiteAuditRemediationEngine.evaluate(receipt)
        assertTrue(guidance.any { it.title.contains("Disable 2G fallback") })
    }
}
