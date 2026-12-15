package ie.cyberdog.theleash.contract

enum class DeviceCategory(val label: String) {
    RF_TOOL("RF Tool"),
    TRACKER("Tracker"),
    IOT_DEV_BOARD("IoT / Dev Board"),
    ENTERPRISE_AP("Enterprise AP"),
    IP_CAMERA("IP Camera"),
    NETWORK_INFRA("Network Infra"),
    BLE_IOT("BLE IoT"),
    CONSUMER("Consumer"),
    UNKNOWN("Unknown"),
}

data class OuiMatch(
    val vendor: String,
    val category: DeviceCategory,
    val isHighInterest: Boolean = false,
)

data class BleFingerprint(
    val displayLabel: String,
    val vendor: String?,
    val category: DeviceCategory,
    val severity: AuditSeverity,
    val isTracker: Boolean,
    val isRandomizedMac: Boolean,
    val stableKey: String,
)

data class BleSpamSample(
    val mac: String,
    val companyId: Int?,
    val serviceUuids16: List<Int>,
    val rssi: Int,
)

data class BleSpamAssessment(
    val isFloodDetected: Boolean,
    val burstCount: Int,
    val summary: String,
)

object DeviceFingerprinter {
    private const val DUMMY_BSSID = "02:00:00:00:00:00"
    private val flipperServiceUuids = setOf(0x3081, 0x3082, 0x3083)
    private val bleIotCompanyIds = setOf(0x0059, 0x00D2, 0x000D)
    private val bleSpamCompanyIds = setOf(0x004C, 0x0006, 0x00E0) // Apple Continuity, MS Swift Pair, Google Fast Pair
    private const val BLE_SPAM_THRESHOLD = 15
    private const val BLE_SPAM_MIN_RSSI = -70

    private val companyIdentifiers = mapOf(
        0x004C to "Apple", 0x0006 to "Microsoft", 0x00E0 to "Google", 0x0075 to "Samsung",
        0x02E5 to "Espressif (ESP32)", 0x0059 to "Nordic Semi", 0x067C to "Tile", 0x0171 to "Amazon",
        0x012D to "Sony", 0x0087 to "Garmin", 0x009E to "Bose", 0x038F to "Xiaomi",
        0x027D to "Huawei", 0x01AB to "Meta", 0x00D2 to "Dialog Semi", 0x000D to "Texas Instruments",
        0x000F to "Broadcom", 0x0157 to "Huami/Amazfit",
    )

