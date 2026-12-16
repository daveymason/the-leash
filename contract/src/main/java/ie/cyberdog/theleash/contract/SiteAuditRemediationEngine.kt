package ie.cyberdog.theleash.contract

data class RemediationGuidance(
    val controlRef: String,
    val title: String,
    val action: String,
    val severity: AuditSeverity,
)

object SiteAuditRemediationEngine {

    private val adminPortRegex = Regex("open:[^\\n]*\\b(22|445|3389)\\b", RegexOption.IGNORE_CASE)

    fun evaluate(receipt: WearCommandReceipt): List<RemediationGuidance> {
        val evidenceJoined = receipt.evidenceLines.joinToString("\n")
        val headlineAndDetail = "${receipt.statusHeadline}\n${receipt.statusDetail}"
        val combined = "$headlineAndDetail\n$evidenceJoined"
        val nonSummaryLines = receipt.evidenceLines
            .filterNot { line ->
                line.startsWith("Nearby APs:", ignoreCase = true) ||
                    line.startsWith("High-signal hits:", ignoreCase = true)
            }
            .joinToString("\n")
        val items = mutableListOf<RemediationGuidance>()

        when (receipt.action) {
            AuditAction.WIFI_DEEP_SCAN -> evaluateWifi(combined, nonSummaryLines, receipt.severity, items)
            AuditAction.BT_RECON -> evaluateBle(combined, nonSummaryLines, receipt.severity, items)
            AuditAction.DEVICE_CENSUS -> evaluateSubnet(combined, receipt.severity, items)
            AuditAction.CELL_TOWER_AUDIT -> evaluateCellular(combined, receipt.severity, items)
            AuditAction.ACTIVE_GUARD -> evaluateActiveGuard(combined, receipt.severity, items)
            AuditAction.BASELINE_SNAPSHOT -> Unit
        }

        if (items.isEmpty() && receipt.severity == AuditSeverity.INFO) {
            items += RemediationGuidance(
                controlRef = "Pass · Site Hygiene",
                title = "No findings flagged",
                action = "All checked controls passed for this sweep. Lock a baseline snapshot if you want to monitor this room for changes.",
                severity = AuditSeverity.INFO,
            )
        }

        return items.distinctBy { "${it.controlRef}:${it.title}" }
    }

    private fun hasPositiveCount(text: String, token: String): Boolean =
        Regex("\\b[1-9]\\d*\\s+${Regex.escape(token)}(?=\\b|\\W|$)", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)

    private fun evaluateWifi(
        text: String,
        detailLines: String,
        severity: AuditSeverity,
        out: MutableList<RemediationGuidance>,
    ) {
        if (text.contains("Evil Twin", ignoreCase = true) || text.contains("Mixed-security SSID", ignoreCase = true)) {
            out += RemediationGuidance(
                controlRef = "CIS 12.1 / Wireless Hygiene",
                title = "Investigate duplicate / mixed-security SSID",
                action = "Verify every BSSID advertising the corporate SSID against your managed WLC/AP inventory and physically locate any unauthorized AP.",
                severity = AuditSeverity.HIGH,
            )
        }

        val hasWep = hasPositiveCount(text, "WEP") ||
            text.contains("Weak active Wi-Fi (WEP)", ignoreCase = true) ||
            text.contains("Connected security: WEP", ignoreCase = true) ||
            Regex("\\|\\s*WEP\\b", RegexOption.IGNORE_CASE).containsMatchIn(detailLines)
        val hasOpen = hasPositiveCount(text, "Open") ||
            text.contains("Weak active Wi-Fi (Open)", ignoreCase = true) ||
            text.contains("Connected security: Open", ignoreCase = true) ||
            Regex("\\|\\s*Open\\b", RegexOption.IGNORE_CASE).containsMatchIn(detailLines)
        if (hasWep || hasOpen) {
            out += RemediationGuidance(
                controlRef = "CIS 12.6 / Wireless Encryption",
                title = if (hasWep) "Eliminate Open and WEP wireless networks" else "Eliminate unencrypted Open Wi-Fi networks",
                action = if (hasWep) {
                    "Decommission WEP immediately, isolate guest SSIDs onto segmented VLANs with OWE or captive portal isolation, and enforce WPA2-AES or WPA3-SAE/Enterprise on corporate SSIDs."
                } else {
                    "Isolate guest SSIDs onto segmented VLANs with OWE or captive portal isolation, and enforce WPA2-AES or WPA3-SAE/Enterprise on corporate SSIDs."
                },
                severity = if (hasWep) AuditSeverity.HIGH else AuditSeverity.MEDIUM,
            )
        }

        val hasWpa1OrTkip = hasPositiveCount(text, "WPA1") ||
            hasPositiveCount(text, "TKIP") ||
            text.contains("Connected security: WPA1", ignoreCase = true) ||
            text.contains("Weak active Wi-Fi (WPA1", ignoreCase = true) ||
            Regex("\\b(WPA1|TKIP)\\b", RegexOption.IGNORE_CASE).containsMatchIn(detailLines)
        if (hasWpa1OrTkip) {
            out += RemediationGuidance(
                controlRef = "CIS 12.6 / Wireless Encryption",
                title = "Disable legacy WPA1 / TKIP cipher suites",
                action = "Restrict wireless profiles to CCMP (AES) with WPA2 or WPA3 only to prevent legacy downgrade exposure.",
                severity = AuditSeverity.MEDIUM,
            )
        }

        val hasWps = hasPositiveCount(text, "WPS") ||
            Regex("\\bWPS\\b", RegexOption.IGNORE_CASE).containsMatchIn(detailLines)
        if (hasWps) {
            out += RemediationGuidance(
                controlRef = "CIS 4.1 / Secure Configuration",
                title = "Disable Wi-Fi Protected Setup (WPS)",
                action = "Turn off WPS PIN and push-button enrollment across all office APs and routers.",
                severity = AuditSeverity.MEDIUM,
            )
        }

        if (detailLines.contains("High-interest AP hardware", ignoreCase = true) ||
            detailLines.contains("Espressif", ignoreCase = true) ||
            detailLines.contains("Raspberry Pi", ignoreCase = true)
        ) {
            out += RemediationGuidance(
                controlRef = "CIS 1.1 / Asset Inventory",
                title = "Verify unauthorized dev-board / IoT AP hardware",
                action = "Confirm whether observed Espressif/ESP32 or Raspberry Pi access points are authorized lab/IoT equipment or rogue infrastructure.",
                severity = AuditSeverity.MEDIUM,
            )
        }

        if (text.contains("DIFF NEW:", ignoreCase = true) || (severity == AuditSeverity.HIGH && out.isEmpty())) {
            out += RemediationGuidance(
                controlRef = "CIS 12.1 / Site Change Control",
                title = "Review newly appeared wireless infrastructure",
                action = "Cross-check newly appeared AP BSSIDs against recent change tickets or physical site visitors.",
                severity = AuditSeverity.HIGH,
            )
        }
    }

