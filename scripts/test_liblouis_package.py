"""Regression: preserve the exact compressed upstream source in Android assets."""
import gzip
import hashlib
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile
import prepare_liblouis as prepare
import verify_liblouis_package as verifier

class SourcePackageTest(unittest.TestCase):
    def test_android_archive_keeps_gzip_bytes_under_opaque_asset_name(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src = root / "upstream"
            src.mkdir()
            for name in ("COPYING", "COPYING.LESSER", "AUTHORS", "README"):
                (src / name).write_text("fixture notice")
            original = gzip.compress(b"source fixture")
            archive = root / prepare.SOURCE_NAME
            archive.write_bytes(original)
            output = root / "stage"
            prepare.notices(src, archive, output, "android", [])
            packaged = output / "licenses" / (prepare.SOURCE_NAME + ".bin")
            self.assertTrue(packaged.is_file(), "Android must avoid a final .gz extension")
            self.assertEqual(original, packaged.read_bytes())
            self.assertFalse((output / "licenses" / prepare.SOURCE_NAME).exists())
            apk = root / "fixture.apk"
            with zipfile.ZipFile(apk, "w") as z:
                for name in verifier.TABLES:
                    z.writestr("assets/liblouis/tables/" + name, "fixture table")
                for file in (output / "licenses").iterdir():
                    z.write(file, "assets/liblouis/licenses/" + file.name)
                for abi in prepare.ANDROID_ABIS:
                    for lib in ("liblouis.so", "libtobi_louis_jni.so"):
                        z.writestr(f"lib/{abi}/{lib}", "fixture library")
            with patch.object(verifier, "SOURCE_SHA", hashlib.sha256(original).hexdigest()):
                verifier.verify(apk)
            with patch.object(verifier, "SOURCE_SHA", "0"*64):
                with self.assertRaisesRegex(RuntimeError, "source archive mismatch"):
                    verifier.verify(apk)

if __name__ == "__main__":
    unittest.main()
