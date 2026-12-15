package ie.cyberdog.theleash.presentation

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import androidx.wear.tooling.preview.devices.WearDevices
import ie.cyberdog.theleash.R
import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.presentation.theme.TheLeashTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var commandController: WearCommandController

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        setTheme(android.R.style.Theme_DeviceDefault)
        commandController = WearCommandController(this)
        commandController.start()
        handleTileActionIntent(intent)

        setContent {
            val activeSweep = commandController.state.isDispatching ||
                commandController.state.feedback.endsWith("running", ignoreCase = true)
            DisposableEffect(activeSweep) {
                if (activeSweep) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
            WearApp(commandController)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleTileActionIntent(intent)
    }

    override fun onDestroy() {
        commandController.stop()
        super.onDestroy()
    }

    private fun handleTileActionIntent(intent: Intent?) {
        val action = intent?.getStringExtra(EXTRA_AUDIT_ACTION)?.let(AuditAction::fromWireValue) ?: return
        intent.removeExtra(EXTRA_AUDIT_ACTION)
        commandController.sendAction(action)
    }

    companion object {
        const val EXTRA_AUDIT_ACTION = "ie.cyberdog.theleash.EXTRA_AUDIT_ACTION"
    }
}

@Composable
fun WearApp(commandController: WearCommandController) {
    WearApp(
        screenState = commandController.state,
        onActionClick = commandController::sendAction,
        onRefreshClick = commandController::refreshConnection,
        onOpenCompanionClick = commandController::openCompanionStoreOnPhone,
    )
}

@Composable
private fun WearApp(
    screenState: WearOperatorState,
    onActionClick: (AuditAction) -> Unit,
    onRefreshClick: () -> Unit,
    onOpenCompanionClick: () -> Unit,
) {
    var showingFindings by remember { mutableStateOf(false) }

    TheLeashTheme {
        if (showingFindings && screenState.highlights.isNotEmpty()) {
            LeashWearList(spacing = 6.dp) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(screenState.lastActionTitle, color = severityAccent(screenState.lastSeverity), fontWeight = FontWeight.Bold, fontSize = 13.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(4.dp))
                        Text(screenState.feedback, color = MaterialTheme.colors.onBackground, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                }
                items(screenState.highlights) { line ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colors.surface)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text(line, color = MaterialTheme.colors.onSurface, fontSize = 12.sp)
                    }
                }
                item {
                    WearActionChip("Back to console", primary = true, onClick = { showingFindings = false })
                }
            }
        } else {
            LeashWearList(spacing = 8.dp) {
                item { WearHeader(screenState) }

                if (screenState.highlights.isNotEmpty()) {
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            colors = ChipDefaults.secondaryChipColors(),
                            label = { Text("Findings (${screenState.highlights.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            secondaryLabel = { Text(screenState.highlights.first(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            onClick = { showingFindings = true },
                        )
                    }
                }

                items(AuditAction.entries.toList()) { action ->
                    WearActionChip(
                        label = action.title,
                        primary = action != AuditAction.BASELINE_SNAPSHOT,
                        enabled = !screenState.isDispatching,
                        onClick = { onActionClick(action) },
                    )
                }

                item {
                    if (screenState.isCompanionMissing) {
                        WearActionChip("Open on phone", primary = false, onClick = onOpenCompanionClick)
                    } else {
                        WearActionChip("Refresh link", primary = false, onClick = onRefreshClick)
                    }
                }
            }
        }
    }
}

@Composable
private fun LeashWearList(
    spacing: Dp,
    content: ScalingLazyListScope.() -> Unit,
) {
    val listState = rememberScalingLazyListState()
    val focusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Scaffold(
        timeText = { TimeText() },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colors.background)
                .padding(horizontal = 10.dp)
                .onRotaryScrollEvent { event ->
                    scope.launch { listState.scrollBy(event.verticalScrollPixels) }
                    true
                }
                .focusRequester(focusRequester)
                .focusable(),
            state = listState,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            verticalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
    }
}

@Composable
private fun WearActionChip(
    label: String,
    primary: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Chip(
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        colors = if (primary) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        onClick = onClick,
    )
}

@Composable
private fun WearHeader(screenState: WearOperatorState) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(id = R.drawable.logo_transparent),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(64.dp),
        )
        Spacer(Modifier.height(6.dp))
        Text("The Leash", color = MaterialTheme.colors.onBackground, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text("cyberdog.ie · Field Triage", color = MaterialTheme.colors.primary, fontSize = 11.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colors.surface)
                .padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            Column {
                Text(screenState.lastActionTitle, color = severityAccent(screenState.lastSeverity), fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                Text(screenState.feedback, color = MaterialTheme.colors.onSurface, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun severityAccent(severity: AuditSeverity): Color = when (severity) {
    AuditSeverity.HIGH, AuditSeverity.CRITICAL -> Color(0xFFF97373)
    AuditSeverity.MEDIUM -> Color(0xFFE5A93B)
    AuditSeverity.LOW -> Color(0xFFD7B578)
    AuditSeverity.INFO -> Color(0xFF8BD49C)
}

@Preview(device = WearDevices.SMALL_ROUND, showSystemUi = true)
@Composable
fun DefaultPreview() {
    WearApp(
        screenState = WearOperatorState(
            lastActionTitle = "BLE Sweep · High",
            feedback = "Flipper Zero detected",
            lastSeverity = AuditSeverity.HIGH,
            highlights = listOf("RF TOOL: Flipper Zero (-54 dBm)", "Apple AirTag / Find My (-66 dBm)"),
        ),
        onActionClick = {},
        onRefreshClick = {},
        onOpenCompanionClick = {},
    )
}
