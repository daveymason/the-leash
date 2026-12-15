# The Leash (`cyberdog.ie`) — Product, Security & Release Roadmap

> **Product positioning:** Open-source, Wear OS-triggered wireless & local-network security posture auditing companion for authorized consultants and security auditors (`cyberdog.ie`). Paid Wear OS / Play Store distribution (€5) funds ongoing maintenance while keeping the source code transparent and auditable.
>
> **Current completion reality check:** ~40% of a shippable commercial v1.0. The Wear → Phone Wear Data Layer command loop, branding, and four initial collectors exist, but `:mobile` currently fails to compile, `DeviceCensusCollector` silently fails due to a missing permission, there is 1 confirmed dependency CVE, and persistence/reporting/Wear value-adds/OSS repo files are not yet built.

---

## Phase 0 — Security Remediation, Build Fixes & Open-Source Baseline (Blockers) — COMPLETED

Everything in this phase must be resolved before pushing the repository publicly or testing end-to-end.

- [x] **Fix `:mobile` Kotlin compilation errors in `CellTowerAuditCollector.kt`**
  - Replaced hidden `@SystemApi` `serviceState.isEmergencyOnly` and nonexistent `serviceState.isManualNetworkSelection` with `serviceState.state == ServiceState.STATE_EMERGENCY_ONLY` and `serviceState.isManualSelection`, plus explicit `SecurityException` guards and `ACCESS_COARSE_LOCATION` pairing to clear all 8 mobile Android Lint errors.
  - *Potential issues:* Android OEMs vary in what `ServiceState` exposes without `READ_PRECISE_PHONE_STATE` (a privileged permission); test on Samsung, Pixel, and non-SIM/Wi-Fi-only devices to avoid null/SecurityException regressions.

- [x] **Patch CVE-2022-2390 (`GHSA-cm6r-892j-jv2g`) & upgrade outdated dependencies**
  - Upgraded `play-services-wearable` from `18.0.0` → `20.0.1` (pulls patched `play-services-basement:18.9.0`), and bumped `core-ktx` (`1.17.0`), `appcompat` (`1.7.1`), `activity` / `activity-compose` (`1.10.1`), `material` (`1.12.0`), `constraintlayout` (`2.2.1`), `wear.compose` (`1.4.1`), `compose-bom` (`2025.05.00`), and `core-splashscreen` (`1.2.0`). Verified 0 known CVEs across all 142 resolved Maven artifacts via OSV.dev.
  - *Potential issues:* Jumping `wear.compose` further to Material 3 (`1.5+`/`1.7+`) or newer Compose BOMs later may require bumping Kotlin/AGP and adapting `ScalingLazyColumn` / `Chip` signatures.

- [x] **Replace deprecated `BIND_LISTENER` in `mobile/src/main/AndroidManifest.xml`**
  - Switched `PhoneCommandListenerService` from `<action android:name="com.google.android.gms.wearable.BIND_LISTENER" />` to `<action android:name="com.google.android.gms.wearable.MESSAGE_RECEIVED" />` with `<data android:scheme="wear" android:host="*" android:pathPrefix="/theleash/" />`.
  - *Potential issues:* Google Play Services drops messages if the `pathPrefix` or `scheme` does not match `WearCommandContract` exactly. Test cold-start delivery when the phone app is force-stopped or backgrounded.

- [x] **Disable unencrypted cloud/ADB backups of audit evidence**
  - Set `android:allowBackup="false"` on both `:mobile` and `:wear` manifests, and locked down `backup_rules.xml` and `data_extraction_rules.xml` to exclude all domains from cloud backup and device transfer.
  - *Potential issues:* Users switching phones will lose local audit history unless an explicit encrypted export/import flow is provided later.

- [x] **Change package / `applicationId` from `com.admin_voids.theleash` to `ie.cyberdog.theleash`**
  - Updated `namespace`, `applicationId`, and all Kotlin package/source trees in both `:mobile` and `:wear` (including unit and instrumented tests).
  - *Potential issues:* Wear OS Data Layer (`MessageClient`) ONLY routes messages between a watch app and phone app that share the **exact same `applicationId` and signing certificate**. Any mismatch between `:mobile` and `:wear` silently breaks communication.

