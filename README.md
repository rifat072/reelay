# Reelay

**Paste a link on your phone. Watch it on your TV.**

Reelay is an Android TV media player with a built-in web remote. Open it on the TV, scan the QR code with
your phone, then paste stream links, send movies and control playback from any browser on the same Wi-Fi —
no phone app, no typing URLs with a TV remote.

- **Plays almost anything** with AndroidX Media3 ExoPlayer: HTTP(S) files, HLS (`.m3u8`), DASH (`.mpd`),
  RTSP, and local MP4, MKV, WebM, MOV, AVI, TS and audio files.
- **Web remote** for phones, tablets and computers: play/pause, seek, volume, speed, audio tracks,
  subtitles (with sync and size), drag-and-drop uploads of multi-GB movies, library and history.
- **TV-first UI** built with Jetpack Compose for TV: D-pad navigation, resume where you left off,
  embedded and external subtitles (SRT, VTT, ASS/SSA, TTML), friendly error messages.
- **Private by default**: local-network only, PIN pairing, revocable devices.

## Screenshots

### On the TV

| Home: QR code, PIN and your media | Recently played and library |
| --- | --- |
| ![Reelay home screen on Android TV](docs/screenshots/tv-home.png) | ![Recently played and library rows](docs/screenshots/tv-library.png) |

| Player with D-pad controls and subtitles | Subtitle tracks, sync and size |
| --- | --- |
| ![Reelay player overlay](docs/screenshots/tv-player.jpg) | ![Subtitles side panel](docs/screenshots/tv-subtitles.jpg) |

### Web remote

<p>
  <img src="docs/screenshots/web-phone.png" alt="Web remote on a phone" width="260">
  &nbsp;
  <img src="docs/screenshots/web-phone-tracks.png" alt="Audio and subtitle controls on a phone" width="260">
</p>

![Web remote on a computer](docs/screenshots/web-desktop.png)

<sub>Video: <a href="https://mango.blender.org">Tears of Steel</a> © Blender Foundation, CC BY 3.0.</sub>

## Download

Grab the latest `Reelay-<version>.apk` from the [Releases](../../releases) page and side-load it:

1. On the TV: **Settings → Device Preferences → About**, press **Build** 7 times, then enable
   **Developer options → USB debugging** (network debugging).
2. On your computer: `adb connect <tv-ip>:5555` and accept the prompt on the TV.
3. `adb install Reelay-1.0.2.apk`

Requires Android 7.0+ (Android TV, Google TV, or any Android phone/tablet).

## Build & install

Requirements: JDK 17+, Android SDK (compile SDK 37). The Gradle wrapper downloads everything else.

```bash
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease        # minified release APK
./gradlew :domain:test           # unit tests
```

Install on a TV (enable *Developer options → USB/Network debugging* on the TV first):

```bash
adb connect <tv-ip>:5555
adb install -r app/build/outputs/apk/release/app-release.apk
```

Reelay appears in the Android TV launcher (leanback banner) and in normal phone/tablet launchers.

> Release signing reads `REELAY_STORE_FILE`, `REELAY_STORE_PASSWORD`, `REELAY_KEY_ALIAS` and
> `REELAY_KEY_PASSWORD` from Gradle properties (e.g. `~/.gradle/gradle.properties`). Without them the
> release APK is signed with the debug key.

## Using it

1. Open **Reelay** on the TV. The web remote starts automatically and the home screen shows the address
   (e.g. `http://192.168.1.20:8080`), a QR code and a 4-digit PIN.
2. Scan the QR code with your phone (it pairs automatically) or type the address and enter the PIN.
3. Paste a link and press **Play on TV**, or drop a movie into **Send a file to the TV**.
4. Control playback, volume, speed, audio tracks and subtitles from the phone; it stays in sync with the TV.

On the TV remote: **OK** play/pause, **◀ ▶** seek (hold to accelerate), **▲ ▼** show controls,
**Back** close menus / exit the player. Media keys work too.

## Architecture

