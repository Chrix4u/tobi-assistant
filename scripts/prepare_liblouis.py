#!/usr/bin/env python3
"""Prepare a pinned, replaceable Liblouis distribution with corresponding source."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import tarfile
import tempfile
from urllib.request import urlopen
import zipfile

VERSION = "3.40.0"
BASE_URL = f"https://github.com/liblouis/liblouis/releases/download/v{VERSION}/"
SOURCE_NAME = f"liblouis-{VERSION}.tar.gz"
ANDROID_SOURCE_NAME = SOURCE_NAME + ".bin"  # Preserve gzip bytes: Android packaging can consume a final .gz suffix.
SOURCE_SHA = "0527738de38be935dca6e9e0031d4700a07cb4ccf6e078939f330268bd482231"
WINDOWS_NAME = f"liblouis-{VERSION}-win64.zip"
WINDOWS_SHA = "3a72c502598f3eff4692a26421754491818b280f6b8f858ef148baaa1d076bb6"
TABLES = ["en-ueb-g1.ctb", "en-ueb-g2.ctb"]

def download(name, digest, cache):
    target = cache / name
    if not target.exists():
        with urlopen(BASE_URL + name, timeout=90) as response, target.open("wb") as out:
            shutil.copyfileobj(response, out)
    if hashlib.sha256(target.read_bytes()).hexdigest() != digest:
        raise RuntimeError(f"SHA-256 mismatch: {name}")
    return target

def tables(src, destination):
    destination.mkdir(parents=True, exist_ok=True)
    seen = set()
    def visit(name):
        if name in seen:
            return
        if Path(name).name != name:
            raise RuntimeError("Nonlocal table include is not permitted")
        seen.add(name)
        file = src / name
        data = file.read_text(encoding="utf-8")
        if "GNU Lesser General Public" not in data:
            raise RuntimeError(f"Table license requires review: {name}")
        for line in data.splitlines():
            match = re.match(r"^\s*include\s+([^\s#]+)", line)
            if match:
                visit(match.group(1))
        shutil.copyfile(file, destination / name)
    for name in TABLES:
        visit(name)
    return sorted(seen)

def run(args, cwd, env=None):
    subprocess.run([str(arg) for arg in args], cwd=cwd, env=env, check=True)

def unpack_source(archive, work):
    with tarfile.open(archive, "r:gz") as tar:
        # The SHA-verified source is additionally extracted with the safe data filter.
        tar.extractall(work, filter="data")
    return work / f"liblouis-{VERSION}"

def notices(src, archive, output, platform, table_files):
    compliance = output / "licenses"
    compliance.mkdir(parents=True, exist_ok=True)
    for name in ("COPYING", "COPYING.LESSER", "AUTHORS", "README"):
        shutil.copyfile(src / name, compliance / name)
    asset_name = ANDROID_SOURCE_NAME if platform == "android" else SOURCE_NAME
    shutil.copyfile(archive, compliance / asset_name)
    (compliance / "LIBLOUIS-NOTICE.txt").write_text(
        f"Tobi Assistant uses Liblouis {VERSION} as a separate shared library.\n"
        "Liblouis and the selected tables are LGPL-2.1-or-later. Copyright notices are preserved in the source and tables.\n"
        f"Upstream: {BASE_URL}\nCorresponding upstream source: {asset_name}\nSHA-256: {SOURCE_SHA}\n"
        + (f"Android: extract {asset_name} and remove the .bin suffix to recover the exact {SOURCE_NAME}.\n" if platform == "android" else "") +
        f"Platform: {platform}. Selected tables: {', '.join(table_files)}.\n"
        "Tobi does not restrict reverse engineering for debugging modifications to the LGPL library. "
        "For replacement and rebuild instructions see docs/LIBLOUIS-DISTRIBUTION.md in the public Tobi source repository.\n"
        "Reproducible build integration: https://github.com/Chrix4u/tobi-assistant\n",
        encoding="utf-8")

def linux_build(src, output):
    run(["./configure", "--enable-ucs4", "--disable-static", "--without-yaml"], src)
    run(["make", "-j4", "-C", "gnulib"], src)
    run(["make", "-j4", "-C", "liblouis"], src)
    shutil.copyfile(src / "liblouis/.libs/liblouis.so", output / "liblouis.so")

ANDROID_ABIS = {
    "arm64-v8a": ("aarch64-linux-android", "aarch64-linux-android"),
    "armeabi-v7a": ("arm-linux-androideabi", "armv7a-linux-androideabi"),
    "x86": ("i686-linux-android", "i686-linux-android"),
    "x86_64": ("x86_64-linux-android", "x86_64-linux-android")
}

def android_build(src, output, ndk, abis):
    toolchain = ndk / "toolchains/llvm/prebuilt/linux-x86_64/bin"
    wrapper = Path(__file__).resolve().parents[1] / "apps/android/native/tobi_louis_jni.c"
    for abi in abis:
        host, target = ANDROID_ABIS[abi]
        build = src.parent / ("build-" + abi)
        build.mkdir()
        cc = toolchain / (target + "24-clang")
        if not cc.is_file():
            raise RuntimeError("NDK r27c toolchain missing: " + str(cc))
        env = dict(os.environ, CC=str(cc), AR=str(toolchain / "llvm-ar"),
                   RANLIB=str(toolchain / "llvm-ranlib"), STRIP=str(toolchain / "llvm-strip"),
                   CFLAGS="-O2 -fPIC", LDFLAGS="-Wl,-z,max-page-size=16384")
        run([src / "configure", "--host=" + host, "--enable-ucs4", "--disable-static", "--without-yaml"], build, env)
        run(["make", "-j4", "-C", "gnulib"], build, env)
        # An unversioned shared-library SONAME is suitable for Android APK native libraries.
        run(["make", "-j4", "-C", "liblouis", "liblouis_la_LDFLAGS=-no-undefined -avoid-version"], build, env)
        target_dir = output / "jniLibs" / abi
        target_dir.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(build / "liblouis/.libs/liblouis.so", target_dir / "liblouis.so")
        run([cc, "-O2", "-fPIC", "-shared", "-Wl,-z,max-page-size=16384",
             "-I" + str(build / "liblouis"), wrapper,
             "-L" + str(target_dir), "-llouis", "-o", target_dir / "libtobi_louis_jni.so"], build)
        # Pin the dynamic dependency to the packaged, replaceable library.
        dynamic = subprocess.check_output([str(toolchain / "llvm-readelf"), "--dynamic", str(target_dir / "libtobi_louis_jni.so")], text=True)
        if "[liblouis.so]" not in dynamic:
            raise RuntimeError("Unexpected Liblouis JNI dynamic dependency")
        for file in target_dir.glob("*.so"):
            run([toolchain / "llvm-strip", "--strip-unneeded", file], build)
        print("Built and inspected Android native ABI:", abi)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("platform", choices=["windows", "linux", "android"])
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--cache", type=Path)
    parser.add_argument("--ndk", type=Path)
    parser.add_argument("--abis", nargs="+", choices=ANDROID_ABIS.keys(), default=list(ANDROID_ABIS))
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="tobi-liblouis-") as temp:
        work = Path(temp)
        cache = args.cache.resolve() if args.cache else work
        cache.mkdir(parents=True, exist_ok=True)
        source = download(SOURCE_NAME, SOURCE_SHA, cache)
        src = unpack_source(source, work)
        distribution = output / "assets" / "liblouis" if args.platform == "android" else output
        names = tables(src / "tables", distribution / "tables")
        if args.platform == "windows":
            binary = download(WINDOWS_NAME, WINDOWS_SHA, cache)
            with zipfile.ZipFile(binary) as z:
                (output / "liblouis.dll").write_bytes(z.read("bin/liblouis.dll"))
        elif args.platform == "linux":
            linux_build(src, output)
        else:
            if not args.ndk: raise RuntimeError("Specify --ndk with Android NDK r27c.")
            android_build(src, output, args.ndk.resolve(), args.abis)
        notices(src, source, distribution, args.platform, names)
        print(f"Prepared Liblouis {VERSION}: {len(names)} reviewed tables, source and notices.")

if __name__ == "__main__":
    main()