- [x] **Remove deprecated `wearApp(project(":wear"))` from `mobile/build.gradle.kts`**
  - Removed `wearApp(project(":wear"))` to clear the AGP 9.0 deprecation warning.
  - *Potential issues:* Developers installing locally via Android Studio need to deploy `:mobile` and `:wear` run configurations separately (documented in `README.md` and `CONTRIBUTING.md`).

- [x] **Initialize Git repository & open-source governance files**
  - Initialized Git on `main`, added `.gitignore` (verifying `local.properties`, keystores, and build directories are ignored), `LICENSE` (Apache-2.0), `README.md`, `SECURITY.md`, and `CONTRIBUTING.md`.
  - *Potential issues:* Accidentally committing `local.properties`, signing keystores, or real client network captures in sample screenshots/tests would leak private data into permanent Git history.

- [x] **Set up automated vulnerability scanning (Java/Kotlin `npm audit` equivalent) & CI**
  - Added `.github/workflows/ci-security.yml` (runs `:mobile:lint`, `:wear:lint`, `:mobile:testDebugUnitTest`, and an automated OSV.dev CVE scan across all resolved Maven artifacts on every push, PR, and weekly cron) plus `.github/dependabot.yml` for weekly Gradle and GitHub Actions updates.
  - *Potential issues:* Ensure GitHub Actions has outbound access to `api.osv.dev` and monitor Dependabot PRs so Compose/Kotlin upgrades stay compatible.

---

## Phase 1 — Core Collector Fixes, Architecture & Authorization Guardrails — COMPLETED

Make all four existing audit actions actually work reliably, thread-safely, and legally on Android 11–16 devices.

- [x] **Extract shared `:contract` Gradle module**
  - Extracted `WearCommandContract` (with versioned `v1` ACK encoding/decoding, newline sanitization, capability constants), `AuditAction`, `AuditPermissionGroup`, `AuditSeverity`, `WearCommandAck`, and `WearCommandReceipt` into `:contract` (`ie.cyberdog.theleash.contract`), removed duplicated files from `:mobile` and `:wear`, and added JVM unit tests in `:contract:test`.
  - *Potential issues:* Keep wire format backwards-compatible if older watch/phone builds communicate; avoid adding heavy third-party serialization dependencies unless needed.

- [x] **Fix `DeviceCensusCollector.kt` silent failure & Android 10+ ARP restrictions**
  - Declared `android.permission.INTERNET` in `mobile/src/main/AndroidManifest.xml`, added an `AtomicBoolean` in-flight guard, updated host enumeration to cover full `/24` subnets and a gateway+local-IP-centered 128-host window on larger subnets, added open-port reporting (`80, 443, 22, 53, 445, 3389`), and replaced blocked `/proc/net/arp` reads with concurrent Android `NsdManager` mDNS/Bonjour discovery + reverse DNS.
  - *Potential issues:* Active TCP sweeps can trigger corporate IDS/IPS or NAC alerts; always keep the RoE authorization gate enabled before running on client networks.

- [x] **Fix concurrency & lifecycle bugs in `BluetoothAuditCollector.kt`**
  - Replaced `linkedMapOf` with `ConcurrentHashMap`, added an `AtomicBoolean` in-flight lock and 6.5s scan cooldown to respect Android's BLE scan throttle, wrapped `startScan`/`stopScan` in `SecurityException`/`IllegalStateException` handlers, and added BLE `ScanRecord` vendor (Bluetooth SIG Company ID), connectable flag, and service UUID count classification.
  - *Potential issues:* Android OEMs may vary in caching BLE scan names when `BLUETOOTH_CONNECT` is restricted; fallback to `ScanRecord.deviceName` handles this gracefully.

- [x] **Upgrade `WifiAuditCollector.kt` from single-connection readout to true Wi-Fi Deep Scan**
  - Added `LocationManager.isLocationEnabled` check and dummy BSSID (`02:00:00:00:00:00`) warning, kept active-connection profiling, and added surrounding `wifiManager.scanResults` analysis to classify Open/WEP/WPA1/TKIP/WPA2/WPA3/OWE/WPS suites, detect mixed-security Evil Twin SSIDs, report scan freshness age, and allow passive surrounding audits even when not connected to Wi-Fi.
  - *Potential issues:* Android enforces foreground Wi-Fi scan throttling (4 scans per 2 minutes) and may return cached results when the screen is off; scan freshness age is surfaced in evidence.

