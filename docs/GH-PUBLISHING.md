# Publishing the repository and building the official release artifacts

This sandbox had no GitHub credentials, so the repository is delivered as a
local git repo (with full history) plus a source archive. Publishing takes
about five minutes:

## 1. Create the repository

On github.com → New repository → name it **`tobi-assistant`** → Private (or
Public if intended open) → *do not* initialize with README/licence (the local
repo already has them).

## 2. Push the delivered repository

```bash
cd tobi-assistant
git remote add origin https://github.com/<OWNER>/tobi-assistant.git
git push -u origin main
```

The delivered history contains the v0.1.0 commit; its SHA is printed in
`SHA256SUMS.txt`.

## 3. Protect the main branch (directive §9)

Repository Settings → Branches → Add rule for `main`:
- Require pull request before merging (1 approval)
- Require status checks: the `Android CI` and `Windows CI` jobs

## 4. Configure release signing secrets

Repository Settings → Secrets and variables → Actions → New repository secret:

| Secret | Value |
| --- | --- |
| `TOBI_KEYSTORE_BASE64` | base64 of `tobi-release.jks` (delivered separately): `base64 -w0 tobi-release.jks` |
| `TOBI_KEYSTORE_PASSWORD` | from `keystore.properties` (delivered separately) |
| `TOBI_KEY_PASSWORD` | from `keystore.properties` |
| `TOBI_KEY_ALIAS` | `tobi` |

## 5. Tag the release — CI does the rest

```bash
git tag v0.1.0
git push origin v0.1.0
```

Pushing a `v*` tag triggers both workflows, which:
1. run unit tests,
2. build the signed APK (`Tobi-Assistant-0.1.0.apk`),
3. compile the Windows installer (`Tobi-Assistant-0.1.0-Setup.exe`, Inno
   Setup) and portable zip,
4. compute SHA-256 checksums, and
5. publish everything to a GitHub Release with the tag.

Enable Dependabot alerts + code scanning in the Security tab (workflow and
`dependabot.yml` are already in the repo) to complete directive §9.

## 6. Optional but recommended

- Branch protection also on tags: restrict who can push `v*` tags.
- Add `LEGAL/` ownership contact once a corporate GitHub org exists.
- Purchase a Windows code-signing certificate for Lightworld Technologies
  Limited and add a `signtool` step to `windows.yml` before public
  distribution (removes the SmartScreen "unknown publisher" warning).
