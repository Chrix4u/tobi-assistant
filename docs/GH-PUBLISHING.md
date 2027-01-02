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

The Android PR and main workflows always build with an **ephemeral CI key**
and never receive the official signing secrets or attach an APK to a release. A release tag fails if the official keystore is absent and verifies the APK signature against the independently verified v0.3.0 public certificate SHA-256 d829c84923f885a92edd05f5885a5797f9a0f34e701630888d4c30c7e734bac4. An APK signed with a different certificate is refused. See scripts/verify_android_signer.py. The v0.1.0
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

## 6. Test-candidate releases (TA-001B)

Until the manual device acceptance gate passes (see
`docs/ACCESSIBILITY-TESTING-REPORT.md` §1C), releases publish as
**pre-releases**: the release-attachment workflows set `prerelease: true`; add a title carrying "TEST CANDIDATE" so
nobody mistakes it for an accepted build. The official APK (official
keystore, built locally because `TOBI_KEYSTORE_BASE64` is not configured)
and the CI-built portable zip are attached exactly as for 0.1.2; verify
every asset by download + SHA-256 before announcing.
