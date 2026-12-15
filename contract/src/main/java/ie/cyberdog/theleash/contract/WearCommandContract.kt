package ie.cyberdog.theleash.contract

object WearCommandContract {
    const val PROTOCOL_VERSION = "v2"
    const val COMMAND_PATH = "/theleash/command"
    const val ACK_PATH = "/theleash/ack"
    const val ALERT_PATH = "/theleash/alert"
    const val ACK_SEPARATOR = "\n"
    private const val HIGHLIGHT_SEPARATOR = "\u001F"

    const val CAPABILITY_HANDSET = "cyberdog_leash_handset"
    const val CAPABILITY_WATCH = "cyberdog_leash_watch"

    fun encodeAck(
        action: AuditAction,
        headline: String,
        detail: String,
        severity: AuditSeverity = AuditSeverity.INFO,
        highlights: List<String> = emptyList(),
    ): ByteArray {
        val encodedHighlights = highlights
            .map(::sanitizeField)
            .filter { it.isNotBlank() }
            .take(5)
            .joinToString(HIGHLIGHT_SEPARATOR)

        return listOf(
            action.wireValue,
            sanitizeField(headline),
            sanitizeField(detail),
            severity.wireValue,
            PROTOCOL_VERSION,
            encodedHighlights,
        ).joinToString(ACK_SEPARATOR).toByteArray(Charsets.UTF_8)
    }

    fun decodeAck(payload: ByteArray): WearCommandAck? {
        val raw = String(payload, Charsets.UTF_8)
        if (raw.isBlank()) return null

        val parts = raw.split(ACK_SEPARATOR, limit = 6)
        val action = AuditAction.fromWireValue(parts.getOrNull(0).orEmpty()) ?: return null
        val headline = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "Handset acknowledged command."
        val detail = parts.getOrNull(2).orEmpty()
        val severity = AuditSeverity.fromWireValue(parts.getOrNull(3).orEmpty()) ?: AuditSeverity.INFO
        val version = parts.getOrNull(4)?.takeIf { it.isNotBlank() } ?: "legacy"
        val highlights = parts.getOrNull(5)
            ?.split(HIGHLIGHT_SEPARATOR)
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            ?: emptyList()

        return WearCommandAck(action, headline, detail, severity, version, highlights)
    }

    private fun sanitizeField(value: String): String =
        value.replace('\r', ' ').replace('\n', ' ').replace(HIGHLIGHT_SEPARATOR, " ").trim()
}

enum class AuditSeverity(val wireValue: String, val label: String) {
    INFO("info", "Clean"),
    LOW("low", "Low"),
    MEDIUM("medium", "Warn"),
    HIGH("high", "High"),
    CRITICAL("critical", "Critical");

    companion object {
        fun fromWireValue(value: String): AuditSeverity? =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) }
    }
}

enum class AuditPermissionGroup {
    WIFI,
    BLUETOOTH,
    CELLULAR,
}

enum class AuditAction(
    val wireValue: String,
    val title: String,
    val requiresActiveScopeConfirmation: Boolean = false,
) {
    WIFI_DEEP_SCAN("wifi_deep_scan", "Wi-Fi Audit"),
    BT_RECON("bt_recon", "BLE Sweep"),
    DEVICE_CENSUS("device_census", "Subnet Census", requiresActiveScopeConfirmation = true),
    CELL_TOWER_AUDIT("cell_tower_audit", "Cell Guard"),
    BASELINE_SNAPSHOT("baseline_snapshot", "Lock Baseline"),
    ACTIVE_GUARD("active_guard", "Active Guard");

    companion object {
        fun fromWireValue(value: String): AuditAction? = entries.firstOrNull { it.wireValue == value }
    }
}

data class WearCommandAck(
    val action: AuditAction,
    val headline: String,
    val detail: String,
    val severity: AuditSeverity = AuditSeverity.INFO,
    val protocolVersion: String = WearCommandContract.PROTOCOL_VERSION,
    val highlights: List<String> = emptyList(),
)

data class WearCommandReceipt(
    val action: AuditAction,
    val sourceNodeId: String,
    val receivedAtMillis: Long,
    val statusHeadline: String,
    val statusDetail: String,
    val evidenceLines: List<String> = emptyList(),
    val watchHighlights: List<String> = emptyList(),
    val requiredPermissionGroup: AuditPermissionGroup? = null,
    val severity: AuditSeverity = AuditSeverity.INFO,
    val requiresAuthorization: Boolean = false,
) {
    companion object {
        fun error(
            action: AuditAction,
            sourceNodeId: String,
            receivedAtMillis: Long,
            headline: String,
            detail: String,
            severity: AuditSeverity = AuditSeverity.LOW,
        ) = WearCommandReceipt(
            action = action,
            sourceNodeId = sourceNodeId,
            receivedAtMillis = receivedAtMillis,
            statusHeadline = headline,
            statusDetail = detail,
            severity = severity,
        )
    }
}
