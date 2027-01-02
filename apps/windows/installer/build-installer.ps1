# Builds the Tobi Assistant Windows installer on a Windows machine (or the
# GitHub Actions windows-latest runner).
#
# Usage:  powershell -ExecutionPolicy Bypass -File installer\build-installer.ps1
# Version and artifact names are DERIVED from the csproj <Version> (TA-001A
# P2-18) — never hard-coded.
# Produces: download\Tobi-Assistant-<version>-Setup.exe   (Inno Setup)
#           download\Tobi-Assistant-<version>-Portable-win-x64.zip
#           download\SHA256SUMS-windows.txt

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot      # apps/windows
$repo = Split-Path -Parent (Split-Path -Parent $root)  # repository root

# --- version from the project file -------------------------------------------
$version = (Select-Xml -Path "$root\src\TobiAssistant\TobiAssistant.csproj" `
    -XPath "//Project/PropertyGroup/Version").Node.InnerText.Trim()
if (-not $version) { throw "Could not read <Version> from the csproj" }
Write-Host "==> Building Tobi Assistant $version"

Write-Host "==> Preparing verified Liblouis DLL, reviewed tables, notices and source"
python "$repo\scripts\prepare_liblouis.py" windows --output "$root\src\TobiAssistant\liblouis"
if ($LASTEXITCODE -ne 0) { throw "Liblouis preparation failed" }

Write-Host "==> Publishing self-contained win-x64 build"
dotnet publish "$root\src\TobiAssistant\TobiAssistant.csproj" -c Release -r win-x64 --self-contained true -o "$root\publish\win-x64"
if ($LASTEXITCODE -ne 0) { throw "dotnet publish failed" }
python "$repo\scripts\verify_liblouis_package.py" "$root\publish\win-x64\liblouis"
if ($LASTEXITCODE -ne 0) { throw "Liblouis distribution validation failed" }

$out = Join-Path $repo "download"
New-Item -ItemType Directory -Force -Path $out | Out-Null

# --- Inno Setup (primary installer) ------------------------------------------
$iss = Join-Path $PSScriptRoot "tobi-setup.iss"
$iscc = Get-Command iscc -ErrorAction SilentlyContinue
if (-not $iscc -and (Test-Path "C:\Program Files (x86)\Inno Setup 6\ISCC.exe")) {
    $iscc = "C:\Program Files (x86)\Inno Setup 6\ISCC.exe"
}
if ($iscc) {
    Write-Host "==> Compiling Inno Setup installer"
    & $iscc "/DAppVersion=$version" $iss
    if ($LASTEXITCODE -ne 0) { throw "iscc failed" }
} else {
    Write-Warning "Inno Setup not found; skipping Setup.exe (building the portable zip only)."
}

# --- Portable zip (fallback for locked-down machines) -------------------------
Write-Host "==> Building portable zip"
$zip = Join-Path $out "Tobi-Assistant-$version-Portable-win-x64.zip"
if (Test-Path $zip) { Remove-Item $zip }
Compress-Archive -Path "$root\publish\win-x64\*" -DestinationPath $zip

# --- Checksums ----------------------------------------------------------------
Write-Host "==> SHA-256 checksums"
Remove-Item (Join-Path $out "SHA256SUMS-windows.txt") -ErrorAction SilentlyContinue
Get-ChildItem $out -Filter "Tobi-Assistant-$version*" | ForEach-Object {
    $hash = (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLower()
    "$hash  $($_.Name)" | Tee-Object -Variable line
    Add-Content (Join-Path $out "SHA256SUMS-windows.txt") $line
}
Write-Host "Done. Artifacts in $out"
