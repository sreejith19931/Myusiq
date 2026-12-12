#Requires -Version 5.1
# Shared helpers for the Myusiq Wear scripts. ASCII only.
#
# Every adb call goes through Invoke-MyusiqAdb, which throws a message that
# says what failed and what adb said. The phone is never touched: the scripts
# only act on a serial that was saved by Set-Watch.ps1, and Install-Wear.ps1
# refuses a device that does not report itself as a watch.

$script:WearPackage = 'com.music.myusiq'
$script:MyusiqDir = if ($env:MYUSIQ_WEAR_DIR) { $env:MYUSIQ_WEAR_DIR } else { Join-Path $env:LOCALAPPDATA 'Myusiq' }
$script:WatchConfigPath = Join-Path $script:MyusiqDir 'watch.json'
$script:SyncLogPath = Join-Path $script:MyusiqDir 'watch-sync.log'
$script:RepoRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)

function Get-MyusiqProp {
    param($Object, [string]$Name, $Default = $null)
    if ($null -eq $Object) { return $Default }
    $p = $Object.PSObject.Properties[$Name]
    if ($null -eq $p -or $null -eq $p.Value) { return $Default }
    if ("$($p.Value)" -eq '') { return $Default }
    return $p.Value
}

function Resolve-MyusiqAdb {
    if ($env:MYUSIQ_ADB -and (Test-Path $env:MYUSIQ_ADB)) { return $env:MYUSIQ_ADB }
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
    if (Test-Path $sdk) { return $sdk }
    throw 'adb was not found. Install Android platform-tools, add adb to PATH, or set MYUSIQ_ADB to the full path of adb.exe.'
}

function Invoke-MyusiqAdb {
    param(
        [Parameter(Mandatory)][string[]]$Arguments,
        [switch]$AllowFail
    )
    $adb = Resolve-MyusiqAdb
    $out = & $adb @Arguments 2>&1
    $code = $LASTEXITCODE
    $text = (($out | Out-String) -replace "\r", '').Trim()
    if ($code -ne 0 -and -not $AllowFail) {
        throw ("adb {0} failed (exit {1}). adb said: {2}" -f ($Arguments -join ' '), $code, $text)
    }
    return [pscustomobject]@{ Output = $text; ExitCode = $code }
}

function Get-MyusiqWatchConfig {
    if (-not (Test-Path $script:WatchConfigPath)) { return $null }
    try { return (Get-Content -Path $script:WatchConfigPath -Raw | ConvertFrom-Json) }
    catch { throw "The watch config at $script:WatchConfigPath is damaged. Delete it and run Set-Watch.ps1 again." }
}

function Save-MyusiqWatchConfig {
    param([Parameter(Mandatory)]$Config)
    New-Item -ItemType Directory -Force -Path $script:MyusiqDir | Out-Null
    $Config | ConvertTo-Json | Set-Content -Path $script:WatchConfigPath -Encoding UTF8
    return $script:WatchConfigPath
}

function Get-MyusiqAdbDevices {
    $r = Invoke-MyusiqAdb -Arguments @('devices', '-l')
    $list = @()
    foreach ($line in ($r.Output -split "\n")) {
        if ($line -match '^\s*$') { continue }
        if ($line -match '^List of devices') { continue }
        if ($line -match '^(\S+)\s+(device|offline|unauthorized|bootloader)\s*(.*)$') {
            # Keep the fields first: the next -match calls replace $Matches.
            $serial = $Matches[1]
            $state = $Matches[2]
            $rest = $Matches[3]
            $model = ''
            if ($rest -match 'model:(\S+)') { $model = $Matches[1] }
            $product = ''
            if ($rest -match 'product:(\S+)') { $product = $Matches[1] }
            $list += [pscustomobject]@{
                Serial  = $serial
                State   = $state
                Model   = $model
                Product = $product
            }
        }
    }
    return $list
}

