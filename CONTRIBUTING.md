# Contributing to The Leash (`cyberdog.ie`)

Thank you for contributing to The Leash!

## Local Development Setup

1. **Prerequisites:** Android Studio (Ladybug or newer) with JDK 17+ and Android SDK 36 installed.
2. **Application ID parity:** Both `:mobile` and `:wear` MUST share the exact same `applicationId` (`ie.cyberdog.theleash`) and debug/release signing key so Google Play Services Wear Data Layer (`MessageClient`) routes messages between watch and phone.
3. **Deploying both modules:** Because legacy embedded `wearApp` packaging has been removed, deploy `:mobile` to your handset/emulator and `:wear` to your Wear OS watch/emulator using their separate run configurations in Android Studio (or via `./gradlew :mobile:installDebug :wear:installDebug`).

## Quality & Security Checks

Before opening a pull request, run:

```bash
./gradlew :mobile:lint :wear:lint :mobile:testDebugUnitTest
```

## Contribution Rules

- Never commit `local.properties`, keystores (`*.jks`, `*.keystore`), or real client network captures (SSIDs, BSSIDs, IPs, MACs).
- Keep all security and audit tooling strictly defensive and compliant with Android platform permissions and Google Play policies.
- Any new dependency added to `gradle/libs.versions.toml` is automatically checked against OSV advisories in CI.
