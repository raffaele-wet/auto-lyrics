# Auto Lyrics — Spotify-Style Full-Screen & Multilingual Fork

An Android Auto & phone companion app that displays real-time synced and karaoke lyrics for the currently playing song, powered by **SyncLRC** & **LRCLIB** with on-device multilingual translation via **Google ML Kit**.

> Forked from [GitUpGitUp/auto-lyrics](https://github.com/GitUpGitUp/auto-lyrics) (`v1.9.6`) with a complete full-screen Spotify-style redesign for Android Auto (Car App Library) and phone.

## Screenshots

### Android Auto — Full-Screen View
![Android Auto Full-Screen](docs/screenshots/android_auto_fullscreen.png)

### Android Auto — Coolwalk Split-Screen Views
| Coolwalk Dashboard (2/3 Card) | Coolwalk Compact Mode (1/3 Card) |
| :---: | :---: |
| ![Coolwalk Dashboard](docs/screenshots/android_auto_dashboard.png) | ![Coolwalk Compact Mode](docs/screenshots/android_auto_compact.png) |

---

## Features Added & Improved in This Fork

### Android Auto (Car App Library — Full-Screen 2D Canvas)
- **Single Full-Screen Spotify-Style View:** Replaces the legacy multi-menu `MediaBrowserService` screens with a single clean full-screen `NavigationTemplate` 2D Canvas surface (`LyricsCarAppService` + `LyricsCarScreen` + `SpotifyLyricsRenderer`).
- **Vibrant Lightly-Blurred Album Art Background:** Real-time pure-Kotlin StackBlur (`BitmapBlur`) preserving vibrant artwork colors with a soft dark scrim and subtle text shadows for effortless readability while driving.
- **Spotify-Style Lyrics Typography:** Left-aligned bold lyrics with bright white active line, dimmed past/upcoming lines, smooth vertical scroll easing, and top/bottom edge fading.
- **Clean Word-by-Word Karaoke Mode:** Highlights sung words smoothly in bright white vs. dimmed unsung words when word-level timestamps are available (no intrusive brackets).
- **Direct On-Screen Media Controls:** Bottom player bar with rounded album artwork, track title, artist, and touchable `⏮` / `▶ ⏸` / `⏭` controls via `SurfaceCallback.onClick` with visual tap feedback.
- **Adaptive Coolwalk 1/3 Split-Screen Mode:** Automatically detects narrow 1/3 dashboard cards, hides artwork/title/artist to save space, and cleanly centers the `⏮ ⏯ ⏭` controls.
- **Quick Translate Toggle on Car Screen:** Uses Android Auto's mandatory single `ActionStrip` slot for an instant Translation ON/OFF button (`文A`), synced bidirectionally with the phone.

### Multilingual & On-Device Translation (Google ML Kit)
- **20 Supported Languages:** Choose your spoken language (`EN`, `IT`, `ES`, `FR`, `DE`, `PT`, `NL`, `PL`, `RO`, `RU`, `UK`, `TR`, `SV`, `CS`, `EL`, `AR`, `HI`, `JA`, `KO`, `ZH`) — foreign songs are automatically detected and translated on-device into your chosen language.
- **Custom Excluded Languages ("Don't Translate"):** Multi-select checklist to exclude any additional languages you already understand (for example, keep Italian as your target language while skipping English tracks).
- **Dedicated Translation Strip:** Compact frosted strip right below the main lyrics with a dynamic language badge (`IT`, `EN`, `ES`, …). Automatically collapses to give full height to lyrics when playing a song in your language or an excluded language.
- **Internationalized App UI:** Automatically follows your phone/selected language with built-in translations for **English** (default), **Italian**, **Spanish**, **French**, **German**, and **Portuguese** (both on Phone and Android Auto).

### Phone Companion App & Real-Time Car Sync
- **Unified Spotify-Style Phone & Performance UI:** Matching blurred cover background, faded edge lyrics, dedicated translation strip, and bottom player bar with `⏮ ⏯ ⏭` controls in both `MainActivity` and full-screen `PerformanceActivity`.
- **Centralized Settings Sheet → Live Android Auto Sync:** Every setting lives in one clean overlay sheet on the phone and updates the Android Auto Canvas **instantaneously in real time** via `SharedPreferences.OnSharedPreferenceChangeListener`:
  - Text size (`12sp`–`28sp`) & font family (`Sans`, `Serif`, `Mono`, `Cursive`)
  - Spoken/target language & excluded languages list
  - Translation ON/OFF & Karaoke word-by-word mode ON/OFF
  - Independent **Android Auto sync offset** (`aa_offset_ms`) and **Phone base sync offset** (`lyrics_offset_ms`)
  - Interactive **Tap to Sync** calibration
  - Notification Access status shortcut
- **Reliable Spotify & Media Player Detection:** Improved `MediaTracker` session selection prioritizing actively playing/buffering sessions with valid metadata, plus automatic background session refresh when idle or paused.
- **Offline Caching & Next-Track Prefetching:** Caches fetched lyrics locally and prefetches the next song in queue.

---

## Download & Install

Grab the latest pre-built signed APK from the [**Releases**](https://github.com/raffaele-wet/auto-lyrics/releases) page, or build it yourself from source.

### First-Time Setup on Phone

1. Install the APK and open **Auto Lyrics** on your phone.
2. Tap **Enable** on the permission banner and grant **Notification Access** to *Auto Lyrics*.
3. *(Recommended on Samsung / Xiaomi / OnePlus)* Set battery usage for *Auto Lyrics* to **Unrestricted** so media tracking stays active in the background.
4. Play a song in **Spotify** (or YouTube Music, Apple Music, Tidal, Poweramp, etc.).

### Enabling Sideloaded Apps on Android Auto

Because sideloaded APKs are installed outside Google Play, Android Auto requires **Developer Mode**:

1. Open **Android Auto** settings on your phone.
2. Scroll to the bottom and tap **Version** 10 times rapidly to unlock Developer Mode.
3. Open the **⋮** menu (top right) → **Developer settings** → enable **Unknown sources**.
4. Reconnect to your car (or start the Head Unit Server for DHU testing).
5. Launch **Auto Lyrics** from the Android Auto app launcher.

---

## Architecture

```
MediaListenerService (NotificationListenerService)
    │
    ▼
MediaTracker (singleton, StateFlow)
    │   ├── detects song changes → SyncLrcClient / LrcLibClient → LrcParser
    │   ├── on-device language ID & translation → LyricsTranslator + LanguageConfig (ML Kit)
    │   └── tracks playback position & transport controls
    │
    ├────────────────────────────┐
    ▼                            ▼
LyricsCarAppService          MainActivity & PerformanceActivity
  └─ LyricsCarScreen          (Phone UI + Centralized Live Settings Sheet)
      └─ SpotifyLyricsRenderer
         (Full-Screen 2D Canvas + Adaptive Coolwalk 1/3 Mode)
```

---

## Build from Source

### Prerequisites
- Android Studio Hedgehog (2023.1.1) or newer
- Android SDK 34
- JDK 17+ (or JDK 21)

### Build Commands
```bash
gradle assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

### Testing with Android Auto Desktop Head Unit (DHU)
1. Install **Android Auto Desktop Head Unit Emulator** (`extras;google;auto`) via Android SDK Manager.
2. On your phone: **Android Auto Settings → ⋮ → Start head unit server**.
3. Forward port `5277` and run the DHU:
   ```bash
   adb forward tcp:5277 tcp:5277
   cd $ANDROID_SDK/extras/google/auto/
   ./desktop-head-unit -c config/default_720p.ini
   ```

---

## Notes & Limitations

- **Navigation slot on Android Auto:** Rendering a custom full-screen 2D Canvas on Android Auto requires registering under the `NAVIGATION` Car App category (`NavigationTemplate`), so Auto Lyrics temporarily uses the navigation panel while open.
- **Lyrics coverage:** Synced and word-level karaoke lyrics depend on SyncLRC and LRCLIB availability (plain lyrics automatically scroll proportionally to track duration as fallback).

## Credits & License

- **License:** MIT
- **Original project:** [GitUpGitUp/auto-lyrics](https://github.com/GitUpGitUp/auto-lyrics)
- **Fork & Spotify-style redesign:** [@raffaele-wet](https://github.com/raffaele-wet), co-authored with **Antigravity** (Google DeepMind)