function Get-MyusiqMdnsWatchAddress {
    param([string]$SerialPart)
    $r = Invoke-MyusiqAdb -Arguments @('mdns', 'services') -AllowFail
    foreach ($line in ($r.Output -split "\n")) {
        if ($line -notmatch '_adb-tls-connect\._tcp') { continue }
        if ($line -match '^\s*(\S+)\s+_adb-tls-connect\._tcp\s+(\S+)\s*$') {
            $service = $Matches[1]
            $address = $Matches[2]
            if (-not $SerialPart) { return $address }
            if ($service -like "*$SerialPart*") { return $address }
        }
    }
    return $null
}

function Test-MyusiqWatchDevice {
    param([Parameter(Mandatory)][string]$Serial)
    $r = Invoke-MyusiqAdb -Arguments @('-s', $Serial, 'shell', 'getprop', 'ro.build.characteristics') -AllowFail
    return ($r.Output -match 'watch')
}

function Find-MyusiqWatch {
    param($Config)
    $watchSerial = [string](Get-MyusiqProp $Config 'serial' '')
    $watchAddress = [string](Get-MyusiqProp $Config 'address' '')
    $devices = @(Get-MyusiqAdbDevices)

    # 1. The saved serial is already connected.
    if ($watchSerial) {
        $hit = $devices | Where-Object { $_.Serial -eq $watchSerial -and $_.State -eq 'device' } | Select-Object -First 1
        if ($hit) {
            return [pscustomobject]@{ Found = $true; Serial = $hit.Serial; Model = $hit.Model; How = 'serial' }
        }
    }

    # 2. The address changed: adb mdns lists the watch under its saved serial.
    if ($watchSerial) {
        $fresh = Get-MyusiqMdnsWatchAddress -SerialPart $watchSerial
        if ($fresh) {
            Invoke-MyusiqAdb -Arguments @('connect', $fresh) -AllowFail | Out-Null
            Start-Sleep -Seconds 2
            $devices = @(Get-MyusiqAdbDevices)
            $hit = $devices | Where-Object { $_.Serial -eq $fresh -and $_.State -eq 'device' } | Select-Object -First 1
            if ($hit) {
                return [pscustomobject]@{ Found = $true; Serial = $hit.Serial; Model = $hit.Model; How = 'mdns' }
            }
        }
    }

    # 3. Try the address saved at setup time.
    if ($watchAddress) {
        Invoke-MyusiqAdb -Arguments @('connect', $watchAddress) -AllowFail | Out-Null
        Start-Sleep -Seconds 2
        $devices = @(Get-MyusiqAdbDevices)
        $hit = $devices | Where-Object { $_.Serial -eq $watchAddress -and $_.State -eq 'device' } | Select-Object -First 1
        if ($hit) {
            return [pscustomobject]@{ Found = $true; Serial = $hit.Serial; Model = $hit.Model; How = 'address' }
        }
    }

    # 4. Look by name and model, so a renamed address still finds the watch.
    $hints = @('watch', 'wear', 'oneplus', 'oppo')
    $configuredHints = @(Get-MyusiqProp $Config 'modelHints' @())
    if ($configuredHints.Count -gt 0) { $hints = $configuredHints }
    $savedModel = [string](Get-MyusiqProp $Config 'model' '')
    foreach ($device in $devices) {
        if ($device.State -ne 'device') { continue }
        $looksLikeWatch = $false
        foreach ($hint in $hints) {
            if ($device.Model -like "*$hint*" -or $device.Product -like "*$hint*") { $looksLikeWatch = $true }
        }
        if ($savedModel -and $device.Model -eq $savedModel) { $looksLikeWatch = $true }
        if (-not $looksLikeWatch) { continue }
        if (Test-MyusiqWatchDevice -Serial $device.Serial) {
            return [pscustomobject]@{ Found = $true; Serial = $device.Serial; Model = $device.Model; How = 'model' }
        }
    }

    return [pscustomobject]@{ Found = $false; Serial = ''; Model = ''; How = 'none' }
}

