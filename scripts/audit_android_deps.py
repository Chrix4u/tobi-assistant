#!/usr/bin/env python3
"""Android dependency vulnerability audit (TA-001A P2-16).

Resolves the release runtime dependency tree with Gradle, then checks every
resolved Maven coordinate against the GitHub Advisory Database API. The
script FAILS (exit 1) when any dependency has a published advisory whose
vulnerable range covers the resolved version, making the CI check
enforceable. Maven-ecosystem advisory coverage in public databases is
inherently thinner than npm/pip; Dependabot alerting remains enabled as the
second net (see .github/dependabot.yml).

Usage (from apps/android):
  python3 ../../scripts/audit_android_deps.py
"""
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

GITHUB_API = "https://api.github.com/advisories"


def resolve_dependencies() -> list[tuple[str, str]]:
    """Runs the Gradle dependency report and extracts group:artifact:version."""
    env = dict(os.environ)
    gradle = "./gradlew" if os.path.exists("./gradlew") else "gradle"
    cmd = [gradle, "--no-daemon", "-q", ":app:dependencies", "--configuration", "releaseRuntimeClasspath"]
    print(":: resolving dependency tree (this runs Gradle)...", flush=True)
    proc = subprocess.run(cmd, capture_output=True, text=True, env=env, timeout=900)
    output = proc.stdout + proc.stderr
    if proc.returncode != 0:
        print(output[-2000:])
        sys.exit(f"gradle dependencies failed with exit code {proc.returncode}")
    coords = set()
    # Matches lines like "+--- com.google.mlkit:text-recognition:16.0.1" and
    # conflict-resolved lines like "+--- org.bouncycastle:bcprov:1.68 -> 1.87",
    # where Gradle prints "requested -> selected". The SELECTED version (after
    # the arrow) is what ends up on the classpath and must be audited.
    pattern = re.compile(r"[+\\|\\s]+--- ([a-zA-Z0-9_.\\-]+:[a-zA-Z0-9_.\\-]+):([a-zA-Z0-9_.\\-]+)(?: -> ([a-zA-Z0-9_.\\-]+))?")
    for match in pattern.finditer(output):
        group_artifact = match.group(1)
        version = match.group(3) or match.group(2)  # selected version wins
        # skip version ranges / dynamic versions and gradle internals
        if version and not version.startswith("{") and not version.endswith("}") and "{" not in version:
            coords.add((group_artifact, version))
    return sorted(coords)


def check_advisories(package: str, version: str) -> list[dict]:
    """Queries the GitHub Advisory Database for the package.

    Uses GITHUB_TOKEN when present (CI provides it: 5000 req/h). Without a
    token the anonymous 60 req/h limit can be exhausted by large dependency
    trees — the script then fails loudly rather than silently skipping.
    """
    url = f"{GITHUB_API}?ecosystem=maven&affects={urllib.parse.quote(package)}"
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "tobi-assistant-ci-audit",
    }
    token = os.environ.get("GITHUB_TOKEN")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    request = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            advisories = json.load(response)
    except urllib.error.HTTPError as error:
        if error.code in (403, 429):
            # One polite retry, then fail loudly (never skip a package).
            time.sleep(10)
            try:
                with urllib.request.urlopen(request, timeout=30) as response:
                    advisories = json.load(response)
            except Exception as retry_error:
                print(f"!! advisory lookup rate-limited for {package}: {retry_error}")
                print("!! set GITHUB_TOKEN (CI does this automatically) or retry later.")
                sys.exit(1)
        else:
            print(f"!! advisory lookup failed for {package}: {error}")
            sys.exit(1)
    except Exception as error:  # network/API problems must fail loudly
        print(f"!! advisory lookup failed for {package}: {error}")
        sys.exit(1)
    hits = []
    for advisory in advisories:
        for vuln_version in advisory.get("vulnerabilities", []):
            vulnerable_range = vuln_version.get("vulnerable_version_range", "") or ""
            package_name = vuln_version.get("package", {}).get("name", "")
            if package_name.lower() != package.lower():
                continue
            if version_in_range(version, vulnerable_range):
                hits.append({
                    "advisory": advisory.get("ghsa_id"),
                    "summary": advisory.get("summary"),
                    "severity": advisory.get("severity"),
                    "range": vulnerable_range,
                })
    return hits


def version_in_range(version: str, vulnerable_range: str) -> bool:
    """Conservative evaluation of GitHub's vulnerable_version_range syntax.
    Only the operators relevant to Maven ranges are handled; an unparseable
    range counts as vulnerable (fail closed)."""
    vulnerable_range = vulnerable_range.strip()
    if not vulnerable_range:
        return False
    parts = [p.strip() for p in vulnerable_range.split(",")]

    def version_tuple(value: str):
        value = value.lstrip("=<>~^ ").strip()
        return tuple(int(x) if x.isdigit() else x for x in re.split(r"[.\\-]", value))

    ours = version_tuple(version)
    for part in parts:
        if part == "*":
            return True
        try:
            if part.startswith(">="):
                if not ours >= version_tuple(part[2:]):
                    return False
            elif part.startswith("<="):
                if not ours <= version_tuple(part[2:]):
                    return False
            elif part.startswith("<"):
                if not ours < version_tuple(part[1:]):
                    return False
            elif part.startswith(">"):
                if not ours > version_tuple(part[1:]):
                    return False
            elif part.startswith("="):
                if not ours == version_tuple(part[1:]):
                    return False
        except Exception:
            return True  # fail closed on unparseable ranges
    return True


def main() -> None:
    dependencies = resolve_dependencies()
    if not dependencies:
        sys.exit("no dependencies resolved — check the Gradle output")
    print(f":: checking {len(dependencies)} resolved dependencies against the GitHub Advisory Database")
    failures = []
    for package, version in dependencies:
        hits = check_advisories(package, version)
        for hit in hits:
            failures.append(f"VULNERABLE {package}:{version} — {hit['advisory']} ({hit['severity']}): {hit['summary']} [range {hit['range']}]")
        marker = "VULNERABLE" if hits else "ok"
        print(f"  {marker:<11} {package}:{version}")
    if failures:
        print()
        for failure in failures:
            print(failure)
        sys.exit(1)
    print(":: no known vulnerabilities matched the resolved dependency set")


if __name__ == "__main__":
    main()
