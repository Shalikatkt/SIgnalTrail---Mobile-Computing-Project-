# NetMeasure (CS4473 Option F - mobile network measurement)

Kotlin app + Python measurement server. Black-and-white UI, framework APIs only (no AndroidX).

## What is here
- `app/` - Android app (Kotlin, minSdk 24, targetSdk 34). Files: `MainActivity.kt` (UI), `Monitor.kt` (Wi-Fi / cellular signal + connectivity callbacks), `Session.kt` (3 probes + 1 MiB download), `Store.kt` (CSV).
- `server/server.py` - `/probe` (2 bytes) and `/download` (fixed 1 MiB).
- `PROMPT.md` - the prompt to regenerate the project with an AI agent in VS Code.
- `NetMeasure-debug.apk` (separate download) - prebuilt, debug-signed.

## Build in VS Code
1. Install JDK 17, then the Android SDK command-line tools; with `sdkmanager` install `platform-tools`, `platforms;android-34`, `build-tools;34.0.0`.
2. Set `ANDROID_HOME` (or create `local.properties` with `sdk.dir=/path/to/Android/Sdk`).
3. No `gradlew` yet? Install Gradle and run `gradle wrapper --gradle-version 8.7` once.
4. `./gradlew assembleDebug` -> `app/build/outputs/apk/debug/app-debug.apk`
5. `adb install -r app/build/outputs/apk/debug/app-debug.apk`

(The prebuilt APK was assembled with kotlinc 1.9.24 + aapt2 + dx and signed with a debug key. The Gradle files here were not run in that environment - if Gradle complains, bump the AGP/Kotlin versions in `build.gradle.kts`.)

## Server
```
python3 server/server.py --port 8000
cloudflared tunnel --url http://localhost:8000     # or: ngrok http 8000
```
Paste the resulting `https://...` address into the app's SERVER field. Both Wi-Fi and mobile data must reach it, so a tunnel (or a public host) is needed - campus Wi-Fi often blocks client-to-client traffic. Android 7.0 does not trust the Let's Encrypt root, so confirm in the pilot test that the Huawei can reach the address.

## Using the app
Pick location, condition, run (day) and time window; make sure the LIVE panel says `OK` next to `intended` (turn mobile data off for Wi-Fi tests and Wi-Fi off for mobile tests); press START. Use `Pilot` for practice runs and drop those rows in analysis. EXPORT CSV saves one file; keep rows with `valid=1` and `record_type` PROBE / DOWNLOAD for the main comparison.
