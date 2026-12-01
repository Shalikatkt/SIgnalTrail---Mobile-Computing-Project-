You are an expert Android/Kotlin engineer. Create a complete Gradle-based Android project (I build from VS Code, not Android Studio) for a mobile network measurement app for my university course (CS4473 Mobile Computing, Option F). Run the build yourself, fix every error, and do not stop until `./gradlew assembleDebug` succeeds and produces `app/build/outputs/apk/debug/app-debug.apk`.

## Goal
Measure signal strength, response time (latency) and short-download throughput on Wi-Fi and mobile data at five campus locations, and export everything as CSV.
Locations: P1 Central Court, P2 Goda Uda Canteen, P3 Department Entrance, P4 Indoor Corridor, P5 FYP lab / Seminar Room.
Test devices: Huawei GR5 (Android 7, Wi-Fi + mobile data) and Xiaomi Pad 6 (Android 14, Wi-Fi only, no cellular).

## Technical constraints
- Kotlin, minSdk 24, targetSdk 34, compileSdk 34, package `com.group5.netmeasure`. Gradle Kotlin DSL, AGP 8.5.x, Kotlin 2.0.x, JDK 17.
- No third-party libraries, no AndroidX, no Material, no Compose. Framework APIs only (HttpURLConnection, ConnectivityManager, WifiManager, TelephonyManager). One Activity; build the UI in code (no XML layouts).
- Permissions: INTERNET, ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE. READ_PHONE_STATE is requested at runtime only on Android 11+ devices that have telephony. No location / GPS permission.
- HTTPS only (cleartext disabled). Do not force an orientation; keep the session alive across rotation (configChanges).

## UI: minimal, strictly black and white
White background, black text, 2dp black outlines; a selected button is black with white text. Monospace for numbers. No colours, icons, shadows or animations. Keep the screen on (FLAG_KEEP_SCREEN_ON).
One scrolling screen with: server URL field (saved between launches); location selector P1-P5 (show the place name under it); condition selector Wi-Fi / Mobile data (Mobile disabled if the device has no telephony); run (day) selector 1-3; time window Morning / Lunch / Pilot (default from the clock); a live panel (active connection type, whether it matches the intended condition, Wi-Fi RSSI in dBm + frequency, cellular level 0-4 + technology); a big START button; last-session result; list of this app run's sessions; saved-rows counter; EXPORT CSV and CLEAR (with confirm) buttons.

## Measurement behaviour (one session = one location + one condition)
1. Save the latest signal reading every 5 s while the session runs (and once at the start and end).
2. Send 3 small GET requests to `<server>/probe`, then download `<server>/download` once (a fixed 1 MiB file).
3. For every request: 15 s limit (enforce an overall deadline with a watchdog), a new connection each time so response time includes connection setup, caching off, `Accept-Encoding: identity`, count received bytes, mark BYTES_MISMATCH if the download is not exactly 1,048,576 bytes. Time everything with `SystemClock.elapsedRealtime()`.
   Response time = from starting the request until the body is fully read.
   Download speed (Mbps) = received_bytes x 8 / (request_duration_seconds x 1,000,000).
4. Check the active connection (type, network handle, VPN) before and after each request and count ConnectivityManager callback events. If the connection changed, differs from the intended condition, or a VPN is active, write `valid=0` so it can be kept out of the main comparison. Failed requests and timeouts are still saved, with an outcome: OK, TIMEOUT, ERROR, HTTP_xxx or BYTES_MISMATCH.
5. From app start, keep a ConnectivityManager default-network callback running (`registerDefaultNetworkCallback`) and log lost / restored / changed connections as EVENT rows.

APIs (as in my proposal):
- Wi-Fi RSSI via `WifiInfo.getRssi()`: `WifiManager.getConnectionInfo()` below Android 12; `WifiInfo` taken from `NetworkCapabilities.getTransportInfo()` on Android 12+. Also record frequency and link speed, and which source was used.
- Cellular: `TelephonyManager` + `PhoneStateListener.onSignalStrengthsChanged()` -> `SignalStrength.getLevel()` (0-4), plus the data network type name.

## CSV
Append each row immediately to a private file (so a crash loses nothing). EXPORT CSV uses `ACTION_CREATE_DOCUMENT` (no storage permission). One file, these columns in this order:
timestamp, date, window, run, session_id, location, device, android_version, intended_conn, record_type (SIGNAL|PROBE|DOWNLOAD|EVENT), seq, conn_before, conn_after, conn_changed, valid, wifi_rssi_dbm, wifi_freq_mhz, wifi_link_mbps, rssi_source, cell_level, cell_tech, duration_ms, bytes, speed_mbps, http_code, outcome, note

## Also create
- `server/server.py`: Python 3, standard library only. `GET /probe` returns 2 bytes; `GET /download` returns the same fixed 1 MiB every time; no-store headers; optional `--cert/--key` for TLS; request log.
- `README.md`: JDK 17 + Android SDK setup for VS Code, `./gradlew assembleDebug`, `adb install -r`, and how to run the server behind an HTTPS tunnel.

## Process
Build, read errors, fix, rebuild until it succeeds. Then print the APK path and size and give me a 5-line summary of the files. Do not add features beyond this spec.
