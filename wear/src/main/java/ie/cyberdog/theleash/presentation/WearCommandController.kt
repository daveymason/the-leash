package ie.cyberdog.theleash.presentation

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.contract.WearCommandContract
import java.util.concurrent.Executors

data class WearOperatorState(
    val connectionTitle: String = "Checking phone link",
    val connectionDetail: String = "Looking for a paired handset running The Leash.",
    val lastActionTitle: String = "Checking phone link",
    val feedback: String = "Select an action.",
    val lastSeverity: AuditSeverity = AuditSeverity.INFO,
    val highlights: List<String> = emptyList(),
    val isCompanionMissing: Boolean = false,
    val isDispatching: Boolean = false,
)

class WearCommandController(context: Context) :
    MessageClient.OnMessageReceivedListener,
    CapabilityClient.OnCapabilityChangedListener {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val messageClient = Wearable.getMessageClient(appContext)
    private val capabilityClient = Wearable.getCapabilityClient(appContext)
    private val nodeClient = Wearable.getNodeClient(appContext)
    private val remoteExecutor = Executors.newSingleThreadExecutor()
    private val remoteActivityHelper = RemoteActivityHelper(appContext, remoteExecutor)

    @Volatile
    private var verifiedHandsetNode: Node? = null

    var state by mutableStateOf(WearOperatorState())
        private set

    fun start() {
        messageClient.addListener(this)
        capabilityClient.addListener(this, WearCommandContract.CAPABILITY_HANDSET)
        WearStatusStore.refreshSurfaces(appContext)
        refreshConnection()
    }

    fun stop() {
        messageClient.removeListener(this)
        capabilityClient.removeListener(this, WearCommandContract.CAPABILITY_HANDSET)
        remoteExecutor.shutdownNow()
    }

    override fun onCapabilityChanged(capabilityInfo: CapabilityInfo) {
        if (capabilityInfo.name == WearCommandContract.CAPABILITY_HANDSET) {
            applyCapabilityNodes(capabilityInfo.nodes)
        }
    }

    fun refreshConnection() {
        capabilityClient.getCapability(WearCommandContract.CAPABILITY_HANDSET, CapabilityClient.FILTER_REACHABLE)
            .addOnSuccessListener { applyCapabilityNodes(it.nodes) }
            .addOnFailureListener { setDisconnectedState(it.message ?: "Unable to reach paired phone.") }
    }

    fun openCompanionStoreOnPhone() {
        val playStoreIntent = Intent(Intent.ACTION_VIEW)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .setData("market://details?id=${appContext.packageName}".toUri())
        runCatching { remoteActivityHelper.startRemoteActivity(playStoreIntent) }
        postToMain { state = state.copy(feedback = "Sent install link to paired phone.") }
    }

    private fun applyCapabilityNodes(nodes: Set<Node>) {
        val preferredNode = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
        verifiedHandsetNode = preferredNode

        if (preferredNode != null) {
            WearStatusStore.saveAndRefreshSurfaces(appContext, state.feedback, state.lastSeverity, linked = true)
            postToMain {
                state = state.copy(
                    connectionTitle = "Phone linked",
                    connectionDetail = "Verified handset: ${preferredNode.displayName}.",
                    lastActionTitle = if (state.highlights.isEmpty()) "Phone linked" else state.lastActionTitle,
                    feedback = if (state.highlights.isEmpty()) "Select an action." else state.feedback,
                    isCompanionMissing = false,
                )
            }
            return
        }

        nodeClient.connectedNodes
            .addOnSuccessListener { connected ->
                if (connected.isNotEmpty()) {
                    postToMain {
                        state = state.copy(
                            connectionTitle = "Install phone app",
                            connectionDetail = "Install The Leash on ${connected.first().displayName}.",
                            lastActionTitle = "Install phone app",
                            feedback = "Tap \"Open on phone\" to install.",
                            isCompanionMissing = true,
                        )
                    }
                } else {
                    setDisconnectedState("No paired phone detected.")
                }
            }
            .addOnFailureListener { setDisconnectedState("No paired phone detected.") }
    }

    fun sendAction(action: AuditAction) {
        if (state.isDispatching) return
        WearHapticTriage.vibrateDispatch(appContext)
        state = state.copy(
            isDispatching = true,
            lastActionTitle = state.connectionTitle.ifBlank { "Status" },
            feedback = "Dispatching ${action.title}...",
        )

        verifiedHandsetNode?.let {
            dispatchToNode(it, action)
            return
        }

        capabilityClient.getCapability(WearCommandContract.CAPABILITY_HANDSET, CapabilityClient.FILTER_REACHABLE)
            .addOnSuccessListener { info ->
                val target = info.nodes.firstOrNull { it.isNearby } ?: info.nodes.firstOrNull()
                verifiedHandsetNode = target
                if (target == null) showDisconnectedError(action, "Phone app not reachable.")
                else dispatchToNode(target, action)
            }
            .addOnFailureListener { showDisconnectedError(action, it.message) }
    }

    private fun dispatchToNode(targetNode: Node, action: AuditAction) {
        messageClient.sendMessage(targetNode.id, WearCommandContract.COMMAND_PATH, action.wireValue.toByteArray(Charsets.UTF_8))
            .addOnSuccessListener {
                postToMain {
                    state = state.copy(
                        isDispatching = false,
                        connectionTitle = "Phone linked",
                        connectionDetail = "Command sent to ${targetNode.displayName}.",
                        lastActionTitle = "Phone linked",
                        feedback = "${action.title} sent. Awaiting phone...",
                        isCompanionMissing = false,
                    )
                }
            }
            .addOnFailureListener {
                verifiedHandsetNode = null
                showDisconnectedError(action, it.message)
            }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != WearCommandContract.ACK_PATH &&
            messageEvent.path != WearCommandContract.ALERT_PATH
        ) return

        val ack = WearCommandContract.decodeAck(messageEvent.data)
        val headline = ack?.headline ?: "Phone acknowledged the command."
        val severity = ack?.severity ?: AuditSeverity.INFO
        val banner = ack?.let { "${it.action.title} · ${severity.label}" } ?: "Phone linked"

        if (!headline.endsWith("running", ignoreCase = true)) {
            WearHapticTriage.vibrateForSeverity(appContext, severity)
            val isBaselineAction = ack?.action == AuditAction.BASELINE_SNAPSHOT
            WearStatusStore.saveAndRefreshSurfaces(
                context = appContext,
                headline = headline,
                severity = severity,
                linked = true,
                topInsight = ack?.highlights?.firstOrNull() ?: headline,
                baselineLocked = if (isBaselineAction) true else null,
            )
        }

        postToMain {
            state = state.copy(
                isDispatching = false,
                connectionTitle = "Phone linked",
                connectionDetail = ack?.detail?.ifBlank { null } ?: "Acknowledgement received from handset.",
                lastActionTitle = banner,
                feedback = headline,
                lastSeverity = severity,
                highlights = ack?.highlights.orEmpty(),
                isCompanionMissing = false,
            )
        }
    }

    private fun setDisconnectedState(detail: String) {
        verifiedHandsetNode = null
        postToMain {
            state = state.copy(
                connectionTitle = "Phone not connected",
                connectionDetail = detail,
                lastActionTitle = "Phone not connected",
                feedback = "Pair and open The Leash on your phone.",
                isCompanionMissing = false,
            )
        }
    }

    private fun showDisconnectedError(action: AuditAction, reason: String?) {
        WearHapticTriage.vibrateForSeverity(appContext, AuditSeverity.MEDIUM)
        val missingCompanion = state.isCompanionMissing
        val title = if (missingCompanion) "Install phone app" else "Phone not connected"
        val message = if (missingCompanion) {
            "Install The Leash on your phone first."
        } else {
            "Connect your phone to run ${action.title}."
        }
        postToMain {
            state = state.copy(
                isDispatching = false,
                connectionTitle = title,
                connectionDetail = reason ?: "Paired phone is not reachable.",
                lastActionTitle = title,
                feedback = message,
                lastSeverity = AuditSeverity.MEDIUM,
            )
        }
    }

    private fun postToMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }
}
