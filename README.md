# Nexus OS

Native Android workspace with a lavender glass interface. The existing Python loopback prototype remains a separate lab fixture.

## Current candidate
Kotlin + Jetpack Compose, package com.nexus.os.preview. Native home, Arabic/English and RTL, dark theme, persistent local tasks, read-only battery and system metrics. Other modules clearly show their planned status. No network or storage permissions, no HTTP server, no working Codex or Termux runtime integration yet.

## Build
Use JDK 17, Android SDK 35, Gradle 8.9:
```sh
gradle :app:assembleDebug :app:lintDebug
```
Expected APK: app/build/outputs/apk/debug/app-debug.apk. A debug APK is for testing only. Build/install results must be recorded independently.

See docs/ARCHITECTURE.md and docs/ROADMAP.md. Original Termux and existing projects must remain unchanged.

[AutoTrade market engine setup, replay and verification](docs/NEXUS_MARKET_ENGINE.md)
