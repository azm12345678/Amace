# Syncs Amace sources into the pure-Android Gradle project (android_app).
# No Flutter/Dart toolchain is required: UI is Kotlin + Jetpack Compose.
$ErrorActionPreference = "Stop"
$Root = "C:\Users\1\Desktop\amace"
$Project = Join-Path $Root "android_app"
$main = Join-Path $Project "app\src\main"

# --- Java core (hooks, bridge, overlay) ---
$java = Join-Path $main "java\io\am\ace\android"
New-Item -ItemType Directory -Force $java | Out-Null
Get-ChildItem $java -Recurse -File -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue
Get-ChildItem $java -Recurse -Directory -ErrorAction SilentlyContinue | Sort-Object FullName -Descending |
    Remove-Item -Force -Recurse -ErrorAction SilentlyContinue
Copy-Item "$Root\app\src\main\java\io\am\ace\android\*" $java -Recurse -Force

# --- Compose UI (Kotlin) ---
$kt = Join-Path $main "kotlin\io\am\ace\android"
New-Item -ItemType Directory -Force $kt | Out-Null
Get-ChildItem $kt -File -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue
Copy-Item "$Root\compose_ui\*.kt" $kt -Force

# --- Resources ---
$res = Join-Path $main "res"
Remove-Item $res -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $res | Out-Null
Copy-Item "$Root\app\src\main\res\*" $res -Recurse -Force

# --- libxposed metadata ---
$meta = Join-Path $main "resources\META-INF\xposed"
New-Item -ItemType Directory -Force $meta | Out-Null
Copy-Item "$Root\app\src\main\resources\META-INF\xposed\*" $meta -Recurse -Force

# --- Native libs + signing key ---
$libs = Join-Path $Project "app\libs"
New-Item -ItemType Directory -Force $libs | Out-Null
Copy-Item "$Root\libs\libxposed-api-102.jar" (Join-Path $libs "libxposed-api-102.jar") -Force
Copy-Item "$Root\libs\service102.jar" (Join-Path $libs "service102.jar") -Force
Copy-Item "$Root\signing\debug.keystore" (Join-Path $Project "app\amace-debug.keystore") -Force

# --- Version pin: last writer before Gradle ---
$gradle = Join-Path $Project "app\build.gradle.kts"
$t = Get-Content $gradle -Raw
$t = $t -replace 'versionCode\s*=\s*\d+', 'versionCode = 10'
$t = $t -replace 'versionName\s*=\s*"[^"]*"', 'versionName = "1.1.0"'
Set-Content -LiteralPath $gradle -Value $t -Encoding UTF8 -NoNewline

Write-Host "Android project prepared: $Project" -ForegroundColor Green
