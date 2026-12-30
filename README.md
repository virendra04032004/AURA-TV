# AURA TV

> **Less clutter. More cinema. Make your TV feel like home.**

![Android TV](https://img.shields.io/badge/Android%20TV-8.0%2B-3DDC84?logo=android) ![Kotlin](https://img.shields.io/badge/Kotlin-Native-7F52FF?logo=kotlin) ![Release](https://img.shields.io/badge/v1.1.0-public%20release-17A2A4)

AURA TV is a native, remote-first Android TV launcher designed around a simple idea: opening your TV should feel intentional, not overwhelming. It combines cinematic app backdrops, a minimal clock screen, an app grid and a dedicated Gaming Centre.

This is an Android application, not a replacement operating system or custom firmware.

## From an idea to an everyday launcher

Inspired by the AI-assisted smart-TV customization trend, I wanted to see what I could build with an aging Lenovo G500, Linux Mint, ChatGPT, Gradle and a real television. No Android Studio or emulator on my development laptop — just incremental builds, wireless ADB and real-world troubleshooting.

The result is a launcher I use on my own TV, alongside a personal cloud-powered discovery system.

## Features

- Cinematic, app-specific artwork and a minimal neutral home screen.
- Mountain Sunset and Northern Lights wallpapers with a long-press OK selector and saved preference.
- D-pad navigation with row wrapping, consistent focus return, outlines and sound effects.
- All Apps grid, Gaming Centre, HDMI input and settings shortcuts.
- Lightweight Kotlin UI with Manrope typography and controlled wallpaper animation.
- Asynchronous package/artwork loading, bounded artwork cache, startup branding and offline launcher functionality.

## Editions

| Feature | Public launcher | Personal edition |
| --- | --- | --- |
| Home, wallpapers, Gaming Centre, All Apps | Included | Included |
| AURA Discover | Not enabled | Included |
| Personal endpoint and access token | Not included | Required for Discover |
| Package ID | `com.aura.tv.launcher` | `com.aura.tv` |

## Try AURA TV

AURA TV targets Android TV devices with Android 8.0 (API 26) or later. Manufacturer-specific behaviour and compatibility vary; it does not run on non-Android platforms such as Tizen or webOS.

Download the signed public APK from [GitHub Releases](https://github.com/virendra04032004/AURA-TV/releases). Install and launch it **as a normal application first**. Do not disable or uninstall the factory launcher just to try AURA TV.

With ADB connected to your own TV:

```bash
adb install AURA-TV-v1.1.0.apk
adb shell am start -n com.aura.tv.launcher/com.aura.tv.MainActivity
```

If your TV offers a Home app selector, choose AURA TV only after checking app launches, input switching, settings, remote navigation and recovery access. Some firmware will not honour a third-party HOME preference. Do not modify stock packages on unfamiliar television models.

## Build from source

Requirements: JDK 17, Android SDK 30, Gradle Wrapper (included).

```bash
./gradlew :app:assembleDebug -PauraPublic=true
```

The public flag is explicit: it omits the personal endpoint and access token even on a development machine that has private configuration. See the Gradle configuration for weather and build options. A debug APK is intended for development; distributed releases should be signed using a consistently retained release key.

## AURA Discover — the engineering behind the personal edition

AURA Discover addresses a different problem: deciding what to watch. It uses preferences, streaming services, original languages, ratings and a user-driven eight-title knockout tournament.

The personal implementation includes a native Kotlin client, a TypeScript Cloudflare Worker, authenticated REST routes, KV-backed scheduled metadata refresh, title deduplication, quota-aware provider integrations and fallback artwork. Availability and poster enrichment use sources such as Watchmode and Movie of the Night. The recommendation approach is rule-based, not a trained ML model.

```mermaid
flowchart TD
  R[Remote] --> H[AURA TV - Kotlin]
  H --> A[Installed apps]
  H --> D[Personal AURA Discover]
  D --> W[Authenticated Cloudflare Worker]
  W --> K[(KV metadata and availability)]
  W --> S[Provider APIs]
  W --> B[Ranked shortlist]
  B --> T[User-driven knockout tournament]
```

The public launcher does not depend on the personal service. Provider API keys, production datasets and private deployment configuration are not intended for redistribution. Any independently hosted Discover deployment must use its own authorized data and credentials.

## Credits

- Manrope font — SIL Open Font License (see bundled attribution).
- Discovery metadata/provider integration: [TVmaze](https://www.tvmaze.com/api), [Watchmode](https://www.watchmode.com/), [Movie of the Night](https://www.movieofthenight.com/about/api), [Wikidata](https://www.wikidata.org/) and [ZEE5](https://www.zee5.com/).
- Streaming app names and marks identify their respective services. AURA TV is independent and not endorsed by any of these providers.

## About

Built by **Virendra Kshirsagar**, Artificial Intelligence and Data Science graduate.

[GitHub](https://github.com/virendra04032004) · [Portfolio](https://virendra04032004.github.io)

---

**Built with curiosity. Debugged with patience. Designed for the couch.**

## Data and artwork attribution

TVmaze-derived catalogue metadata is distributed under
[CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/).
Source attribution and title-level provenance are retained.

Wikidata-derived structured data retains its CC0 attribution.

Streaming service names and marks identify their respective services.
Third-party artwork and provider data remain subject to their
respective rights and terms. No general third-party redistribution
permission is implied.
