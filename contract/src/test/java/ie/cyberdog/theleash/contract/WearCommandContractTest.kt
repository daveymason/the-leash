package ie.cyberdog.theleash.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearCommandContractTest {

    @Test
    fun encodeAndDecodeAckRoundTripsWithSanitizedNewlinesAndHighlights() {
        val encoded = WearCommandContract.encodeAck(
            action = AuditAction.WIFI_DEEP_SCAN,
            headline = "2 insecure APs\nfound",
            detail = "Active: WPA3\r\nNearby: 1 Open, 1 WEP",
            severity = AuditSeverity.HIGH,
            highlights = listOf("Evil Twin: CorpNet", "Espressif AP (-55 dBm)\nline2"),
        )

        val decoded = WearCommandContract.decodeAck(encoded)
        assertNotNull(decoded)
        assertEquals(AuditAction.WIFI_DEEP_SCAN, decoded!!.action)
        assertEquals("2 insecure APs found", decoded.headline)
        assertEquals("Active: WPA3  Nearby: 1 Open, 1 WEP", decoded.detail)
        assertEquals(AuditSeverity.HIGH, decoded.severity)
        assertEquals(WearCommandContract.PROTOCOL_VERSION, decoded.protocolVersion)
        assertEquals(listOf("Evil Twin: CorpNet", "Espressif AP (-55 dBm) line2"), decoded.highlights)
    }

    @Test
    fun decodeAckSupportsLegacyThreeFieldPayload() {
        val legacy = "bt_recon\n5 BLE devices observed\nTop signal -48 dBm".toByteArray(Charsets.UTF_8)
        val decoded = WearCommandContract.decodeAck(legacy)

        assertNotNull(decoded)
        assertEquals(AuditAction.BT_RECON, decoded!!.action)
        assertEquals("5 BLE devices observed", decoded.headline)
        assertEquals("Top signal -48 dBm", decoded.detail)
        assertEquals(AuditSeverity.INFO, decoded.severity)
        assertEquals("legacy", decoded.protocolVersion)
    }

    @Test
    fun decodeAckReturnsNullForUnknownWireValue() {
        val invalid = "unknown_action\nHeadline\nDetail".toByteArray(Charsets.UTF_8)
        assertNull(WearCommandContract.decodeAck(invalid))
    }

    @Test
    fun deviceCensusRequiresActiveScopeConfirmation() {
        assertTrue(AuditAction.DEVICE_CENSUS.requiresActiveScopeConfirmation)
        assertFalse(AuditAction.WIFI_DEEP_SCAN.requiresActiveScopeConfirmation)
        assertFalse(AuditAction.BT_RECON.requiresActiveScopeConfirmation)
        assertFalse(AuditAction.CELL_TOWER_AUDIT.requiresActiveScopeConfirmation)
    }
}
