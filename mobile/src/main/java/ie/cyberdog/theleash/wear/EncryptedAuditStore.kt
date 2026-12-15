package ie.cyberdog.theleash.wear

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.contract.RemediationGuidance
import ie.cyberdog.theleash.contract.SiteAuditRemediationEngine
import ie.cyberdog.theleash.contract.WearCommandReceipt
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class PersistedAuditRecord(
    val id: String,
    val engagementReference: String,
    val receipt: WearCommandReceipt,
    val remediations: List<RemediationGuidance>,
)

data class PersistedLedger(
    val records: List<PersistedAuditRecord> = emptyList(),
    val baseline: SiteBaseline? = null,
)

object EncryptedAuditStore {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "ie.cyberdog.theleash.audit_ledger.v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val LEDGER_FILENAME = "theleash_audit_ledger.enc"
    private const val MAX_STORED_RECORDS = 100

    private val lock = Any()

    fun load(context: Context): PersistedLedger = synchronized(lock) {
        val file = ledgerFile(context)
        if (!file.exists()) return PersistedLedger()

        return runCatching {
            val rawBytes = file.readBytes()
            val plaintext = decrypt(rawBytes)
            parseLedgerJson(String(plaintext, Charsets.UTF_8))
        }.getOrElse {
            PersistedLedger()
        }
    }

    fun appendRecord(
        context: Context,
        receipt: WearCommandReceipt,
        engagementReference: String,
    ): PersistedLedger = synchronized(lock) {
        val existing = load(context)
        val record = PersistedAuditRecord(
            id = "${receipt.receivedAtMillis}-${receipt.action.wireValue}",
            engagementReference = engagementReference.ifBlank { "Self-audit mode" },
            receipt = receipt,
            remediations = SiteAuditRemediationEngine.evaluate(receipt),
        )
        val updatedRecords = (listOf(record) + existing.records).take(MAX_STORED_RECORDS)
        val updated = existing.copy(records = updatedRecords)
        saveInternal(context, updated)
        updated
    }

    fun saveBaseline(context: Context, baseline: SiteBaseline?): PersistedLedger = synchronized(lock) {
        val existing = load(context)
        val updated = existing.copy(baseline = baseline)
        saveInternal(context, updated)
        updated
    }

    fun clearAll(context: Context) = synchronized(lock) {
        val file = ledgerFile(context)
        if (file.exists()) {
            file.delete()
        }
    }

    private fun saveInternal(context: Context, ledger: PersistedLedger) {
        runCatching {
            val json = serializeLedgerJson(ledger)
            val encrypted = encrypt(json.toByteArray(Charsets.UTF_8))
            val target = ledgerFile(context)
            val temp = File(context.applicationContext.filesDir, "$LEDGER_FILENAME.tmp")
            temp.writeBytes(encrypted)
            if (!temp.renameTo(target)) {
                target.writeBytes(encrypted)
                temp.delete()
            }
        }
    }

