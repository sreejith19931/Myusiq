# Myusiq

**A free, offline, ad-free music player for Android, with a Wear OS app.**

<p align="center">
  <img src="docs/images/webp/screenshot_player.webp" alt="Myusiq now playing screen" width="280" />
</p>

<p align="center">
  <a href="https://github.com/sreejith19931/Myusiq/releases/download/v2.0.9/Myusiq-v2.0.9.apk"><strong>⬇️ Download Myusiq v2.0.9 for Android (13.4 MB)</strong></a>
</p>

<p align="center">
  Android 8.0 or newer · free · no ads · no account · MIT licence · <a href="https://myusiq.vercel.app/privacy.html">privacy</a>
</p>

<p align="center">
  ⭐ <a href="https://github.com/sreejith19931/Myusiq"><strong>Star Myusiq on GitHub</strong></a><br>
  If Myusiq is useful to you, a star helps other people find it. It costs nothing and it keeps the project going.
</p>

---

| | |
| :--- | :--- |
| **Phone app** | [Myusiq v2.0.9 APK, 13.4 MB](https://github.com/sreejith19931/Myusiq/releases/download/v2.0.9/Myusiq-v2.0.9.apk) |
| **Watch app** | [Myusiq-Wear v2.0.9 APK, 7.7 MB](https://github.com/sreejith19931/Myusiq/releases/download/v2.0.9/Myusiq-Wear-v2.0.9.apk) |
| **Requires** | Android 8.0 (API 26) or newer · Wear OS 2.0 or newer for the watch |
| **Price and licence** | Free. MIT licence, full source in this repository |
| **Help** | [Issues](https://github.com/sreejith19931/Myusiq/issues) · [Telegram support chat](https://t.me/+j2pPQYhxkz1mN2Yy) · punartham1993@gmail.com |
| **Website** | [myusiq.vercel.app](https://myusiq.vercel.app) |

It plays the music already on your phone. It reads your folders and tags, adds an
equalizer, synced lyrics and a watch app, and it never shows an ad or asks you to
make an account. Online features stay off until you start them. One exception:
the GitHub APK (sideload build) checks GitHub for a newer release once a day in
the background. The Play build does not do that check.

---

## 📱 What you see

<div align="center">
  <table>
    <tr>
      <td width="33%"><img src="docs/images/screenshot_tracks.png" alt="Tracks List" /></td>
      <td width="33%"><img src="docs/images/screenshot_player.png" alt="Music Player" /></td>
      <td width="33%"><img src="docs/images/screenshot_folders.png" alt="Folders Explorer" /></td>
    </tr>
    <tr align="center">
      <td><b>Library & Tracks</b></td>
      <td><b>Now Playing (Hi-Res Badge)</b></td>
      <td><b>Folders Explorer</b></td>
    </tr>
  </table>
</div>

<div align="center">
  <table>
    <tr>
      <td width="33%"><img src="docs/images/screenshot_equalizer.png" alt="Studio EQ" /></td>
      <td width="33%"><img src="docs/images/screenshot_janitor.png" alt="Library Janitor" /></td>
      <td width="33%"><img src="docs/images/screenshot_trimmer.png" alt="Audio Trimmer" /></td>
    </tr>
    <tr align="center">
      <td><b>10-Band Studio EQ</b></td>
      <td><b>Library Janitor Auto-Fix</b></td>
      <td><b>Audio Trimmer</b></td>
    </tr>
  </table>
</div>

<details>
<summary><b>More screenshots: setup, visualizer, driving mode, changelog</b></summary>

<div align="center">
  <table>
    <tr>
      <td width="33%"><img src="docs/images/screenshot_setup.png" alt="Setup Wizard" /></td>
      <td width="33%"><img src="docs/images/screenshot_visualizer.png" alt="Visualizer Studio" /></td>
      <td width="33%"><img src="docs/images/screenshot_driving.png" alt="Driving Mode" /></td>
    </tr>
    <tr align="center">
      <td><b>Streamlined Setup Wizard</b></td>
      <td><b>60fps Visualizer Studio</b></td>
      <td><b>Driving Mode</b></td>
    </tr>
  </table>
</div>

<div align="center">
  <table>
    <tr>
      <td width="33%"><img src="docs/images/screenshot_setup_folders.png" alt="Folder Discovery" /></td>
      <td width="33%"><img src="docs/images/screenshot_setup_personalize.png" alt="Personalize & Palette" /></td>
      <td width="33%"><img src="docs/images/screenshot_changelog.png" alt="What's New Changelog" /></td>
    </tr>
    <tr align="center">
      <td><b>Directory Discovery & Folders</b></td>
      <td><b>Theme & Color Palette</b></td>
      <td><b>What's New / Changelog</b></td>
    </tr>
  </table>
</div>

</details>

---

## ✨ What you get

* **Your library, kept in order**: tracks, albums, artists and folders, plus playlists, smart playlists and mood mixes.
* **A real equalizer**: 10 bands from 31 Hz to 16 kHz, bass boost, and a parametric EQ with AutoEQ profile import and a live response curve.
* **Lyrics that follow the song**: synced lyrics on screen, and a tap-to-sync editor to stamp lines during playback and save them into the file's tags.
* **Tags and artwork fixed for you**: Library Janitor finds missing art, unknown artists and messy titles, shows what it will change, and keeps an undo.
* **A trimmer for ringtones**: drag the waveform, trim the clip, then set it as ringtone, notification sound or share it.
* **Plays the way you drive or run**: Driving Mode with large touch controls, Android Auto browsing and search, a Wear OS app with tile and complication, home-screen widgets and app shortcuts.
* **Same volume for every track**: ReplayGain normalization, plus speed and pitch control.
* **Backup in one file**: playlists, favourites, history, tag edits, lyrics, EQ and settings. Restore can replace or merge.
* **Offline only when you want it**: one switch in Settings stops every optional network call — mood genre lookups, Janitor online matches, lyrics search, update checks in the GitHub build and scrobbling. A separate switch controls the automatic mood genre lookup.
* **Optional accounts, never required**: scrobble to ListenBrainz or Last.fm when you choose to connect one.
* **English, हिन्दी, தமிழ் and മലയാളം** in the interface.
* **It updates itself**: the GitHub APK checks for a newer release once a day, verifies the file size and SHA-256 (when GitHub publishes a digest), and hands it to the Android installer, which checks the signature first.

---

## 🚫 What Myusiq does not do

* It does not stream music and it does not download songs for you. It plays the files you already own.
* It has no account, no cloud sync and no upload of your library.
* It has no ads, no analytics and no tracking SDKs.
* It is Android only. There is no iPhone, web or desktop player.
* It does not record audio. Android reuses the "record audio" permission for the visualizer; see the [privacy page](https://myusiq.vercel.app/privacy.html).

---

## 📦 Install

1. Tap **[Myusiq v2.0.9 APK (13.4 MB)](https://github.com/sreejith19931/Myusiq/releases/download/v2.0.9/Myusiq-v2.0.9.apk)** on your phone.
2. Open the downloaded file. Android asks you to allow installs from this app — that warning shows for every app that does not come from a store. The APK is signed and built from this public source by GitHub Actions.
3. Follow the setup wizard: allow audio access, pick your music folders, done.

For a watch, install [`Myusiq-Wear-v2.0.9.apk` (7.7 MB)](https://github.com/sreejith19931/Myusiq/releases/download/v2.0.9/Myusiq-Wear-v2.0.9.apk) through the watch's developer options or `adb install`.

All versions stay on the [releases page](https://github.com/sreejith19931/Myusiq/releases).

---

## ❓ Questions

**Is it free?**
Yes. Free to use, MIT licensed, no paid tier.

**Which Android versions work?**
Android 8.0 (API 26) or newer. The watch app needs Wear OS 2.0 or newer.

**Does it need an internet connection?**
No. Playback, the library, lyrics you already have and the visualizer work offline. The app goes online only when you use an online feature: the Janitor's "search online", lyrics search, scrobbling, and the daily update check in the GitHub APK. Turn on "Offline only" in Settings → Backup & Maintenance to stop every optional network call at once.

**Where does my listening data go?**
Nowhere, unless you connect a scrobble account. There is no analytics and no account. The full list of network requests is on the [privacy page](https://myusiq.vercel.app/privacy.html).

**Will an update keep my library?**
Yes. Updates install over the old version. For a new phone, export a backup file in Settings and restore it on the new device.

**How do I get help?**
Open an [issue](https://github.com/sreejith19931/Myusiq/issues), ask in the [Telegram support chat](https://t.me/+j2pPQYhxkz1mN2Yy), or write to punartham1993@gmail.com.

---

## 🔒 Privacy

No ads, no analytics, no account. Your library, playlists, history and settings stay on your device. The network is used only for optional features: mood genre lookups, metadata and artwork lookups, lyrics search, update checks in the GitHub build, and scrobbling when you connect ListenBrainz or Last.fm. Each has its own switch, and "Offline only" in Settings → Backup & Maintenance stops them all at once. Read the [privacy page](https://myusiq.vercel.app/privacy.html).

---

## 🛠️ Build from source

The source code is this entire repository. To build Myusiq yourself:

```bash
git clone https://github.com/sreejith19931/Myusiq.git
cd Myusiq
./gradlew :app:assembleDebug   # debug APK, no signing needed
```

…or open the project in Android Studio (JDK 17 required, bundled with recent versions). The resulting APK lands in `app/build/outputs/apk/play/debug/` and `app/build/outputs/apk/sideload/debug/` (one per channel).

For a **release** build you need your own signing key: create a `keystore.properties` file in the project root with `storeFile`, `storePassword`, `keyAlias`, `keyPassword`, then run `./gradlew :app:assembleRelease`. See `keystore.properties.example` and [CONTRIBUTING.md](CONTRIBUTING.md). The release build stops with a clear error when the key or a password is missing; it never falls back to the debug key.

CI runs `assembleDebug`, the unit tests and Android Lint on every push; the lint report is in the run log. A `v*` tag builds the signed release APKs, verifies the assets, syncs the website and sends the Telegram announcement.

---

## 🧩 Under the hood

| Layer | Technology / Library |
| :--- | :--- |
| **Language & Async** | Kotlin 100%, Coroutines, StateFlow |
| **UI & Design System** | Material Design 3, Android Views (ViewBinding) + Jetpack Compose (Wear OS), dynamic palette extraction from album art, light and dark home-screen widgets, Wear OS tile and complication |
| **Audio Playback Engine** | AndroidX Media3 (ExoPlayer), `PlaybackParameters`, audio output routing |
| **Audio Processing** | Android native `AudioEffect` (`BassBoost`, `Virtualizer`, `PresetReverb`, `LoudnessEnhancer`) plus a parametric EQ inside the playback engine |
| **Local data** | Room (SQLite) for library, playlists and lyrics; DataStore and SharedPreferences for settings |
| **Tagging & Metadata** | JAudioTagger for ID3v2 tags; JSON backup/restore files chosen with the system file picker |
| **Images & Background** | Glide for artwork loading; WorkManager for background scans, scheduled encrypted local backups and the sideload update download |
| **Network** | iTunes, Deezer and MusicBrainz lookups for metadata and artwork; optional scrobbling to ListenBrainz and Last.fm; a daily GitHub release check in the sideload APK; no network for core playback |

---

## 💬 Community

* 💬 **Telegram support chat**: [t.me/+j2pPQYhxkz1mN2Yy](https://t.me/+j2pPQYhxkz1mN2Yy)
* 📢 **Telegram updates channel**: [t.me/MYUSIQUPDATES](https://t.me/MYUSIQUPDATES)
* 🐛 **GitHub Issues**: [report a bug](https://github.com/sreejith19931/Myusiq/issues)
* ✉️ **Email**: punartham1993@gmail.com

Myusiq is an independent open-source project. The full source is public, so anyone can read it, build it or check the claims on this page.

---

## 📈 Star history

[![Star History Chart](https://api.star-history.com/svg?repos=sreejith19931/Myusiq&type=Date)](https://star-history.com/#sreejith19931/Myusiq&Date)

---

## 📄 License

⭐ <a href="https://github.com/sreejith19931/Myusiq">Star Myusiq on GitHub</a> if it is useful to you — it helps other people find it.

This project is licensed under the **MIT License** — see the [LICENSE](LICENSE) file for details.

```
Copyright (c) 2024 Myusiq Contributors
```