- [x] **Harden `CellTowerAuditCollector.kt` & reduce false positives**
  - Switched to async `TelephonyManager.requestCellInfoUpdate()` with cached fallback, added SIM vs. serving network PLMN parity check (flagging non-roaming mismatch), and downgraded single-cell indoor visibility to informational so only genuine anomalies (2G/3G downgrade, emergency-only, PLMN mismatch, invalid CID/TAC) trigger warnings.
  - *Potential issues:* Non-rooted Android apps cannot inspect baseband ciphering indicators (A5/0 null cipher) directly—kept the clear heuristic disclaimer in evidence.

- [x] **Add Wear-to-Phone node capability verification & command throttling**
  - Added `wear.xml` capabilities (`cyberdog_leash_handset` / `cyberdog_leash_watch`), updated `WearCommandController` to verify reachable nodes via `CapabilityClient` (distinguishing `"Phone linked"`, `"Companion missing"`, and `"Demo mode"`), and added per-action 2.5s command throttling in `PhoneCommandListenerService`.
  - *Potential issues:* If a user pairs a watch without installing the phone companion, adding a one-tap `"Open/Install on phone"` (`RemoteActivityHelper`) action in Phase 2 will make onboarding seamless.

- [x] **Add Engagement / Rules-of-Engagement (RoE) Authorization Gate**
  - Added `AuditAuthorizationStore` + Rules of Engagement card on the mobile dashboard (`activity_main.xml` / `MainActivity.kt`) allowing Engagement/Signed Letter ID entry or Self-Audit Mode confirmation, and enforced it in `PhoneCommandCoordinator` before running active subnet scans (`DEVICE_CENSUS`).
  - *Potential issues:* In Phase 3, bind this RoE metadata directly to persisted Engagement records and exported PDF/JSON reports.

- [x] **Update terminology for Play Store compliance & enterprise trust**
  - Renamed all UI labels and strings to enterprise defensive terminology: `Wi-Fi Audit`, `BLE Sweep`, `Subnet Census`, and `Cell Guard` (keeping internal `wireValue` identifiers stable).
  - *Potential issues:* Ensure future Play Store screenshots, descriptions, and Wear Tiles stay aligned with defensive compliance framing.

---

## Phase 2 — Signal Extraction & €5 Wear OS HCI Experience — COMPLETED

Raw MAC lists don't sell—operators pay €5 for instant, eyes-free signal extraction on their wrist.

- [x] **Curated High-Signal OUI & BLE Threat Fingerprinting Engine (Shared `:contract`)**
  - Built `DeviceFingerprinter.kt` in `:contract` (< 25 KB, zero file I/O, `O(1)` lookup) covering high-signal enterprise/IoT/audit OUIs (Espressif/ESP32, Raspberry Pi, Alfa/Realtek, Ubiquiti/UniFi, Cisco/Meraki, Aruba, Ruckus, MikroTik, Fortinet, Juniper/Mist, Hikvision/Dahua/Axis, Synology, TP-Link/Netgear/Asus, Apple/Samsung/Google), Locally Administered / Randomized MAC detection (`(b0 & 0x02) != 0`), and BLE Service UUID + Manufacturer-byte fingerprinting (Flipper Zero, Apple AirTag/Find My, Samsung SmartTag, Tile, Google Find My, Espressif ESP32/Marauder). Wired into both `WifiAuditCollector` and `BluetoothAuditCollector`.
  - *Potential issues:* BLE randomized MACs rotate every ~15 minutes, so BLE threat detection prioritizes Manufacturer Specific Data bytes and 16-bit Service UUIDs over OUI. Keep the signature map cleanly versioned in `:contract` so community PRs can extend high-signal prefixes without bloating the APK.

- [x] **Baseline & Diff Mode ("Site Snapshot")**
  - Built `SiteSnapshotStore.kt` and `AuditAction.BASELINE_SNAPSHOT` ("Lock Baseline") accessible from both the Wear OS watch/Tile and the mobile dashboard (`Lock baseline` / `Clear baseline`). Subsequent Wi-Fi, BLE, and Subnet sweeps report deltas (new Open/Evil Twin APs, new subnet hosts, and persistent BLE trackers observed across baseline + ≥ 90s elapsed).
  - *Potential issues:* In Phase 3, persist baselines and diff runs into encrypted Room/SQLCipher storage so baselines survive handset restarts.