function Get-MyusiqPackageVersion {
    param(
        [Parameter(Mandatory)][string]$Serial,
        [string]$Package = $script:WearPackage
    )
    $r = Invoke-MyusiqAdb -Arguments @('-s', $Serial, 'shell', 'dumpsys', 'package', $Package) -AllowFail
    if ($r.Output -notmatch 'versionCode=(\d+)') {
        return [pscustomobject]@{ Installed = $false; VersionCode = [long]0; VersionName = '' }
    }
    $code = [long]$Matches[1]
    $name = ''
    if ($r.Output -match 'versionName=(\S+)') { $name = $Matches[1] }
    return [pscustomobject]@{ Installed = $true; VersionCode = $code; VersionName = $name }
}

function Resolve-MyusiqAapt2 {
    $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk\build-tools'
    if (-not (Test-Path $sdk)) { return $null }
    foreach ($dir in (Get-ChildItem $sdk -Directory | Sort-Object Name -Descending)) {
        $exe = Join-Path $dir.FullName 'aapt2.exe'
        if (Test-Path $exe) { return $exe }
    }
    return $null
}

function Get-MyusiqApkVersion {
    param([Parameter(Mandatory)][string]$ApkPath)
    if (-not (Test-Path $ApkPath)) { throw "APK not found: $ApkPath" }
    $aapt2 = Resolve-MyusiqAapt2
    if (-not $aapt2) { throw "Cannot read the version of $ApkPath because aapt2.exe was not found in $env:LOCALAPPDATA\Android\Sdk\build-tools. Install Android SDK build-tools." }
    $out = (& $aapt2 dump badging $ApkPath 2>&1 | Out-String)
    if ($LASTEXITCODE -ne 0) { throw "aapt2 could not read $ApkPath. aapt2 said: $($out.Trim())" }
    if ($out -notmatch "package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'") {
        throw "Could not find the package version in $ApkPath."
    }
    return [pscustomobject]@{ Package = $Matches[1]; VersionCode = [long]$Matches[2]; VersionName = $Matches[3] }
}

function Test-MyusiqWearNeedsInstall {
    param([long]$WatchVersionCode, [long]$ApkVersionCode)
    return ($ApkVersionCode -gt $WatchVersionCode)
}

function Get-MyusiqPhoneVersion {
    $props = Join-Path $script:RepoRoot 'gradle.properties'
    if (Test-Path $props) {
        $hit = Select-String -Path $props -Pattern '^MYUSIQ_VERSION_NAME=(.+)$' | Select-Object -First 1
        if ($hit) { return $hit.Matches[0].Groups[1].Value.Trim() }
    }
    return $null
}

function Find-MyusiqWearApk {
    param([string]$Version, [string]$Apk)
    if ($Apk) {
        if (-not (Test-Path $Apk)) { throw "APK not found: $Apk" }
        return (Resolve-Path $Apk).Path
    }
    $dirs = @(
        (Join-Path $PSScriptRoot 'apks'),
        (Join-Path $script:RepoRoot 'dist'),
        (Join-Path $script:RepoRoot 'release-artifacts'),
        (Join-Path $script:RepoRoot 'wear\build\outputs\apk\release'),
        $script:RepoRoot
    )
    $patterns = if ($Version) { @("*Wear*v$Version*.apk", "*Wear*$Version*.apk") } else { @('*Wear*.apk') }
    $hits = @()
    foreach ($dir in $dirs) {
        if (-not (Test-Path $dir)) { continue }
        foreach ($pattern in $patterns) {
            $hits += @(Get-ChildItem -Path $dir -Filter $pattern -File -ErrorAction SilentlyContinue)
        }
    }
    if ($hits.Count -eq 0) { return $null }
    return ($hits | Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
}

function Write-MyusiqSyncLog {
    param(
        [Parameter(Mandatory)][string]$Message,
        [switch]$NoConsole
    )
    New-Item -ItemType Directory -Force -Path $script:MyusiqDir | Out-Null
    $line = '{0}  {1}' -f (Get-Date).ToString('yyyy-MM-dd HH:mm:ss'), $Message
    # Append without a byte order mark, so every line of the log reads the same.
    $utf8 = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::AppendAllText($script:SyncLogPath, $line + [Environment]::NewLine, $utf8)
    if (-not $NoConsole) { Write-Host $line }
}
