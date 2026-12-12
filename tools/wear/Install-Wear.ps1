#Requires -Version 5.1
<#
.SYNOPSIS
Installs a Myusiq Wear APK on the watch, keeping the watch data.

.DESCRIPTION
The watch serial comes from watch.json (written by Set-Watch.ps1) or from
-Serial. The script refuses to install when the APK versionCode is not higher
than the versionCode already on the watch, unless -Force is given. It never
installs on a device that does not report itself as a watch, so the phone is
not touched.

Exit codes: 0 installed or already current, 3 refused by the version check.

Example:
  .\Install-Wear.ps1 -Version 1.9.1
  .\Install-Wear.ps1 -Apk C:\path\Myusiq-Wear-v1.9.1.apk -Force
#>
[CmdletBinding()]
param(
    [string]$Version,
    [string]$Apk,
    [string]$Serial,
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'WearCommon.ps1')

if (-not $Serial) {
    $config = Get-MyusiqWatchConfig
    if (-not $config) {
        throw 'No watch serial. Run Set-Watch.ps1 first, or pass -Serial with a serial from "adb devices".'
    }
    $Serial = [string](Get-MyusiqProp $config 'serial' '')
}
if (-not $Serial) {
    throw 'No watch serial. Run Set-Watch.ps1 first, or pass -Serial with a serial from "adb devices".'
}

$devices = @(Get-MyusiqAdbDevices)
$target = $devices | Where-Object { $_.Serial -eq $Serial -and $_.State -eq 'device' } | Select-Object -First 1
if (-not $target) {
    $offline = $devices | Where-Object { $_.Serial -eq $Serial } | Select-Object -First 1
    if ($offline) {
        throw "The watch $Serial is listed as '$($offline.State)', not ready. Unlock the watch and allow debugging on it, then try again."
    }
    throw "The watch $Serial is not connected. Run Set-Watch.ps1 -Address <ip:port>, or turn Wireless debugging on and try again."
}

if (-not (Test-MyusiqWatchDevice -Serial $Serial) -and -not $Force) {
    throw "The device $Serial does not report 'watch' in ro.build.characteristics, so it may be the phone. Nothing was installed. Use -Force only if that check is wrong."
}

$apkPath = Find-MyusiqWearApk -Version $Version -Apk $Apk
if (-not $apkPath) {
    $hint = if ($Version) { " named like Myusiq-Wear-v$Version.apk" } else { '' }
    throw "No Wear APK found$hint. Pass -Apk <path>, or put the file in tools\wear\apks."
}

$apkInfo = Get-MyusiqApkVersion -ApkPath $apkPath
if ($apkInfo.Package -ne $script:WearPackage) {
    throw "$apkPath is for the package '$($apkInfo.Package)', not '$($script:WearPackage)'. Nothing was installed."
}
if ($Version -and $apkInfo.VersionName -ne $Version -and -not $Force) {
    throw "The APK is version $($apkInfo.VersionName), but -Version says $Version. Nothing was installed. Use -Force to install it anyway."
}

$installed = Get-MyusiqPackageVersion -Serial $Serial
Write-Host "APK    : $apkPath"
Write-Host "         version $($apkInfo.VersionName), version code $($apkInfo.VersionCode)"
if ($installed.Installed) {
    Write-Host "Watch  : version $($installed.VersionName), version code $($installed.VersionCode)"
} else {
    Write-Host 'Watch  : Myusiq is not installed'
}

if (-not (Test-MyusiqWearNeedsInstall -WatchVersionCode $installed.VersionCode -ApkVersionCode $apkInfo.VersionCode) -and -not $Force) {
    Write-Host "Nothing to do: the watch already has version code $($installed.VersionCode), the APK is $($apkInfo.VersionCode)."
    Write-Host 'Use -Force to install the same or an older version anyway.'
    exit 3
}

Write-Host 'Installing ...'
$result = Invoke-MyusiqAdb -Arguments @('-s', $Serial, 'install', '-r', $apkPath) -AllowFail
if ($result.Output -notmatch 'Success') {
    throw "The install on $Serial failed. Your watch data was not touched. adb said: $($result.Output)"
}

$after = Get-MyusiqPackageVersion -Serial $Serial
Write-Host "Installed on $Serial. The watch now has version code $($after.VersionCode) ($($after.VersionName))."
Write-Host 'Watch data was kept: the install did not clear the app.'
exit 0
