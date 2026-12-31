# Scrcpy Android

An open-source Android client for low-latency screen mirroring, audio streaming, remote input, file transfer, and app management on another Android device over ADB/TCP and Android 11+ Wireless Debugging.

Powered by the official unmodified [scrcpy](https://github.com/Genymobile/scrcpy) **5.2** server (built from the `third_party/scrcpy` submodule), Android `MediaCodec`, Jetpack Compose, and a hardened local `:libadb` transport stack (TLS 1.3 + BoringSSL-derived SPAKE2 pairing).

- **Current version:** `3.9.3-montre17` (`versionCode` 106)
- **Minimum Android version (controller):** Android 8.0 (API 26)
- **Target / compile SDK:** Android 16 (API 36), 16 KB page-size aligned
- **License:** [Apache-2.0](LICENSE)

> **Disclaimer:** Scrcpy Android is an independent open-source client for `scrcpy` and is not affiliated with, endorsed by, or sponsored by Genymobile, Romain Vimont, or Google LLC. Android is a trademark of Google LLC.

## Screenshots

<p align="center">
  <img src="docs/screenshots/1-devices.png" width="23%" alt="Saved devices list" />
  <img src="docs/screenshots/2-mirroring.png" width="23%" alt="Live screen mirroring" />
  <img src="docs/screenshots/3-controls.png" width="23%" alt="Floating session controls" />
  <img src="docs/screenshots/4-settings.png" width="23%" alt="Mirroring settings" />
</p>

## Highlights

- **Wireless Debugging, mDNS & QR Pairing:** Built-in six-digit **SPAKE2 pairing** and TLS 1.3 connection support for Android 11+, live LAN mDNS discovery (**Nearby devices** for `_adb-tls-connect._tcp` and `_adb-tls-pairing._tcp`), **QR Code Pairing** (**Show QR** for Android's Wireless Debugging scanner and **Scan QR** for `WIFI:T:ADB;...` or `scrcpy://` links), automatic port discovery when ports rotate, plus legacy TCP (`5555`) support on trusted local networks.
- **Low-Latency Video & Picture-in-Picture:** Hardware `MediaCodec` decoding (`H.264`, `H.265`, `AV1`, `VP8`, `VP9`), unbuffered gesture dispatch, local up-to-8x magnification & two-finger pan, camera viewfinder mirroring with **Picture-in-Picture (PiP)**, virtual displays, and **Adaptive Desktop** (`flex_display` + live resize).
- **Full Audio Pipeline (11 Sources):** `Opus`, `AAC`, `FLAC`, and raw `PCM` audio with selectable capture sources (`device`, `playback` with optional on-device duplication on Android 14+, `mic` presets, and call sources where permitted), optional background audio playback, and opt-in audio/video presentation-clock synchronization.
- **Mid-Session Switching (`Picture & sound`):** Switch video codec, audio codec, or audio source on the fly with one reconnect and automatic rollback if a target encoder rejects the new configuration.
- **Input Modes:** Direct multi-touch, **Precision Pad** (virtual trackpad pointer with tap, drag-lock, two-finger scroll, and speed steps for small targets), **Live Keyboard** (real-time IME synchronization including Hangul/CJK composition, navigation/editing key row, plus Draft mode), physical keyboard/mouse forwarding, bidirectional clipboard sync, and **Input Lock** for view-only sessions.
- **Screenshots & MP4 Recording with Sound:** Lossless packet-muxed MP4 screen recording (with synchronized AAC audio) and surface `PixelCopy` PNG screenshots, saved via Android's Storage Access Framework or shared directly through a narrowly scoped `FileProvider`.
- **File Push & APK / Split-Bundle Installer:** Stream files to the remote `Download` folder with collision-safe naming and cancellation, or install single `.apk` packages and split bundles (`.apks`, `.xapk`, `.apkm`, split-APK `.zip`) matched to the target device's ABI, screen density, SDK, and locales via `pm install-create` sessions.
- **Diagnostics & Connection Health:** Step-by-step connection checkup with per-stage timing, per-device connection failure history, live FPS / bitrate / socket-to-surface p50 & p95 client latency telemetry, and 60-second quality trend sparklines.
- **Portable Backups & Deep Links:** Versioned JSON profile export/import with conflict previews and 5-snapshot local rollback history, home-screen pinned shortcuts, and validated `scrcpy://` connection links.

## Wear OS Watch Client (`:wear`) & Built-in Watch Host

This repository also includes a standalone Wear OS client (`:wear`) and an integrated **Watch Host** inside `:app` (both sharing `com.andrewchqng.scrcpyremote` for Wear OS Data Layer authentication) backed by a shared `:core` library:

- **Voice Remote:** The watch app opens on the time surrounded by shortcuts. Tap the time to dictate a YouTube, web or Deezer search, or a shortcut to open its app on the phone, over Bluetooth and without Watch Host, Shizuku or root. Shortcuts and permissions are set under **Watch remote** on the phone. An app that is playing opens on its controls, once the phone app has notification access (used only to reach the media sessions): the crown is the volume, the ring around the screen is dragged to move in the song, and the queue is one tap away when the app shares it. Otherwise YouTube and Deezer offer a search and, for Deezer, moods; the results of a search are chosen on the watch. With an optional accessibility service, ads are skipped as soon as YouTube shows its own button for it, and the videos YouTube suggests, on its home page or after the current video, are shown as cards. Without it, suggestions are chosen by mirroring the phone's screen, over Wi-Fi and wireless debugging. The chapters an author wrote in the description of a video are listed too, with the same key as searches. The phone's video can also be seen on the watch, framed on the top of the phone's screen. The phone looks Deezer searches up in Deezer's public catalogue, and YouTube ones with the user's own YouTube Data API key (without one, the search opens on the phone). Timed lyrics come from [LRCLIB](https://lrclib.net), which receives the title, artist, album and length of the song being played. Messages of the apps chosen on the phone are read and answered on the watch, the conversations opened on the phone are copied there too (in memory only), and somebody who has not written yet is found with the search of the app itself. Those connected in [Beeper](https://www.beeper.com) can be read and answered through it, with the phone locked, once the user has allowed it. A page of settings has the choices for the player, the notifications and the phone's screen. Also available as a Tile with the shortcuts in it and a watch face complication. The phone's screen opens from the same page once a device has been paired in the mirroring screens, which have their own Tile. Away from Wi-Fi, it goes over the phone's hotspot, which the watch can turn on, or over Bluetooth: both rely on a relay that the watch leaves running on the phone the first time it is connected through wireless debugging after a restart.
- **Phone Screen Wherever the Wi-Fi Is:** The watch asks the phone for its current wireless debugging address before it connects. Optionally, the phone turns wireless debugging back on by itself after a Wi-Fi change or a restart (off by default, in the watch remote settings; the watch then grants `WRITE_SECURE_SETTINGS` over ADB).
- **Train Tickets:** Share the PDF or a screenshot of a ticket with the phone app to put its Aztec, QR or Data Matrix code on the watch, with the journey, day, time and seat. Tickets open without the phone, are excluded from backups and are removed a week after the journey.
- **Claude:** Dictate a request on the watch, check it, and open it in the Claude app or in Claude Code on the phone, ask a recent one again, then read the answer on the mirrored screen and reply by voice. It uses your own account in the official app, and nothing is sent until you press send there.
- **Pairing-Free Connection:** Toggle **Watch Host** directly from the main screen on your phone using **Shizuku** or **Root (`su`)** to bridge `scrcpy-server` over LAN TCP (`_scrcpy-watch._tcp.`) or **Wear OS Data Layer** (`MessageClient` wake + `ChannelClient` Bluetooth fallback when away from Wi-Fi). Standard ADB/TCP and Wireless Debugging pairing are also supported directly from the watch.
- **Pre-Connect Capability Probe:** Selecting a device on the watch confirms connectivity, queries the phone's screen resolution and available video encoders, and opens **Stream Settings** filtered to mutually supported codecs (showing phone HW/SW encode and watch HW/SW decode status).
- **Watch-First Controls & Bluetooth Preset:** Pinch-to-zoom, rotary crown scrolling (or vertical panning when zoomed), **Screen Ratio** physical resize (`1:1` / `3:4` with automatic and crash-safe `wm size reset`), single-gesture **long-press & absolute-drag** sliders (`240p–2560p`, `50 kbps–30 Mbps`, `5–120 fps`, audio off, `clipboard_autosync=false`), a **Bluetooth Preset** (`480p · 600 kbps · 20 fps` with CBR low-latency `video_codec_options` and adaptive bitrate step-down), and a 3-dots overlay with live FPS/bitrate/latency stats.
- **Resilience & Quick Connect:** Automatic reconnect on unexpected drops, 10-second idle disconnect when the watch screen dims, and a **Wear OS Tile** (`LastDeviceTileService`) for one-tap reconnection to the last device.

Build the local release APKs:

```bash
./gradlew :wear:assembleLocalRelease :app:assembleLocalRelease
```

## Documentation

- [Documentation Index](docs/README.md)
- [Changelog](CHANGELOG.md)
- [scrcpy 5.2 Server Features & Option Mapping](docs/SCRCPY_FEATURES.md)
- [Privacy Policy](app/src/main/assets/legal/privacy-policy.md) ([HTML](docs/privacy-policy.html))
- [Third-Party Software Notices](THIRD_PARTY_NOTICES.md) & [Third-Party Sources](third_party/README.md)
- [Contributing](CONTRIBUTING.md) · [Security Policy](SECURITY.md) · [License](LICENSE)

---

## Connecting to a Device

Only connect to devices you own or are explicitly authorized to control on a trusted local network. When using remote microphone or call-audio sources (`mic*`, `voice-call*`) or MP4 audio recording, you are responsible for complying with all applicable privacy, wiretapping, and all-party consent laws.

### Android 11+ Wireless Debugging (Recommended, Encrypted)

1. On the target Android device, enable **Developer options** and **Wireless debugging**.
2. Use **Show QR** (top bar or Pair dialog) to display an ADB pairing QR code and scan it from **Pair device with QR code** on the target device—or tap **Scan QR** to scan a target device's QR code / `scrcpy://` link.
3. Alternatively, tap **Pair device with pairing code** and enter the IP address, **pairing port**, and six-digit code manually (or tap a discovered **Nearby devices (mDNS)** entry).
4. Connect directly from **Nearby devices (mDNS)** or save the device using the main **connection port**.

When Wireless debugging is toggled off and back on, Android assigns a new connection port. For saved non-`5555` endpoints, Scrcpy Android queries `_adb-tls-connect._tcp` over mDNS during reconnect/retry and adopts a replacement port only when a single unambiguous numeric IP matches the saved host.

### Legacy ADB over TCP (Port 5555)

For Android 8–10 targets (or devices configured over USB):

```bash
adb tcpip 5555
```

Connect to `<device-ip>:5555` and accept the **Allow USB debugging** prompt on the target screen. Legacy ADB over TCP is **not encrypted** — use it only on trusted private networks and never expose port `5555` to the internet.

### Connection Links (`scrcpy://`)

`scrcpy://` links open directly into a confirmation dialog before connecting, never modifying stored device profiles:

```text
scrcpy://192.168.1.20:5555
scrcpy://connect?host=192.168.1.20&port=5555&name=Desk%20phone&preset=responsive&codec=h265
```

Supported query parameters:

| Parameter | Accepted values | Description |
|---|---|---|
| `preset` | `responsive`, `balanced`, `quality` | Sets resolution, video bitrate, and FPS together |
| `maxSize` | `640`–`2560` | Maximum video edge in pixels |
| `bitrate` | `1`–`30` | Video bitrate in Mbps |
| `fps` | `15`–`120` | Maximum frame rate |
| `codec` | `h264`, `h265`, `av1`, `vp8`, `vp9` | Video codec for the session |
| `orientation` | `follow`, `current`, `0`, `90`, `180`, `270` | Capture orientation lock |
| `displayId` | `0`–`4096` | Target display ID to mirror |
| `audio` | `device`, `playback`, `mic`, `mic-unprocessed`, `mic-camcorder`, `mic-voice-recognition`, `mic-voice-communication`, `voice-performance`, `voice-call`, `voice-call-uplink`, `voice-call-downlink`, `off` | Audio capture source or disabled audio |
| `audioCodec` | `opus`, `aac`, `flac`, `raw` | Audio codec for the session |
| `audioBitrate` | `16`–`320` | Audio bitrate in kbps (cannot combine with `audio=off`) |
| `audioDup` | `true`, `false` | Keep audio playing on target device (`audio=playback` on Android 14+) |
| `screenOff` | `true`, `false` | Blank target physical screen while mirroring |
| `stayAwake` | `true`, `false` | Keep target awake while charging |
| `keepActive` | `true`, `false` | Periodically signal user activity without changing system settings |
| `showTouches` | `true`, `false` | Show touch indicators on target screen |
| `server` | `5.2` (legacy `4.1` / `5.0` / `5.0.1` / `5.1` tokens migrate to `5.2`) | Compatibility server parameter |

Unknown, duplicate, out-of-range, or conflicting parameters reject the entire link rather than silently ignoring fields.

---

## Architecture Overview

```text
core/src/main/java/com/scrcpy/remote/
├── adb/        # ADB/TLS connection management, sync: file push, mDNS port discovery, RSA/X.509 identity
├── data/       # Saved devices, per-device & global settings codecs, versioned backups, rollback snapshots
├── scrcpy/     # scrcpy 5.2 options, stream framing, control/device messages, app/camera/display/encoder parsers
└── session/    # MirrorSession, MediaCodec video/audio pumps, PCM playback, MP4 muxer, APK/bundle installer

app/src/main/java/com/scrcpy/remote/
├── companion/  # Watch Host Shizuku/Root bridge, TCP/Data Layer server, wm size management
├── session/    # MirrorViewModel, foreground service, session coordination
└── ui/         # Jetpack Compose screens, floating controls, precision pad, live keyboard, legal & diagnostic views

third_party/libadb/
└── src/main/java/io/github/muntashirakon/adb/
                # Locally maintained libadb 3.1.1 with per-packet flow control, AdbTrustManager & Java Spake2
```

### Reliability & Security Design

- **ADB Identity Preservation:** Read errors (disk full or transient I/O failure) never overwrite existing ADB RSA keypairs. Corrupt keys or mismatched key/certificate pairs are atomically regenerated and verified by modulus.
- **Strict TLS & SPAKE2 Pairing:** Wireless debugging connections use `Spake2.java` (ported from BoringSSL under Apache-2.0) and `AdbTrustManager`, accepting only self-signed ADB certificates that verify the TLS handshake.
- **Bounded Backpressure:** Video (`4 MiB` packet cap, `8 MiB` ownership budget) and audio (`256 KiB` packet cap, `512 KiB` ownership budget) use pooled buffers and consumer-driven ADB packet acknowledgements (`2 MiB` peer-credit ceiling) so stalled decoders or networks cannot exhaust heap memory.
- **Input Safety:** Coalesced per-pointer move queues preserve all down/up/key/scroll transitions in order, release held pointers and keys on disconnect/focus-loss/rotation/lock, and enforce `SessionInputGate` boundaries when Input Lock is active.
- **Foreground Lifecycle:** Active sessions hold an Android `connectedDevice` foreground service (`mediaPlayback` when background audio is active; `dataSync` during active file transfers with Android 15 timeout handling).
- **Bundled Server Verification:** Built directly from the `third_party/scrcpy` submodule (`v5.2`) during Gradle build into `scrcpy-server-v5.2`. Both the APK asset and the remote copy on `/data/local/tmp/` are verified by SHA-256 before execution, and `BundledServerTest` pins the generated binary digest, size, and embedded version string.

---

## Building & Testing

### Prerequisites

- **JDK 21** (with `jvmTarget = 17` bytecode compatibility)
- **Android SDK 36** (`platforms;android-36`, `build-tools;36.0.0`, `platform-tools`)

The checked-in Gradle wrapper pins **Gradle 8.14.5** (with SHA-256 verification) and **Android Gradle Plugin 8.13.2**.

### Build & Unit Test Commands

On macOS / Linux:

```bash
chmod +x gradlew
./gradlew :core:testDebugUnitTest :app:testDebugUnitTest :wear:testDebugUnitTest :libadb:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew :app:assembleLocalRelease
```

On Windows PowerShell:

```powershell
.\gradlew.bat :core:testDebugUnitTest :app:testDebugUnitTest :wear:testDebugUnitTest :libadb:testDebugUnitTest :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:assembleLocalRelease
```

### Build Variants

- **`debug`** (`app/build/outputs/apk/debug/app-universal-debug.apk`): Universal debuggable APK signed with the local Android debug keystore.
- **`localRelease`** (`app/build/outputs/apk/localRelease/app-localRelease.apk`): R8-minified, resource-shrunk sideload APK signed with the local debug keystore for testing optimized builds without production signing keys.
- **`release`** (`:app:bundleRelease` / `:app:assembleRelease`): Production-signed build. Refuses to run unless signing credentials (`keystore.properties` or `SCRCPY_*` env vars) and public publisher metadata (`publisher.properties`) are configured.
- **Per-ABI splits:** Enabled by default to emit per-ABI (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`) APKs alongside the universal APK.

### Release Signing Configuration (Optional)

Copy `keystore.properties.example` to gitignored `keystore.properties` (or set `SCRCPY_KEYSTORE`, `SCRCPY_KEYSTORE_PASSWORD`, `SCRCPY_KEY_ALIAS`, `SCRCPY_KEY_PASSWORD`):

```properties
storeFile=release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=YOUR_KEY_ALIAS
keyPassword=YOUR_KEY_PASSWORD
```

### Instrumented Android Tests

With an Android 8.0+ (API 26–36) emulator or authorized test device connected:

```bash
./gradlew :app:connectedDebugAndroidTest
```

### Continuous Integration

[`.github/workflows/build.yml`](.github/workflows/build.yml) runs `:app:testDebugUnitTest`, `:libadb:testDebugUnitTest`, `:app:lintDebug`, `:app:lintLocalRelease`, `:app:assembleDebug`, `:app:assembleLocalRelease`, `:app:assembleDebugAndroidTest`, `:app:publicationRuntimeInventory`, and APK signature/badging checks on every push and pull request. An optional API 26 / API 36 emulator instrumentation and upgrade smoke matrix is available via manual `workflow_dispatch` (`run_device_tests: true`).

---

## Privacy & Open-Source Licenses

- **Zero Telemetry:** Scrcpy Android has no user accounts, analytics, crash-reporting SDKs, or ad networks. All screen, audio, input, clipboard, and file traffic flows directly between your controller device and the target device over your local connection.
- **Project License:** Original code in this repository is licensed under the [Apache License 2.0](LICENSE).
- **Third-Party Components:** Every bundled and runtime dependency is permissively licensed (`Apache-2.0`, `MIT`, `BSD-3-Clause`) and listed both in-app (**Settings -> App info -> Open-source licenses**) and in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
- **AI-Assisted Development:** The Wear OS client, integrated Watch Host, mDNS/QR pairing flows, and scrcpy `5.2` submodule integration were developed with assistance from **Antigravity (Google DeepMind)**. Experimental features (such as Wear Data Layer fallback and low-bandwidth encoder presets) are provided as-is—test carefully on your own devices.
