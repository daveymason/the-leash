# Privacy Policy & Authorized Use Notice — The Leash (`cyberdog.ie`)

**Effective Date:** December 2026  
**Publisher:** cyberdog.ie (Ireland)  
**Product Page:** https://cyberdog.ie/products/the-leash  
**Application IDs:** `ie.cyberdog.theleash` (Android Mobile & Wear OS) and `ie.cyberdog.theleash.watchface` (Wear OS Watch Face)  
**Contact:** security@cyberdog.ie  

> **Important:** By installing or using **The Leash** or **The Leash Tactical HUD**, you agree to both this Privacy Policy (`https://cyberdog.ie/products/the-leash/privacy`) and the full [Terms of Use & Authorized Use Disclaimer](TERMS_AND_DISCLAIMER.md) (`https://cyberdog.ie/products/the-leash/terms`).

---

## 1. Core Privacy Principle: 100% Local Processing

**The Leash and The Leash Tactical HUD watch face do not collect, transmit, sell, or share any personal data, location data, or network audit results with cyberdog.ie or any third party.**

In v1.0, all wireless posture audits, BLE fingerprinting, local subnet discovery, cellular radio checks, and report generation happen **strictly on your own Android handset and paired Wear OS smartwatch**. The standalone watch face (`ie.cyberdog.theleash.watchface`) is a resource-only Watch Face Format v2 package (`android:hasCode="false"`) that executes no code, requests no permissions, and reads only system or user-selected watch face complications locally on the watch. Neither package contains analytics SDKs, ad networks, crash-reporting telemetry, or cloud backend connections.

---

## 2. Permissions We Request and Why

Android requires specific runtime permissions so authorized security auditors and network administrators can inspect local wireless posture:

| Permission | Purpose | Stored / Shared? |
| :--- | :--- | :--- |
| `ACCESS_FINE_LOCATION` & `ACCESS_COARSE_LOCATION` | Required by Android to read Wi-Fi SSID/BSSID security capabilities and serving cellular tower telemetry during user-initiated sweeps (including sweeps triggered from your paired Wear OS watch). | Never transmitted. Wi-Fi/cell audit summaries stay encrypted on-device. |
| `NEARBY_WIFI_DEVICES` | Required on Android 13+ to inspect local Wi-Fi state alongside Location access. | Local only. |
| `BLUETOOTH_SCAN` & `BLUETOOTH_CONNECT` | Used solely during user-initiated 5-second BLE sweeps to fingerprint nearby BLE broadcasts (e.g., vendor/tracker/RF tool signatures). | Local only. |
| `READ_PHONE_STATE` | Used during user-initiated Cell Guard checks to inspect serving radio generation (2G/3G/LTE/5G) and carrier operator parity. | Local only. |
| `INTERNET` & `ACCESS_NETWORK_STATE` | Used strictly for local-subnet TCP reachability probes and mDNS service discovery during user-authorized **Subnet Census** runs. The Leash makes zero outbound internet requests. | Local subnet only. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `FOREGROUND_SERVICE_LOCATION`, `POST_NOTIFICATIONS` | Allows a brief persistent notification while executing a sweep triggered from your paired Wear OS watch while the phone is locked in your pocket. | Local only. |
| `VIBRATE` (Wear OS) | Provides eyes-free haptic triage pulses for audit results. | N/A. |

---

## 3. On-Device Encryption, Retention & Sole Data Controller Notice

- **At-rest encryption:** Completed audit runs and locked site baselines are encrypted locally using hardware-backed **Android Keystore AES-256-GCM** (`theleash_audit_ledger.enc`).
- **No cloud/ADB backups:** `android:allowBackup="false"` and strict `data_extraction_rules.xml` prevent Android cloud backup or device-to-device transfer from copying stored audit records off your handset.
- **User-initiated export:** When you tap **Export PDF**, **Markdown**, or **JSON**, the app writes an ephemeral file into private app cache (`cache/reports/`), shares it only with the target app you explicitly choose via Android's share sheet (`FileProvider`), and automatically prunes stale temporary exports.
- **Full deletion:** Tap **Clear** inside the **Encrypted audit history & export** card at any time (or uninstall the app) to permanently erase all stored audit data and baselines.
- **GDPR / Data Controller Responsibility:** Because `cyberdog.ie` has zero access to any network identifiers, SSIDs, BSSIDs, BLE MAC addresses, hostnames, or reports captured on your device, **you (the user)** are the sole Data Controller under the EU GDPR, Irish Data Protection Act 2018, and any applicable local privacy laws for any data you choose to scan, store, or export.

---

## 4. Defensive Scope Only — No Offensive Capability

**The Leash** is strictly a **defensive visibility and posture-auditing utility** built exclusively on standard, unprivileged Android platform APIs. It **does not** contain and **cannot** perform Wi-Fi cracking, packet injection, deauthentication attacks, Bluetooth hijacking ("bluejacking"/"bluesnarfing"), man-in-the-middle interception, or unauthorized exploitation.

---

## 5. Authorized Use, User Responsibility & Limitation of Liability

1. **Authorized Use Only:** You must use **The Leash** solely on wireless networks, local subnets, devices, and physical premises that you own or have explicit, prior written permission to audit. Active local subnet discovery (**Subnet Census**) is gated behind an explicit in-app Rules of Engagement confirmation and must never be run on unauthorized third-party networks.
2. **Sole Legal Responsibility:** You are solely responsible for complying with all applicable local, national, and international laws—including, without limitation, the **Irish Criminal Justice (Offences Relating to Information Systems) Act 2017**, the **EU Directive 2013/40/EU on Attacks Against Information Systems**, the **UK Computer Misuse Act 1990**, the **US Computer Fraud and Abuse Act (CFAA)**, and applicable telecommunications and data-protection statutes.
3. **No Warranty ("AS IS"):** Provided under the Apache License 2.0 on an **"AS IS" and "AS AVAILABLE"** basis without warranties of any kind. Radio and cellular heuristics are informational only and **do not guarantee** detection of every rogue access point, tracking device, or cellular anomaly. Do not rely on this app as a sole personal-safety system or formal regulatory compliance certification.
4. **Exclusion of Liability & Indemnification:** To the maximum extent permitted by applicable law, **cyberdog.ie**, its founders, maintainers, and open-source contributors accept **zero liability** for any direct, indirect, incidental, consequential, criminal, civil, or regulatory damages, claims, fines, or losses arising from your use or misuse of the software, unauthorized scanning, or actions taken in reliance on its output. You agree to indemnify and hold harmless **cyberdog.ie** and its contributors from any third-party claims, legal proceedings, or costs resulting from your unauthorized or unlawful use of the software.

See the full [Terms of Use & Authorized Use Disclaimer](TERMS_AND_DISCLAIMER.md) for governing law and complete legal terms.

---

## 6. Open-Source Transparency & Contact

**The Leash** is open source under the Apache License 2.0. Anyone may inspect the complete source code to verify these privacy and defensive-scope guarantees.

For privacy inquiries, legal notices, or security disclosures, email **security@cyberdog.ie**.