```
┌──────────────────────── :app ────────────────────────┐
│ MainActivity (home, settings, device videos)         │
│ PlayerActivity (full-screen playback, PlayerView)    │
│ RemoteServerService (foreground service)             │
│ UiNavigator  ·  AppContainer (manual DI)             │
└───────┬──────────────┬──────────────────┬────────────┘
        │              │                  │
   ┌────▼────┐   ┌─────▼─────┐      ┌─────▼─────┐
   │ :player │   │  :server  │      │   :data   │
   │ Player- │   │ NanoHTTPD │      │ JSON store│
   │ Manager │   │ REST + WS │      │ library   │
   └────┬────┘   └─────┬─────┘      └─────┬─────┘
        └──────────────┼──────────────────┘
                 ┌─────▼─────┐
                 │  :domain  │  pure Kotlin: models, PlayerController,
                 └───────────┘  repository interfaces, MediaActions, validation
```

| Module | Responsibility |
| --- | --- |
| `:domain` | Models (`PlayerState`, `MediaInfo`, …), the `PlayerController` contract, repository interfaces, `MediaActions` use cases, URL / file-name validation. No Android dependencies; unit tested. |
| `:player` | `PlayerManager` — the **single** owner of ExoPlayer. Track mapping, friendly error messages, network-tolerant retry policy, volume control, subtitle engine. |
| `:server` | `ServerManager` (start/stop, port fallback, network changes), `RemoteHttpServer` (routing, auth, security filters), WebSocket hub, streaming uploads, the web dashboard (`src/main/assets/web`). Depends only on `:domain` interfaces. |
| `:data` | Atomic JSON-file repositories (settings, history/resume positions, paired devices) and the file-system media library. |
| `:app` | Compose TV screens, view models, foreground service, navigation glue. |

Key design points:

- **One PlayerManager.** The TV UI and the web API call the same `PlayerController`; both observe the same
  `StateFlow<PlayerState>`. Commands may come from any thread; `PlayerManager` hops to the main thread.
- **The web server is UI-independent.** It lives in a foreground service, survives screen changes, and only
  sends navigation *requests* (`ShowPlayer`, `GoHome`) that `UiNavigator` turns into activity changes.
- **Uploads never touch RAM.** The browser sends the raw file as the request body; the server copies it to a
  hidden `.part` file in 256 KB chunks and renames it on success. (Tested: 1.5 GB upload, flat ~114 MB PSS.)
- **Subtitles** are rendered by the app (Media3 `SubtitleView`) so size and sync can change instantly.
  External files (SRT/VTT/ASS/SSA/TTML, any encoding incl. Windows-1252) are parsed with Media3's parsers and
  support ± sync. A `Movie.srt` / `Movie.en.srt` next to a library file is loaded automatically.

## Web API

All endpoints are under `http://<tv-ip>:<port>`. When a PIN is required, send
`Authorization: Bearer <token>` (or `?token=` for the WebSocket). Request bodies are JSON
(`Content-Type: application/json`). Commands respond with `{"ok":true,"state":PlayerState}`; errors with
`{"ok":false,"error":"…"}` and a meaningful HTTP status.

