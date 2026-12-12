# Wear install helper

Pushes the Myusiq Wear APK to the OnePlus Watch 2R over Wi-Fi with `adb`, and
keeps the watch in step with the phone app. The phone is never touched.

## On the watch (once)

1. Settings > System > About > tap **Build number** seven times. This turns on
   **Developer options**.
2. Settings > System > Developer options > turn on **Wireless debugging**.
3. Keep the watch on the same Wi-Fi as the PC.
4. Open **Wireless debugging** and note the **IP:port** shown at the top (for
   example `192.168.1.40:40001`).
5. Tap **Pair device with pairing code**. The watch shows another IP:port and a
   six digit code. Keep this screen open until the PC has paired.

## On the PC (once)

Put the Wear APK in `tools\wear\apks\` as `Myusiq-Wear-v1.9.1.apk`, or pass its
path with `-Apk`.

```powershell
cd tools\wear
.\Set-Watch.ps1 -PairingAddress 192.168.1.40:37123 -PairingCode 123456 -Address 192.168.1.40:40001
.\Install-Wear.ps1 -Version 1.9.1
```

After the first pairing the code is not needed again; set the watch up again
with `.\Set-Watch.ps1 -Address <ip:port>` when the address changes.

The scripts save the watch serial, its address and its model in
`%LOCALAPPDATA%\Myusiq\watch.json`. The pairing code is used once and is never
printed or saved.

## The automatic part

One check, now:

```powershell
.\Watch-Sync.ps1 -Once
```

Every 10 minutes in a window that stays open:

```powershell
.\Watch-Sync.ps1 -IntervalMinutes 10
```

Every 10 minutes in the background, as a scheduled task. Run this once in
PowerShell (change the path to this folder):

```powershell
$script = "$env:USERPROFILE\AndroidStudioProjects\Myusiq\tools\wear\Watch-Sync.ps1"
$action = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument "-NoProfile -ExecutionPolicy Bypass -File `"$script`" -Once"
$trigger = New-ScheduledTaskTrigger -Once -At (Get-Date) -RepetitionInterval (New-TimeSpan -Minutes 10)
Register-ScheduledTask -TaskName 'Myusiq Watch Sync' -Action $action -Trigger $trigger -Description 'Install the Myusiq Wear APK when the watch is older'
```

Stop it with `Unregister-ScheduledTask -TaskName 'Myusiq Watch Sync' -Confirm:$false`.

Each pass reads the phone version from `gradle.properties`, finds the Wear APK
for that version, finds the watch (saved serial, then `adb mdns` when its
address changed, then name and model), and installs only when the watch is
older. It writes one line per pass to `%LOCALAPPDATA%\Myusiq\watch-sync.log`:

```
2026-12-12 22:10:03  watch=192.168.1.40:40001 found=mdns version=1.9.1 watchCode=10900 apkCode=10901 action=installed nowCode=10901
```

Actions: `installed`, `up-to-date`, `no-watch`, `no-apk`, `error`.

## Notes

- `adb install -r` keeps the watch data.
- `Install-Wear.ps1` refuses an APK whose `versionCode` is not higher than the
  one on the watch. `-Force` installs it anyway.
- Both scripts refuse a device that does not report `watch` in
  `ro.build.characteristics`, so the phone cannot be installed on by mistake.
- Needs PowerShell 5.1 or later, `adb` on PATH (or `MYUSIQ_ADB`), and Android
  SDK build-tools for `aapt2`, which reads the APK version.
- `MYUSIQ_WEAR_DIR` overrides the folder for `watch.json` and the log (used by
  the tests).
