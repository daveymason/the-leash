package ie.cyberdog.theleash.wear

import ie.cyberdog.theleash.contract.AuditSeverity

data class BaselineApRecord(
    val bssid: String,
    val ssid: String,
    val isWeakSecurity: Boolean,
    val securityLabel: String,
)

data class BaselineBleRecord(
    val stableKey: String,
    val displayLabel: String,
    val isTracker: Boolean,
    val severity: AuditSeverity,
)

data class SiteBaseline(
    val lockedAtMillis: Long,
    val wifiAps: Map<String, BaselineApRecord> = emptyMap(),
    val bleDevices: Map<String, BaselineBleRecord> = emptyMap(),
    val subnetHosts: Set<String> = emptySet(),
)

data class WifiDiffResult(
    val newAps: List<BaselineApRecord>,
    val newSuspiciousAps: List<BaselineApRecord>,
    val disappearedCount: Int,
) {
    val hasChanges: Boolean get() = newAps.isNotEmpty() || disappearedCount > 0
}

data class BleDiffResult(
    val newHighSignal: List<BaselineBleRecord>,
    val persistentTrackers: List<BaselineBleRecord>,
    val totalNewDevices: Int,
)

data class SubnetDiffResult(
    val newHosts: List<String>,
    val disappearedHosts: List<String>,
)

object SiteSnapshotStore {
    internal const val PERSISTENT_TRACKER_MIN_AGE_MS = 90_000L

    private val lock = Any()
    private var latestWifi: Map<String, BaselineApRecord> = emptyMap()
    private var latestBle: Map<String, BaselineBleRecord> = emptyMap()
    private var latestSubnet: Set<String> = emptySet()
    private var activeBaseline: SiteBaseline? = null

    fun currentBaseline(): SiteBaseline? = synchronized(lock) { activeBaseline }

    fun recordWifi(aps: Map<String, BaselineApRecord>) {
        synchronized(lock) {
            latestWifi = aps
            val base = activeBaseline
            if (base != null && base.wifiAps.isEmpty() && aps.isNotEmpty()) {
                activeBaseline = base.copy(wifiAps = aps)
            }
        }
    }

    fun recordBle(devices: Map<String, BaselineBleRecord>) {
        synchronized(lock) {
            latestBle = devices
            val base = activeBaseline
            if (base != null && base.bleDevices.isEmpty() && devices.isNotEmpty()) {
                activeBaseline = base.copy(bleDevices = devices)
            }
        }
    }

    fun recordSubnet(hosts: Set<String>) {
        synchronized(lock) {
            latestSubnet = hosts
            val base = activeBaseline
            if (base != null && base.subnetHosts.isEmpty() && hosts.isNotEmpty()) {
                activeBaseline = base.copy(subnetHosts = hosts)
            }
        }
    }

    fun lockBaseline(nowMillis: Long = System.currentTimeMillis()): SiteBaseline {
        synchronized(lock) {
            val snapshot = SiteBaseline(
                lockedAtMillis = nowMillis,
                wifiAps = latestWifi,
                bleDevices = latestBle,
                subnetHosts = latestSubnet,
            )
            activeBaseline = snapshot
            return snapshot
        }
    }

    fun restoreBaseline(baseline: SiteBaseline) {
        synchronized(lock) {
            activeBaseline = baseline
        }
    }

    fun clearBaseline() {
        synchronized(lock) {
            activeBaseline = null
        }
    }

    fun resetAllForTests() {
        synchronized(lock) {
            latestWifi = emptyMap()
            latestBle = emptyMap()
            latestSubnet = emptySet()
            activeBaseline = null
        }
    }

    internal fun diffWifi(
        baseline: SiteBaseline,
        currentAps: Map<String, BaselineApRecord>,
    ): WifiDiffResult? {
        if (baseline.wifiAps.isEmpty()) return null
        val baselineSsids = baseline.wifiAps.values.map { it.ssid }.filter { it.isNotBlank() }.toSet()
        val newAps = currentAps.filterKeys { it !in baseline.wifiAps }.values.toList()
        val newSuspicious = newAps.filter { ap ->
            ap.isWeakSecurity || (ap.ssid.isNotBlank() && ap.ssid in baselineSsids)
        }
        val disappeared = baseline.wifiAps.keys.count { it !in currentAps }
        return WifiDiffResult(
            newAps = newAps,
            newSuspiciousAps = newSuspicious,
            disappearedCount = disappeared,
        )
    }

    internal fun diffBle(
        baseline: SiteBaseline,
        currentDevices: Map<String, BaselineBleRecord>,
        nowMillis: Long,
    ): BleDiffResult? {
        if (baseline.bleDevices.isEmpty()) return null
        val newEntries = currentDevices.filterKeys { it !in baseline.bleDevices }.values.toList()
        val newHighSignal = newEntries.filter {
            it.isTracker || it.severity == AuditSeverity.HIGH || it.severity == AuditSeverity.MEDIUM
        }
        val elapsedSinceBaseline = nowMillis - baseline.lockedAtMillis
        val persistentTrackers = if (elapsedSinceBaseline >= PERSISTENT_TRACKER_MIN_AGE_MS) {
            currentDevices.values.filter { record ->
                record.isTracker && record.stableKey in baseline.bleDevices
            }
        } else {
            emptyList()
        }

        return BleDiffResult(
            newHighSignal = newHighSignal,
            persistentTrackers = persistentTrackers,
            totalNewDevices = newEntries.size,
        )
    }

    internal fun diffSubnet(
        baseline: SiteBaseline,
        currentHosts: Set<String>,
    ): SubnetDiffResult? {
        if (baseline.subnetHosts.isEmpty()) return null
        val newHosts = currentHosts.filter { it !in baseline.subnetHosts }.sorted()
        val disappeared = baseline.subnetHosts.filter { it !in currentHosts }.sorted()
        return SubnetDiffResult(
            newHosts = newHosts,
            disappearedHosts = disappeared,
        )
    }
}
