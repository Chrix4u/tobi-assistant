# Liblouis 3.40.0: offline contracted and linear-maths Braille

Owner approved the compliant integration on 2 January 2027. This is a QA
candidate, not certification of all Braille languages, all mathematical
notation, embossers or physical screen readers.

## Package and corresponding source

- Upstream release: https://github.com/liblouis/liblouis/releases/tag/v3.40.0
- Source archive: `liblouis-3.40.0.tar.gz` SHA-256
  `0527738de38be935dca6e9e0031d4700a07cb4ccf6e078939f330268bd482231`.
- Official Windows x64 archive SHA-256
  `3a72c502598f3eff4692a26421754491818b280f6b8f858ef148baaa1d076bb6`.
  Only its shared DLL is installed, not the command-line tools. The Android
  shared library is compiled from the exact source with NDK r27c
  (`27.2.12479018`), Android API 24, 32-bit Unicode code points, separate
  unversioned SONAME, 16 KiB page alignment. The JNI bridge is separate and
  its source is in `apps/android/native/tobi_louis_jni.c`.
- The script stages only the recursively included nine reviewed UEB tables.
  Each table retains its individual copyright and LGPL notice. The full
  unmodified source archive, AUTHORS, COPYING, COPYING.LESSER, README and an
  explicit Liblouis notice travel with the Windows installer and Android APK
  inside `liblouis/licenses`. They are accessible in the installed Windows
  folder, or by opening an APK as an archive under `assets/liblouis/licenses`.
  Inside the APK the archive is named `liblouis-3.40.0.tar.gz.bin` to prevent
  Android packaging from consuming the final `.gz` suffix. Extract it and
  remove `.bin`; its bytes and SHA-256 are identical to the upstream archive.
  The actual APK and on-device asset are both checked against that digest.
  Tobi's complete application and JNI build source is published in this
  repository. Release notes must identify the exact source commit.
- The library and selected tables use LGPL-2.1-or-later. Full licensing
  materials ship, not only a link. Tobi permits modification of the LGPL
  component and reverse engineering of the combined app for debugging such
  modifications. No software EULA may contradict that permission.

## Build from the exact source

Windows x64 (Python 3.12):

```powershell
python scripts/prepare_liblouis.py windows --output apps/windows/src/TobiAssistant/liblouis
dotnet test core/dotnet/TobiAssistant.Core.Tests/TobiAssistant.Core.Tests.csproj -c Release
powershell -ExecutionPolicy Bypass -File apps/windows/installer/build-installer.ps1
```

Set `TOBI_LIBLOUIS` to the staging directory to run the native tests explicitly.
The CI Windows job does this automatically; it fails if the requested
native library or a selected table cannot be loaded.

Linux or WSL for Android (Python 3.12, make, standard Linux build tools,
Android SDK and NDK r27c):

```sh
sdkmanager "ndk;27.2.12479018"
python3 scripts/prepare_liblouis.py android --ndk "$ANDROID_HOME/ndk/27.2.12479018" \
  --output apps/android/app/build/generated/tobi-liblouis
cd apps/android
./gradlew :app:assembleDebug
```

The script verifies both archive digests, builds all four APK ABIs, and checks
the JNI bridge depends on the separately packaged `liblouis.so`. Debug
installs use a separate application ID and developer-owned signing key;
Lightworld's production key is neither required nor distributed.
A full release requires the existing official Android key; debug builds are
not official updates. The Android CI emulator test invokes actual bundled JNI
translation and back-translation; host JVM testing and cross-compilation are
additional, separate evidence.

## Replace or modify Liblouis

Windows: exit Tobi, install a compatible DLL and reviewed UEB tables in an
independent directory containing the DLL and `tables/`. Set the
`TOBI_LIBLOUIS` environment variable to that directory and restart.
Alternatively replace the installed shared DLL and tables; the original
application source is not required to replace the library. Tobi reads the
library's reported widechar size rather than assuming 16 bits.

Android: unpack the provided corresponding source archive and make your
changes, rebuild for the desired ABI with the NDK using the documented
`--enable-ucs4` configuration and unversioned shared library, or use the
local copy of `scripts/prepare_liblouis.py` in a source checkout. To rebuild
the modified library through that script, replace the local cache tarball
with your modified source archive retaining the top-level
`liblouis-3.40.0/` directory, and update the source SHA-256 in your local
script to your new archive's digest. Pass `--cache` with that directory.
The build includes that modified corresponding source and notices in the
local APK. Modify the JNI bridge if desired, rebuild the debug package with
your own key, and install alongside the official app. Never use a locally
modified package as an official Lightworld update. This is a developer
rebuild, not an on-device foreign-code loader.

## Supported workflow and limitations

Open Braille → Convert. Select English UEB Grade 2 (contracted) or English
UEB Grade 1 / linear maths. Both text-to-cells and Unicode-cells-to-text
invoke Liblouis offline. For example, “the people of the world” contracts to
`⠮⠀⠏⠀⠷⠀⠮⠀⠸⠺` and `2 + 3 = 5` in linear UEB to
`⠼⠃⠀⠐⠖⠀⠼⠉⠀⠐⠶⠀⠼⠑`. The engine preserves line boundaries,
rejects mismatched input and incomplete native transactions, and blocks
export for characters outside the validated built-in UEB repertoire. It never
relabels an uncontracted built-in result as contracted. The built-in chord
editor and eight-dot converter remain available even if Liblouis fails.

The UEB maths rules are included by the full UEB Grade 1 table; the auxiliary
`en-ueb-math.ctb` file is not an independent general-purpose translation
table. Only linear expressions have an acceptance fixture here. Advanced
mathematical layout, Nemeth, Ghanaian language codes, physical Braille
hardware, JAWS and TalkBack remain separate real acceptance gates.