    // Curated, lightweight high-signal IEEE OUI map (uppercase XX:XX:XX -> OuiMatch)
    private val curatedOuis: Map<String, OuiMatch> = buildMap {
        fun register(vendor: String, category: DeviceCategory, highInterest: Boolean, prefixes: String) {
            val match = OuiMatch(vendor, category, highInterest)
            prefixes.split(' ').forEach { if (it.isNotEmpty()) put(it, match) }
        }

        // High-interest IoT / dev boards / RF audit hardware
        register("Espressif (ESP32)", DeviceCategory.IOT_DEV_BOARD, true,
            "24:0A:C4 24:6F:28 24:62:AB 30:AE:A4 3C:61:05 3C:71:BF 40:F5:20 48:3F:DA 5C:CF:7F 60:01:94 7C:9E:BD 80:7D:3A 84:CC:A8 84:F3:EB 94:B9:7E A4:CF:12 AC:67:B2 B4:E6:2D BC:DD:C2 C4:4F:33 CC:50:E3 D8:BF:C0 DC:4F:22 EC:FA:BC F4:CF:A2")
        register("Raspberry Pi", DeviceCategory.IOT_DEV_BOARD, true,
            "B8:27:EB DC:A6:32 E4:5F:01 28:CD:C1 D8:3A:DD 2C:CF:67")
        register("Alfa / Realtek Audit Adapter", DeviceCategory.RF_TOOL, true, "00:C0:CA")

        // Enterprise wireless & network infrastructure
        register("Ubiquiti / UniFi", DeviceCategory.ENTERPRISE_AP, false,
            "00:15:6D 00:27:22 04:18:D6 18:E8:29 24:5A:4C 24:A4:3C 44:D9:E7 68:72:51 74:83:C2 78:8A:20 80:2A:A8 B4:FB:E4 DC:9F:DB E0:63:DA F0:9F:C2 FC:EC:DA")
        register("Cisco / Meraki", DeviceCategory.ENTERPRISE_AP, false,
            "00:18:0A 0C:8D:DB 34:56:FE 88:15:44 AC:17:C8 E0:55:3D 00:1B:D5 00:24:C4 68:BC:0C 70:CA:9B C4:71:FE")
        register("Aruba / HPE", DeviceCategory.ENTERPRISE_AP, false,
            "00:0B:86 00:1A:1E 04:BD:88 18:64:72 24:DE:C6 40:E3:D6 6C:F3:7F 9C:1C:12 D8:C7:C8")
        register("Ruckus Wireless", DeviceCategory.ENTERPRISE_AP, false,
            "00:13:92 24:C9:A1 58:93:96 74:91:1A C4:10:8A EC:58:EA")
        register("Juniper / Mist", DeviceCategory.ENTERPRISE_AP, false, "5C:5B:35 D4:20:B0 2C:6B:F5 00:05:85")
        register("MikroTik", DeviceCategory.NETWORK_INFRA, false,
            "00:0C:42 18:FD:74 2C:C8:1B 48:8F:5A 4C:5E:0C 64:D1:54 74:4D:28 B8:69:F4 CC:2D:E0 D4:CA:6D E4:8D:8C")
        register("Fortinet", DeviceCategory.NETWORK_INFRA, false, "00:09:0F 08:5B:0E 70:4C:A5 90:6C:AC E8:ED:F3")

        // IP cameras & physical security
        register("Hikvision Camera", DeviceCategory.IP_CAMERA, true,
            "28:57:BE 44:19:B6 4C:BD:8F 54:C4:15 8C:E7:48 A4:14:37 BC:AD:28 C0:56:E3 C4:2F:90 D4:E8:53")
        register("Dahua Camera", DeviceCategory.IP_CAMERA, true, "3C:EF:8C 4C:11:BF 90:02:A9 A0:BD:1D BC:32:5F E0:50:8B")
        register("Axis Camera", DeviceCategory.IP_CAMERA, false, "00:40:8C AC:CC:8E B8:A4:4F")

        // SMB / SOHO / consumer
        register("TP-Link", DeviceCategory.NETWORK_INFRA, false,
            "14:CC:20 18:D6:C7 50:C7:BF 60:E3:27 98:DA:C4 B0:BE:76 C0:25:E9 D8:0D:17 EC:08:6B F4:F2:6D")
        register("Netgear", DeviceCategory.NETWORK_INFRA, false,
            "00:1E:2A 20:4E:7F 28:C6:8E 44:94:FC 84:1B:5E A0:21:B7 C0:3F:0E E0:46:9A")
        register("Asus", DeviceCategory.NETWORK_INFRA, false,
            "04:92:26 10:BF:48 2C:56:DC 38:D5:47 50:46:5D 60:45:CB AC:9E:17 F4:6D:04")
        register("Synology NAS", DeviceCategory.NETWORK_INFRA, false, "00:11:32 90:09:D0")
        register("Sonos", DeviceCategory.CONSUMER, false, "00:0E:58 34:7E:5C 5C:AA:FD 78:28:CA 94:9F:3E B8:E9:37")
        register("Apple", DeviceCategory.CONSUMER, false,
            "00:1C:B3 18:E7:F4 28:CF:DA 3C:07:54 60:F8:1D 70:56:81 A4:5E:60 AC:BC:32 BC:52:B7 D0:03:4B F0:18:98")
        register("Samsung", DeviceCategory.CONSUMER, false,
            "00:16:32 18:3A:2D 34:23:BA 50:01:BB 78:47:1D 8C:71:F8 A0:82:1F CC:07:AB E4:40:E2")
        register("Google", DeviceCategory.CONSUMER, false, "3C:5A:B4 54:60:09 94:EB:2C D8:6C:63 F4:F5:D8 F8:8F:CA")
    }

    fun isRandomizedMac(mac: String?): Boolean {
        val normalized = normalizeMac(mac) ?: return false
        if (normalized == DUMMY_BSSID) return false
        val firstOctet = normalized.substring(0, 2).toIntOrNull(16) ?: return false
        return (firstOctet and 0x02) != 0 && (firstOctet and 0x01) == 0
    }

    fun lookupOuiVendor(mac: String?): OuiMatch? {
        val normalized = normalizeMac(mac) ?: return null
        return if (normalized == DUMMY_BSSID) null else curatedOuis[normalized.substring(0, 8)]
    }

    fun describeMacVendor(mac: String?): String? =
        lookupOuiVendor(mac)?.vendor ?: if (isRandomizedMac(mac)) "Randomized MAC" else null

    fun resolveCompanyId(companyId: Int): String =
        companyIdentifiers[companyId] ?: "Vendor 0x${companyId.toString(16).uppercase().padStart(4, '0')}"

