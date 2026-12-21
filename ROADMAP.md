# The Leash — Roadmap

Product roadmap for **The Leash** (*Smartwatch & Phone Wireless Security Auditing Console* by [cyberdog.ie](https://cyberdog.ie)). See [todo.md](todo.md) for the granular engineering checklist.

---

## Immediate (`v1.0.0` — Google Play Store Launch)
- [x] **Official Cyberdog Obsidian & Gold Branding & Release Bundles:** Installed official `The Leash` adaptive launcher icons (`:mobile` & `:wear` on `#0D1012` Obsidian), generated Play Store graphics (`docs/play-store/play-store-icon-512.png`, `docs/play-store/play-store-feature-graphic-1024x500.png`), and built verified signed release `.aab` bundles (`:mobile`, `:wear`, `:watchface`).
- [ ] **Physical Watch + Phone Release Smoke Test:** Install and verify the built release `.aab` bundles on physical Wear OS + Android hardware (Wear Data Layer command/ACK roundtrip, Active Guard pocket foreground service, haptic alerts, Watch Face Format v2 complication tap-through, and PDF/Markdown/JSON report sharing).
- [ ] **Play Store Submission & Compliance Review:** Upload `docs/play-store/` graphics, Wear OS review screenshots (`img/`), foreground-service (`location` / `connectedDevice`) demo video (`img/leash.webm`), and launch paid tier (€5 one-time / supporter license) alongside Apache-2.0 source availability.
- [x] **CI Security Gates:** `.github/workflows/ci-security.yml` pinned to `daveymason/the-patroller@v0.3.0` alongside automated Maven OSV CVE scanning.

## Next (`v1.1.x` — Platform Modernization & CI Consolidation)
- **Migrate Maven CVE Audit to The Guardian:** Once **The Guardian** `v0.7.x` ships Gradle lockfile / `libs.versions.toml` parsing, replace the inline Python OSV script in `ci-security.yml` with `daveymason/the-guardian` for unified SARIF + CycloneDX SBOM compliance artifacts.
- **Wear Compose Material 3 Upgrade:** Migrate `:wear` from Wear Compose Material 2.5 (`1.4.1`) to Wear Compose Material 3 (`1.5+`) with adaptive round-screen layouts and refreshed haptic feedback patterns.
- **Design Token Sync:** Consume shared `cyberdog.ie` Obsidian & Gold tokens (`tokens.json` from **Fathead UI**) so native Android XML, Wear Compose, Watch Face Format v2, and web dashboards never drift visually.

## Later (`v1.2.x` — Enterprise & Suite Integration)
- **1-Tap "Push to The Kennel":** Opt-in authenticated webhook/API export sending signed wireless & local-network site audit snapshots from the Android companion directly into **The Kennel** Central Security Vault for MSPs and physical/wireless site assessments.
- **Scheduled Site Baseline Diffs:** Compare recurring office/site wireless audits over time to alert on rogue APs, new BLE tracking tags, or unexpected network hosts.
- **Team License / MDM Distribution:** Managed AppConfig support for corporate security teams deploying The Leash across field-assessment Android devices.
