#Requires -Version 5.1
<#
.SYNOPSIS
Keeps the watch in step with the phone: installs the Wear APK when the watch is older.

.DESCRIPTION
One pass per run:
  - reads the phone version from gradle.properties (or -Version),
  - finds the Wear APK for that version (-Apk or tools\wear\apks, dist,
    release-artifacts, the wear build folder),
  - finds the watch by its saved serial, by adb mdns when its address changed,
    or by name and model,
  - compares the Myusiq versionCode on the watch with the APK,
  - installs the APK with adb install -r when the watch is older.

Writes one line per pass to %LOCALAPPDATA%\Myusiq\watch-sync.log.
The phone is never installed on: only the saved watch serial is used, and the
install step refuses a device that does not report itself as a watch.

Exit codes: 0 done (the watch is current, was updated, or no watch or APK
was found, and the pass says so in the log), 4 a real error.

Examples:
  .\Watch-Sync.ps1 -Once
  .\Watch-Sync.ps1 -IntervalMinutes 10
#>
[CmdletBinding()]
param(
    [int]$IntervalMinutes = 10,
    [switch]$Once,
    [string]$Version,
    [string]$Apk,
    [switch]$NoConsole
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'WearCommon.ps1')

function Invoke-MyusiqWatchSyncPass {
    $version = $Version
    if (-not $version) { $version = Get-MyusiqPhoneVersion }
    if (-not $version) {
        Write-MyusiqSyncLog -Message 'action=error reason="no phone version: pass -Version or set MYUSIQ_VERSION_NAME in gradle.properties"' -NoConsole:$NoConsole
        return 4
    }

    try {
        $apkPath = Find-MyusiqWearApk -Version $version -Apk $Apk
    } catch {
        Write-MyusiqSyncLog -Message "action=error version=$version reason=`"$($_.Exception.Message)`"" -NoConsole:$NoConsole
        return 4
    }
    if (-not $apkPath) {
        Write-MyusiqSyncLog -Message "action=no-apk version=$version" -NoConsole:$NoConsole
        return 0
    }

    try {
        $apkInfo = Get-MyusiqApkVersion -ApkPath $apkPath
    } catch {
        Write-MyusiqSyncLog -Message "action=error version=$version reason=`"$($_.Exception.Message)`"" -NoConsole:$NoConsole
        return 4
    }

    $config = Get-MyusiqWatchConfig
    $watch = Find-MyusiqWatch -Config $config
    if (-not $watch.Found) {
        Write-MyusiqSyncLog -Message "action=no-watch version=$version apkCode=$($apkInfo.VersionCode)" -NoConsole:$NoConsole
        return 0
    }

    $installed = Get-MyusiqPackageVersion -Serial $watch.Serial
    $prefix = "watch=$($watch.Serial) found=$($watch.How) version=$version watchCode=$($installed.VersionCode) apkCode=$($apkInfo.VersionCode)"

    if (-not (Test-MyusiqWearNeedsInstall -WatchVersionCode $installed.VersionCode -ApkVersionCode $apkInfo.VersionCode)) {
        Write-MyusiqSyncLog -Message "$prefix action=up-to-date" -NoConsole:$NoConsole
        return 0
    }

    try {
        & (Join-Path $PSScriptRoot 'Install-Wear.ps1') -Apk $apkPath -Serial $watch.Serial -Force | Out-Null
    } catch {
        Write-MyusiqSyncLog -Message "$prefix action=error reason=`"$($_.Exception.Message)`"" -NoConsole:$NoConsole
        return 4
    }

    $after = Get-MyusiqPackageVersion -Serial $watch.Serial
    Write-MyusiqSyncLog -Message "$prefix action=installed nowCode=$($after.VersionCode)" -NoConsole:$NoConsole
    return 0
}

if ($Once) {
    exit (Invoke-MyusiqWatchSyncPass)
}

Write-MyusiqSyncLog -Message "action=start intervalMinutes=$IntervalMinutes version=$(if ($Version) { $Version } else { Get-MyusiqPhoneVersion })" -NoConsole:$NoConsole
while ($true) {
    try {
        Invoke-MyusiqWatchSyncPass | Out-Null
    } catch {
        Write-MyusiqSyncLog -Message "action=error reason=`"$($_.Exception.Message)`"" -NoConsole:$NoConsole
    }
    Start-Sleep -Seconds ([Math]::Max(1, $IntervalMinutes) * 60)
}
