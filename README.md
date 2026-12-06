# Auto Lyrics (Spotify-Style Fork)

An Android Auto & phone companion app that displays real-time synced and karaoke lyrics for the currently playing song, powered by [SyncLRC](https://lrclib.net/) & [LRCLIB](https://lrclib.net/) with on-device multilingual translation via Google ML Kit.

> Forked from [GitUpGitUp/auto-lyrics](https://github.com/GitUpGitUp/auto-lyrics) (`v1.9.6`) with a complete full-screen Spotify-style redesign for Android Auto (Car App Library) and phone.

## What's New in This Fork (`v2.1.0`)

- **Full-Screen Spotify-Style Android Auto UI (Car App Library)**
  - Single full-screen `NavigationTemplate` Canvas view replacing the multi-menu media browser layout.
  - Vibrant lightly blurred album artwork background with subtle gradient scrim and smooth vertical scroll interpolation.
  - Left-aligned bold lyrics with bright white active line (clean word-by-word karaoke fill when available), dimmed surrounding lines, and smooth top/bottom edge fading.
  - Bottom player strip with rounded album artwork, track title, artist, and touchable `⏮ ⏯ ⏭` playback controls via `SurfaceCallback.onClick`.
  - **Coolwalk Split-Screen Support:** automatically switches to a compact centered-controls bottom bar when displayed in a narrow 1/3 dashboard card.
  - Quick on-screen Translation ON/OFF toggle in the minimal `ActionStrip`.
- **On-Device Multilingual Translation (Google ML Kit)**
  - Choose your spoken language (**20 languages supported** for translation + localized app UI for English, Italian, Spanish, French, German, and Portuguese).
  - **Excluded languages list:** pick languages you already understand so songs in those languages aren't translated.
  - Dedicated compact translation strip directly below the main lyrics (automatically hidden for songs in your language or excluded languages).
- **Real-Time Phone → Android Auto Settings Sync**
  - All settings live in a clean overlay sheet on the phone (text size, font family, language, excluded languages, translation ON/OFF, karaoke mode, Android Auto & phone sync offsets, Tap to Sync) and update the Android Auto Canvas **live in real time**.
- **Redesigned Phone & Performance UI**
  - Unified Spotify-style interface on both the main phone screen and full-screen Performance mode, with automatic active media session refresh for reliable Spotify detection.

## Architecture

```
MediaListenerService (NotificationListenerService)
    │
    ▼
MediaTracker (singleton, StateFlow)
    │   ├── detects song changes → SyncLrcClient / LrcLibClient → LrcParser
    │   ├── on-device language ID & translation → LyricsTranslator (ML Kit)
    │   └── tracks playback position & transport controls
    │
    ├────────────────────────────┐
    ▼                            ▼
LyricsCarAppService          MainActivity & PerformanceActivity
  └─ LyricsCarScreen          (Phone UI + Live Settings Sheet)
      └─ SpotifyLyricsRenderer
         (Full-Screen 2D Canvas)
```

## Setup

### Prerequisites

- Android Studio Hedgehog (2023.1.1) or newer
- Android SDK 34
- JDK 17+
- A physical Android device (Android 8.0+)

### Build

1. Open the project in Android Studio, or build from the command line:
   ```bash
   gradle assembleRelease
   ```
2. Install on your device:
   ```bash
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```

### First-Time Setup

1. **Open Auto Lyrics** on your phone
2. **Grant notification access** — tap **Enable** and allow "Auto Lyrics" in system settings
3. **Disable battery optimization** (recommended on Samsung/Xiaomi devices so media tracking stays active in the background)
4. **Play a song** in Spotify or any other music player

### Using on Android Auto (Sideloaded APK)

Since this app is installed outside the Play Store, Android Auto requires **Developer Mode**:

1. Open **Android Auto** settings on your phone
2. Scroll to the bottom and tap **Version** 10 times to enable Developer Mode
3. Tap the **⋮** menu (top right) → **Developer settings** → enable **"Unknown sources"**
4. Reconnect to your car (or start the Head Unit Server for the Desktop Head Unit emulator)
5. Open **Auto Lyrics** from the Android Auto app launcher

### Testing with Android Auto Desktop Head Unit (DHU)

1. Install **Android Auto Desktop Head Unit Emulator** (`extras;google;auto`) via Android SDK Manager
2. On your phone: Android Auto Settings → **⋮** → **Start head unit server**
3. Forward port `5277` and run the DHU:
   ```bash
   adb forward tcp:5277 tcp:5277
   cd $ANDROID_SDK/extras/google/auto/
   ./desktop-head-unit -c config/default_720p.ini
   ```

## Notes & Limitations

- **Navigation slot on Android Auto:** To render a full-screen 2D Canvas surface, the app registers as a `NAVIGATION`-category Car App (`NavigationTemplate`), which occupies the navigation panel while open.
- **Sideloaded distribution:** For Play Store distribution, Android Auto apps must pass Google's Car App category review.
- **Lyrics availability:** Synced/karaoke lyrics depend on SyncLRC and LRCLIB coverage.

## License

MIT
