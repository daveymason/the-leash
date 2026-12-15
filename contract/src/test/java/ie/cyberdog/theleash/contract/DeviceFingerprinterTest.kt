package ie.cyberdog.theleash.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceFingerprinterTest {

    @Test
    fun detectsRandomizedLocallyAdministeredMacsAndIgnoresGlobalOuis() {
        assertTrue(DeviceFingerprinter.isRandomizedMac("02:A1:B2:C3:D4:E5"))
        assertTrue(DeviceFingerprinter.isRandomizedMac("DA:11:22:33:44:55"))
        assertFalse(DeviceFingerprinter.isRandomizedMac("24:6F:28:11:22:33")) // Espressif global OUI
        assertFalse(DeviceFingerprinter.isRandomizedMac("02:00:00:00:00:00")) // Android dummy BSSID
        assertFalse(DeviceFingerprinter.isRandomizedMac("03:11:22:33:44:55")) // Multicast bit set
    }

    @Test
    fun looksUpHighSignalEnterpriseAndIotOuis() {
        val esp = DeviceFingerprinter.lookupOuiVendor("24:6F:28:AA:BB:CC")
        assertNotNull(esp)
        assertEquals("Espressif (ESP32)", esp!!.vendor)
        assertTrue(esp.isHighInterest)

        val unifi = DeviceFingerprinter.lookupOuiVendor("78:8A:20:01:02:03")
        assertNotNull(unifi)
        assertEquals("Ubiquiti / UniFi", unifi!!.vendor)
        assertEquals(DeviceCategory.ENTERPRISE_AP, unifi.category)
        assertFalse(unifi.isHighInterest)
    }

    @Test
    fun fingerprintsFlipperZeroByServiceUuidAsHighSeverityRfTool() {
        val fp = DeviceFingerprinter.fingerprintBle(
            name = "Flipper Voids",
            mac = "80:E1:26:11:22:33",
            companyId = null,
            manufacturerData = null,
            serviceUuids16 = listOf(0x3082),
            isConnectable = true,
        )

        assertEquals(DeviceCategory.RF_TOOL, fp.category)
        assertEquals(AuditSeverity.HIGH, fp.severity)
        assertTrue(fp.displayLabel.contains("Flipper Zero"))
    }

    @Test
    fun fingerprintsAppleAirTagAndSamsungSmartTagAsTrackers() {
        val airtag = DeviceFingerprinter.fingerprintBle(
            name = null,
            mac = "DE:AD:BE:EF:00:01",
            companyId = 0x004C,
            manufacturerData = byteArrayOf(0x12, 0x19, 0x10, 0xAB.toByte()),
            serviceUuids16 = emptyList(),
            isConnectable = false,
        )
        assertTrue(airtag.isTracker)
        assertEquals(DeviceCategory.TRACKER, airtag.category)
        assertEquals(AuditSeverity.MEDIUM, airtag.severity)
        assertEquals("Apple AirTag / Find My", airtag.displayLabel)

        val smartTag = DeviceFingerprinter.fingerprintBle(
            name = null,
            mac = "DA:00:11:22:33:44",
            companyId = 0x0075,
            manufacturerData = null,
            serviceUuids16 = listOf(0xFD5A),
            isConnectable = true,
        )
        assertTrue(smartTag.isTracker)
        assertEquals("Samsung SmartTag", smartTag.displayLabel)
    }

    @Test
    fun fingerprintsEspressifBleHardwareAsMediumIotBoard() {
        val esp = DeviceFingerprinter.fingerprintBle(
            name = "ESP32-Marauder",
            mac = "24:6F:28:11:22:33",
            companyId = 0x02E5,
            manufacturerData = null,
            serviceUuids16 = emptyList(),
            isConnectable = true,
        )

        assertEquals(DeviceCategory.IOT_DEV_BOARD, esp.category)
        assertEquals(AuditSeverity.MEDIUM, esp.severity)
        assertTrue(esp.displayLabel.contains("Espressif ESP32"))
    }

    @Test
    fun detectsCloseRangeBleSpamFloodAndIgnoresNormalTraffic() {
        val spamSamples = (1..18).map { i ->
            val lastByte = i.toString(16).uppercase().padStart(2, '0')
            BleSpamSample(
                mac = "DE:AD:BE:EF:00:$lastByte", // locally administered randomized MAC
                companyId = 0x004C,
                serviceUuids16 = emptyList(),
                rssi = -52,
            )
        }
        val flood = DeviceFingerprinter.detectBleSpamFlood(spamSamples)
        assertTrue(flood.isFloodDetected)
        assertEquals(18, flood.burstCount)

        // Far-away beacons (-85 dBm) should not trigger a close-range spam flood
        val distant = spamSamples.map { it.copy(rssi = -85) }
        assertFalse(DeviceFingerprinter.detectBleSpamFlood(distant).isFloodDetected)
    }
}