- [x] **Eyes-Free Haptic Triage on Wear OS**
  - Added `WearHapticTriage.kt` and `VIBRATE` permission in `:wear`: 1 crisp pulse (`Clean/Low`), 2 sharp pulses (`Warn/Medium`), 3 rapid urgent pulses (`High/Critical`), plus subtle 25 ms dispatch confirmation.
  - *Potential issues:* Respect watch Do Not Disturb / touch-vibration settings; test waveform intensity on physical Pixel Watch / Galaxy Watch motors.

- [x] **Wi-Fi Scan Throttling UX (4 scans / 2 min reality)**
  - Added `WifiScanThrottleTracker.kt` tracking active `startScan()` calls in a rolling 120s window (4-scan budget), surfacing remaining budget or exact cooldown seconds + scan cache-age timestamp in both mobile evidence and watch ACK highlights, plus a Developer Options tip when throttled.
  - *Potential issues:* `WifiManager.startScan()` returns `false` when throttled; handled gracefully with cached `scanResults` and explicit cache-age labels.

- [x] **Wear OS Tile, Complication, Wrist Drill-Down & Asset Polish**
  - Added `LeashTileService` (1-tap Wi-Fi Audit, BLE Sweep, Lock Baseline + live posture header), `LeashComplicationService` (`SHORT_TEXT` watch face status badge with push-driven updates via `WearStatusStore`), swipe/button wrist **Findings Drill-Down** screen, rotary crown scrolling, `FLAG_KEEP_SCREEN_ON` during active sweeps, and `RemoteActivityHelper` `"Open on phone"` onboarding chip.
  - Moved raster logos to `drawable-nodpi/`, added `ic_launcher_monochrome.xml` to both `:wear` and `:mobile` adaptive icons, and removed unused `splash_icon.xml`.
  - *Potential issues:* Test circular bezel margins on physical round Wear OS hardware (41mm/45mm) prior to Google Play Wear OS quality review.

---

## Phase 3 — Mobile Audit Workbench, Encrypted Persistence & CIS Site-Audit Checklists — COMPLETED

Turn the mobile companion into a rock-solid field audit workbench grounded in real wireless/physical security hygiene (no inflated compliance claims).

- [x] **Persist Engagements, Snapshots & Diffs in Encrypted Local Storage**
  - Built `EncryptedAuditStore.kt` using hardware-backed **Android Keystore AES-256-GCM** (`AES/GCM/NoPadding`, randomized IV per write, atomic temp-file swap) storing up to 100 `PersistedAuditRecord` entries plus the locked `SiteBaseline` in `theleash_audit_ledger.enc`, wired into `PhoneCommandStore.kt` and `PhoneCommandCoordinator.kt`.
  - *Engineering win over SQLCipher:* Hardware-backed AEAD encryption with **0 new dependencies, 0 added CVE surface, and 0 native `.so` 16 KB ELF page-alignment risk** on Android 15/16.

- [x] **Foreground Service Execution for Pocket Operation**
  - Built `AuditForegroundService.kt` with Android 14+ `android:foregroundServiceType="connectedDevice|location"`, dynamic FGS type selection (only adds `LOCATION` when location permission is granted), silent low-importance notification channel, 25s safety watchdog, and graceful fallback inside `PhoneCommandListenerService.kt` if OS restricts background FGS start.
  - *Potential issues:* Still budget +1 week for Google Play's FGS + prominent disclosure review video in Phase 4.

- [x] **Phone-Side Triggers, History & Proactive Permission Onboarding**
  - Added 2×2 handset audit triggers (`Wi-Fi Audit`, `BLE Sweep`, `Subnet Census`, `Cell Guard`), encrypted history timeline + confirmed **Clear History**, and proactive **Sensor Readiness** onboarding card with a Google Play-compliant **Prominent Location Disclosure** dialog (`MaterialAlertDialogBuilder`) before requesting `ACCESS_FINE_LOCATION`.
  - *Potential issues:* On Android 13+, `POST_NOTIFICATIONS` is optional; if declined, the FGS still executes sweeps cleanly even when its status notification is suppressed.

