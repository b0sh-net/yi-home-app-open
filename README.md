# Yi Home Android

Native Android app (Kotlin, Material 3) for a personal YI Home account. It reproduces the
features of the repository's web app (login/registration/password reset, camera list,
cloud events, cloud recordings, rename/delete, P2P live view, SD card playback, colour
handling, cloud event notifications) with a **bilingual UI (Italian default, English
selectable in Account)** and **no advertising SDKs**.

## Requirements

- Windows/Linux/macOS with JDK 17+ (the project was built with JDK 25, Gradle 9.8.0, AGP 9.5.3)
- Android SDK with `compileSdk 36` and `build-tools 36.1.0`
- **Android 8.0 (API 26) or newer** device (no proprietary native library required)

Live and SD-card P2P are implemented entirely in Kotlin in the `it.yihome.app.p2p.pppp`
package: the APK no longer contains `libPPPP_API.so` or proprietary JNI bridges.

## Build and installation

```powershell
cd yi-home-app
.\gradlew.bat assembleDebug --console=plain
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`. For static checks:
`.\gradlew.bat lintDebug`.

## Architecture

| Package | Contents |
| --- | --- |
| `it.yihome.app.core` | Signed YI API client (`Api.kt`), HMAC/AES and YITAR cryptography (`CryptoUtils.kt`), JSON normalisation (`Jsons.kt`), models, session storage (`SessionStore.kt`), shared stores (`Stores.kt`), media download/decryption (`MediaRepository.kt`) |
| `it.yihome.app.p2p` | TNP session over the Kotlin CS2 PPPP transport (`P2p.kt`), live/SD commands, H.264 `MediaCodec` decoder to `SurfaceView` (`LiveStreamDecoder.kt`), serialized P2P service (`P2pService.kt`) |
| `it.yihome.app.p2p.pppp` | Kotlin reimplementation of the CS2 PPPP protocol: framing, InitString decoding, extended relay handshake 0x70/0x71/0x74/0x75, DRW multiplexing on channels 0..7 with ACK, reordering and retransmission (`PpppProtocol.kt`, `Cs2PpppSession.kt`) |
| `it.yihome.app.ui` | Programmatically built Activities and Fragments using Material 3: login, registration, password reset, 5-tab navigation (Home, Cameras, Events, Cloud, Account), camera detail, live/SD/remote player, image viewer; Account shows the current account, app language selector and sign-out |
| `it.yihome.app.notifications` | Cloud new-event checker (`EventNotifications`), 15-minute periodic WorkManager worker (`EventNotificationWorker`) and scheduler (`EventNotificationScheduler`) |

- **Languages**: all user-facing strings live in `res/values/strings.xml` (Italian default)
  and `res/values-en/strings.xml` (English). The language can be changed at runtime from
  **Account → App language** (Italiano / English), is persisted on the device, and applies to
  UI, formatters/dates, API errors, P2P errors and notifications.
- **Cloud API**: same endpoints, `hmac` signing (HMAC-SHA1 with `token&token_secret`) and
  gateways (`gw-us`, `gw-eu`, `gw-sg`, `api.xiaoyi.com`) as the web app.
- **P2P**: the view password is resolved fresh for every session via `/v5/devices/list` +
  `/v4/tnp/device_info`. The CS2 PPPP transport decodes the cloud `InitString` into the
  directory servers, opens a UDP/relay session using the extended protocol used by TNP
  cameras (or attempts a direct connection) and carries TNP frames over DRW channels 0..7.
  Video frames (codec `78` = H.264) are decrypted with the key derived from the view password
  (15 characters + `0`); the SD-card list uses command `9031`.
- **Cloud media**: encrypted YITAR images/videos are downloaded and decrypted locally
  (`MediaRepository`), while public HLS/MP4 streams are played with Media3/ExoPlayer.
- **Colour**: H.264 video is decoded with `MediaCodec` to a `SurfaceView`; the full-range
  `yuvj420p` format is handled by the system decoder without additional colour filters.
- **Event notifications**: the YI cloud has no public push notifications, so the app
  periodically polls `/v2/alert/list` (every 15 minutes in the background with WorkManager and
  every minute while the app is open) and posts a local notification for new events; tapping
  it opens the Events tab. On the first check after login, existing events are recorded as a
  baseline without notifying. Notifications are enabled by default, require the notification
  permission on Android 13+, and scheduled checks are stopped when signing out.

## Privacy, security and licensing

- No credentials or tokens are stored in source code or configuration files.
- The session (token, email, UID, password needed for P2P) is stored only on the device in
  private `SharedPreferences`; Android backups are disabled (`allowBackup=false`).
- Decrypted media in the temporary cache lives in the app's private cache directory.
- No advertising SDKs, proprietary P2P binaries or vendor native libraries are included.
- The PPPP transport is a Kotlin port derived from the MIT-licensed `cs2-pppp` project, with
  the extended relay protocol used by YI TNP cameras; see `THIRD_PARTY_NOTICES.md` for the
  licence and attribution details.

## License

This project is licensed under the **GNU General Public License v3.0** (`GPL-3.0-only`); see
[`LICENSE`](LICENSE). The MIT licence of the `cs2-pppp`-derived PPPP transport is compatible
with GPLv3; the required third-party notice is kept in
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

## Known limitations

- P2P prefers the CS2 relay provided by the YI directory servers; a direct connection path is
  implemented but is not the default. A network able to reach the YI P2P servers is required;
  only one P2P session per camera at a time is supported.
- P2P video has no audio (as documented in the original app analysis).
- Library versions are pinned in `app/build.gradle.kts`; lint warnings about dependency
  updates, `targetSdk 35` and ECB (required by the YI protocol) are known.
- Event notifications are not instant push notifications: in the background they depend on
  the WorkManager period (minimum 15 minutes, subject to manufacturer battery optimisations),
  while with the app open the check runs every minute.
