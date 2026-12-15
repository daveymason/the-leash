# Google Play Store Launch & Review Guide — The Leash (`cyberdog.ie`)

This guide covers everything required to publish **The Leash** (`ie.cyberdog.theleash`) under **Option A** (single **€5 paid Play Store listing** covering both Android Phone and Wear OS tracks, while GitHub/F-Droid hosts the open-source source & builds).

---

## 1. Signing & Build Architecture (Critical Wear OS Rules)

- **Identical `applicationId`:** Both `:mobile` and `:wear` use `ie.cyberdog.theleash` (mandatory for Wear Data Layer `MessageClient`).
- **Identical Signing Key:** Sign both `:mobile` and `:wear` `.aab` bundles with the **exact same upload keystore** (and enable Google Play App Signing on the single listing).
- **Distinct `versionCode` per Track:**
  - `:mobile` uses `10xxx` (`versionCode = 10001` for `1.0.0`)
  - `:wear` uses `20xxx` (`versionCode = 20001` for `1.0.0`)
  - Increment both in tandem on future releases (e.g., `10002` / `20002` for `1.0.1`).

### Generating the Upload Keystore (Run Locally, Never Commit)
```bash
keytool -genkey -v -keystore ~/secure-keys/theleash-upload.jks \
  -keyalg RSA -keysize 4096 -validity 10000 -alias theleash
```
Copy `keystore.properties.example` → `keystore.properties` (gitignored), fill in the path/passwords, and build signed Android App Bundles:
```bash
./gradlew :mobile:bundleRelease :wear:bundleRelease
```
Outputs:
- `mobile/build/outputs/bundle/release/mobile-release.aab` → Upload to **Main / Phone** track
- `wear/build/outputs/bundle/release/wear-release.aab` → Upload to **Wear OS** form-factor track (opt in under *Setup → Advanced settings → Form factors → Wear OS*)

---

## 2. Store Listing Positioning (Play Policy Compliance)

- **App Title:** `The Leash: Field Audit Console`
- **Short Description:** `Wear OS wrist trigger & encrypted site-audit console for authorized Wi-Fi, BLE & subnet checks.`
- **Terminology Guardrails:**
  - Emphasize **authorized site-auditing**, **wireless posture hygiene**, **BLE tracker/asset inventory**, and **CIS Controls v8 guidance**.
  - **Avoid** offensive terms in store metadata/screenshots (do not use "hacking", "jacking", "sniffer", "spy", or "IMSI catcher").
- **Privacy Policy & Terms URLs:** Publish [docs/PRIVACY_POLICY.md](PRIVACY_POLICY.md) to `https://cyberdog.ie/products/the-leash/privacy` and [docs/TERMS_AND_DISCLAIMER.md](TERMS_AND_DISCLAIMER.md) to `https://cyberdog.ie/products/the-leash/terms` **before** submitting.

---

## 3. Google Play Data Safety Form Answers (v1.0)

- **Does your app collect or share any of the required user data types?** → **No.** (All radio scans, baselines, and reports remain 100% local on the user's device; v1.0 has zero cloud telemetry or third-party SDKs.)
- **Is all data encrypted in transit?** → N/A (no off-device transmission).
- **Can users request data deletion?** → Users can wipe all locally encrypted data in-app via **Clear**.

---

## 4. Foreground Service & Location Review Declaration (+1 Week Buffer)

Google Play manually reviews Android 14+ Foreground Service types (`connectedDevice` and `location`) plus `ACCESS_FINE_LOCATION`. Prepare a **30–45 second unedited screen recording** (phone + watch side-by-side) showing:

1. Opening **The Leash** on the handset and showing the **Prominent Location Disclosure dialog** (`Why The Leash uses Location access`) before granting `ACCESS_FINE_LOCATION`.
2. Locking or pocketing the phone, then tapping **Wi-Fi Audit** on the Wear OS watch (or Wear OS Tile).
3. Showing the brief persistent notification (`The Leash · Running Wi-Fi Audit`) appear while the handset executes the sweep and returns haptic triage + findings back to the watch.
4. Showing the Rules of Engagement authorization checkbox before running **Subnet Census**.

**Suggested Play Console FGS Justification Text:**
> *The Leash is a companion field-auditing utility for network administrators and security consultants. When the user taps an audit action on their paired Wear OS watch while their phone is in their pocket, `AuditForegroundService` (`connectedDevice|location`) runs briefly (~5–15 seconds) with a visible status notification to execute the user-initiated Wi-Fi/BLE/cellular posture check and send the summary back to the watch over Wear Data Layer, then immediately stops.*

---

## 5. Wear OS App Quality Checklist (Manual Review)

Verify on a physical Wear OS watch (or small round 192dp emulator) before submitting:
- [ ] Splash screen renders cleanly with `logo_transparent` on dark background.
- [ ] All text and chips remain unclipped on `WearDevices.SMALL_ROUND`.
- [ ] Rotary crown/bezel scrolls both the main console and Findings Drill-Down screen.
- [ ] Wear OS Tile (`The Leash Triage`) previews cleanly and launches directly into the tapped audit action.
- [ ] Watch Face Complication (`The Leash Shield`) renders `OK` / `WARN` / `ALERT` / `LOST` cleanly, and `The Leash Sniff` opens the watch app on tap.
- [ ] Companion-missing state offers `"Open on phone"` (`RemoteActivityHelper`) cleanly.
- [ ] Capture at least **2 Wear OS screenshots** (round) + **4 Phone screenshots** + **512×512 hi-res icon** + **1024×500 feature graphic** for Play Console.

---

## 6. Standalone Watch Face Listing (`:watchface` — `ie.cyberdog.theleash.watchface`)

Google Play requires modern Wear OS 5+ watch faces using **Watch Face Format v2** (`minSdk = 34`, `android:hasCode="false"`, zero `.dex` files) to be published as their own separate Android App Bundle (`:watchface`) alongside `ie.cyberdog.theleash`:

- **Listing 1 — `ie.cyberdog.theleash`** (`:mobile` + `:wear`, €5 paid bundle): Provides the audit engine, Wear console, Tile, Active Guard alerts, and **3 live Complication Data Sources** (`The Leash Shield`, `The Leash Sniff`, `The Leash Phone Link`).
- **Listing 2 — `ie.cyberdog.theleash.watchface`** (`:watchface`, standalone Wear OS Watch Face, e.g., €1.99–€2.99 or free funnel into The Leash):
  - Pure WFF v2 declarative XML (`res/raw/watchface.xml`), `minSdk = 34`, zero `.dex` files (R8 removes generated `R.class`), OLED-safe Ambient mode, eligible for Google Play's **Watch Faces** store category.
  - Works **standalone** out of the box (4 HUD palettes, seconds sweep arc, darkened Cyberdog emblem, system fallbacks for Battery / Steps / Date).
  - Automatically binds its top **Sniff / Alert** pill, bottom-left **SHIELD** radial gauge (auto-crimson on alert/disconnect), and bottom-right **PHONE** link indicator to `ie.cyberdog.theleash` the moment The Leash is installed.
  - Build command: `./gradlew :watchface:bundleRelease` → `watchface/build/outputs/bundle/release/watchface-release.aab`