- [x] **Deterministic Remediation Templates & Grounded Site-Audit Mapping**
  - Built `SiteAuditRemediationEngine.kt` in `:contract` mapping concrete Wi-Fi, BLE, Subnet, and Cellular evidence to **CIS Controls v8** (`CIS 1.1`, `1.2`, `4.1`, `4.8`, `12.1`, `12.2`, `12.6`) and wireless/physical RF site hygiene—with zero GDPR/NIS2/CRA overclaiming—and displayed guidance directly on the mobile dashboard and in exported reports.
  - *Potential issues:* Keep every rule strictly tied to observed evidence as new collectors or signatures are added.

- [x] **Local Branded Report Export (PDF, Markdown, JSON)**
  - Built `AuditReportExporter.kt` generating multi-page `cyberdog.ie` branded A4 PDFs (`PdfDocument` with `#9A6A0F` header banner), consultancy Markdown (`.md`), and schema-versioned (`1.0`) JSON (`.json`), shared via strictly scoped `FileProvider` (`<cache-path name="reports" path="reports/" />`) with path-traversal filename sanitization and 12-hour stale cache pruning.
  - *Potential issues:* Verify PDF pagination with 20+ sweep runs on physical devices before Play Store release.

---

## Phase 4 — Code Review, Optimization & Cleanup — COMPLETED
- [x] **Check for any redundant code**
  - Removed exact duplicate `mobile/src/main/res/values-night/themes.xml`, placeholder `ExampleUnitTest.kt`, unused `AuditAction.operatorSummary`, duplicated `sendAck(...)` across `PhoneCommandListenerService` & `AuditForegroundService` (unified into `PhoneCommandCoordinator.sendAck`), duplicated `errorReceipt(...)` across all 4 collectors (unified into `WearCommandReceipt.error(...)`), duplicated `PersistedAuditRecord` JSON serialization between `EncryptedAuditStore` & `AuditReportExporter`, and duplicated Wear rotary `ScalingLazyColumn` scaffolding + Tile chip builders.
- [x] **Check for code optimisations that could reduce the entire code diff**
  - Enabled **ViewBinding** in `:mobile` (eliminating 28 `lateinit var` + `findViewById` lines in `MainActivity.kt`), extracted reusable `Widget.TheLeash.Card` / `CardAlt` / `TextAppearance.TheLeash.CardLabel` XML styles in `themes.xml`, unified `CellTowerAuditCollector`'s 2 duplicate network-type maps into one table, and compacted `DeviceFingerprinter`'s curated OUI registration table without losing a single prefix.
- [x] **Do a final check on code reviews for best quality code**
  - Fixed a real `ExecutorService` thread leak in `WearCommandController.kt` (now cleanly calls `remoteExecutor.shutdownNow()` in `stop()`), fixed `AuditForegroundService.kt` concurrent `startId` shutdown logic (`finishOneTask()` stopping only when `inFlightTasks` reaches `0`), and eliminated all Kotlin compiler warnings across `:contract`, `:mobile`, and `:wear`.
- [x] **How could we reduce 10% of the codebase? (Target exceeded: -15.3%)**
  - Reduced total source size (`contract/src/main`, `mobile/src/main`, `wear/src/main` Kotlin + XML) from **6,535 lines → 5,538 lines (-997 lines, -15.3%)** with zero feature loss, 0 compiler warnings, 0 lint errors, and all unit tests passing.

## Phase 5 — Hardening, QA, €5 Monetization (Option A) & Launch

- [x] **Enable R8 Shrinking, Release Signing & 16 KB Page-Size Verification**
  - Enabled `isMinifyEnabled = true` and `isShrinkResources = true` in both `:mobile` (`2.90 MB` release APK) and `:wear` (`3.26 MB` release APK), added ProGuard keep rules (`proguard-rules.pro`) + `res/raw/keep.xml` protecting `android_wear_capabilities` from R8 resource stripping, externalized release signing (`keystore.properties.example` + CI env vars), assigned distinct Play Console `versionCode` ranges (`10001` mobile / `20001` wear), and verified **16 KB ELF alignment (`p_align = 0x4000`)** across all 64-bit native `.so` binaries (`0` native libs in mobile, `16KB_OK` in wear).
  - *Remaining human step:* Generate your private upload keystore (`keytool`), create local ignored `keystore.properties`, and smoke-test signed release builds on physical watch + phone hardware.