    private fun evaluateBle(
        text: String,
        detailLines: String,
        severity: AuditSeverity,
        out: MutableList<RemediationGuidance>,
    ) {
        if (text.contains("BLE Spam Flood", ignoreCase = true)) {
            out += RemediationGuidance(
                controlRef = "RF DoS / BLE Spam Defense",
                title = "Active BLE advertisement flood detected",
                action = "Disable Bluetooth temporarily to prevent pop-up pairing spam/battery drain and inspect nearby space for an active Flipper Zero or ESP32 broadcaster.",
                severity = AuditSeverity.CRITICAL,
            )
        }
        if (text.contains("Flipper Zero", ignoreCase = true)) {
            out += RemediationGuidance(
                controlRef = "Physical & RF Site Hygiene",
                title = "RF multi-tool (Flipper Zero) detected in range",
                action = "Verify whether the device belongs to authorized engineering/security personnel on site; review sensitive NFC/RFID badge areas if unexpected.",
                severity = AuditSeverity.HIGH,
            )
        }
        if (text.contains("Persistent tracker", ignoreCase = true) || text.contains("FOLLOWING:", ignoreCase = true)) {
            out += RemediationGuidance(
                controlRef = "Physical Security / Anti-Tracking",
                title = "Investigate persistent BLE tracker across snapshots",
                action = "A BLE tracker persisted across the baseline interval. Use handset sound/proximity checks to verify whether it belongs to staff or is an unauthorized tag.",
                severity = AuditSeverity.HIGH,
            )
        } else if (hasPositiveCount(text, "tracker") ||
            detailLines.contains("AirTag", ignoreCase = true) ||
            detailLines.contains("SmartTag", ignoreCase = true) ||
            detailLines.contains("Tile Tracker", ignoreCase = true) ||
            detailLines.contains("Find My Tracker", ignoreCase = true)
        ) {
            out += RemediationGuidance(
                controlRef = "Physical & RF Site Hygiene",
                title = "BLE tracking tag observed nearby",
                action = "Confirm tracker presence is benign (personal keys/luggage) or lock a site baseline and re-sweep after moving rooms to test persistence.",
                severity = AuditSeverity.MEDIUM,
            )
        }
        if (hasPositiveCount(text, "ESP32/IoT") ||
            detailLines.contains("Espressif", ignoreCase = true) ||
            detailLines.contains("ESP32", ignoreCase = true)
        ) {
            out += RemediationGuidance(
                controlRef = "CIS 1.1 / Asset Inventory",
                title = "Audit nearby Espressif / ESP32 BLE devices",
                action = "Validate that nearby ESP32/IoT modules are inventoried building sensors or approved hardware and not unmanaged shadow IoT.",
                severity = AuditSeverity.MEDIUM,
            )
        }
        if (severity == AuditSeverity.LOW && out.isEmpty()) {
            out += RemediationGuidance(
                controlRef = "CIS 1.1 / Asset Inventory",
                title = "Review connectable BLE peripherals",
                action = "Ensure corporate conference-room displays, printers, and IoT sensors disable unnecessary BLE pairing/advertising.",
                severity = AuditSeverity.LOW,
            )
        }
    }

