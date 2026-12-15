package ie.cyberdog.theleash.wear

import android.content.Context
import ie.cyberdog.theleash.contract.WearCommandReceipt
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

object PhoneCommandStore {
    interface Listener {
        fun onReceiptUpdated(receipt: WearCommandReceipt)
        fun onHistoryChanged(records: List<PersistedAuditRecord>) {}
    }

    private val listeners = CopyOnWriteArraySet<Listener>()
    private val hydrated = AtomicBoolean(false)

    @Volatile
    private var latestReceipt: WearCommandReceipt? = null

    @Volatile
    private var history: List<PersistedAuditRecord> = emptyList()

    fun ensureHydrated(context: Context) {
        if (!hydrated.compareAndSet(false, true)) return
        val ledger = EncryptedAuditStore.load(context)
        history = ledger.records
        if (latestReceipt == null && ledger.records.isNotEmpty()) {
            latestReceipt = ledger.records.first().receipt
        }
        if (ledger.baseline != null && SiteSnapshotStore.currentBaseline() == null) {
            SiteSnapshotStore.restoreBaseline(ledger.baseline)
        }
    }

    fun latestReceipt(): WearCommandReceipt? = latestReceipt

    fun history(): List<PersistedAuditRecord> = history

    fun update(receipt: WearCommandReceipt, context: Context? = null) {
        latestReceipt = receipt

        val isIntermediateProgress = receipt.statusHeadline.endsWith("running", ignoreCase = true)
        val shouldPersist = context != null &&
            !isIntermediateProgress &&
            receipt.requiredPermissionGroup == null &&
            !receipt.requiresAuthorization

        if (shouldPersist) {
            val appCtx = requireNotNull(context).applicationContext
            ensureHydrated(appCtx)
            val scope = AuditAuthorizationStore.currentState(appCtx).displayScopeLabel
            val ledger = EncryptedAuditStore.appendRecord(appCtx, receipt, scope)
            history = ledger.records
            listeners.forEach { it.onHistoryChanged(history) }
        }

        listeners.forEach { listener ->
            listener.onReceiptUpdated(receipt)
        }
    }

    fun clearHistory(context: Context) {
        EncryptedAuditStore.clearAll(context)
        history = emptyList()
        latestReceipt = null
        SiteSnapshotStore.clearBaseline()
        listeners.forEach { it.onHistoryChanged(emptyList()) }
    }

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }
}
