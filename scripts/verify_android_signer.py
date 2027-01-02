#!/usr/bin/env python3
"""Verify a release APK against the public certificate of the installed Tobi app."""
import argparse
import re
import subprocess
import sys

OFFICIAL_SHA256 = "d829c84923f885a92edd05f5885a5797f9a0f34e701630888d4c30c7e734bac4"

def official_signer(output):
    found = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})\s*$", output, re.MULTILINE)
    return len(found) == 1 and found[0].lower() == OFFICIAL_SHA256

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apksigner")
    parser.add_argument("apk")
    args = parser.parse_args()
    result = subprocess.run([args.apksigner, "verify", "--print-certs", args.apk],
                            capture_output=True, text=True, check=False)
    if result.returncode or not official_signer(result.stdout):
        print("APK signature invalid or not the established Tobi release certificate. Publication refused.", file=sys.stderr)
        return 1
    print("APK verified with Tobi's established official SHA-256 signing certificate.")
    return 0

if __name__ == "__main__":
    sys.exit(main())
