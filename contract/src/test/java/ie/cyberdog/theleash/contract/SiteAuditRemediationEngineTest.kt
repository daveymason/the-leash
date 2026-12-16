package ie.cyberdog.theleash.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteAuditRemediationEngineTest {

    @Test
    fun mapsWifiEvilTwinAndWepToCisControl12WithoutFalseWpa1() {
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
        assertTrue(guidance.any { it.controlRef.contains("CIS 12.6") && it.title.contains("WEP") })
        assertTrue(guidance.any { it.controlRef.contains("CIS 4.1") })
        assertFalse("0 WPA1 must not emit WPA1/TKIP remediation", guidance.any { it.title.contains("WPA1") })
    }

    @Test
    fun cleanWifiWithZeroCountersReturnsPassOnly() {
        val receipt = WearCommandReceipt(
            action = AuditAction.WIFI_DEEP_SCAN,
            sourceNodeId = "handset-local",
            receivedAtMillis = 1_500L,
            statusHeadline = "Wi-Fi posture clean",
            statusDetail = "Active: WPA3 · 2 APs",
            evidenceLines = listOf(
                "Connected security: WPA3",
                "Nearby APs: 2 (0 Open, 0 WEP, 0 WPA1, 0 WPS)",
            ),
            severity = AuditSeverity.INFO,
        )

        val guidance = SiteAuditRemediationEngine.evaluate(receipt)
        assertEquals(1, guidance.size)
        assertEquals("Pass · Site Hygiene", guidance.first().controlRef)
        assertEquals("No findings flagged", guidance.first().title)
    }

    @Test
    fun cleanBleWithZeroEsp32CounterReturnsPassOnly() {
        val receipt = WearCommandReceipt(
            action = AuditAction.BT_RECON,
            sourceNodeId = "handset-local",
            receivedAtMillis = 1_600L,
            statusHeadline = "0 BLE devices clean",
            statusDetail = "No nearby BLE broadcasts were observed during the scan window.",
            evidenceLines = listOf(
                "Observed BLE devices: 0 (0 connectable)",
                "High-signal hits: 0 RF tool · 0 tracker · 0 ESP32/IoT",
            ),
            severity = AuditSeverity.INFO,
        )

        val guidance = SiteAuditRemediationEngine.evaluate(receipt)
        assertEquals(1, guidance.size)
        assertEquals("Pass · Site Hygiene", guidance.first().controlRef)
        assertFalse("0 ESP32/IoT must not emit ESP32 remediation", guidance.any { it.title.contains("ESP32") })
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
                "High-signal hits: 1 RF tool · 1 tracker · 0 ESP32/IoT",
                "1. Flipper Zero [RF Tool] | -52 dBm",
            ),
            severity = AuditSeverity.HIGH,
        )

        val guidance = SiteAuditRemediationEngine.evaluate(receipt)
        assertTrue(guidance.any { it.title.contains("Flipper Zero") })
        assertTrue(guidance.any { it.title.contains("persistent BLE tracker") })
        assertFalse("0 ESP32/IoT must not emit ESP32 remediation", guidance.any { it.title.contains("ESP32") })
    }

    @Test
    fun mapsExposedSubnetPortsWithoutFalseMatchOnIpContaining22() {
        val cleanSubnet = WearCommandReceipt(
            action = AuditAction.DEVICE_CENSUS,
            sourceNodeId = "handset-local",
            receivedAtMillis = 2_500L,
            statusHeadline = "1 host observed",
            statusDetail = "Scanned 253 addresses; 0 expose admin ports.",
            evidenceLines = listOf(
                "1. 192.168.1.22 | open: 80,443 | 4 ms",
            ),
            severity = AuditSeverity.INFO,
        )
        val cleanGuidance = SiteAuditRemediationEngine.evaluate(cleanSubnet)
        assertEquals(1, cleanGuidance.size)
        assertEquals("Pass · Site Hygiene", cleanGuidance.first().controlRef)

        val exposedSubnet = WearCommandReceipt(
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
        val guidance = SiteAuditRemediationEngine.evaluate(exposedSubnet)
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
