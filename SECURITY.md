# Security Policy

## Supported Versions

| Version | Supported |
| ------- | --------- |
| `main` / latest release | Yes |

## Reporting a Vulnerability

**Please do not open public GitHub issues for security vulnerabilities.**

If you discover a security vulnerability in The Leash (`:mobile` or `:wear`), please report it privately to:

- **Email:** security@cyberdog.ie
- **Include:** Affected module (`:mobile` or `:wear`), Android/Wear OS version, reproduction steps, and impact assessment.

We aim to acknowledge reports within 48 hours and provide a remediation timeline within 7 days.

## Security & Privacy Guarantees

- **Local-first processing:** Audit telemetry is collected and displayed locally on the authorized operator's handset.
- **No unencrypted backups:** `android:allowBackup="false"` and strict `data_extraction_rules.xml` prevent client audit data from being exported via cloud backup or ADB backup.
- **Scoped Wear IPC:** `PhoneCommandListenerService` only listens for `MESSAGE_RECEIVED` events matching `wear://*/theleash/`.

## Authorized Use Only

The Leash is built exclusively for **authorized defensive security audits, wireless posture assessments, and compliance reviews** (e.g., GDPR, NIS2, CRA, ISO 27001). Only run network or wireless assessments on infrastructure you own or have explicit written authorization to audit.
