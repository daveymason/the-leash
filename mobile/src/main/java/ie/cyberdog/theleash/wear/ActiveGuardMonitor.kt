package ie.cyberdog.theleash.wear

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.os.Build
import android.telephony.ServiceState
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditPermissionGroup
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.contract.WearCommandContract
import ie.cyberdog.theleash.contract.WearCommandReceipt
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class GuardWifiState(
    val ssid: String,
    val bssid: String,
    val isWeakSecurity: Boolean,
    val securityLabel: String,
    val hasCaptivePortal: Boolean,
)

data class GuardCellState(
    val isLegacy2g: Boolean,
    val networkLabel: String,
    val isEmergencyOnly: Boolean,
    val roaming: Boolean,
    val simPlmn: String,
    val networkPlmn: String,
)

data class GuardAlert(
    val headline: String,
    val detail: String,
    val highlight: String,
    val severity: AuditSeverity,
)

object ActiveGuardMonitor {
    private const val PREFS_NAME = "theleash_active_guard"
    private const val KEY_ENABLED = "guard_enabled"

    private val running = AtomicBoolean(false)
    private val callbackExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var lastWifiState: GuardWifiState? = null

    @Volatile
    private var lastCellState: GuardCellState? = null

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var telephonyCallback: Any? = null

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun isRunning(): Boolean = running.get()

