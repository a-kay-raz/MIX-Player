# MIX Player

<p align="center">
  <img src="app/src/main/ic_launcher-playstore.png" width="128" height="128" />
</p>

<p align="center">
  <b>Android video player with Telegram folders and Stremio addons, built on libmpv.</b>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Platform-Android-brightgreen.svg" />
  <img src="https://img.shields.io/badge/License-Apache--2.0-blue.svg" />
  <a href="https://github.com/a-kay-raz/MIX-Player/releases"><img src="https://img.shields.io/github/downloads/a-kay-raz/MIX-Player/total?logo=Github" /></a>
</p>

MIX Player is a personal fork of [REX Player](https://github.com/mpvRex/REX-Player)
(itself based on mpvEx) that adds two full sections on top of the REX/libmpv
player: a **Telegram** section where your channels and groups act as video
folders, and a **StreaM** section that speaks the Stremio addon protocol.
Everything plays in the same player, with all REX player options intact.

---

## Features

### Player (REX / libmpv)

- libmpv playback with hardware/software decoding, HDR, Anime4K modes
- Customisable controls and layout, gestures, PiP, background playback
- Subtitles: embedded, external files, online search, styling
- Audio/subtitle track selection, chapters, speed, aspect ratio, rotation
- Playlists, recents, resume, network streams (SMB/FTP/WebDAV/HTTP)
- Portrait and landscape layouts, center transport pill, lock mode

### Telegram section

- Login with your own Telegram account (phone + OTP + 2FA), using your own
  `api_id` / `api_hash` — no credentials are built in
- Channels, supergroups, groups and Saved Messages shown as folders
- Videos (and optionally audio files) inside each folder, with thumbnails,
  duration, size and date; search inside a folder, sort & view options
  (folder / tree / library, list / grid), pin channels to the top
- Streaming playback with a capped prebuffer (about 16 MB ahead), seek,
  resume, next/previous; full download to the Downloads folder on demand
- Archived/muted chat filters, cache size and clear in Telegram settings

### StreaM section (Stremio addons)

- Add addons by manifest URL — no Stremio account login needed
- **Cinemeta is built in**, so catalogs, details, seasons/episodes and cast
  work out of the box
- Catalog rows, genre chips, search with live suggestions and relevance
  ranking, movie/series details with cast photos and episode grouping
- Streams from all your addons with addon and quality filter chips;
  configurable addons get a gear to open their configuration page in-app
- Continue Watching, Library, watched marks, next-episode shortcut,
  subtitle language preference
- Torrent (infoHash) streams are listed but marked not supported — only
  HTTP/direct streams play

### App

- Bottom tabs (Home, Network, Telegram, StreaM, You) can each be hidden or
  reordered in Settings → Appearance → Bottom Navigation Tabs
- Dark/light themes, glass interface options from REX

---

## Installation

1. Download the latest signed **arm64** APK from
   [GitHub Releases](https://github.com/a-kay-raz/MIX-Player/releases).
2. Install it (allow installs from your browser/file manager if asked).
   Updates install over previous MIX Player builds; your login, addons and
   settings are kept.
3. Requires Android 8.0+ (API 26) on an arm64 device.

## Telegram setup

Telegram requires every client app to identify itself with an
`api_id` / `api_hash` pair, so MIX Player asks for your own:

1. Go to [my.telegram.org](https://my.telegram.org), log in with your phone
   number (the confirmation code arrives inside the Telegram app).
2. Open **API development tools** and create an app to get your
   `api_id` and `api_hash`.
3. In MIX Player, open the **Telegram** tab and enter them, then log in with
   your phone number, OTP and 2FA password if you have one.

Your `api_hash` is stored encrypted on the device and is never shared.
Do not share it with anyone.

## Adding Stremio addons

1. Open the **StreaM** tab and tap the red **S** avatar (StreaM Settings).
2. Paste an addon **manifest URL** (ends with `manifest.json`) and add it.
3. Catalogs appear on the StreaM home; addons can be enabled, disabled,
   reordered or removed from the same screen. Addons that need configuration
   show a gear icon that opens their configuration page inside the app.

## Limitations

- Torrent/infoHash streams cannot play (no torrent engine); HTTP streams only.
- Telegram streaming prebuffer is capped at roughly 16 MB ahead to save data,
  so on slow networks high-bitrate videos may buffer.
- Telegram folder listing is capped by the Telegram client library; very old
  videos in chats you have never opened may not appear in the Library view.
- This is a personal build, not published on the Play Store.

---

## Building

Android only, arm64 only. CI builds and publishes a signed APK to GitHub
Releases on manual dispatch (`.github/workflows/ci-release.yml`); signing uses
repository secrets. Local build:

```bash
./gradlew assembleRelease
```

## Credits

- [mpvRex/REX-Player](https://github.com/mpvRex/REX-Player) — the base player
  this fork is built on (Apache-2.0), itself based on mpvEx and mpvKt
- [mpv](https://mpv.io) / libmpv — playback engine
- [TDLib](https://core.telegram.org/tdlib) — Telegram client library
- [Cinemeta](https://v3-cinemeta.strem.io) — official Stremio catalog/meta
  addon, included as a built-in addon
- All the addon authors whose manifests you add yourself

## License

Apache License 2.0 — see [LICENSE](LICENSE). Upstream REX Player code remains
under its original license and attribution.
