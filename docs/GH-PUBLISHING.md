# Publishing the repository and building the official release artifacts

The repository lives at **https://github.com/Chrix4u/tobi-assistant**
(branch `main`). Pushing a `v*` tag makes both workflows run tests, build the
apps and attach artifacts to a GitHub Release automatically. Releases
**v0.1.0** (pilot), **v0.1.1** (TA-001A corrections) and **v0.1.2** (TA-001A second round: extraction rewrite, speech hardening, UI redesign, search & history) were published this
way. Artifact names are derived from the project versions (TA-001A P2-18) —
bump the version in `apps/android/app/build.gradle.kts` and
`apps/windows/src/TobiAssistant/TobiAssistant.csproj`, then tag.

This page documents the remaining owner-side setup and the future release
process.

## 1. Protect the main branch (directive §9)

Repository Settings → Branches → Add rule for `main`:
- Require pull request before merging (1 approval)
- Require status checks: the `Android CI` and `Windows CI` jobs

Also restrict who may push `v*` tags (Settings → Tags → ruleset).

## 2. Configure release signing secrets (Android)

Repository Settings → Secrets and variables → Actions → New repository secret:

| Secret | Value |
| --- | --- |
| `TOBI_KEYSTORE_BASE64` | `base64 -w0 tobi-release.jks` (keystore delivered privately to the product owner) |
| `TOBI_KEYSTORE_PASSWORD` | from the delivered `keystore.properties` |
| `TOBI_KEY_PASSWORD` | from the delivered `keystore.properties` |
| `TOBI_KEY_ALIAS` | `tobi` |

Until these are set, the Android workflow builds with an **ephemeral CI key**
and deliberately does NOT attach its APK to any release (an officially
keysigned APK must never be replaced by a CI-keysigned one). The v0.1.0
release APK was signed and attached directly by the implementation engineer
with the official keystore.

## 3. Releasing future versions

```bash
# bump versionCode/versionName in apps/android/app/build.gradle.kts and
# <Version> in apps/windows/src/TobiAssistant/TobiAssistant.csproj
# (artifact names are derived automatically — nothing else to edit), then:
git tag v0.2.0
git push origin v0.2.0
```

Both workflows then attach: the signed APK + `SHA256SUMS-android.txt`
(Android) and `Tobi-Assistant-<version>-Setup.exe` + `SHA256SUMS-windows.txt`
(Windows). Release notes: edit the release afterwards, or use
`generate_release_notes`.

## 4. Enable advisory scanning

Security tab → enable Dependabot alerts and code scanning. The repository
already carries `.github/dependabot.yml` (gradle + nuget + actions) and a
`Security scanning` workflow that fails the build on vulnerable NuGet
packages.

## 5. Windows code signing (recommended before public distribution)

v0.1.0 Windows binaries are not code-signed; Windows shows an "unknown
publisher" SmartScreen prompt on first run ("More info" → "Run anyway").
Purchase a code-signing certificate for Lightworld Technologies Limited and
add a `signtool` step to `windows.yml` after `build-installer.ps1`.
