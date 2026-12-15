package ie.cyberdog.theleash.wear

import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.contract.SiteAuditRemediationEngine
import ie.cyberdog.theleash.contract.WearCommandReceipt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhaseThreeReportingUnitTest {

    @Test
    fun sanitizesUserEngagementReferenceAgainstPathTraversal() {
        assertEquals("roe-2026-dublin-hq", AuditReportExporter.sanitizeFilenameSegment("  RoE/2026 ..\\Dublin HQ! "))
        assertEquals("self-audit", AuditReportExporter.sanitizeFilenameSegment("../../../"))
        assertEquals("self-audit", AuditReportExporter.sanitizeFilenameSegment("   "))
    }

    @Test
    fun buildsMarkdownReportWithScopeNoteEvidenceAndCisGuidance() {
        val receipt = WearCommandReceipt(
            action = AuditAction.WIFI_DEEP_SCAN,
            sourceNodeId = "watch-pixel",
            receivedAtMillis = 1_700_000_000_000L,
            statusHeadline = "Weak active Wi-Fi (Open)",
            statusDetail = "Active: Open · 2 APs",
            evidenceLines = listOf("Connected SSID: GuestOpen", "Nearby APs: 2 (1 Open, 0 WEP, 0 WPA1, 0 WPS)"),
            severity = AuditSeverity.HIGH,
        )
        val record = PersistedAuditRecord(
            id = "run-1",
            engagementReference = "RoE-2026-042",
            receipt = receipt,
            remediations = SiteAuditRemediationEngine.evaluate(receipt),
        )

        val md = AuditReportExporter.buildMarkdownReport(
            engagementReference = "RoE-2026-042",
            records = listOf(record),
            baseline = SiteBaseline(lockedAtMillis = 1_699_999_000_000L),
            generatedAtMillis = 1_700_000_100_000L,
        )

        assertTrue(md.contains("cyberdog.ie"))
        assertTrue(md.contains("RoE-2026-042"))
        assertTrue(md.contains("CIS 12.6"))
        assertTrue(md.contains("GuestOpen"))
        assertFalse(md.contains("GDPR"))
        assertFalse(md.contains("NIS2"))
    }
}
