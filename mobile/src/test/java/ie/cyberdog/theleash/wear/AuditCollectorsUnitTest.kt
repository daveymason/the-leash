package ie.cyberdog.theleash.wear

import android.telephony.ServiceState
import android.telephony.TelephonyManager
import ie.cyberdog.theleash.contract.AuditSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress

class AuditCollectorsUnitTest {

    @Test
    fun wifiCapabilityClassificationIdentifiesWeakAndStrongSuites() {
        val open = WifiAuditCollector.classifyScanCapabilities("[ESS]")
        assertTrue(open.isOpen)
        assertTrue(open.isInsecure)

        val wep = WifiAuditCollector.classifyScanCapabilities("[WEP][ESS]")
        assertTrue(wep.isWep)
        assertTrue(wep.isInsecure)

        val wpa2Wps = WifiAuditCollector.classifyScanCapabilities("[WPA2-PSK-CCMP][RSN-PSK-CCMP][WPS][ESS]")
        assertFalse(wpa2Wps.isOpen)
        assertTrue(wpa2Wps.hasWps)
        assertTrue(wpa2Wps.isInsecure)

        val wpa3 = WifiAuditCollector.classifyScanCapabilities("[WPA2-PSK+SAE-CCMP][RSN-SAE-CCMP][ESS]")
        assertEquals("WPA3", wpa3.suite)
        assertFalse(wpa3.isInsecure)
    }

    @Test
    fun wifiNearbyAnalysisDetectsMixedSecurityEvilTwin() {
        val analysis = WifiAuditCollector.analyzeNearbyAps(
            listOf(
                WifiAuditCollector.ApSnapshot("CorpOffice", "aa:bb:cc:dd:ee:01", -52, 5180, "[WPA2-EAP-CCMP][ESS]"),
                WifiAuditCollector.ApSnapshot("CorpOffice", "aa:bb:cc:dd:ee:02", -45, 2412, "[ESS]"),
                WifiAuditCollector.ApSnapshot("GuestWiFi", "aa:bb:cc:dd:ee:03", -68, 2437, "[WPA2-PSK-CCMP][ESS]"),
            ),
        )

        assertEquals(3, analysis.totalAps)
        assertEquals(1, analysis.openCount)
        assertEquals(listOf("CorpOffice"), analysis.mixedSecuritySsids)
        assertEquals(1, analysis.flaggedAps.size)
        assertEquals("aa:bb:cc:dd:ee:02", analysis.flaggedAps.first().snapshot.bssid)
    }

    @Test
    fun deviceCensusEnumeratesFullSlash24ExcludingSelf() {
        val local = InetAddress.getByName("192.168.10.200") as Inet4Address
        val hosts = DeviceCensusCollector.enumerateHosts(DeviceCensusCollector.SubnetInfo(local, 24))

        assertEquals(253, hosts.size)
        assertTrue(hosts.any { it.hostAddress == "192.168.10.1" })
        assertTrue(hosts.any { it.hostAddress == "192.168.10.254" })
        assertFalse(hosts.any { it.hostAddress == "192.168.10.200" })
    }

    @Test
    fun deviceCensusCentersWindowAroundLocalIpOnLargeSubnet() {
        val local = InetAddress.getByName("10.20.45.210") as Inet4Address
        val hosts = DeviceCensusCollector.enumerateHosts(DeviceCensusCollector.SubnetInfo(local, 16))

        assertEquals(DeviceCensusCollector.MAX_HOSTS_LARGE_SUBNET, hosts.size)
        assertEquals("10.20.0.1", hosts.first().hostAddress)
        assertTrue(hosts.any { it.hostAddress == "10.20.45.209" })
        assertTrue(hosts.any { it.hostAddress == "10.20.45.211" })
        assertFalse(hosts.any { it.hostAddress == "10.20.45.210" })
    }

    @Test
    fun bluetoothVendorResolutionMapsKnownAndUnknownCompanyIds() {
        assertEquals("Apple", BluetoothAuditCollector.resolveCompanyId(0x004C))
        assertEquals("Espressif (ESP32)", BluetoothAuditCollector.resolveCompanyId(0x02E5))
        assertEquals("Vendor 0xBEEF", BluetoothAuditCollector.resolveCompanyId(0xBEEF))
    }

    @Test
    fun cellGuardDoesNotFalsePositiveOnSingleCellIndoorLte() {
        val assessment = CellTowerAuditCollector.assessCellularPosture(
            CellTowerAuditCollector.CellularSnapshot(
                serviceStateAvailable = true,
                serviceStateCode = ServiceState.STATE_IN_SERVICE,
                roaming = false,
                manualSelection = false,
                dataNetworkType = TelephonyManager.NETWORK_TYPE_LTE,
                voiceNetworkType = TelephonyManager.NETWORK_TYPE_LTE,
                networkOperatorPlmn = "27201",
                simOperatorPlmn = "27201",
                visibleCellCount = 1,
                registeredCellCount = 1,
            ),
        )

        assertEquals(AuditSeverity.INFO, assessment.severity)
        assertTrue(assessment.highRiskFlags.isEmpty())
    }

    @Test
    fun cellGuardFlags2GDowngradeAndNonRoamingPlmnMismatchAsHigh() {
        val assessment = CellTowerAuditCollector.assessCellularPosture(
            CellTowerAuditCollector.CellularSnapshot(
                serviceStateAvailable = true,
                serviceStateCode = ServiceState.STATE_IN_SERVICE,
                roaming = false,
                manualSelection = false,
                dataNetworkType = TelephonyManager.NETWORK_TYPE_EDGE,
                voiceNetworkType = TelephonyManager.NETWORK_TYPE_GSM,
                networkOperatorPlmn = "27299",
                simOperatorPlmn = "27201",
                visibleCellCount = 2,
                registeredCellCount = 1,
            ),
        )

        assertEquals(AuditSeverity.HIGH, assessment.severity)
        assertTrue(assessment.highRiskFlags.any { it.contains("Legacy 2G/3G") })
        assertTrue(assessment.highRiskFlags.any { it.contains("PLMN mismatch") })
    }
}
