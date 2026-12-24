# Cube Solver 3D

100% offline native Android 3×3 Rubik's Cube 3D guided solver built with Kotlin, Jetpack Compose, OpenGL ES 3.0, and a pure-Kotlin `min2phase` Kociemba solver.

## Download APK (v1.0.0)

- **[Download `cube-solver-3d-v1.0.0.apk` (2.1 MB)](https://github.com/maxsainz2000/rubics_solver/raw/v1.0.0/releases/cube-solver-3d-v1.0.0.apk)**
- **Releases page**: https://github.com/maxsainz2000/rubics_solver/releases/tag/v1.0.0
- **Requirements**: Android 8.0+ (`minSdk 26`), OpenGL ES 3.0
- **Permissions**: Zero network permissions (`CAMERA` is requested at runtime only when using the optional camera scanner)
- **SHA-256**: `ba73c1246ffbb97ff606bb7bdb9b6ca135c454713476ac8f2dc4b1a8aefff9d3`

To install on Android, download the APK on your phone, tap it, and allow installing apps from your browser or file manager when prompted.

## Features
- **On-device Kociemba `min2phase` solver** in pure Kotlin (~20 moves HTM, p95 < 40 ms, CRC32 binary table cache)
- **Custom OpenGL ES 3.0 3D cube** with Classic Stickered & Modern Stickerless styles, raycasted 3D sticker painting, and flat 2D unfolded net toggle
- **3D curved slice arrows** with 6° idle motion preview, double-chevron 180° turns + projected `×2 · 180°` badge, shortest-arc auto-orbit camera, and persistent holding orientation HUD
- **Offline CameraX 6-face scanner** using dynamic per-session CIELAB calibration, glare trimming, and balanced 8-slot Hungarian assignment
- **4-stage cube validator** highlighting impossible pieces or parity errors directly on the cube

## Build from Source
```bash
./gradlew :core:cube:test :core:solver:test :core:gl-renderer:testDebugUnitTest \
          :core:storage:testDebugUnitTest :feature:input:testDebugUnitTest \
          :feature:solve:testDebugUnitTest :feature:camera:testDebugUnitTest \
          :app:testDebugUnitTest :app:verifyOfflineManifest
./gradlew :app:assembleRelease
```
