# PauseClip

Android voice-clip recorder with **pause/resume** recording. Pause mid-sentence, resume, and still end up with one continuous `M4A` (AAC, 44.1 kHz) clip instead of two files.

## Features

- **Record / Pause / Resume / Stop & save** with a live `mm:ss.d` timer that excludes paused time.
- **Saved clips list**: recordings are stored privately in `files/clips/clip_YYYYMMDD_HHmmss.m4a` and listed newest-first with date and size.
- **Playback**: tap a clip to play, tap again (or let it finish) to stop.
- **Delete**: long-press a clip and confirm.

## Project layout

```
settings.gradle / build.gradle            Gradle 8.7 project, AGP 8.5.2, Kotlin 1.9.24
app/build.gradle                          Android module (namespace com.pauseclip.app, minSdk 26, targetSdk 34)
app/src/main/AndroidManifest.xml          RECORD_AUDIO permission + launcher activity
app/src/main/java/com/pauseclip/app/MainActivity.kt
app/src/main/res/layout/activity_main.xml
app/src/main/res/values/{strings,colors,themes}.xml
app/src/main/res/drawable/{divider,ic_launcher}.xml
.github/workflows/build-apk.yml           CI: builds app-debug.apk and uploads it as an artifact
```

No third-party dependencies: the app uses only the Android framework (plain `Activity`, `MediaRecorder`, `MediaPlayer`, platform widgets).

## Building

Local build needs JDK 17+ and the Android SDK (platform 34):

```bash
gradle assembleDebug
# output: app/build/outputs/apk/debug/app-debug.apk
```

In GitHub Actions, run the **Build PauseClip APK** workflow (manual `workflow_dispatch` or push to `main`) and download the `PauseClip-debug-apk` artifact.
