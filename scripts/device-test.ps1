param(
    [ValidateSet('check', 'install', 'pull')]
    [string]$Action = 'check'
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if (-not (Test-Path $adb)) {
    Write-Error "adb.exe not found at $adb"
    exit 1
}

$devicesOutput = & $adb devices -l
Write-Host "=== ADB Devices ==="
$devicesOutput | ForEach-Object { Write-Host $_ }

$readySerials = @()
foreach ($line in $devicesOutput) {
    if ($line -match '^([^\s]+)\s+device(\s|$)') {
        $readySerials += $Matches[1]
    }
}

if ($readySerials.Count -eq 0) {
    Write-Host ""
    Write-Host "No authorized Android device detected."
    Write-Host "Connect a physical Android 14+ phone with USB debugging enabled and accept the RSA prompt."
    if ($Action -ne 'check') {
        exit 2
    }
    exit 0
}

$serial = $readySerials[0]
Write-Host ""
Write-Host "Using device: $serial"

switch ($Action) {
    'check' {
        $model = (& $adb -s $serial shell getprop ro.product.model).Trim()
        $release = (& $adb -s $serial shell getprop ro.build.version.release).Trim()
        $sdk = (& $adb -s $serial shell getprop ro.build.version.sdk).Trim()
        $memTotal = (& $adb -s $serial shell grep MemTotal /proc/meminfo).Trim()
        $memAvail = (& $adb -s $serial shell grep MemAvailable /proc/meminfo).Trim()
        $mlbbPath = (& $adb -s $serial shell pm path com.mobile.legends 2>$null | Out-String).Trim()
        $thermal = (& $adb -s $serial shell dumpsys thermalservice 2>$null | Select-String -Pattern "Current thermal status|Temperature" | Select-Object -First 6 | Out-String).Trim()

        Write-Host "Model: $model (Android $release / SDK $sdk)"
        Write-Host "$memTotal"
        Write-Host "$memAvail"
        Write-Host ("MLBB installed: " + [bool]($mlbbPath.Length -gt 0))
        if ($thermal) {
            Write-Host "Thermal snapshot:"
            Write-Host $thermal
        }
    }
    'install' {
        $apk = Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk'
        if (-not (Test-Path $apk)) {
            Write-Error "Debug APK not found at $apk. Run .\gradlew.bat assembleDebug first."
            exit 1
        }
        & $adb -s $serial install -r $apk
        if ($LASTEXITCODE -ne 0) {
            exit $LASTEXITCODE
        }
    }
    'pull' {
        $outDir = Join-Path $root 'device-recordings'
        New-Item -ItemType Directory -Force -Path $outDir | Out-Null
        $remoteFiles = (& $adb -s $serial shell ls /sdcard/Movies/TaDuwa 2>$null) -split "`r?`n" |
            ForEach-Object { $_.Trim() } |
            Where-Object { $_ -match '\.mp4$' } |
            ForEach-Object { "/sdcard/Movies/TaDuwa/$_" }
        if ($remoteFiles.Count -eq 0) {
            Write-Host "No MP4 recordings found under /sdcard/Movies/TaDuwa/."
            exit 0
        }
        foreach ($rf in $remoteFiles) {
            $trimmed = $rf.Trim()
            Write-Host "Pulling $trimmed..."
            & $adb -s $serial pull $trimmed $outDir
        }
        Write-Host "Pulled files in ${outDir}:"
        Get-ChildItem $outDir -Filter '*.mp4' | Select-Object Name, Length, LastWriteTime | Format-Table -AutoSize
    }
}