    private fun evaluateSubnet(
        text: String,
        severity: AuditSeverity,
        out: MutableList<RemediationGuidance>,
    ) {
        if (adminPortRegex.containsMatchIn(text) || hasPositiveCount(text, "expose admin ports")) {
            out += RemediationGuidance(
                controlRef = "CIS 4.8 & 12.2 / Segmentation",
                title = "Restrict administrative & file-sharing ports on Wi-Fi VLAN",
                action = "Block client-to-client SMB (445), RDP (3389), and SSH (22) on general office/guest Wi-Fi subnets via AP client isolation and firewall ACLs.",
                severity = AuditSeverity.MEDIUM,
            )
        }
        if (text.contains("NEW HOSTS", ignoreCase = true) || hasPositiveCount(text, "new host(s)")) {
            out += RemediationGuidance(
                controlRef = "CIS 1.2 / Unauthorized Assets",
                title = "Verify newly joined subnet hosts",
                action = "Match newly observed IP addresses against DHCP leases and NAC/asset inventory to rule out unauthorized endpoints.",
                severity = if (severity == AuditSeverity.HIGH) AuditSeverity.HIGH else AuditSeverity.MEDIUM,
            )
        }
        if (out.isEmpty() && severity != AuditSeverity.INFO) {
            out += RemediationGuidance(
                controlRef = "CIS 12.2 / Network Segmentation",
                title = "Review local Wi-Fi client isolation",
                action = "Verify whether peer hosts on the wireless subnet need direct Layer-2/Layer-3 reachability from mobile endpoints.",
                severity = AuditSeverity.LOW,
            )
        }
    }

    private fun evaluateCellular(
        text: String,
        severity: AuditSeverity,
        out: MutableList<RemediationGuidance>,
    ) {
        if (text.contains("Legacy 2G/3G", ignoreCase = true) || text.contains("Legacy 2G", ignoreCase = true)) {
            out += RemediationGuidance(
                controlRef = "Mobile Endpoint RF Hygiene",
                title = "Disable 2G fallback on corporate handsets",
                action = "Enable 'Allow 2G' = Off in Android SIM security settings (Android 12+) and enforce always-on VPN for sensitive work traffic.",
                severity = AuditSeverity.HIGH,
            )
        }
        if (text.contains("PLMN mismatch", ignoreCase = true) || text.contains("Emergency-only", ignoreCase = true)) {
            out += RemediationGuidance(
                controlRef = "Mobile Endpoint RF Hygiene",
                title = "Investigate unexpected cellular registration posture",
                action = "Verify carrier roaming agreements for this location, toggle Airplane Mode to force clean re-registration, and avoid unencrypted voice/SMS.",
                severity = AuditSeverity.HIGH,
            )
        }
        if (out.isEmpty() && severity == AuditSeverity.MEDIUM) {
            out += RemediationGuidance(
                controlRef = "Mobile Endpoint RF Hygiene",
                title = "Review cellular advisories",
                action = "Verify automatic network selection is enabled and re-run Cell Guard in an area with stable outdoor reception to confirm baseline.",
                severity = AuditSeverity.MEDIUM,
            )
        }
    }

    private fun evaluateActiveGuard(
        text: String,
        severity: AuditSeverity,
        out: MutableList<RemediationGuidance>,
    ) {
        if (text.contains("Evil Twin", ignoreCase = true) || text.contains("Open / WEP", ignoreCase = true) || text.contains("Captive Portal", ignoreCase = true)) {
            out += RemediationGuidance(
                controlRef = "CIS 12.6 / Active Wi-Fi Defense",
                title = "Disconnect from untrusted or downgraded Wi-Fi",
                action = "Forget the suspicious SSID immediately, switch to cellular + VPN, and verify AP BSSID authenticity before reconnecting.",
                severity = severity,
            )
        }
        if (text.contains("2G Downgrade", ignoreCase = true) || text.contains("PLMN mismatch", ignoreCase = true)) {
            out += RemediationGuidance(
                controlRef = "Mobile Endpoint RF Hygiene",
                title = "Mitigate cellular radio downgrade",
                action = "Disable 'Allow 2G' in Android SIM settings, toggle Airplane Mode briefly to re-register on 4G/5G, and keep voice/data on end-to-end encrypted apps.",
                severity = AuditSeverity.HIGH,
            )
        }
    }
}
