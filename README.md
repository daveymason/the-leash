![The Leash: Smartwatch & Phone Security by cyberdog.ie](img/the-leash-banner.jpg)

# The Leash — Wear OS Field Audit Console (`cyberdog.ie`)

**The Leash** is an open-source Wear OS and Android companion application built by **cyberdog.ie** for authorized wireless and local-network security posture audits.

A Wear OS smartwatch acts as an eyes-free wrist trigger and triage surface while the paired Android handset executes platform-permitted checks, fingerprints nearby wireless/BLE signals, tracks room-to-room diffs, and optionally pushes structured engagement JSON to **The Kennel (`cyberdog.ie`)**.

## Modules

- **`:contract`** — Shared Kotlin JVM module containing the Wear Data Layer wire contract, curated OUI/BLE threat fingerprinter, and deterministic CIS Controls v8 remediation engine.
- **`:wear`** — Jetpack Compose Wear OS operator console (`ie.cyberdog.theleash`) that dispatches audit commands over the Wear Data Layer (`/theleash/command`), receives handset acknowledgements and live Active Guard alerts (`/theleash/ack`, `/theleash/alert`), and powers Wear Tiles and Complication Data Sources.
- **`:mobile`** — Android companion dashboard (`ie.cyberdog.theleash`) that receives watch commands via `PhoneCommandListenerService`, gates runtime permissions, executes wireless/local posture collectors and Active Guard monitoring, persists AES-256-GCM encrypted history, and exports PDF/Markdown/JSON reports.
- **`:watchface`** — Standalone Wear OS Watch Face Format v2 watch face (`ie.cyberdog.theleash.watchface`, `android:hasCode="false"`) featuring the darkened Cyberdog emblem, live `Sniff` launcher/alert pill, reactive auto-crimson `SHIELD` ring, and 4 selectable HUD palettes.

## Building & Testing

```bash
# Compile, lint, and test all modules
./gradlew :contract:test :mobile:testDebugUnitTest :mobile:lintRelease :wear:lintRelease :watchface:lintRelease :mobile:assembleRelease :wear:assembleRelease :watchface:assembleRelease
```

> **Note on Wear OS deployment:** Deploy `:mobile` to your Android phone and `:wear` to your Wear OS watch separately. Both modules share `applicationId = "ie.cyberdog.theleash"` and must be signed with the same key for Wear Data Layer delivery.

## Roadmap

See [ROADMAP.md](ROADMAP.md) for product milestones and [todo.md](todo.md) for the phased engineering, security, and release plan.

## Authorized Use & Legal Notice

This software is strictly a defensive auditing utility intended solely for authorized security assessments on networks and devices you own or have written permission to evaluate. See [docs/PRIVACY_POLICY.md](docs/PRIVACY_POLICY.md) and [docs/TERMS_AND_DISCLAIMER.md](docs/TERMS_AND_DISCLAIMER.md) for full authorized-use, GDPR Data Controller, and liability terms.

## License

Licensed under the Apache License, Version 2.0 — see [LICENSE](LICENSE).
