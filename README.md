# BandScout Radio

BandScout Radio is an Android sideload app for offline receive paths that a phone or tablet **really exposes**: FM/AM radio nodes, Linux DVB nodes, local SDR bridges, packet-radio bridges, Android sensors, camera/microphone paths, GPS/location and device telemetry.

It is not an internet radio app. The `INTERNET` permission is used only for optional local TCP bridges such as `rtl_tcp` on `127.0.0.1` or a LAN device bridge.

## Rule of the project

No fake receiver buttons.

If Android exposes no device node, system/vendor API, USB/bridge path, camera/microphone path or sensor API for a source, the app reports that instead of pretending to receive it.

## Support matrix

API ranges below mean "possible through the public Android SDK or common Linux device nodes". They do **not** guarantee support on every device. OEM kernels, SELinux, permissions, missing drivers and hardware routing decide whether a given phone/tablet works.

| Source / standard family | Output | Backend | Support level | Android/API window where it may work | Required hardware / pipe |
|---|---:|---|---|---|---|
| FM / UKW broadcast | Audio | Native V4L2 radio | Real when exposed | Any Android version if `/dev/radio*` is exposed; most likely old/OEM/rooted devices | FM-capable tuner, readable `/dev/radio*`, antenna routing |
| AM / MW / LW / SW | Audio | V4L2 radio or RTL_TCP SDR | Real only with receiver/SDR | Device-node path any Android; SDR bridge API 19+ in this app | Receiver hardware covering the band or SDR bridge |
| Airband VHF AM | Audio | RTL_TCP SDR | Real with SDR bridge | API 19+ app TCP bridge | SDR + antenna, AM demod |
| CB 11 m | Audio | RTL_TCP SDR | Real with SDR bridge | API 19+ app TCP bridge | SDR covering 26-28 MHz, suitable antenna |
| PMR446 / LPD433 / FreeNet / 2 m / 70 cm / marine VHF | Audio | RTL_TCP SDR | Real with SDR bridge | API 19+ app TCP bridge | SDR covering the band, NFM demod |
| Generic VHF/UHF SDR | Audio / level | RTL_TCP SDR | Real with SDR bridge | API 19+ app TCP bridge | `rtl_tcp` compatible I/Q source |
| DVB-T / DVB-T2 | Audio + optional video | Linux DVB A/V | Real when nodes work | Any Android if Linux DVB nodes are exposed; MediaPlayer decoding depends on Android codec support | `/dev/dvb/adapter*/frontend*`, `demux*`, `dvr*`; compatible codecs |
| DVB-C / DVB-S/S2 IF | Audio + optional video | Linux DVB A/V | Opportunistic | Same as DVB-T/T2 | Linux DVB nodes and tuner path; external demod/tuner may be needed |
| ISDB-T / ATSC | Audio + optional video | Linux DVB A/V | Opportunistic | Same as DVB-T/T2 | Linux DVB-compatible frontend and Android-supported A/V codecs |
| LoRa / Meshtastic | Packet text/hex | Packet bridge | Real via device bridge | API 19+ app TCP bridge; BLE/USB vendor backends can be added separately | Meshtastic/LoRa device exposed as local TCP/serial bridge |
| NPR / New Packet Radio | Packet text/hex | Packet bridge | Real via modem bridge | API 19+ app TCP bridge | NPR modem/device bridge |
| APRS-like packet sources | Packet text/hex or SDR audio | Packet bridge / SDR | Partial | API 19+ app TCP bridge | Decoded gateway/bridge, or SDR audio only |
| Acoustic / microphone / underwater sound experiment | Audio monitor / level | Acoustic microphone | Real through Android mic path | AudioRecord exists since API 1; runtime mic permission from API 23+ | `RECORD_AUDIO`; waterproof phone may sound muffled underwater |
| Camera/flash PPG pulse | Audio tone / BPM estimate | Legacy Camera PPG | Real through camera frames | Legacy Camera API exists since API 1 and is still callable; runtime camera permission from API 23+ | Camera, ideally rear camera + torch; fingertip over lens/flash |
| Android heart-rate sensor | Audio tone | Sensor sonification | Real when exposed | Sensor type introduced around Android 4.4W/API 20; `BODY_SENSORS` permission required | Actual heart-rate sensor exposed by Android SensorManager |
| Android heart-beat event sensor | Audio click/tone | Sensor sonification | Real when exposed | Android 7/API 24+ sensor type; `BODY_SENSORS` permission required | Actual heart-beat sensor exposed by Android SensorManager |
| Fingerprint / biometric sensor | Diagnostic only | Fingerprint diagnostic | Real diagnostic, not pulse capture | Public FingerprintManager API 23-27; deprecated at API 28 in favor of BiometricPrompt; public APIs are authentication-only | Fingerprint hardware. Raw images/PPG are not exposed by normal Android SDK |
| Compass / orientation / tilt | Audio tone | Sensor sonification | Real when exposed | Sensor framework API 3+; rotation vector API 9+; fallback accelerometer + magnetometer | Android rotation-vector sensor or accel+mag fallback |
| Accelerometer shock / pickup / put-down | Audio hum/tone | Sensor sonification | Real when exposed | Sensor framework API 3+ | Android accelerometer |
| Gyroscope rotation | Audio tone | Sensor sonification | Real when exposed | Sensor framework API 3+ | Android gyroscope |
| Proximity / short-range ToF-like sensor | Audio tone | Sensor sonification | Real when exposed | Sensor framework API 3+ | Android proximity sensor; may internally be IR/ToF but not raw IrDA data |
| Light / lux | Audio tone | Sensor sonification | Real when exposed | Sensor framework API 3+ | Android light sensor |
| Barometer / pressure | Audio tone | Sensor sonification | Real when exposed | Sensor framework API 3+ | Android pressure sensor |
| GPS / network location changes | Audio tone | Sensor sonification | Real with permission | Location APIs exist since early Android; runtime location permission from API 23+ | Location permission and enabled GPS/network provider |
| Ambient temperature sensor | Audio tone | Sensor sonification | Real only when exposed | Ambient temperature sensor type API 14+ | Android ambient temperature sensor; rare on phones |
| Battery/device temperature telemetry | Audio tone | Sensor sonification | Real as telemetry | Battery broadcast exists since early Android | Android battery temperature field; not a thermal camera |
| External Geiger counter via sound | Click/audio monitor | Sensor sonification | Real with external acoustic source | AudioRecord API 1; runtime mic permission from API 23+ | Geiger counter/speaker/clicker near microphone |
| Thermal camera / FLIR-like imaging | Not exposed yet | none by default | Not implemented | Requires real vendor SDK/UVC backend | No fake UI source is provided |
| Camera depth / LiDAR-style scene scan | Not exposed yet | none by default | Not implemented | Camera2 depth output API 23+ on devices that expose it; backend not added yet | Real depth camera/ToF API required |
| IrDA receive | Not supported | none | Not implemented | Consumer IR public Android APIs are generally transmitter-oriented | No generic receive API |
| DAB / DAB+ / DRM / T-DMB / DVB-H / CMMB | Not exposed yet | none by default | Not implemented | Needs vendor decoder/API/device bridge | No fake playback source is shown |
| Cellular, Wi-Fi, Bluetooth RF traffic | Not supported | none | Not implemented | Normal apps do not receive raw demodulated baseband/Wi-Fi/BT RF | Not a controllable app audio/video source |
| Water-in-port antenna | Not supported | none | Deliberately not implemented | Unsafe and not a controllable Android RF input path | Do not use water/ports as an antenna experiment |