    fun setEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_ENABLED, enabled)
        }
        if (enabled) start(appContext) else stop(appContext)
    }

    fun startIfEnabled(context: Context) {
        if (isEnabled(context)) start(context)
    }

    fun start(context: Context) {
        if (!running.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        registerWifiWatcher(appContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            registerTelephonyWatcherApi31(appContext)
        }
    }

    fun stop(context: Context) {
        if (!running.compareAndSet(true, false)) return
        val appContext = context.applicationContext
        networkCallback?.let { cb ->
            runCatching { appContext.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (telephonyCallback as? TelephonyCallback)?.let { cb ->
                runCatching { appContext.getSystemService(TelephonyManager::class.java)?.unregisterTelephonyCallback(cb) }
            }
        }
        telephonyCallback = null
        lastWifiState = null
        lastCellState = null
    }

    private fun registerWifiWatcher(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val cb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    handleNetworkCapabilities(context, capabilities)
                }
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    handleNetworkCapabilities(context, capabilities)
                }
            }
        }
        networkCallback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    private fun handleNetworkCapabilities(context: Context, capabilities: NetworkCapabilities) {
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return
        val wifiInfo = capabilities.transportInfo as? WifiInfo ?: return
        val ssid = WifiAuditCollector.sanitizeSsid(wifiInfo.ssid)
        val bssid = wifiInfo.bssid?.takeIf { it.isNotBlank() } ?: "Unknown"
        val securityLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (wifiInfo.currentSecurityType) {
                WifiInfo.SECURITY_TYPE_OPEN -> "Open"
                WifiInfo.SECURITY_TYPE_WEP -> "WEP"
                WifiInfo.SECURITY_TYPE_SAE -> "WPA3"
                WifiInfo.SECURITY_TYPE_PSK -> "WPA2"
                WifiInfo.SECURITY_TYPE_EAP, WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE -> "Enterprise"
                else -> "Secured"
            }
        } else {
            "Unknown"
        }
        val current = GuardWifiState(
            ssid = ssid,
            bssid = bssid,
            isWeakSecurity = securityLabel == "Open" || securityLabel == "WEP",
            securityLabel = securityLabel,
            hasCaptivePortal = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
        )
        val previous = lastWifiState
        lastWifiState = current

        evaluateWifiTransition(previous, current)?.let { alert ->
            publishAlert(context, alert)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun registerTelephonyWatcherApi31(context: Context) {
        if (!PhonePermissionGate.hasRequiredPermissions(context, AuditPermissionGroup.CELLULAR)) return
        val tm = context.getSystemService(TelephonyManager::class.java) ?: return
        val cb = object : TelephonyCallback(),
            TelephonyCallback.ServiceStateListener,
            TelephonyCallback.DisplayInfoListener {
            override fun onServiceStateChanged(serviceState: ServiceState) {
                evaluateCurrentTelephony(context, tm, serviceState, null)
            }

            override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
                evaluateCurrentTelephony(context, tm, null, telephonyDisplayInfo)
            }
        }
        telephonyCallback = cb
        runCatching { tm.registerTelephonyCallback(callbackExecutor, cb) }
    }

    private fun evaluateCurrentTelephony(
        context: Context,
        tm: TelephonyManager,
        serviceStateArg: ServiceState?,
        displayInfo: TelephonyDisplayInfo?,
    ) {
        val serviceState = serviceStateArg ?: try { tm.serviceState } catch (_: SecurityException) { null }
        val dataType = displayInfo?.networkType ?: try { tm.dataNetworkType } catch (_: SecurityException) { TelephonyManager.NETWORK_TYPE_UNKNOWN }
        val is2g = dataType in setOf(
            TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_GSM,
        )
        val label = when (dataType) {
            TelephonyManager.NETWORK_TYPE_GPRS -> "2G GPRS"
            TelephonyManager.NETWORK_TYPE_EDGE -> "2G EDGE"
            TelephonyManager.NETWORK_TYPE_GSM -> "2G GSM"
            TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
            TelephonyManager.NETWORK_TYPE_NR -> "5G NR"
            else -> "Radio $dataType"
        }

        val current = GuardCellState(
            isLegacy2g = is2g,
            networkLabel = label,
            isEmergencyOnly = serviceState?.state == ServiceState.STATE_EMERGENCY_ONLY,
            roaming = serviceState?.roaming == true,
            simPlmn = tm.simOperator.orEmpty().trim(),
            networkPlmn = tm.networkOperator.orEmpty().trim(),
        )
        val previous = lastCellState
        lastCellState = current

        evaluateCellularTransition(previous, current)?.let { alert ->
            publishAlert(context, alert)
        }
    }

    internal fun evaluateWifiTransition(
        previous: GuardWifiState?,
        current: GuardWifiState,
    ): GuardAlert? {
        if (previous != null &&
            previous.ssid == current.ssid &&
            previous.ssid != "Unknown SSID" &&
            previous.bssid != current.bssid &&
            !previous.isWeakSecurity &&
            current.isWeakSecurity
        ) {
            return GuardAlert(
                headline = "Wi-Fi Evil Twin / Downgrade",
                detail = "${current.ssid} switched BSSID (${current.bssid}) and dropped to ${current.securityLabel}.",
                highlight = "${current.ssid} Evil Twin (${current.securityLabel})",
                severity = AuditSeverity.CRITICAL,
            )
        }

        if (current.isWeakSecurity && previous?.bssid != current.bssid) {
            return GuardAlert(
                headline = "Open / WEP Wi-Fi joined",
                detail = "Handset attached to ${current.ssid} (${current.securityLabel}, ${current.bssid}).",
                highlight = "${current.ssid} (${current.securityLabel})",
                severity = AuditSeverity.HIGH,
            )
        }

        if (current.hasCaptivePortal && previous?.hasCaptivePortal != true) {
            return GuardAlert(
                headline = "Captive Portal intercept",
                detail = "${current.ssid} is redirecting HTTP traffic to a captive portal.",
                highlight = "Captive portal on ${current.ssid}",
                severity = AuditSeverity.MEDIUM,
            )
        }
        return null
    }

    internal fun evaluateCellularTransition(
        previous: GuardCellState?,
        current: GuardCellState,
    ): GuardAlert? {
        if (current.isLegacy2g && previous?.isLegacy2g != true) {
            return GuardAlert(
                headline = "2G Downgrade Detected",
                detail = "Handset dropped to unencrypted/weak ${current.networkLabel} radio.",
                highlight = "2G Downgrade (${current.networkLabel})",
                severity = AuditSeverity.HIGH,
            )
        }

        val hasPlmns = current.simPlmn.length >= 5 && current.networkPlmn.length >= 5
        val mismatchNow = hasPlmns && !current.roaming && current.simPlmn != current.networkPlmn
        val mismatchBefore = previous != null && previous.simPlmn.length >= 5 && previous.networkPlmn.length >= 5 &&
            !previous.roaming && previous.simPlmn != previous.networkPlmn
        if (mismatchNow && !mismatchBefore) {
            return GuardAlert(
                headline = "PLMN Mismatch Detected",
                detail = "Non-roaming network ${current.networkPlmn} differs from SIM ${current.simPlmn}.",
                highlight = "Carrier PLMN mismatch",
                severity = AuditSeverity.HIGH,
            )
        }
        return null
    }

    private fun publishAlert(context: Context, alert: GuardAlert) {
        val receipt = WearCommandReceipt(
            action = AuditAction.ACTIVE_GUARD,
            sourceNodeId = "active-guard",
            receivedAtMillis = System.currentTimeMillis(),
            statusHeadline = alert.headline,
            statusDetail = alert.detail,
            evidenceLines = listOf("Active Guard real-time trigger", alert.detail),
            watchHighlights = listOf(alert.highlight),
            severity = alert.severity,
        )
        PhoneCommandStore.update(receipt, context)
        pushAlertToWatch(context, receipt)
    }

    private fun pushAlertToWatch(context: Context, receipt: WearCommandReceipt) {
        val payload = WearCommandContract.encodeAck(
            action = receipt.action,
            headline = receipt.statusHeadline,
            detail = receipt.statusDetail,
            severity = receipt.severity,
            highlights = receipt.watchHighlights,
        )
        val appContext = context.applicationContext
        Wearable.getCapabilityClient(appContext)
            .getCapability(WearCommandContract.CAPABILITY_WATCH, CapabilityClient.FILTER_REACHABLE)
            .addOnSuccessListener { info ->
                val messageClient = Wearable.getMessageClient(appContext)
                info.nodes.forEach { node ->
                    messageClient.sendMessage(node.id, WearCommandContract.ALERT_PATH, payload)
                }
            }
    }
}
