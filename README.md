# Arise Beats

A Solo Leveling–inspired, zero-dependency offline music player web app and native Android APK (`com.arise.beat`, v2.6).

## Highlights

- **100% Offline Single-File Web App (`index.html`)** — Zero external libraries or CDNs. Supports MP3, WAV, OGG, and M4A via drag-and-drop or multi-file import, stored locally in `IndexedDB`.
- **Futuristic HUD & Voice-Synced Visuals** — Sharp glossy dark HUD featuring a delta-time-locked, vocal-frequency-synced 3D holographic globe, liquid plasma orb, and live HTML5 Canvas spectrum visualizer.
- **5-Band Web Audio Equalizer** — `60Hz`, `230Hz`, `910Hz`, `3.6kHz`, and `14kHz` sliders with presets (`Flat`, `Bass Boost`, `Phonk`, `Vocal`, `Nightcore`).
- **Playlists, Queue & Controls** — Create, rename, delete, and manage custom playlists; favorites, shuffle, repeat (`Off` / `All` / `One`), playback speed (`0.85x`, `1x`, `1.25x`), sleep timer (`15m`, `30m`, `60m`, `Off`), and a built-in synthesized Demo Beat.
- **Native Android App (`android/`)**
  - `MediaBrowserService` with Media Resumption / Control Center player options
  - Lock-screen and notification shade controls (`MediaSession`)
  - `KeepAliveWebView` so audio continues smoothly in the background and after playlist restarts
  - 4×3 home-screen widget (**Arise Beats Player**)
  - Persistent SAF audio file picker with automatic filename cleanup

## Download APK

Grab the latest signed release build directly from [`releases/Arise-Beats-v2.6.apk`](releases/Arise-Beats-v2.6.apk) (Android 7.0+ / API 24+).

## Project Structure

```text
arise-beats/
├── index.html                  # Standalone offline web app
├── android/
│   ├── AndroidManifest.xml     # App manifest (com.arise.beat, v2.6)
│   ├── assets/arise-beat.html  # Bundled WebView app asset
│   ├── java/com/arise/beat/    # MainActivity, MediaPlaybackService, WidgetProvider
│   └── res/                    # Layouts, adaptive icons, strings, drawables
└── releases/
    └── Arise-Beats-v2.6.apk    # Signed release APK (v2.6)
```

## Build APK from Source

Requires Android SDK Build-Tools 35.0.0, Android Platform 35, and JDK 11+.

```bash
cd android
BT=/opt/android-sdk/build-tools/35.0.0
AJ=/opt/android-sdk/platforms/android-35/android.jar
mkdir -p build/gen build/obj build/dex

$BT/aapt2 compile --dir res -o build/res.zip
$BT/aapt2 link -o build/base.apk -I $AJ --manifest AndroidManifest.xml -A assets --java build/gen build/res.zip
javac --release 11 -classpath $AJ -d build/obj $(find java build/gen -name '*.java')
$BT/d8 --min-api 24 --lib $AJ --output build/dex $(find build/obj -name '*.class')
(cd build/dex && zip -q ../base.apk classes.dex)
$BT/zipalign -p -f 4 build/base.apk build/aligned.apk
# Sign build/aligned.apk with your own keystore using apksigner
```

> Local signing keystores (`*.jks` / `*.keystore`) are intentionally excluded from this repository.

## Related Apps

- [Arise Notes](https://github.com/mglenchants/arise-notes) — Solo Leveling–inspired Liquid Glass Quick Notes & Reminders app
