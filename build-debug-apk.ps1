# Build an APK on this Windows machine.
# Usage (from PowerShell):
#   .\build-debug-apk.ps1                          # debug APK
#   .\build-debug-apk.ps1 -VersionCode 16 -VersionName 3.0.2
#   .\build-debug-apk.ps1 -Release                 # signed release (needs keystore.properties)
param(
    [int]$VersionCode = 0,
    [string]$VersionName = '',
    [switch]$Release
)
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

# Tools installed on this machine
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = 'C:\Users\26\AppData\Local\Android\Sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME

if ($VersionCode -gt 0) { $env:REMINDER_VERSION_CODE = "$VersionCode" }
if ($VersionName -ne '') { $env:REMINDER_VERSION_NAME = "$VersionName" }
$ver = if ($VersionName -ne '') { $VersionName } else { '3.0.1' }

# An optional local Gradle init script (dependency mirror) is used only if present.
$init = Join-Path $root 'local-mirror.gradle'
$initArgs = @()
if (Test-Path $init) { $initArgs = @('-I', $init) }

$keystoreFile = Join-Path $root 'keystore.properties'
if ($Release -and -not (Test-Path $keystoreFile)) {
    Write-Host 'Release build needs keystore.properties (see keystore.properties.example) next to the project.' -ForegroundColor Red
    exit 1
}

$task = if ($Release) { 'assembleRelease' } else { 'assembleDebug' }
Write-Host "==> Building $task..." -ForegroundColor Cyan
& .\gradlew.bat $task --no-daemon --console=plain @initArgs
$code = $LASTEXITCODE
if ($code -ne 0) {
    Write-Host "BUILD FAILED (exit $code)" -ForegroundColor Red
    exit $code
}

$kind = if ($Release) { 'release' } else { 'debug' }
$apk = Join-Path $root "app\build\outputs\apk\$kind\app-$kind.apk"
if (-not (Test-Path $apk)) {
    Write-Host "APK not found at $apk" -ForegroundColor Red
    exit 1
}

$outDir = 'D:\app'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$out = Join-Path $outDir "Reminder-$ver-$kind.apk"
Copy-Item $apk $out -Force
$size = [math]::Round((Get-Item $out).Length / 1MB, 2)

Write-Host ''
Write-Host "OK  ->  $out  ($size MB)" -ForegroundColor Green
if (-not $Release) {
    Write-Host 'Note: a debug APK cannot update an installed release app (different signature).' -ForegroundColor Yellow
}
