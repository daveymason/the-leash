package ie.cyberdog.theleash

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.ColorRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditPermissionGroup
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.contract.SiteAuditRemediationEngine
import ie.cyberdog.theleash.contract.WearCommandReceipt
import ie.cyberdog.theleash.databinding.ActivityMainBinding
import ie.cyberdog.theleash.databinding.ItemAuditHistoryBinding
import ie.cyberdog.theleash.wear.ActiveGuardMonitor
import ie.cyberdog.theleash.wear.AuditAuthorizationState
import ie.cyberdog.theleash.wear.AuditAuthorizationStore
import ie.cyberdog.theleash.wear.AuditForegroundService
import ie.cyberdog.theleash.wear.AuditReportExporter
import ie.cyberdog.theleash.wear.EncryptedAuditStore
import ie.cyberdog.theleash.wear.PersistedAuditRecord
import ie.cyberdog.theleash.wear.PhoneCommandCoordinator
import ie.cyberdog.theleash.wear.PhoneCommandStore
import ie.cyberdog.theleash.wear.PhonePermissionGate
import ie.cyberdog.theleash.wear.ReportFormat
import ie.cyberdog.theleash.wear.SiteSnapshotStore
import java.text.DateFormat
import java.util.Date

class MainActivity : AppCompatActivity(), PhoneCommandStore.Listener {
    private lateinit var binding: ActivityMainBinding
    private val timestampFormatter = DateFormat.getTimeInstance(DateFormat.SHORT)
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        renderPermissionState(PhoneCommandStore.latestReceipt())
        rerunLatestAuditIfPossible()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        PhoneCommandStore.ensureHydrated(this)
        ActiveGuardMonitor.startIfEnabled(this)
        setupInsets()
        bindControls()

