# The Leash (:wear) R8 / ProGuard Rules

# Preserve Wear Tile and Watch Face Complication providers referenced from AndroidManifest.xml
-keep class ie.cyberdog.theleash.presentation.WearAlertListenerService { *; }
-keep class ie.cyberdog.theleash.tile.LeashTileService { *; }
-keep class ie.cyberdog.theleash.complication.LeashComplicationService { *; }
-keep class ie.cyberdog.theleash.complication.LeashInsightComplicationService { *; }
-keep class ie.cyberdog.theleash.complication.LeashLinkComplicationService { *; }

# Preserve shared wire contract enums & wire values
-keep enum ie.cyberdog.theleash.contract.AuditAction { *; }
-keep enum ie.cyberdog.theleash.contract.AuditSeverity { *; }

# Strip verbose/debug Android logging in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
