package ie.cyberdog.theleash.wear

import ie.cyberdog.theleash.contract.AuditSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PhaseTwoEnginesUnitTest {

    @Before
    fun setUp() {
        SiteSnapshotStore.resetAllForTests()
    }

    @Test
    fun wifiScanThrottleTrackerEnforcesFourScansPerTwoMinutes() {
        val tracker = WifiScanThrottleTracker(maxScans = 4, windowMs = 120_000L)

        assertTrue(tracker.canTriggerFreshScan(0L))
        assertEquals(3, tracker.recordAttempt(0L).remainingScans)
        assertEquals(2, tracker.recordAttempt(10_000L).remainingScans)
        assertEquals(1, tracker.recordAttempt(20_000L).remainingScans)
        val fourth = tracker.recordAttempt(30_000L)
        assertEquals(0, fourth.remainingScans)
        assertTrue(fourth.isThrottled)
        assertEquals(90L, fourth.secondsUntilNextSlot)
        assertFalse(tracker.canTriggerFreshScan(35_000L))

        // After 120s since first scan (t = 120_001ms), slot frees up
        assertTrue(tracker.canTriggerFreshScan(120_001L))
        assertEquals(1, tracker.status(120_001L).remainingScans)
    }

    @Test
    fun siteSnapshotDiffDetectsNewRogueApAndPersistentTracker() {
        SiteSnapshotStore.recordWifi(
            mapOf(
                "AA:BB:CC:00:00:01" to BaselineApRecord("AA:BB:CC:00:00:01", "CorpNet", false, "WPA3"),
            ),
        )
        SiteSnapshotStore.recordBle(
            mapOf(
                "airtag:1910AB" to BaselineBleRecord("airtag:1910AB", "Apple AirTag / Find My", true, AuditSeverity.MEDIUM),
            ),
        )
        SiteSnapshotStore.recordSubnet(setOf("192.168.1.1", "192.168.1.10"))

        val baseline = SiteSnapshotStore.lockBaseline(nowMillis = 1_000_000L)

        val wifiDiff = SiteSnapshotStore.diffWifi(
            baseline = baseline,
            currentAps = mapOf(
                "AA:BB:CC:00:00:01" to BaselineApRecord("AA:BB:CC:00:00:01", "CorpNet", false, "WPA3"),
                "AA:BB:CC:00:00:99" to BaselineApRecord("AA:BB:CC:00:00:99", "CorpNet", true, "Open"),
            ),
        )
        assertNotNull(wifiDiff)
        assertEquals(1, wifiDiff!!.newAps.size)
        assertEquals(1, wifiDiff.newSuspiciousAps.size)
        assertEquals("AA:BB:CC:00:00:99", wifiDiff.newSuspiciousAps.first().bssid)

        // 2 minutes later: same AirTag still present -> flagged as persistent tracker
        val bleDiff = SiteSnapshotStore.diffBle(
            baseline = baseline,
            currentDevices = mapOf(
                "airtag:1910AB" to BaselineBleRecord("airtag:1910AB", "Apple AirTag / Find My", true, AuditSeverity.MEDIUM),
                "flipper:voids" to BaselineBleRecord("flipper:voids", "Flipper Zero", false, AuditSeverity.HIGH),
            ),
            nowMillis = 1_000_000L + 120_000L,
        )
        assertNotNull(bleDiff)
        assertEquals(1, bleDiff!!.persistentTrackers.size)
        assertEquals(1, bleDiff.newHighSignal.size)

        val subnetDiff = SiteSnapshotStore.diffSubnet(
            baseline = baseline,
            currentHosts = setOf("192.168.1.1", "192.168.1.10", "192.168.1.77"),
        )
        assertNotNull(subnetDiff)
        assertEquals(listOf("192.168.1.77"), subnetDiff!!.newHosts)
    }
}