## Current backends

### Native V4L2 radio

Uses visible Linux radio device nodes such as `/dev/radio0`. This is the best path for old Android phones where FM radio was exposed by the kernel or vendor image.

### Linux DVB A/V

Uses `/dev/dvb/adapter*/frontend*`, `/dev/dvb/adapter*/demux*`, and `/dev/dvb/adapter*/dvr*`. The app can tune/lock, inspect MPEG transport streams, detect probable audio/video PIDs, and attempt live playback through Android media decoding.

### RTL_TCP SDR bridge

Connects to a local or LAN `rtl_tcp` compatible I/Q server. It can tune, estimate signal level, and demodulate simple mono WFM/NFM/AM audio for suitable bands.

### Packet bridge

Monitors an exposed packet/device stream as text or hex preview. This is intended for Meshtastic, LoRa, NPR, APRS-like bridges, or serial-to-TCP helpers. The app does not pretend to decode LoRa RF directly from a phone chip.

### Acoustic microphone

Uses Android `AudioRecord` to monitor the microphone. Useful for acoustic experiments, including a waterproof phone held underwater. It is not RF reception.

### Sensor sonification

Uses Android `SensorManager`, `LocationManager`, battery telemetry and optional microphone click detection to turn real local sensor changes into sound. Implemented modes include orientation/compass, shock/accelerometer, gyroscope, proximity/ToF-like distance, light, pressure, GPS/location, ambient temperature where exposed, battery/device temperature, Android heart-rate/heart-beat sensors where exposed, and external Geiger audio click detection.

