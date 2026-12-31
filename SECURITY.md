# Security policy

## Threat model (pilot)

Tobi Assistant handles **confidential professional documents** (legal,
medical, academic). The pilot's security posture is deliberately simple and
auditable:

1. **No network surface.** The Android app declares no `INTERNET` permission —
   document content physically cannot leave the device. The Windows app makes
   no network calls at all. There is no account system and no telemetry.
2. **Untrusted document data.** All imported content is treated as data, never
   as instructions. Nothing inside a document is executed, and no scripting,
   embedding or launch actions are followed. PDF parsing runs with bounded
   image sizes and per-page error isolation.
3. **User-scoped storage only.** Data lives in app-private storage
   (Android) or `%AppData%` (Windows). No registry writes outside the user
   hive, no services, no drivers, no elevation.
4. **Explicit confirmation** for destructive actions (document deletion,
   delete-all-data) via accessible dialogs.
5. **Release signing.** Release builds are signed; the keystore is never
   committed (see docs/BUILD-INSTRUCTIONS.md). CI signing uses repository
   secrets. Verify artifacts against published SHA-256 checksums.

## Reporting a vulnerability

Email security@lightworldtech.example with details and reproduction steps.
Please do not open public issues for vulnerabilities. We aim to respond within
72 hours.

## Scanning

- Dependabot alerts are enabled for all package ecosystems (see
  `.github/dependabot.yml`).
- CI runs `dotnet list package --vulnerable --include-transitive` and an
  Android dependency audit on every push to `main`
  (`.github/workflows/security.yml`).
