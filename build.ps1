# Amace pure-Android build (Kotlin + Jetpack Compose UI, Java libxposed core).
# No Flutter/Dart needed. Builds the release APK with Gradle, injects
# libxposed metadata, aligns and signs with the existing debug key so
# `adb install -r` keeps working.
[CmdletBinding()]
param(
    [switch]$Install,
    [switch]$SkipSetup
)

$ErrorActionPreference = "Stop"
$Root = "C:\Users\1\Desktop\amace"
$JavaHome = "D:\RuanJian\android\android-studio-2024.1.1.11-windows\android-studio\jbr"
$Sdk = "D:\RuanJian\android\aab"
$BuildTools = Get-ChildItem (Join-Path $Sdk "build-tools") -Directory |
    Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
$Aapt2 = Join-Path $BuildTools.FullName "aapt2.exe"
$ZipAlign = Join-Path $BuildTools.FullName "zipalign.exe"
$ApkSigner = Join-Path $BuildTools.FullName "apksigner.bat"
$Adb = Join-Path $Sdk "platform-tools\adb.exe"
$Project = Join-Path $Root "android_app"
$OutApk = Join-Path $Root "amace-v1.1.0.apk"
# --- Signing: signing\signing.properties (local, git-ignored) overrides the debug key ---
$KeyStore = Join-Path $Root "signing\debug.keystore"
$StorePass = "android"
$KeyAlias = "androiddebugkey"
$KeyPass = "android"
$SigningProps = Join-Path $Root "signing\signing.properties"
if (Test-Path $SigningProps) {
    $props = @{}
    Get-Content $SigningProps -Encoding UTF8 | ForEach-Object {
        if ($_ -match '^\s*([^#=]+?)\s*=\s*(.*?)\s*$') { $props[$Matches[1]] = $Matches[2] }
    }
    if ($props.ContainsKey("storeFile")) {
        $KeyStore = if ([System.IO.Path]::IsPathRooted($props["storeFile"])) { $props["storeFile"] } else { Join-Path $Root $props["storeFile"] }
    }
    if ($props.ContainsKey("storePassword")) { $StorePass = $props["storePassword"] }
    if ($props.ContainsKey("keyAlias")) { $KeyAlias = $props["keyAlias"] }
    if ($props.ContainsKey("keyPassword")) { $KeyPass = $props["keyPassword"] }
}

function Step($m) { Write-Host "`n==> $m" -ForegroundColor Cyan }

$env:JAVA_HOME = $JavaHome
$env:ANDROID_HOME = $Sdk
$env:ANDROID_SDK_ROOT = $Sdk
$env:Path = "$JavaHome\bin;$env:Path"

if (-not $SkipSetup) {
    Step "Sync sources into android_app"
    & (Join-Path $Root "setup_host.ps1")
    if (-not $?) { throw "host setup failed" }
}

Step "gradle :app:assembleRelease"
Push-Location $Project
try {
    $attempt = 0
    while ($true) {
        $attempt++
        & .\gradlew.bat :app:assembleRelease --console=plain
        if ($LASTEXITCODE -eq 0) { break }
        if ($attempt -ge 3) { throw "gradle build failed after $attempt attempts" }
        Write-Host "Gradle/network failure, retrying build ($attempt/3)..." -ForegroundColor Yellow
        Start-Sleep -Seconds 5
    }
} finally {
    Pop-Location
}

$built = Join-Path $Project "app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $built)) { throw "APK not produced: $built" }
$unsigned = Join-Path $Root "build\amace_app_unsigned.apk"
$aligned = Join-Path $Root "build\amace_app_aligned.apk"
Copy-Item $built $unsigned -Force

Step "Inject Xposed metadata"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($unsigned, 'Update')
try {
    $metaDir = Join-Path $Root "app\src\main\resources\META-INF\xposed"
    foreach ($name in @("module.prop", "java_init.list", "scope.list")) {
        $entryName = "META-INF/xposed/$name"
        $existing = $zip.GetEntry($entryName)
        if ($existing) { $existing.Delete() }
        $src = Join-Path $metaDir $name
        if (Test-Path $src) {
            $entry = $zip.CreateEntry($entryName)
            $stream = $entry.Open()
            $bytes = [System.IO.File]::ReadAllBytes($src)
            $stream.Write($bytes, 0, $bytes.Length)
            $stream.Close()
        }
    }
} finally {
    $zip.Dispose()
}

Step "zipalign + sign"
Write-Host "keystore: $KeyStore (alias: $KeyAlias)" -ForegroundColor DarkGray
if (Test-Path $aligned) { Remove-Item $aligned -Force }
& $ZipAlign -f -p 4 $unsigned $aligned
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }
if (Test-Path $OutApk) { Remove-Item $OutApk -Force }
& $ApkSigner sign --ks $KeyStore --ks-pass "pass:$StorePass" --key-pass "pass:$KeyPass" `
    --ks-key-alias $KeyAlias --out $OutApk $aligned
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }
& $ApkSigner verify --verbose $OutApk | Select-Object -First 5
& $ApkSigner verify --print-certs $OutApk 2>&1 | Select-String -Pattern 'SHA-256|Signer #1 certificate DN' | ForEach-Object { $_.Line.Trim() }

Step "Result"
$size = [math]::Round((Get-Item $OutApk).Length / 1MB, 2)
Write-Host "APK: $OutApk ($size MB)" -ForegroundColor Green
& $Aapt2 dump badging $OutApk 2>&1 | Select-Object -First 2

if ($Install) {
    Step "Install"
    & $Adb install -r $OutApk
}
exit 0
