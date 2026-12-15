package ie.cyberdog.theleash.wear

import ie.cyberdog.theleash.contract.AuditSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ActiveGuardUnitTest {

    @Test
    fun wifiGuardFlagsEvilTwinBssidSwapAndDowngradeAsCritical() {
        val secureCorp = GuardWifiState("CorpWiFi", "AA:BB:CC:00:00:01", false, "WPA3", false)
        val evilTwin = GuardWifiState("CorpWiFi", "AA:BB:CC:00:00:99", true, "Open", false)

        val alert = ActiveGuardMonitor.evaluateWifiTransition(secureCorp, evilTwin)
        assertNotNull(alert)
        assertEquals(AuditSeverity.CRITICAL, alert!!.severity)
        assertEquals("Wi-Fi Evil Twin / Downgrade", alert.headline)
    }

    @Test
    fun wifiGuardFlagsCaptivePortalAndIgnoresNormalSecureRoam() {
        val ap1 = GuardWifiState("CorpWiFi", "AA:BB:CC:00:00:01", false, "WPA3", false)
        val ap2 = GuardWifiState("CorpWiFi", "AA:BB:CC:00:00:02", false, "WPA3", false)
        assertNull(ActiveGuardMonitor.evaluateWifiTransition(ap1, ap2))

        val portal = ap2.copy(hasCaptivePortal = true)
        val alert = ActiveGuardMonitor.evaluateWifiTransition(ap2, portal)
        assertNotNull(alert)
        assertEquals(AuditSeverity.MEDIUM, alert!!.severity)
    }

    @Test
    fun cellularGuardFlags2GDowngradeAndNonRoamingPlmnMismatch() {
        val lte = GuardCellState(false, "LTE", false, false, "27201", "27201")
        val gsm = GuardCellState(true, "2G GSM", false, false, "27201", "27201")

        val downgrade = ActiveGuardMonitor.evaluateCellularTransition(lte, gsm)
        assertNotNull(downgrade)
        assertEquals(AuditSeverity.HIGH, downgrade!!.severity)
        assertEquals("2G Downgrade Detected", downgrade.headline)

        val plmnSpoof = GuardCellState(false, "LTE", false, false, "27201", "27299")
        val mismatch = ActiveGuardMonitor.evaluateCellularTransition(lte, plmnSpoof)
        assertNotNull(mismatch)
        assertEquals(AuditSeverity.HIGH, mismatch!!.severity)
        assertEquals("PLMN Mismatch Detected", mismatch.headline)
    }
}