- [x] **Expand Automated Unit Tests & CI Release Gates**
  - Unit tests cover `:contract` (`WearCommandContractTest`, `DeviceFingerprinterTest`, `SiteAuditRemediationEngineTest`) and `:mobile` (`AuditCollectorsUnitTest`, `PhaseTwoEnginesUnitTest`, `PhaseThreeReportingUnitTest`); updated `.github/workflows/ci-security.yml` to run `:contract:test`, `:mobile:testDebugUnitTest`, `:lint`, `:lintRelease`, `:assembleRelease`, and OSV CVE auditing on every push/PR.

- [x] **Prepare Option A Monetization & Play Store Compliance Pack (`ie.cyberdog.theleash`)**
  - Locked identical `applicationId` (`ie.cyberdog.theleash`) across Phone + Wear tracks with distinct `versionCode` series (`10001` / `20001`), created `docs/PRIVACY_POLICY.md` and `docs/PLAY_STORE_LAUNCH_GUIDE.md` (covering €5 single-listing setup, Data Safety answers, FGS review video script, and Wear OS quality checklist).
  - Fixed all Play-relevant Wear release lint warnings (`tile_preview.xml` Tile preview metadata, `LeashComplicationService` launch flags, `wear/res/xml/data_extraction_rules.xml`, and removed 20 dead legacy bitmap icons).

- [ ] **Operator Go-Live Actions (External to Repo — Requires Your Accounts & Hardware)**
  - [x] Generate private upload keystore (`keytool`) and back it up securely (never commit) — generated at `~/secure-keys/theleash-upload.jks` and signed all 3 `.aab` bundles.
  - [ ] Smoke-test signed `release` builds on physical Android phone + Wear OS watch (verify R8 didn't break Wear Data Layer, Tile, Complication, Keystore AES-GCM persistence, PDF share, and pocket FGS execution).
  - [x] Publish `docs/PRIVACY_POLICY.md` live at `https://cyberdog.ie/products/the-leash/privacy` and `docs/TERMS_AND_DISCLAIMER.md` at `https://cyberdog.ie/products/the-leash/terms`.
  - [ ] Upload Play Store assets (`img/` screenshots, 512×512 icon, 1024×500 feature graphic) + 30–45s screen recording for Android 14+ Foreground Service & Location review.
  - [ ] Push public open-source repo to GitHub, upload signed Phone + Wear `.aab` bundles (`ie.cyberdog.theleash`) and Watch Face `.aab` (`ie.cyberdog.theleash.watchface`) to Google Play Console, and budget +1 week for Wear OS + FGS manual review.

---

## Standalone Post-v1.0 Track — 1-Tap "Push to The Kennel" (Open-Core Cloud Bridge)

> **Deferred by design:** Cloud sync, API key lifecycle, offline retry queues, and SaaS schema versioning are isolated here so v1.0 ships fast, lean, and 100% local first. On-device LLM inference remains cut; AI synthesis and team compliance reporting live server-side in **The Kennel (`cyberdog.ie`)**.

- [ ] **1-Tap "Push to The Kennel" Webhook / API Integration (Standalone)**
  - Add a **The Kennel / Webhook** settings screen in `:mobile` where operators configure an endpoint URL (defaulting to `https://kennel.cyberdog.ie/api/v1/ingest` or a self-hosted/LAN Ollama webhook) and an API key / Bearer token stored securely via Android Keystore (`EncryptedSharedPreferences` / Tink).
  - Reuse the v1.0 local JSON engagement export schema (RoE ref, snapshots, diffs, fingerprinted findings) with an offline outbox queue (WorkManager with exponential backoff), explicit operator confirmation before upload, and delivery receipt state (`Synced` / `Queued` / `Failed`).
  - Enforce **HTTPS-only** by default (`network_security_config.xml`), with an explicit opt-in toggle only for private RFC1918 LAN webhooks.
  - *Potential issues:*
    - Untrusted radio strings (SSIDs, BLE names, mDNS hostnames) must be sanitized and treated as inert data server-side to prevent prompt injection / XSS in The Kennel dashboards.
    - Token revocation, schema version skew between app and SaaS, and intermittent connectivity during onsite audits require idempotency keys (`engagementId + snapshotId`) so retries never duplicate reports.
    - Adding cloud sync will require updating the Google Play **Data Safety** form (disclosing optional user-initiated transmission to a user-configured endpoint).
