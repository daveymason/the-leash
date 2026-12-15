package ie.cyberdog.theleash.wear

import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditPermissionGroup
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.contract.BleFingerprint
import ie.cyberdog.theleash.contract.BleSpamSample
import ie.cyberdog.theleash.contract.DeviceCategory
import ie.cyberdog.theleash.contract.DeviceFingerprinter
import ie.cyberdog.theleash.contract.WearCommandReceipt
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object BluetoothAuditCollector {
    private const val SCAN_WINDOW_MS = 5_000L
    private const val MIN_SCAN_INTERVAL_MS = 6_500L

    private val scanInFlight = AtomicBoolean(false)
    private val lastScanStartedElapsedMs = AtomicLong(0L)

    fun collect(
        context: Context,
        sourceNodeId: String,
        publish: (WearCommandReceipt) -> Unit,
    ) {
        val receivedAtMillis = System.currentTimeMillis()

        if (!PhonePermissionGate.hasRequiredPermissions(context, AuditPermissionGroup.BLUETOOTH)) {
            publish(
                WearCommandReceipt(
                    action = AuditAction.BT_RECON,
                    sourceNodeId = sourceNodeId,
                    receivedAtMillis = receivedAtMillis,
                    statusHeadline = "Bluetooth access required",
                    statusDetail = "Grant Bluetooth scan access to fingerprint nearby BLE trackers and RF hardware.",
                    watchHighlights = listOf("Grant Bluetooth scan on phone"),
                    requiredPermissionGroup = AuditPermissionGroup.BLUETOOTH,
                    severity = AuditSeverity.LOW,
                ),
            )
            return
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        val lastStarted = lastScanStartedElapsedMs.get()
        if (lastStarted > 0L && nowElapsed - lastStarted < MIN_SCAN_INTERVAL_MS && !scanInFlight.get()) {
            publish(
                WearCommandReceipt(
                    action = AuditAction.BT_RECON,
                    sourceNodeId = sourceNodeId,
                    receivedAtMillis = receivedAtMillis,
                    statusHeadline = "BLE cooldown active",
                    statusDetail = "Wait a few seconds between BLE sweeps to avoid Android scanner throttling.",
                    severity = AuditSeverity.INFO,
                ),
            )
            return
        }

        if (!scanInFlight.compareAndSet(false, true)) {
            publish(
                WearCommandReceipt(
                    action = AuditAction.BT_RECON,
                    sourceNodeId = sourceNodeId,
                    receivedAtMillis = receivedAtMillis,
                    statusHeadline = "BLE Sweep already running",
                    statusDetail = "A Bluetooth LE sweep is already active on the handset.",
                    severity = AuditSeverity.INFO,
                ),
            )
            return
        }

        val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
        val adapter = bluetoothManager?.adapter
        if (adapter == null) {
            scanInFlight.set(false)
            publish(WearCommandReceipt.error(AuditAction.BT_RECON, sourceNodeId, receivedAtMillis, "Bluetooth unavailable", "This handset does not expose a Bluetooth adapter."))
            return
        }

        if (!adapter.isEnabled) {
            scanInFlight.set(false)
            publish(WearCommandReceipt.error(AuditAction.BT_RECON, sourceNodeId, receivedAtMillis, "Bluetooth is disabled", "Enable Bluetooth on the handset, then trigger BLE Sweep again."))
            return
        }

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            scanInFlight.set(false)
            publish(WearCommandReceipt.error(AuditAction.BT_RECON, sourceNodeId, receivedAtMillis, "Scanner unavailable", "The handset could not start a Bluetooth LE scan."))
            return
        }

        lastScanStartedElapsedMs.set(nowElapsed)
        publish(
            WearCommandReceipt(
                action = AuditAction.BT_RECON,
                sourceNodeId = sourceNodeId,
                receivedAtMillis = receivedAtMillis,
                statusHeadline = "BLE Sweep running",
                statusDetail = "Fingerprinting nearby BLE broadcasts for 5 seconds.",
                evidenceLines = listOf("Bluetooth adapter: Enabled", "Scan window: 5 seconds · Threat & tracker signatures active"),
                severity = AuditSeverity.INFO,
            ),
        )

        val handler = Handler(Looper.getMainLooper())
        val observedDevices = ConcurrentHashMap<String, BleObservation>()
        val completed = AtomicBoolean(false)

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                recordResult(observedDevices, result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { result ->
                    recordResult(observedDevices, result)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                if (!completed.compareAndSet(false, true)) return
                handler.removeCallbacksAndMessages(null)
                scanInFlight.set(false)
                publish(
                    WearCommandReceipt.error(
                        action = AuditAction.BT_RECON,
                        sourceNodeId = sourceNodeId,
                        receivedAtMillis = System.currentTimeMillis(),
                        headline = "BLE Sweep failed",
                        detail = "Android BLE scanner error code $errorCode.",
                    ),
                )
            }
        }

        fun stopAndPublishResults() {
            if (!completed.compareAndSet(false, true)) return
            try {
                scanner.stopScan(callback)
            } catch (_: SecurityException) {
                // Permission may have been revoked mid-scan.
            } catch (_: IllegalStateException) {
                // Adapter may have been toggled off mid-scan.
            } finally {
                scanInFlight.set(false)
            }

            val completedAtMillis = System.currentTimeMillis()
            val sortedResults = observedDevices.values.sortedWith(
                compareByDescending<BleObservation> { it.fingerprint.severity.ordinal }
                    .thenByDescending { it.rssi },
            )

            // Baseline & Diff evaluation
            val baselineRecords = sortedResults.associate { obs ->
                obs.fingerprint.stableKey to BaselineBleRecord(
                    stableKey = obs.fingerprint.stableKey,
                    displayLabel = obs.fingerprint.displayLabel,
                    isTracker = obs.fingerprint.isTracker,
                    severity = obs.fingerprint.severity,
                )
            }
            val activeBaseline = SiteSnapshotStore.currentBaseline()
            val bleDiff = activeBaseline?.let { SiteSnapshotStore.diffBle(it, baselineRecords, completedAtMillis) }
            SiteSnapshotStore.recordBle(baselineRecords)

            val rfTools = sortedResults.filter { it.fingerprint.category == DeviceCategory.RF_TOOL }
            val trackers = sortedResults.filter { it.fingerprint.isTracker }
            val iotBoards = sortedResults.filter { it.fingerprint.category == DeviceCategory.IOT_DEV_BOARD }
            val connectableCount = sortedResults.count { it.isConnectable }
            val hasPersistentTracker = bleDiff?.persistentTrackers?.isNotEmpty() == true
            val spamAssessment = DeviceFingerprinter.detectBleSpamFlood(
                sortedResults.map { BleSpamSample(it.address, it.companyId, it.serviceUuids16, it.rssi) },
            )

            val severity = when {
                spamAssessment.isFloodDetected -> AuditSeverity.CRITICAL
                rfTools.isNotEmpty() || hasPersistentTracker -> AuditSeverity.HIGH
                trackers.isNotEmpty() || iotBoards.isNotEmpty() || (bleDiff?.newHighSignal?.isNotEmpty() == true) -> AuditSeverity.MEDIUM
                connectableCount > 0 -> AuditSeverity.LOW
                else -> AuditSeverity.INFO
            }

            val watchHighlights = mutableListOf<String>()
            if (spamAssessment.isFloodDetected) {
                watchHighlights += "ATTACK: BLE Spam (${spamAssessment.burstCount} beacons)"
            }
            if (hasPersistentTracker) {
                val tracker = bleDiff!!.persistentTrackers.first()
                watchHighlights += "FOLLOWING: ${tracker.displayLabel}"
            }
            rfTools.take(2).forEach { obs ->
                watchHighlights += "RF TOOL: ${obs.fingerprint.displayLabel} (${obs.rssi} dBm)"
            }
            trackers.take(2).forEach { obs ->
                if (watchHighlights.size < 4) {
                    watchHighlights += "${obs.fingerprint.displayLabel} (${obs.rssi} dBm)"
                }
            }
            iotBoards.take(2).forEach { obs ->
                if (watchHighlights.size < 4) {
                    watchHighlights += "${obs.fingerprint.displayLabel} (${obs.rssi} dBm)"
                }
            }
            if (watchHighlights.isEmpty()) {
                sortedResults.take(3).forEach { obs ->
                    watchHighlights += "${obs.fingerprint.displayLabel} (${obs.rssi} dBm)"
                }
            }

            val evidenceLines = buildList {
                if (spamAssessment.isFloodDetected) {
                    add("ALERT — ${spamAssessment.summary}")
                }
                add("Observed BLE devices: ${sortedResults.size} ($connectableCount connectable)")
                add("High-signal hits: ${rfTools.size} RF tool · ${trackers.size} tracker · ${iotBoards.size} ESP32/IoT")
                if (bleDiff != null) {
                    if (bleDiff.persistentTrackers.isNotEmpty()) {
                        add("ALERT — Persistent tracker across baseline: ${bleDiff.persistentTrackers.joinToString(", ") { it.displayLabel }}")
                    }
                    add("Baseline diff: +${bleDiff.totalNewDevices} new BLE (${bleDiff.newHighSignal.size} high-signal)")
                }
                sortedResults.take(8).forEachIndexed { index, obs ->
                    val fp = obs.fingerprint
                    val categoryTag = if (fp.category != DeviceCategory.UNKNOWN) " [${fp.category.label}]" else ""
                    val connTag = if (obs.isConnectable) "conn" else "beacon"
                    val randTag = if (fp.isRandomizedMac) " · randMAC" else ""
                    add("${index + 1}. ${fp.displayLabel}$categoryTag | ${obs.rssi} dBm ($connTag$randTag)")
                }
                if (sortedResults.size > 8) {
                    add("+${sortedResults.size - 8} more BLE devices")
                }
            }

            val headline = when {
                spamAssessment.isFloodDetected -> "BLE Spam Flood detected"
                rfTools.isNotEmpty() -> "${rfTools.first().fingerprint.displayLabel} detected"
                hasPersistentTracker -> "Persistent tracker detected"
                trackers.isNotEmpty() -> "${trackers.size} BLE tracker(s) nearby"
                iotBoards.isNotEmpty() -> "${iotBoards.size} ESP32/IoT device(s) nearby"
                else -> "${sortedResults.size} BLE devices clean"
            }

            val detail = if (sortedResults.isEmpty()) {
                "No nearby BLE broadcasts were observed during the scan window."
            } else {
                "Top ${sortedResults.first().rssi} dBm · ${rfTools.size} RF · ${trackers.size} trackers · ${sortedResults.size} total."
            }

            publish(
                WearCommandReceipt(
                    action = AuditAction.BT_RECON,
                    sourceNodeId = sourceNodeId,
                    receivedAtMillis = completedAtMillis,
                    statusHeadline = headline,
                    statusDetail = detail,
                    evidenceLines = evidenceLines,
                    watchHighlights = watchHighlights.take(4),
                    severity = severity,
                ),
            )
        }

        try {
            scanner.startScan(
                null,
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                callback,
            )
            handler.postDelayed({ stopAndPublishResults() }, SCAN_WINDOW_MS)
        } catch (_: SecurityException) {
            completed.set(true)
            scanInFlight.set(false)
            publish(
                WearCommandReceipt(
                    action = AuditAction.BT_RECON,
                    sourceNodeId = sourceNodeId,
                    receivedAtMillis = System.currentTimeMillis(),
                    statusHeadline = "Bluetooth access revoked",
                    statusDetail = "Grant Bluetooth scan permission on the handset and retry.",
                    requiredPermissionGroup = AuditPermissionGroup.BLUETOOTH,
                    severity = AuditSeverity.LOW,
                ),
            )
        } catch (_: IllegalStateException) {
            completed.set(true)
            scanInFlight.set(false)
            publish(WearCommandReceipt.error(AuditAction.BT_RECON, sourceNodeId, System.currentTimeMillis(), "Bluetooth disabled", "Bluetooth adapter became unavailable while starting BLE Sweep."))
        }
    }

    private fun recordResult(
        observedDevices: ConcurrentHashMap<String, BleObservation>,
        result: ScanResult,
    ) {
        val address = result.device.address ?: "unknown-${observedDevices.size}"
        val rawName = try {
            result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
                ?: result.device.name?.takeIf { it.isNotBlank() }
        } catch (_: SecurityException) {
            result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
        }

        val msd = result.scanRecord?.manufacturerSpecificData
        val companyId = if (msd != null && msd.size() > 0) msd.keyAt(0) else null
        val msdBytes = if (msd != null && msd.size() > 0) msd.valueAt(0) else null
        val uuids16 = extract16BitServiceUuids(result.scanRecord?.serviceUuids)

        val fingerprint = DeviceFingerprinter.fingerprintBle(
            name = rawName,
            mac = address,
            companyId = companyId,
            manufacturerData = msdBytes,
            serviceUuids16 = uuids16,
            isConnectable = result.isConnectable,
        )

        observedDevices[address] = BleObservation(
            address = address,
            rssi = result.rssi,
            isConnectable = result.isConnectable,
            companyId = companyId,
            serviceUuids16 = uuids16,
            fingerprint = fingerprint,
        )
    }

    private fun extract16BitServiceUuids(parcelUuids: List<ParcelUuid>?): List<Int> {
        if (parcelUuids.isNullOrEmpty()) return emptyList()
        return parcelUuids.mapNotNull { parcelUuid ->
            val msb = parcelUuid.uuid.mostSignificantBits
            // Standard Bluetooth Base UUID: 0000XXXX-0000-1000-8000-00805F9B34FB
            val baseMask = 0xFFFF_0000_FFFF_FFFFuL.toLong()
            if ((msb and baseMask) == 0x0000_0000_0000_1000L) {
                ((msb ushr 32) and 0xFFFFL).toInt()
            } else {
                null
            }
        }
    }

    internal fun resolveCompanyId(companyId: Int): String = DeviceFingerprinter.resolveCompanyId(companyId)

    private data class BleObservation(
        val address: String,
        val rssi: Int,
        val isConnectable: Boolean,
        val companyId: Int?,
        val serviceUuids16: List<Int>,
        val fingerprint: BleFingerprint,
    )
}
