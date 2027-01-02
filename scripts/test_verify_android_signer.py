import unittest
from verify_android_signer import OFFICIAL_SHA256, official_signer

class ReleaseSignerTests(unittest.TestCase):
    def test_expected_signer(self):
        self.assertTrue(official_signer("Signer #1 certificate SHA-256 digest: " + OFFICIAL_SHA256 + "\n"))
    def test_no_wrong_or_multiple_signers(self):
        self.assertFalse(official_signer(""))
        self.assertFalse(official_signer("Signer #1 certificate SHA-256 digest: " + "0"*64 + "\n"))
        self.assertFalse(official_signer("Signer #1 certificate SHA-256 digest: " + OFFICIAL_SHA256 + "\nSigner #2 certificate SHA-256 digest: " + "0"*64 + "\n"))

if __name__ == "__main__":
    unittest.main()
