# ساخت APK دیباگ — فقط برای همین کامپیوتر
# اجرا: راست‌کلیک > Run with PowerShell  یا  double-click روی build-debug-apk.bat
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

# ابزارهای نصب‌شده روی این دستگاه
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = 'C:\Users\26\AppData\Local\Android\Sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME

Write-Host '==> Building debug APK...' -ForegroundColor Cyan
& .\gradlew.bat assembleDebug --no-daemon --console=plain -I (Join-Path $root 'local-mirror.gradle')
$code = $LASTEXITCODE
if ($code -ne 0) {
    Write-Host "BUILD FAILED (exit $code)" -ForegroundColor Red
    exit $code
}

$apk = Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk'
if (-not (Test-Path $apk)) {
    Write-Host "APK not found at $apk" -ForegroundColor Red
    exit 1
}

$outDir = 'D:\app'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$out = Join-Path $outDir 'Reminder-3.0.1-debug.apk'
Copy-Item $apk $out -Force
$size = [math]::Round((Get-Item $out).Length / 1MB, 2)

Write-Host ''
Write-Host "OK  ->  $out  ($size MB)" -ForegroundColor Green
