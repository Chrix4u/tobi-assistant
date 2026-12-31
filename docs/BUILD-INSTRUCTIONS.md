# Build instructions — Tobi Assistant v0.1.0

Everything below was executed and verified on a clean Linux machine for the
Android APK and the Windows binaries; the Windows **installer** (Setup.exe)
must be compiled on Windows (one CI step does it automatically).

## 1. Android (Windows, macOS or Linux host)

Requirements: **JDK 17+ (a full JDK, not a JRE** — AGP's javac step needs
`jlink`/`javac`, which headless JREs lack; Temurin 17 is what CI uses) and
the **Android SDK** (platform 34, build-tools 34.0.0). No Android Studio
needed.

```bash
cd apps/android

# One-time SDK setup (skip if you already develop Android):
#   sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0"

export ANDROID_HOME=$HOME/android-sdk           # adapt
./gradlew :app:testReleaseUnitTest              # JVM unit tests
./gradlew :app:lintRelease                      # lint; accessibility checks are fatal
./gradlew :app:assembleRelease                  # -> app/build/outputs/apk/release/app-release.apk
```

Toolchain: Gradle 8.9, AGP 8.5.2, Kotlin 2.0.20, compileSdk 34, minSdk 24,
targetSdk 34. If Maven Central rate-limits your runner, the build already
falls back to a public mirror declared in `settings.gradle.kts`.

### Release signing

`assembleRelease` looks for `apps/android/keystore.properties` (git-ignored):

```properties
storeFile=/absolute/path/to/tobi-release.jks
storePassword=…
keyAlias=tobi
keyPassword=…
```

…or the environment variables `TOBI_KEYSTORE_FILE`, `TOBI_KEYSTORE_PASSWORD`,
`TOBI_KEY_PASSWORD`, `TOBI_KEY_ALIAS` (used by CI). Without either the release
APK is signed with the debug key (installable, not upgrade-stable).

Create a release keystore:

```bash
keytool -genkeypair -keystore tobi-release.jks -alias tobi \
  -keyalg RSA -keysize 2048 -validity 10950 \
  -dname "CN=Tobi Assistant, O=Lightworld Technologies Limited, C=GH"
```

**Keep this keystore forever** — updates must be signed with the same key.

The pilot's keystore was generated on 31 December 2026 and delivered
separately to the product owner together with its credentials. Treat it as
production-sensitive; rotate only with a managed key-migration plan.

## 2. Windows

Requirements: **.NET SDK 8** (LTS). To build *on* Windows:

```powershell
dotnet test core/dotnet/TobiAssistant.Core.Tests/TobiAssistant.Core.Tests.csproj -c Release
dotnet publish apps/windows/src/TobiAssistant/TobiAssistant.csproj -c Release -r win-x64 --self-contained true -o apps/windows/publish/win-x64
```

Cross-building from Linux/macOS also works (the project sets
`EnableWindowsTargeting=true`); the output runs only on Windows 10/11 x64.

### Installer (Windows only)

```powershell
# needs Inno Setup 6 (choco install innosetup)
powershell -ExecutionPolicy Bypass -File apps/windows/installer/build-installer.ps1
```

Produces `download/Tobi-Assistant-0.1.0-Setup.exe`,
`download/Tobi-Assistant-0.1.0-Portable-win-x64.zip` and `SHA256SUMS.txt`.
A WiX definition (`apps/windows/installer/TobiSetup.wxs`) is included for
teams that prefer MSI.

### Runtime prerequisites

- Self-contained build (recommended, what CI ships): **nothing** — the .NET 8
  Desktop Runtime is bundled.
- Framework-dependent build: .NET 8 Desktop Runtime.
- Speech: at least one Windows voice (present on stock Windows).
- OCR: the English fast model is bundled in `tessdata/`.

## 3. Test fixtures

```bash
python3 -I scripts/make_test_images.py                       # images (needs Pillow)
dotnet run --project tests/fixtures/pdf-fixture-gen -- tests/fixtures   # PDFs (Unicode font embedded)
python3 -I scripts/audit_android_deps.py                     # advisory audit (from apps/android)
```

## 4. CI / release

`.github/workflows/android.yml` and `windows.yml` run tests and build both
apps on every push; pushing a `v*` tag publishes a GitHub Release with the
APK, Setup.exe, portable zip and SHA-256 checksums. Configure repository
secrets `TOBI_KEYSTORE_BASE64`, `TOBI_KEYSTORE_PASSWORD`, `TOBI_KEY_PASSWORD`,
`TOBI_KEY_ALIAS` for release signing.
