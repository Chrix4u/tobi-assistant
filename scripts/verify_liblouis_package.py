#!/usr/bin/env python3
"""Fail packaging if the required shared library, reviewed tables or source are missing."""
import hashlib
from pathlib import Path
import sys
import zipfile
from prepare_liblouis import SOURCE_NAME, ANDROID_SOURCE_NAME, SOURCE_SHA, ANDROID_ABIS

TABLES = ["braille-patterns.cti", "en-ueb-chardefs.uti", "en-ueb-g1.ctb", "en-ueb-g2.ctb",
          "en-ueb-math.ctb", "latinLetterDef6Dots.uti", "latinUppercaseComp6.uti", "spaces.uti", "text_nabcc.dis"]
LICENSES = ["COPYING", "COPYING.LESSER", "AUTHORS", "README", "LIBLOUIS-NOTICE.txt"]

def verify(path):
    if path.suffix.lower() == ".apk":
        with zipfile.ZipFile(path) as z:
            base = "assets/liblouis/"
            needed = [base + "tables/" + n for n in TABLES] + [base + "licenses/" + n for n in LICENSES + [ANDROID_SOURCE_NAME]]
            needed += [f"lib/{abi}/{lib}" for abi in ANDROID_ABIS for lib in ("liblouis.so", "libtobi_louis_jni.so")]
            for name in needed:
                if name not in z.namelist():
                    raise RuntimeError("Missing package entry: " + name + "; actual license entries: " + ", ".join(n for n in z.namelist() if n.startswith(base + "licenses/")))
                if z.getinfo(name).file_size <= 0:
                    raise RuntimeError("Empty package entry: " + name)
            if hashlib.sha256(z.read(base + "licenses/" + ANDROID_SOURCE_NAME)).hexdigest() != SOURCE_SHA:
                raise RuntimeError("Corresponding source archive mismatch")
    else:
        needed = ["liblouis.dll"] + ["tables/" + n for n in TABLES] + ["licenses/" + n for n in LICENSES + [SOURCE_NAME]]
        for name in needed:
            if not (path / name).is_file() or (path / name).stat().st_size <= 0:
                raise RuntimeError("Missing package entry: " + name)
        if hashlib.sha256((path / "licenses" / SOURCE_NAME).read_bytes()).hexdigest() != SOURCE_SHA:
            raise RuntimeError("Corresponding source archive mismatch")
    print("Verified Liblouis library, tables, licenses and exact corresponding source in package.")

if __name__ == "__main__":
    verify(Path(sys.argv[1]))