        selectTab(R.id.nav_radar)
        renderReceipt(PhoneCommandStore.latestReceipt())
        renderHistory(PhoneCommandStore.history())
    }

    private fun setupInsets() {
        val initialTop = binding.topBar.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(binding.main) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.topBar.updatePadding(top = initialTop + bars.top)
            binding.bottomNav.updatePadding(bottom = bars.bottom)
            insets
        }
    }

    private fun bindControls() = with(binding) {
        bottomNav.setOnItemSelectedListener { item ->
            selectTab(item.itemId)
            true
        }

        topStatusPill.setOnClickListener {
            val targetTab = if (hasAllCorePermissions()) R.id.nav_guard else R.id.nav_setup
            bottomNav.selectedItemId = targetTab
        }

        // Radar tab actions
        heroPrimaryCta.setOnClickListener {
            if (!hasAllCorePermissions()) {
                bottomNav.selectedItemId = R.id.nav_setup
                requestAllMissingPermissionsWithDisclosure()
            } else {
                triggerHandsetSweep(AuditAction.WIFI_DEEP_SCAN)
            }
        }
        tileWifi.setOnClickListener { triggerHandsetSweep(AuditAction.WIFI_DEEP_SCAN) }
        tileBle.setOnClickListener { triggerHandsetSweep(AuditAction.BT_RECON) }
        tileCell.setOnClickListener { triggerHandsetSweep(AuditAction.CELL_TOWER_AUDIT) }
        tileSubnet.setOnClickListener {
            if (!AuditAuthorizationStore.isActiveScopeAuthorized(this@MainActivity)) {
                Toast.makeText(this@MainActivity, R.string.roe_redirect_toast, Toast.LENGTH_SHORT).show()
                bottomNav.selectedItemId = R.id.nav_setup
            } else {
                triggerHandsetSweep(AuditAction.DEVICE_CENSUS)
            }
        }
        grantPermissionButton.setOnClickListener {
            requestPermissionsFor(PhoneCommandStore.latestReceipt()?.requiredPermissionGroup)
        }

        // Guard tab actions
        val guardOn = ActiveGuardMonitor.isEnabled(this@MainActivity)
        activeGuardSwitch.isChecked = guardOn
        renderGuardPill(guardOn)
        activeGuardSwitch.setOnCheckedChangeListener { _, isChecked ->
            ActiveGuardMonitor.setEnabled(this@MainActivity, isChecked)
            renderGuardPill(isChecked)
            renderTopStatusPill(PhoneCommandStore.latestReceipt())
        }
        lockBaselineButton.setOnClickListener {
            PhoneCommandStore.update(
                PhoneCommandCoordinator.lockBaselineSnapshot(this@MainActivity, AuditForegroundService.HANDSET_LOCAL_NODE),
                this@MainActivity,
            )
            renderBaselineState()
        }
        clearBaselineButton.setOnClickListener {
            SiteSnapshotStore.clearBaseline()
            EncryptedAuditStore.saveBaseline(this@MainActivity, null)
            renderBaselineState()
        }

        // Reports tab actions
        exportPdfButton.setOnClickListener { exportReport(ReportFormat.PDF) }
        exportMdButton.setOnClickListener { exportReport(ReportFormat.MARKDOWN) }
        exportJsonButton.setOnClickListener { exportReport(ReportFormat.JSON) }
        clearHistoryButton.setOnClickListener { confirmClearHistory() }

        // Setup tab actions
        onboardingGrantButton.setOnClickListener { requestAllMissingPermissionsWithDisclosure() }
        openPrivacyButton.setOnClickListener { openExternalUrl("https://cyberdog.ie/products/the-leash/privacy") }
        openTermsButton.setOnClickListener { openExternalUrl("https://cyberdog.ie/products/the-leash/terms") }

        val initialAuth = AuditAuthorizationStore.currentState(this@MainActivity)
        roeReferenceInput.setText(initialAuth.engagementReference)
        roeAuthorizationCheckbox.isChecked = initialAuth.isActiveScopeAuthorized
        renderRoeState(initialAuth)

        roeReferenceInput.doAfterTextChanged { text ->
            renderRoeState(
                AuditAuthorizationStore.update(this@MainActivity, roeAuthorizationCheckbox.isChecked, text?.toString().orEmpty()),
            )
        }
        roeAuthorizationCheckbox.setOnCheckedChangeListener { _, isChecked ->
            renderRoeState(
                AuditAuthorizationStore.update(this@MainActivity, isChecked, roeReferenceInput.text?.toString().orEmpty()),
            )
            if (isChecked && PhoneCommandStore.latestReceipt()?.requiresAuthorization == true) {
                rerunLatestAuditIfPossible()
            }
        }
    }

    private fun selectTab(itemId: Int) = with(binding) {
        tabRadar.isVisible = itemId == R.id.nav_radar
        tabGuard.isVisible = itemId == R.id.nav_guard
        tabReports.isVisible = itemId == R.id.nav_reports
        tabSetup.isVisible = itemId == R.id.nav_setup
    }

    override fun onStart() {
        super.onStart()
        PhoneCommandStore.addListener(this)
        renderReceipt(PhoneCommandStore.latestReceipt())
        renderHistory(PhoneCommandStore.history())
    }

    override fun onStop() {
        PhoneCommandStore.removeListener(this)
        super.onStop()
    }

    override fun onReceiptUpdated(receipt: WearCommandReceipt) = runOnUiThread { renderReceipt(receipt) }

    override fun onHistoryChanged(records: List<PersistedAuditRecord>) = runOnUiThread { renderHistory(records) }

    private fun triggerHandsetSweep(action: AuditAction) {
        PhoneCommandCoordinator.handleCommand(this, action, AuditForegroundService.HANDSET_LOCAL_NODE) { receipt ->
            PhoneCommandStore.update(receipt, this)
        }
    }

    private fun openExternalUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
    }

    private fun exportReport(format: ReportFormat) {
        val records = PhoneCommandStore.history()
        if (records.isEmpty()) {
            Toast.makeText(this, R.string.export_no_records_toast, Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            val intent = AuditReportExporter.exportAndBuildShareIntent(
                context = this,
                format = format,
                engagementReference = AuditAuthorizationStore.currentState(this).displayScopeLabel,
                records = records,
                baseline = SiteSnapshotStore.currentBaseline(),
            )
            startActivity(intent)
        }.onFailure { error ->
            Toast.makeText(this, getString(R.string.export_failed_toast, error.message ?: error.javaClass.simpleName), Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmClearHistory() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.clear_history_dialog_title)
            .setMessage(R.string.clear_history_dialog_body)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.clear_history_confirm) { _, _ ->
                PhoneCommandStore.clearHistory(this)
                renderReceipt(null)
                renderHistory(emptyList())
            }
            .show()
    }

    private fun renderGuardPill(enabled: Boolean) = with(binding) {
        if (enabled) {
            guardStatusPill.setText(R.string.guard_pill_active)
            stylePill(guardStatusPill, R.color.leash_ok, R.color.leash_ok_bg)
        } else {
            guardStatusPill.setText(R.string.guard_pill_paused)
            stylePill(guardStatusPill, R.color.leash_muted, R.color.leash_surface_alt)
        }
    }

    private fun renderRoeState(authState: AuditAuthorizationState) = with(binding) {
        if (authState.isActiveScopeAuthorized) {
            roeBadge.setText(R.string.roe_pill_authorized)
            stylePill(roeBadge, R.color.leash_ok, R.color.leash_ok_bg)
            roeStatusValue.text = getString(R.string.roe_status_unlocked, authState.displayScopeLabel)
            tileSubnetSubtitle.setText(R.string.trigger_subnet_sub_ready)
        } else {
            roeBadge.setText(R.string.roe_pill_locked)
            stylePill(roeBadge, R.color.leash_warn, R.color.leash_warn_bg)
            roeStatusValue.text = getString(R.string.roe_status_locked)
            tileSubnetSubtitle.setText(R.string.trigger_subnet_sub_locked)
        }
    }

    private fun renderBaselineState() = with(binding) {
        val baseline = SiteSnapshotStore.currentBaseline()
        clearBaselineButton.isVisible = baseline != null
        baselineApCount.text = (baseline?.wifiAps?.size ?: 0).toString()
        baselineBleCount.text = (baseline?.bleDevices?.size ?: 0).toString()
        baselineHostCount.text = (baseline?.subnetHosts?.size ?: 0).toString()
        baselineStatusValue.setText(
            if (baseline == null) R.string.baseline_unlocked_summary else R.string.baseline_locked_summary,
        )
    }

    private fun renderHistory(records: List<PersistedAuditRecord>) = with(binding) {
        clearHistoryButton.isEnabled = records.isNotEmpty()
        clearHistoryButton.alpha = if (records.isNotEmpty()) 1f else 0.45f
        historyListHeader.isVisible = records.isNotEmpty()
        historyItemsContainer.removeAllViews()

        if (records.isEmpty()) {
            historySummaryValue.setText(R.string.history_empty)
            return
        }

        historySummaryValue.text = getString(R.string.history_summary, records.size)
        records.take(12).forEach { record ->
            val itemBinding = ItemAuditHistoryBinding.inflate(layoutInflater, historyItemsContainer, false)
            val receipt = record.receipt
            itemBinding.historyActionTitle.text = receipt.action.title
            itemBinding.historyHeadline.text = receipt.statusHeadline
            itemBinding.historyTimestamp.text = timestampFormatter.format(Date(receipt.receivedAtMillis))
            itemBinding.historySeverityBadge.text = receipt.severity.label.uppercase()
            val (fg, bg) = severityColors(receipt.severity)
            stylePill(itemBinding.historySeverityBadge, fg, bg)
            itemBinding.root.setOnClickListener {
                renderReceipt(receipt)
                bottomNav.selectedItemId = R.id.nav_radar
                tabRadar.smoothScrollTo(0, 0)
            }
            historyItemsContainer.addView(itemBinding.root)
        }
    }

    private fun renderReceipt(receipt: WearCommandReceipt?) = with(binding) {
        listenerValue.setText(R.string.listener_ready)
        renderPermissionState(receipt)
        renderBaselineState()
        renderTopStatusPill(receipt)

        if (receipt == null) {
            heroBadge.setText(R.string.hero_badge_standby)
            stylePill(heroBadge, R.color.leash_primary_variant, R.color.leash_gold_bg)
            heroTimestamp.text = ""
            heroHeadline.setText(R.string.hero_default_headline)
            heroSubtitle.setText(R.string.hero_default_subtitle)
            heroPostureCard.strokeColor = ContextCompat.getColor(this@MainActivity, R.color.leash_outline)
            evidenceCard.isVisible = false
            remediationCard.isVisible = false
            return
        }

        val (fg, bg) = severityColors(receipt.severity)
        heroBadge.text = "${receipt.action.title.uppercase()} · ${receipt.severity.label.uppercase()}"
        stylePill(heroBadge, fg, bg)
        heroTimestamp.text = getString(
            R.string.command_meta_inline,
            receipt.sourceNodeId,
            timestampFormatter.format(Date(receipt.receivedAtMillis)),
        )
        heroHeadline.text = receipt.statusHeadline
        heroSubtitle.text = receipt.statusDetail
        heroPostureCard.strokeColor = ContextCompat.getColor(
            this@MainActivity,
            when (receipt.severity) {
                AuditSeverity.HIGH, AuditSeverity.CRITICAL -> R.color.leash_alert
                AuditSeverity.MEDIUM -> R.color.leash_warn
                else -> R.color.leash_outline
            },
        )

        evidenceCard.isVisible = receipt.evidenceLines.isNotEmpty()
        if (receipt.evidenceLines.isNotEmpty()) {
            evidenceHeader.text = "${getString(R.string.evidence_label)} · ${receipt.action.title}"
            evidenceValue.text = receipt.evidenceLines.joinToString("\n")
        }

        val remediations = SiteAuditRemediationEngine.evaluate(receipt)
        val showRemediations = remediations.isNotEmpty() && receipt.requiredPermissionGroup == null && !receipt.requiresAuthorization
        remediationCard.isVisible = showRemediations
        if (showRemediations) {
            remediationValue.text = remediations.joinToString("\n\n") { "[${it.controlRef}] ${it.title}\n${it.action}" }
        }
    }

    private fun renderTopStatusPill(receipt: WearCommandReceipt?) = with(binding) {
        when {
            receipt?.severity == AuditSeverity.HIGH || receipt?.severity == AuditSeverity.CRITICAL -> {
                topStatusPill.setText(R.string.top_pill_alert)
                stylePill(topStatusPill, R.color.leash_alert, R.color.leash_alert_bg)
            }
            !hasAllCorePermissions() -> {
                topStatusPill.setText(R.string.top_pill_setup)
                stylePill(topStatusPill, R.color.leash_warn, R.color.leash_warn_bg)
            }
            ActiveGuardMonitor.isEnabled(this@MainActivity) -> {
                topStatusPill.setText(R.string.top_pill_guard_on)
                stylePill(topStatusPill, R.color.leash_ok, R.color.leash_ok_bg)
            }
            else -> {
                topStatusPill.setText(R.string.top_pill_ready)
                stylePill(topStatusPill, R.color.leash_ok, R.color.leash_ok_bg)
            }
        }
    }

    private fun renderPermissionState(receipt: WearCommandReceipt?) = with(binding) {
        val wifiReady = PhonePermissionGate.hasRequiredPermissions(this@MainActivity, AuditPermissionGroup.WIFI)
        val bleReady = PhonePermissionGate.hasRequiredPermissions(this@MainActivity, AuditPermissionGroup.BLUETOOTH)
        val cellReady = PhonePermissionGate.hasRequiredPermissions(this@MainActivity, AuditPermissionGroup.CELLULAR)
        val notifyReady = hasNotificationPermission()

        bindSensorBadge(sensorWifiBadge, wifiReady)
        bindSensorBadge(sensorBleBadge, bleReady)
        bindSensorBadge(sensorCellBadge, cellReady)
        bindSensorBadge(sensorNotifyBadge, notifyReady)

        val allReady = wifiReady && bleReady && cellReady && notifyReady
        onboardingGrantButton.isVisible = !allReady
        heroPrimaryCta.setText(if (hasAllCorePermissions()) R.string.hero_cta_sniff else R.string.hero_cta_setup)

        val group = receipt?.requiredPermissionGroup
        if (group == null || PhonePermissionGate.hasRequiredPermissions(this@MainActivity, group)) {
            permissionCard.isVisible = false
            return
        }
        permissionCard.isVisible = true

        permissionMessage.setText(
            when (group) {
                AuditPermissionGroup.WIFI -> R.string.permission_required_wifi_message
                AuditPermissionGroup.BLUETOOTH -> R.string.permission_required_bluetooth_message
                AuditPermissionGroup.CELLULAR -> R.string.permission_required_cellular_message
            },
        )
        grantPermissionButton.setText(
            when (group) {
                AuditPermissionGroup.WIFI -> R.string.grant_wifi_button
                AuditPermissionGroup.BLUETOOTH -> R.string.grant_bluetooth_button
                AuditPermissionGroup.CELLULAR -> R.string.grant_cellular_button
            },
        )
    }

    private fun bindSensorBadge(badge: TextView, ready: Boolean) {
        if (ready) {
            badge.setText(R.string.status_ready_short)
            stylePill(badge, R.color.leash_ok, R.color.leash_ok_bg)
        } else {
            badge.setText(R.string.status_missing_short)
            stylePill(badge, R.color.leash_warn, R.color.leash_warn_bg)
        }
    }

    private fun stylePill(view: TextView, @ColorRes textColorRes: Int, @ColorRes bgColorRes: Int) {
        view.setTextColor(ContextCompat.getColor(this, textColorRes))
        view.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bgColorRes))
    }

    private fun severityColors(severity: AuditSeverity): Pair<Int, Int> = when (severity) {
        AuditSeverity.HIGH, AuditSeverity.CRITICAL -> R.color.leash_alert to R.color.leash_alert_bg
        AuditSeverity.MEDIUM -> R.color.leash_warn to R.color.leash_warn_bg
        AuditSeverity.LOW -> R.color.leash_primary_variant to R.color.leash_gold_bg
        AuditSeverity.INFO -> R.color.leash_ok to R.color.leash_ok_bg
    }

    private fun hasAllCorePermissions(): Boolean =
        PhonePermissionGate.hasRequiredPermissions(this, AuditPermissionGroup.WIFI) &&
            PhonePermissionGate.hasRequiredPermissions(this, AuditPermissionGroup.BLUETOOTH)

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun requestAllMissingPermissionsWithDisclosure() {
        val needed = buildSet {
            AuditPermissionGroup.entries.forEach { group ->
                PhonePermissionGate.requiredPermissions(group).forEach { perm ->
                    if (ContextCompat.checkSelfPermission(this@MainActivity, perm) != PackageManager.PERMISSION_GRANTED) {
                        add(perm)
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission()) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isNotEmpty()) launchPermissionsWithLocationDisclosureIfNeeded(needed.toTypedArray())
    }

    private fun requestPermissionsFor(permissionGroup: AuditPermissionGroup?) {
        permissionGroup?.let { launchPermissionsWithLocationDisclosureIfNeeded(PhonePermissionGate.requiredPermissions(it)) }
    }

    private fun launchPermissionsWithLocationDisclosureIfNeeded(permissions: Array<String>) {
        val requestsLocation = permissions.any {
            it == Manifest.permission.ACCESS_FINE_LOCATION || it == Manifest.permission.ACCESS_COARSE_LOCATION
        }
        val alreadyHasLocation = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

        if (requestsLocation && !alreadyHasLocation) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.location_disclosure_title)
                .setMessage(R.string.location_disclosure_body)
                .setNegativeButton(R.string.location_disclosure_cancel, null)
                .setPositiveButton(R.string.location_disclosure_continue) { _, _ -> permissionLauncher.launch(permissions) }
                .show()
        } else {
            permissionLauncher.launch(permissions)
        }
    }

    private fun rerunLatestAuditIfPossible() {
        val latest = PhoneCommandStore.latestReceipt() ?: return
        val group = latest.requiredPermissionGroup
        if (group != null && !PhonePermissionGate.hasRequiredPermissions(this, group)) return
        if (latest.requiresAuthorization && !AuditAuthorizationStore.isActiveScopeAuthorized(this)) return

        PhoneCommandCoordinator.handleCommand(this, latest.action, latest.sourceNodeId) { refreshed ->
            PhoneCommandStore.update(refreshed, this)
        }
    }
}