| Method & path | Body | Notes |
| --- | --- | --- |
| `GET /api/info` | – | Public. App/device info, `pinRequired`, `authorized`, upload limits, accepted extensions. |
| `POST /api/pair` | `{pin, deviceName?}` | Public. Returns `{token}`. 5 wrong PINs → temporary lockout. |
| `GET /api/session` | – | 200 if the token is valid. |
| `GET /api/status` | – | Full `PlayerState`. |
| `GET /api/tracks` | – | Audio/subtitle tracks and selection. |
| `GET /api/library` · `GET /api/recent` | – | Uploaded files · history with resume positions. |
| `POST /api/play` | `{url, title?, type?, headers?}` · `{libraryId, fromStart?}` · `{recentId}` · empty | Empty body resumes. `type`: `AUTO`, `HLS`, `DASH`, `PROGRESSIVE`, `RTSP`. |
| `POST /api/pause` · `/api/toggle` · `/api/stop` · `/api/retry` · `/api/next` · `/api/previous` | – | |
| `POST /api/seek` | `{positionMs}` or `{offsetMs}` | |
| `POST /api/volume` | `{volume: 0-100}` or `{step: ±n}` | Uses the TV's media volume (falls back to player volume on fixed-volume devices). |
| `POST /api/mute` | `{muted?}` | Omit to toggle. |
| `POST /api/speed` | `{speed}` | 0.25–4. |
| `POST /api/resize` | `{mode?}` | `FIT`, `FILL`, `ZOOM`; omit to cycle. |
| `POST /api/audio/select` | `{id, makeDefault?}` | `makeDefault` stores the language preference. |
| `POST /api/subtitle/select` · `/api/subtitle/disable` | `{id, makeDefault?}` · `{makeDefault?}` | |
| `POST /api/subtitle/offset` | `{offsetMs}` or `{deltaMs}` | Positive delays subtitles. |
| `POST /api/subtitle/size` | `{scale}` or `{delta}` | 0.5–2.5. |
| `POST /api/upload/check` | `{name, size, subtitle?}` | Validates before sending bytes. |
| `POST /api/upload?name=<file>` | raw bytes (`application/octet-stream`) | Video/audio → library; subtitles → attached to current playback. |
| `POST /api/subtitle/upload?name=<file>` | raw bytes | Subtitle only; loads and selects it. |
| `POST /api/library/delete` · `DELETE /api/library/<id>` | `{id}` | |
| `POST /api/recent/remove` | `{id}` | |
| `POST /api/ui/home` · `/api/ui/player` | – | Pause & show TV home · bring the player to front. |
| `GET /ws` | – | WebSocket. Server pushes `{"type":"state"|"library"|"recent"|"uploads"|"toast","data":…}`. |

Example:

```bash
curl -X POST http://192.168.1.20:8080/api/play \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"url":"https://example.com/live/master.m3u8"}'

curl -X POST -T movie.mkv -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/octet-stream" "http://192.168.1.20:8080/api/upload?name=movie.mkv"
```

## Security

- Requests are accepted only from private, link-local and loopback addresses (plus CGNAT/IPv6 ULA).
- The `Host` header must be an IP address, `localhost` or `*.local` — this blocks DNS-rebinding attacks.
- State-changing requests with a foreign `Origin` are rejected and JSON bodies require
  `application/json`, so web pages you visit cannot control the TV (CSRF).
- Optional PIN pairing (on by default). Tokens are random 256-bit values; only their SHA-256 is stored.
  Paired devices can be revoked individually or all at once in Settings; revoked dashboards are disconnected.
- Upload names are flattened and sanitized (no paths, control or reserved characters), written only inside the
  app's media directory, checked against the extension allow-list, the configured size limit and free space.
- The dashboard is served with a strict Content-Security-Policy and no third-party resources.
- Traffic is plain HTTP on your LAN. Don't port-forward the TV to the internet.

## Known limitations

- **Embedded subtitles can only be delayed**, not shown earlier (they're decoded in real time). External
  subtitle files support both directions.
- Codec support is the device's: e.g. DTS or Dolby audio plays only if the TV has a decoder (the app explains
  this and lets you pick another track). No FFmpeg extension is bundled.
- On Android 10+, if the app is fully in the background, Android may block it from bringing the player to the
  front when the phone starts something; open Reelay and playback is there.
- Many Android TV devices ship without a system file picker; use **Videos on this TV** (MediaStore, includes
  USB drives) or upload from your phone instead.

## Project layout

```
app/        Compose TV UI, service, wiring
domain/     Pure Kotlin core (+ unit tests)
data/       Persistence and media library
player/     PlayerManager and Media3 integration
server/     HTTP/WebSocket server and web dashboard (src/main/assets/web)
```

## License

[MIT](LICENSE) © 2026 Md. Rifat Haider Chowdhury
