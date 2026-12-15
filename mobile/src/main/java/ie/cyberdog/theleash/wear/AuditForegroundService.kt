package ie.cyberdog.theleash.wear

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import ie.cyberdog.theleash.MainActivity
import ie.cyberdog.theleash.R
import ie.cyberdog.theleash.contract.AuditAction
import java.util.concurrent.atomic.AtomicInteger

class AuditForegroundService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val inFlightTasks = AtomicInteger(0)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.getStringExtra(EXTRA_ACTION_WIRE)?.let(AuditAction::fromWireValue)
        val sourceNodeId = intent?.getStringExtra(EXTRA_SOURCE_NODE_ID).orEmpty()

        if (action == null || sourceNodeId.isBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val notification = buildNotification(action)
        val primaryType = resolvePermittedFgsType(this)
        val startedForeground = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, primaryType)
            true
        }.getOrElse {
            // On Android 14+, background start with LOCATION may fail without background-location;
            // fall back to CONNECTED_DEVICE alone if Bluetooth runtime permission is granted.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && hasConnectedDevicePermission(this)) {
                runCatching {
                    ServiceCompat.startForeground(
                        this,
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                    )
                    true
                }.getOrDefault(false)
            } else {
                false
            }
        }

        if (!startedForeground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        executeAndFinish(action, sourceNodeId)
        return START_NOT_STICKY
    }

    private fun executeAndFinish(action: AuditAction, sourceNodeId: String) {
        PhoneCommandStore.ensureHydrated(this)
        inFlightTasks.incrementAndGet()

        val watchdog = Runnable { finishOneTask() }
        mainHandler.postDelayed(watchdog, SAFETY_TIMEOUT_MS)

        PhoneCommandCoordinator.handleCommand(this, action, sourceNodeId) { receipt ->
            PhoneCommandStore.update(receipt, this)
            PhoneCommandCoordinator.sendAck(this, action, sourceNodeId, receipt)
            if (!receipt.statusHeadline.endsWith("running", ignoreCase = true)) {
                mainHandler.removeCallbacks(watchdog)
                finishOneTask()
            }
        }
    }

    private fun finishOneTask() {
        if (inFlightTasks.decrementAndGet() <= 0) {
            inFlightTasks.set(0)
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            stopSelf()
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.fgs_channel_name), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.fgs_channel_description)
                setShowBadge(false)
            },
        )
    }

    private fun buildNotification(action: AuditAction): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(getString(R.string.fgs_notification_title, action.title))
            .setContentText(getString(R.string.fgs_notification_body))
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .build()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        const val HANDSET_LOCAL_NODE = "handset-local"
        private const val EXTRA_ACTION_WIRE = "extra_action_wire"
        private const val EXTRA_SOURCE_NODE_ID = "extra_source_node_id"
        private const val CHANNEL_ID = "theleash_audit_sweeps"
        private const val NOTIFICATION_ID = 4109
        private const val SAFETY_TIMEOUT_MS = 25_000L

        fun hasConnectedDevicePermission(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
            return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        }

        fun hasLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        fun resolvePermittedFgsType(context: Context): Int {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return 0
            var type = 0
            if (hasConnectedDevicePermission(context)) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            if (hasLocationPermission(context)) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            return type
        }

        fun startSweep(context: Context, action: AuditAction, sourceNodeId: String): Boolean {
            val appContext = context.applicationContext
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && resolvePermittedFgsType(appContext) == 0) {
                return false
            }
            val intent = Intent(appContext, AuditForegroundService::class.java).apply {
                putExtra(EXTRA_ACTION_WIRE, action.wireValue)
                putExtra(EXTRA_SOURCE_NODE_ID, sourceNodeId)
            }
            return runCatching {
                ContextCompat.startForegroundService(appContext, intent)
                true
            }.getOrDefault(false)
        }
    }
}