    private fun ledgerFile(context: Context): File =
        File(context.applicationContext.filesDir, LEDGER_FILENAME)

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        return ByteArray(1 + iv.size + ciphertext.size).apply {
            this[0] = iv.size.toByte()
            System.arraycopy(iv, 0, this, 1, iv.size)
            System.arraycopy(ciphertext, 0, this, 1 + iv.size, ciphertext.size)
        }
    }

    private fun decrypt(payload: ByteArray): ByteArray {
        require(payload.size > 13) { "Corrupted encrypted payload" }
        val ivLength = payload[0].toInt() and 0xFF
        require(ivLength in 12..16 && payload.size > 1 + ivLength) { "Invalid IV header" }
        val iv = payload.copyOfRange(1, 1 + ivLength)
        val ciphertext = payload.copyOfRange(1 + ivLength, payload.size)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    internal fun recordToJson(rec: PersistedAuditRecord): JSONObject {
        val remArr = JSONArray()
        rec.remediations.forEach { rem ->
            remArr.put(
                JSONObject()
                    .put("controlRef", rem.controlRef)
                    .put("title", rem.title)
                    .put("action", rem.action)
                    .put("severity", rem.severity.wireValue),
            )
        }
        return JSONObject()
            .put("id", rec.id)
            .put("engagementRef", rec.engagementReference)
            .put("action", rec.receipt.action.wireValue)
            .put("title", rec.receipt.action.title)
            .put("sourceNodeId", rec.receipt.sourceNodeId)
            .put("receivedAtMillis", rec.receipt.receivedAtMillis)
            .put("headline", rec.receipt.statusHeadline)
            .put("detail", rec.receipt.statusDetail)
            .put("severity", rec.receipt.severity.wireValue)
            .put("evidence", JSONArray(rec.receipt.evidenceLines))
            .put("highlights", JSONArray(rec.receipt.watchHighlights))
            .put("remediations", remArr)
    }

    internal fun serializeLedgerJson(ledger: PersistedLedger): String {
        val root = JSONObject().put("schemaVersion", "1.0")
        val recordsArr = JSONArray().apply { ledger.records.forEach { put(recordToJson(it)) } }
        root.put("records", recordsArr)

        val baseline = ledger.baseline
        if (baseline != null) {
            val bObj = JSONObject()
            bObj.put("lockedAtMillis", baseline.lockedAtMillis)

            val wifiArr = JSONArray()
            baseline.wifiAps.values.forEach { ap ->
                wifiArr.put(
                    JSONObject()
                        .put("bssid", ap.bssid)
                        .put("ssid", ap.ssid)
                        .put("weak", ap.isWeakSecurity)
                        .put("sec", ap.securityLabel),
                )
            }
            bObj.put("wifiAps", wifiArr)

            val bleArr = JSONArray()
            baseline.bleDevices.values.forEach { ble ->
                bleArr.put(
                    JSONObject()
                        .put("key", ble.stableKey)
                        .put("label", ble.displayLabel)
                        .put("tracker", ble.isTracker)
                        .put("severity", ble.severity.wireValue),
                )
            }
            bObj.put("bleDevices", bleArr)
            bObj.put("subnetHosts", JSONArray(baseline.subnetHosts.sorted()))
            root.put("baseline", bObj)
        }

        return root.toString()
    }

    internal fun parseLedgerJson(raw: String): PersistedLedger {
        val root = JSONObject(raw)
        val recordsArr = root.optJSONArray("records") ?: JSONArray()
        val records = mutableListOf<PersistedAuditRecord>()
        for (i in 0 until recordsArr.length()) {
            val obj = recordsArr.optJSONObject(i) ?: continue
            val action = AuditAction.fromWireValue(obj.optString("action")) ?: continue
            val severity = AuditSeverity.fromWireValue(obj.optString("severity")) ?: AuditSeverity.INFO
            val evidence = obj.optJSONArray("evidence").toStringList()
            val highlights = obj.optJSONArray("highlights").toStringList()

            val receipt = WearCommandReceipt(
                action = action,
                sourceNodeId = obj.optString("sourceNodeId", "unknown"),
                receivedAtMillis = obj.optLong("receivedAtMillis", 0L),
                statusHeadline = obj.optString("headline"),
                statusDetail = obj.optString("detail"),
                evidenceLines = evidence,
                watchHighlights = highlights,
                severity = severity,
            )

            val remArr = obj.optJSONArray("remediations") ?: JSONArray()
            val remediations = mutableListOf<RemediationGuidance>()
            for (j in 0 until remArr.length()) {
                val rObj = remArr.optJSONObject(j) ?: continue
                remediations += RemediationGuidance(
                    controlRef = rObj.optString("controlRef"),
                    title = rObj.optString("title"),
                    action = rObj.optString("action"),
                    severity = AuditSeverity.fromWireValue(rObj.optString("severity")) ?: AuditSeverity.INFO,
                )
            }

            records += PersistedAuditRecord(
                id = obj.optString("id", "$i"),
                engagementReference = obj.optString("engagementRef", "Self-audit mode"),
                receipt = receipt,
                remediations = remediations,
            )
        }

        val bObj = root.optJSONObject("baseline")
        val baseline = if (bObj != null) {
            val wifiMap = linkedMapOf<String, BaselineApRecord>()
            val wifiArr = bObj.optJSONArray("wifiAps") ?: JSONArray()
            for (i in 0 until wifiArr.length()) {
                val item = wifiArr.optJSONObject(i) ?: continue
                val bssid = item.optString("bssid")
                if (bssid.isNotBlank()) {
                    wifiMap[bssid] = BaselineApRecord(
                        bssid = bssid,
                        ssid = item.optString("ssid"),
                        isWeakSecurity = item.optBoolean("weak", false),
                        securityLabel = item.optString("sec"),
                    )
                }
            }

            val bleMap = linkedMapOf<String, BaselineBleRecord>()
            val bleArr = bObj.optJSONArray("bleDevices") ?: JSONArray()
            for (i in 0 until bleArr.length()) {
                val item = bleArr.optJSONObject(i) ?: continue
                val key = item.optString("key")
                if (key.isNotBlank()) {
                    bleMap[key] = BaselineBleRecord(
                        stableKey = key,
                        displayLabel = item.optString("label"),
                        isTracker = item.optBoolean("tracker", false),
                        severity = AuditSeverity.fromWireValue(item.optString("severity")) ?: AuditSeverity.INFO,
                    )
                }
            }

            val hosts = bObj.optJSONArray("subnetHosts").toStringList().toSet()
            SiteBaseline(
                lockedAtMillis = bObj.optLong("lockedAtMillis", 0L),
                wifiAps = wifiMap,
                bleDevices = bleMap,
                subnetHosts = hosts,
            )
        } else {
            null
        }

        return PersistedLedger(records = records, baseline = baseline)
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return List(length()) { idx -> optString(idx) }.filter { it.isNotBlank() }
    }
}
