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
$KeyStore = Join-Path $Root "signing\debug.keystore"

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
if (Test-Path $aligned) { Remove-Item $aligned -Force }
& $ZipAlign -f -p 4 $unsigned $aligned
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }
if (Test-Path $OutApk) { Remove-Item $OutApk -Force }
& $ApkSigner sign --ks $KeyStore --ks-pass pass:android --key-pass pass:android `
    --ks-key-alias androiddebugkey --out $OutApk $aligned
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }
& $ApkSigner verify --verbose $OutApk | Select-Object -First 5

Step "Result"
$size = [math]::Round((Get-Item $OutApk).Length / 1MB, 2)
Write-Host "APK: $OutApk ($size MB)" -ForegroundColor Green
& $Aapt2 dump badging $OutApk 2>&1 | Select-Object -First 2

if ($Install) {
    Step "Install"
    & $Adb install -r $OutApk
}
exit 0
