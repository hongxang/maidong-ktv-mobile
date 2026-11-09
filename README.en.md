<p align="center">
  <img src="app/src/main/res/drawable-nodpi/ktv_logo.png" width="140" alt="Maidong KTV Logo">
</p>

<h1 align="center">Maidong KTV · Phone Port</h1>

<p align="center">An Android phone port of the open-source karaoke app Maidong KTV</p>

<p align="center">Three-tab mobile UI · Song search · Queue · Downloads · DLNA cast · 5 built-in themes</p>

## About

This repository hosts the **phone port** of Maidong KTV, an open-source karaoke app originally built for Android TV.

- **Upstream (TV)**: https://gitee.com/yangyachao-X/maidong-ktv
- The phone port adds a standalone mobile shell (three vertical tabs) with DLNA casting, while keeping the full upstream TV logic and the bundled catalog (81,801 songs, 4,807 singers).

## Screenshots

<p align="center">
  <img src="docs/images/01-remote-playing.png" width="270" alt="Remote tab">
  <img src="docs/images/02-fullscreen.png" width="460" alt="Fullscreen player">
  <img src="docs/images/09-queue.png" width="270" alt="Queue">
</p>

## Themes

Five built-in skins — Midnight Black (default), Sunny Bright, Sunset Purple, Ocean Blue, Cherry Blossom Pink — each with its own gradient background. Switchable from the settings panel, persisted across restarts:

<p align="center">
  <img src="docs/images/themes/sunny-remote.png" width="240" alt="Sunny Bright theme">
  <img src="docs/images/themes/purple-remote.png" width="240" alt="Sunset Purple theme">
  <img src="docs/images/themes/blue-remote.png" width="240" alt="Ocean Blue theme">
  <img src="docs/images/themes/pink-remote.png" width="240" alt="Cherry Blossom Pink theme">
</p>

## Documentation

The full porting guide with a retrospective of **11 real-world pitfalls** (vendor-ROM press-highlight injection, DLNA discovery over throttled multicast, XML namespace parsing, vocal-switch engine warm-up, and more) plus the **theme system implementation notes** is available (in Chinese):

**[docs/PHONE-PORTING-GUIDE.md](docs/PHONE-PORTING-GUIDE.md)**

## Build

```bash
# JDK 17 + Android SDK (NDK included)
./gradlew assembleRelease
# Output: app/build/outputs/apk/release/app-release.apk
```

## License & Notice

Free and open-source for personal learning and research only. **Commercial use of any kind is prohibited** — see [LICENSE](./LICENSE) for the full terms.

All upstream TV implementation and catalog credits go to [yangyachao-X](https://gitee.com/yangyachao-X/maidong-ktv).

> AI生成
