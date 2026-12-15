# The Leash (:mobile) R8 / ProGuard Rules

# Preserve Wear OS Listener, Foreground Service, and FileProvider components referenced from AndroidManifest.xml
-keep class ie.cyberdog.theleash.wear.PhoneCommandListenerService { *; }
-keep class ie.cyberdog.theleash.wear.AuditForegroundService { *; }

# Preserve shared wire contract enums & wire values
-keep enum ie.cyberdog.theleash.contract.AuditAction { *; }
-keep enum ie.cyberdog.theleash.contract.AuditSeverity { *; }
-keep enum ie.cyberdog.theleash.contract.AuditPermissionGroup { *; }

# Strip verbose/debug Android logging in release builds so client SSIDs/BSSIDs/IPs never leak to logcat
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
