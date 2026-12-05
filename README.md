# PulseHUD

A tiny, good-looking performance overlay for Android games. Real FPS, frametime, CPU, GPU, RAM,
battery and more in a small pill that sits on top of any game, emulator or streaming app.
It's so light you won't notice it's running.

- **Real FPS + frametime**, with a status dot: smooth, minor dips, or stutter
- **Everything else is opt-in:** CPU load, clock and temperature · GPU load, clock and temperature · RAM · battery %, watts and temperature · time.
  Only the stats you turn on are ever read.
- **Clear readout:** every number carries its unit (`38 %  3.5 GHz  46 °C`), with labelled CPU / GPU / BAT groups
- **Only shows in games:** hides itself on your home screen, launcher and normal apps
- **Hold to move:** press and hold the pill to drag it; it snaps to the nearest edge and remembers its spot
- **Quick Settings tile:** tap to turn it on or off. Long-press it for a menu with every setting, right over your game
- **Make it yours:** 10 accent colours, row or stacked layout, pill / rounded / square shape,
  3 sizes, 3 background strengths, glow / line / no outline, mono or sans font
- **Lean:** no AndroidX, no analytics, **no internet permission**. Stats are polled twice a second
  on one background thread, the pill only redraws when its text changes, and everything pauses while
  the screen is off.

## Install

Download the APK from [Releases](../../releases) and open it (allow "install unknown apps" if asked).
Android 8.0 or newer.

On first launch PulseHUD asks for three things and explains each one:

| Permission | Why |
|---|---|
| Display over other apps *(required)* | To draw the pill on top of your game. PulseHUD can't see, record or tap your screen. |
| Usage access *(recommended)* | To tell which app is in front, so the pill only appears in games and never on your launcher. Checked on the fly, never stored. |
| Notifications *(recommended, Android 13+)* | Android requires one while an overlay runs; it also has quick Move / Hide buttons. |

## Where the numbers come from

PulseHUD uses the best FPS source the device allows, in this order:

1. **SurfaceFlinger frame stats via [Shizuku](https://shizuku.rikka.app/)**: real presented
   frames for the game's own layer. Used automatically if Shizuku is already running; PulseHUD
   never asks you to set it up.
2. **The display's own frame counter** (`/sys/class/drm/*/measured_fps` on Qualcomm devices,
   where the system lets apps read it).
3. **A frame-timing estimate** (`Choreographer`) when neither of the above is available.
   The status dot is drawn hollow so you know it's an estimate.

CPU and GPU temperatures are the **average of all the chip's sensors**, the same way
MSI Afterburner / RivaTuner report them. Load and clocks come from `/proc/stat`, cpufreq and the
GPU driver (Adreno `kgsl`, Mali, MediaTek). Battery level, temperature and power come from Android's `BatteryManager`.

> **Device support note:** which kernel files an app may read depends on the phone's security
> (SELinux) policy. Some devices, including several gaming handhelds, allow all of them. Many
> stock phones block some. Anything a device won't expose is shown as `--` or greyed out in the app,
> and FPS falls back to the next source above.

## Build

Requirements: Android Studio (or JDK 17+ and the Android SDK, platform 36).

```sh
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # unsigned unless keystore.properties exists (see below)
```

To sign release builds, create `keystore.properties` in the project root (it's gitignored, never commit it):

```properties
storeFile=/path/to/your-release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

## Project layout

| File | What it does |
|---|---|
| `OverlayService.kt` | Foreground service: the pill window, polling loop, games-only visibility, hold-to-move |
| `PillView.kt` | The pill, drawn straight to a Canvas (no layouts) |
| `Readout.kt` | Turns stats into labelled groups and picks the status colours |
| `TimeStats.kt`, `DisplayFps.kt`, `FrameMeter.kt` | The three FPS sources |
| `SystemStats.kt` | CPU, GPU, RAM, battery, thermal readers (probed once, vendor-agnostic) |
| `GameDetector.kt` | Decides whether the app in front is a game |
| `Tiles.kt`, `QuickPanel.kt`, `PanelActivity.kt` | Quick Settings tiles and the long-press menu |
| `MainActivity.kt`, `SetupActivity.kt` | The app and the first-launch permission screen |
| `Look.kt`, `Prefs.kt` | Style presets and saved settings |

## License

MIT. See [LICENSE](LICENSE). Uses [Shizuku API](https://github.com/RikkaApps/Shizuku-API) (Apache 2.0).
