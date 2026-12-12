#Requires -Version 5.1
<#
.SYNOPSIS
One-time setup: pair and connect the watch, then save it for the other scripts.

.DESCRIPTION
The watch must have Developer options and Wireless debugging turned on.
Run with -Address when the watch is already paired. Add -PairingAddress and
-PairingCode the first time: the watch shows a six digit code under
"Pair device with pairing code".

The pairing code is used once and is never printed or saved. Only the serial,
the address and the model name go into %LOCALAPPDATA%\Myusiq\watch.json.

Example:
  .\Set-Watch.ps1 -PairingAddress 192.168.1.40:37123 -PairingCode 123456 -Address 192.168.1.40:40001
  .\Set-Watch.ps1 -Address 192.168.1.40:40001
#>
[CmdletBinding()]
param(
    [string]$Address,
    [string]$PairingAddress,
    [string]$PairingCode,
    [int]$WaitSeconds = 20
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'WearCommon.ps1')

if (-not $Address -and -not ($PairingAddress -and $PairingCode)) {
    throw 'Give -Address <ip:port> from "Wireless debugging", or -PairingAddress <ip:port> and -PairingCode <code> the first time.'
}

Resolve-MyusiqAdb | Out-Null
$before = @(Get-MyusiqAdbDevices | ForEach-Object { $_.Serial })

if ($PairingAddress -and $PairingCode) {
    Write-Host "Pairing with $PairingAddress ..."
    $pair = Invoke-MyusiqAdb -Arguments @('pair', $PairingAddress, $PairingCode) -AllowFail
    if ($pair.Output -notmatch 'Successfully paired') {
        throw "Pairing failed. Check the address and the code on the watch, and turn Wireless debugging on again. adb said: $($pair.Output)"
    }
    Write-Host 'Paired.'
    if (-not $Address) {
        Write-Host 'Now run the script again with -Address and the IP:port shown above "Wireless debugging".'
        Write-Host 'That port is not the pairing port.'
        exit 0
    }
}

Write-Host "Connecting to $Address ..."
$connect = Invoke-MyusiqAdb -Arguments @('connect', $Address) -AllowFail
if ($connect.Output -notmatch 'connected to|already connected') {
    throw "The PC could not connect to the watch at $Address. Check that the watch and the PC are on the same Wi-Fi and that Wireless debugging is on. adb said: $($connect.Output)"
}

$serial = $null
$deadline = (Get-Date).AddSeconds($WaitSeconds)
while ((Get-Date) -lt $deadline -and -not $serial) {
    Start-Sleep -Seconds 2
    $devices = @(Get-MyusiqAdbDevices)
    $hit = $devices | Where-Object { $_.Serial -eq $Address -and $_.State -eq 'device' } | Select-Object -First 1
    if ($hit) { $serial = $hit.Serial; continue }
    $new = $devices | Where-Object { $before -notcontains $_.Serial -and $_.State -eq 'device' } | Select-Object -First 1
    if ($new) { $serial = $new.Serial }
}

if (-not $serial) {
    throw "The watch did not answer at $Address within $WaitSeconds seconds. Open Wireless debugging on the watch and check the IP:port, then run this script again."
}

if (-not (Test-MyusiqWatchDevice -Serial $serial)) {
    throw "The device at $serial does not report itself as a watch (ro.build.characteristics has no 'watch'). Nothing was saved. This script must not be pointed at the phone."
}

$model = (Invoke-MyusiqAdb -Arguments @('-s', $serial, 'shell', 'getprop', 'ro.product.model') -AllowFail).Output
$product = (Invoke-MyusiqAdb -Arguments @('-s', $serial, 'shell', 'getprop', 'ro.product.name') -AllowFail).Output
$installed = Get-MyusiqPackageVersion -Serial $serial

$config = [pscustomobject]@{
    serial     = $serial
    address    = $Address
    model      = $model
    product    = $product
    name       = 'Myusiq watch'
    modelHints = @('watch', 'wear', 'oneplus', 'oppo')
    savedAt    = (Get-Date).ToString('yyyy-MM-dd HH:mm:ss')
}
$path = Save-MyusiqWatchConfig -Config $config

Write-Host ''
Write-Host "Saved the watch to $path"
Write-Host "  serial : $serial"
Write-Host "  address: $Address"
Write-Host "  model  : $model"
if ($installed.Installed) {
    Write-Host "  Myusiq on the watch: version code $($installed.VersionCode) ($($installed.VersionName))"
} else {
    Write-Host '  Myusiq on the watch: not installed yet'
}
Write-Host ''
Write-Host 'Next: .\Install-Wear.ps1 -Version <version> to install the watch APK once.'
Write-Host 'Then: .\Watch-Sync.ps1 -Once to check, or see README.md to run it every few minutes.'