    fun fingerprintBle(
        name: String?,
        mac: String?,
        companyId: Int?,
        manufacturerData: ByteArray?,
        serviceUuids16: List<Int>,
        isConnectable: Boolean,
    ): BleFingerprint {
        val cleanName = name?.trim().orEmpty()
        val randomized = isRandomizedMac(mac)
        val ouiMatch = lookupOuiVendor(mac)
        val companyVendor = companyId?.let(::resolveCompanyId)
        val normalizedMac = normalizeMac(mac) ?: "UNKNOWN"

        if (serviceUuids16.any { it in flipperServiceUuids } || cleanName.startsWith("Flipper ", true) || cleanName.equals("Flipper", true)) {
            val label = if (cleanName.isNotBlank()) "Flipper Zero ($cleanName)" else "Flipper Zero"
            return BleFingerprint(label, "Flipper Devices", DeviceCategory.RF_TOOL, AuditSeverity.HIGH, false, randomized, "flipper:${cleanName.lowercase().ifBlank { normalizedMac }}")
        }

        val firstMsdByte = manufacturerData?.firstOrNull()?.toInt()?.and(0xFF)
        if (companyId == 0x004C && firstMsdByte == 0x12) {
            val suffix = manufacturerData.drop(1).take(3).joinToString("") { "%02X".format(it.toInt() and 0xFF) }
            return BleFingerprint("Apple AirTag / Find My", "Apple", DeviceCategory.TRACKER, AuditSeverity.MEDIUM, true, randomized, "airtag:${suffix.ifBlank { normalizedMac }}")
        }

        val trackerMatch = when {
            0xFD5A in serviceUuids16 -> Triple("Samsung SmartTag", "Samsung", "smarttag:$normalizedMac")
            0xFEED in serviceUuids16 || companyId == 0x067C -> Triple("Tile Tracker", "Tile", "tile:$normalizedMac")
            0xFE2C in serviceUuids16 -> Triple("Google Find My Tracker", "Google", "gfindmy:$normalizedMac")
            else -> null
        }
        if (trackerMatch != null) {
            return BleFingerprint(trackerMatch.first, trackerMatch.second, DeviceCategory.TRACKER, AuditSeverity.MEDIUM, true, randomized, trackerMatch.third)
        }

        val isEspressif = companyId == 0x02E5 ||
            ouiMatch?.vendor?.contains("Espressif", true) == true ||
            cleanName.contains("ESP32", true) ||
            cleanName.contains("Marauder", true)
        if (isEspressif) {
            val label = if (cleanName.isNotBlank()) "Espressif ESP32 ($cleanName)" else "Espressif (ESP32)"
            return BleFingerprint(label, "Espressif (ESP32)", DeviceCategory.IOT_DEV_BOARD, AuditSeverity.MEDIUM, false, randomized, "esp32:${cleanName.lowercase().ifBlank { normalizedMac }}")
        }

        val resolvedVendor = companyVendor ?: ouiMatch?.vendor ?: if (randomized) "Randomized MAC" else null
        val category = when {
            companyId in bleIotCompanyIds -> DeviceCategory.BLE_IOT
            ouiMatch != null -> ouiMatch.category
            companyVendor != null -> DeviceCategory.CONSUMER
            else -> DeviceCategory.UNKNOWN
        }
        val displayName = when {
            cleanName.isNotBlank() && resolvedVendor != null -> "$cleanName [$resolvedVendor]"
            cleanName.isNotBlank() -> cleanName
            resolvedVendor != null -> resolvedVendor
            else -> "Unnamed BLE device"
        }
        val stableKey = when {
            cleanName.isNotBlank() -> "ble:name:${cleanName.lowercase()}"
            !randomized -> "ble:mac:$normalizedMac"
            companyId != null -> "ble:cid:$companyId:$normalizedMac"
            else -> "ble:mac:$normalizedMac"
        }
        val severity = if (isConnectable && cleanName.isBlank()) AuditSeverity.LOW else AuditSeverity.INFO
        return BleFingerprint(displayName, resolvedVendor, category, severity, false, randomized, stableKey)
    }

    fun detectBleSpamFlood(samples: List<BleSpamSample>): BleSpamAssessment {
        val spamMacs = samples.filter { sample ->
            val closeRange = sample.rssi >= BLE_SPAM_MIN_RSSI
            val randomized = isRandomizedMac(sample.mac)
            val spamSignature = sample.companyId in bleSpamCompanyIds || 0xFE2C in sample.serviceUuids16
            closeRange && randomized && spamSignature
        }.map { it.mac.uppercase() }.distinct()

        val detected = spamMacs.size >= BLE_SPAM_THRESHOLD
        val summary = if (detected) {
            "BLE Spam Flood: ${spamMacs.size} close-range spoofed Fast-Pair/Continuity beacons in 5s"
        } else {
            "No BLE advertisement flood detected (${spamMacs.size} close-range pairing beacons)"
        }
        return BleSpamAssessment(detected, spamMacs.size, summary)
    }

    private fun normalizeMac(mac: String?): String? {
        val cleaned = mac?.trim()?.uppercase() ?: return null
        return if (cleaned.length >= 8 && cleaned[2] == ':' && cleaned[5] == ':') cleaned else null
    }
}
