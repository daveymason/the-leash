package ie.cyberdog.theleash.tile

import android.annotation.SuppressLint
import androidx.concurrent.futures.ResolvableFuture
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.ChipColors
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.presentation.MainActivity
import ie.cyberdog.theleash.presentation.WearStatusStore

class LeashTileService : TileService() {

    @SuppressLint("RestrictedApi")
    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val future = ResolvableFuture.create<TileBuilders.Tile>()
        val status = WearStatusStore.read(this)
        val deviceParams = requestParams.deviceConfiguration

        val statusColor = when (status.severity) {
            AuditSeverity.HIGH, AuditSeverity.CRITICAL -> 0xFFF97373.toInt()
            AuditSeverity.MEDIUM -> 0xFFE5A93B.toInt()
            AuditSeverity.LOW -> 0xFFD7B578.toInt()
            AuditSeverity.INFO -> 0xFF8BD49C.toInt()
        }
        val primaryColors = ChipColors(argb(0xFF9A6A0F.toInt()), argb(0xFFFFFFFF.toInt()))
        val secondaryColors = ChipColors(argb(0xFF1F2628.toInt()), argb(0xFFF4EEE3.toInt()))

        val contentColumn = LayoutElementBuilders.Column.Builder()
            .setWidth(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(actionChip(AuditAction.WIFI_DEEP_SCAN, primaryColors, deviceParams))
            .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(4f)).build())
            .addContent(actionChip(AuditAction.BT_RECON, primaryColors, deviceParams))
            .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(4f)).build())
            .addContent(actionChip(AuditAction.BASELINE_SNAPSHOT, secondaryColors, deviceParams))
            .build()

        val headerText = Text.Builder(this, "${status.severity.label.uppercase()} · ${status.headline}")
            .setTypography(Typography.TYPOGRAPHY_CAPTION2)
            .setColor(argb(statusColor))
            .setMaxLines(1)
            .build()

        val rootLayout = PrimaryLayout.Builder(deviceParams)
            .setResponsiveContentInsetEnabled(true)
            .setPrimaryLabelTextContent(headerText)
            .setContent(contentColumn)
            .build()

        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setTileTimeline(
                TimelineBuilders.Timeline.Builder()
                    .addTimelineEntry(
                        TimelineBuilders.TimelineEntry.Builder()
                            .setLayout(LayoutElementBuilders.Layout.Builder().setRoot(rootLayout).build())
                            .build(),
                    )
                    .build(),
            )
            .build()

        future.set(tile)
        return future
    }

    @SuppressLint("RestrictedApi")
    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> =
        ResolvableFuture.create<ResourceBuilders.Resources>().apply {
            set(ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION).build())
        }

    private fun actionChip(action: AuditAction, colors: ChipColors, deviceParams: DeviceParameters): CompactChip {
        val launchActivity = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(packageName)
            .setClassName(MainActivity::class.java.name)
            .addKeyToExtraMapping(
                MainActivity.EXTRA_AUDIT_ACTION,
                ActionBuilders.AndroidStringExtra.Builder().setValue(action.wireValue).build(),
            )
            .build()

        val clickable = ModifiersBuilders.Clickable.Builder()
            .setId("action_${action.wireValue}")
            .setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(launchActivity).build())
            .build()

        return CompactChip.Builder(this, action.title, clickable, deviceParams)
            .setChipColors(colors)
            .build()
    }

    companion object {
        private const val RESOURCES_VERSION = "1"
    }
}