### Camera/flash PPG

Uses the legacy Android Camera API for broad old-device compatibility. With a fingertip gently covering the rear camera and torch, the app estimates pulse from brightness variation and sonifies it. This is a basic PPG estimate, not a medical measurement.

### Fingerprint / biometric diagnostic

Checks whether public fingerprint/biometric capability is visible. It does not claim pulse capture because normal Android APIs expose fingerprint/biometric sensors for authentication, not raw frames.

## App layout

The UI adapts between portrait and landscape/tablet layouts:

- portrait: stacked and scrollable
- landscape or wide tablet display: controls left, status/video/memory right

## Basic use

1. Install the APK.
2. Choose a backend and press **Probe**.
3. Pick a band and antenna/input hint.
4. Use **Tune / Lock** or **Scan**.
5. Save useful candidates with **Save current**.
6. For DVB-T/T2 or similar sources, use **Probe TS** after a lock.
7. Press **Play live A/V**. Enable the video checkbox only when you want the transmitted picture as well as audio.
8. For SDR, start a local `rtl_tcp` compatible server and use **Play/monitor source**.
9. For LoRa/Meshtastic/NPR/APRS, expose the device through a local TCP/serial bridge and use the Packet backend.
10. For acoustic monitoring, select **Acoustic microphone source**, grant microphone permission, and use **Play/monitor source**.
11. For sensor sonification, select **Sensor sonification source**, pick a Sensor band, grant permissions only for modes that need them, and use **Play/monitor source**.
12. For pulse-from-camera tests, select **Camera/flash PPG pulse source**, grant camera permission, gently place a fingertip over the rear camera/flash, and stop if the device gets warm.

## Build

Open the folder in Android Studio and build the `app` module.

Or use a terminal with Android SDK, NDK and CMake installed:

```bash
gradle assembleModernDebug assembleLegacy32Debug
```

Build variants:

- `modernDebug`: Android 5.0/API 21+, `arm64-v8a`, `armeabi-v7a`, `x86_64`
- `legacy32Debug`: Android 4.4/API 19+, `armeabi-v7a`, `x86`

Typical output paths:

```text
app/build/outputs/apk/modern/debug/app-modern-debug.apk
app/build/outputs/apk/legacy32/debug/app-legacy32-debug.apk
```

Install with:

```bash
adb install -r app/build/outputs/apk/modern/debug/app-modern-debug.apk

# or, for older 32-bit Android 4.4+ devices:
adb install -r app/build/outputs/apk/legacy32/debug/app-legacy32-debug.apk
```

Windows helpers are included:

```bat
BUILD_WINDOWS.bat
INSTALL_ADB_WINDOWS.bat
```

## Notes for developers

The app target is broad Android compatibility. The `modern` build starts at Android 5.0/API 21 for 64-bit-capable devices. The `legacy32` build starts at Android 4.4/API 19 for older 32-bit devices. Older access paths are used where they are still the most practical, for example legacy Camera API for PPG. Newer, locked-down paths are only used when Android exposes them through documented APIs or visible device nodes.

Add vendor backends as separate `RadioBackend` implementations rather than hiding assumptions in the UI.

Original source / updates: `github.com/zeittresor`
