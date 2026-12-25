# AURA TV

> **Less clutter. More cinema. No more endless scrolling.**

![Platform](https://img.shields.io/badge/Platform-Android%20TV-3DDC84) ![Kotlin](https://img.shields.io/badge/Kotlin-Native-7F52FF) ![TypeScript](https://img.shields.io/badge/TypeScript-Backend-3178C6) ![Cloudflare](https://img.shields.io/badge/Cloudflare-Workers-F38020) ![Version](https://img.shields.io/badge/Checkpoint-v1.0.0-blue)

AURA TV is a custom Android TV launcher paired with **AURA Discover**, a preference-based entertainment discovery system. Inspired by the viral AI-assisted smart TV customization trend, it explores how far a personal engineering project can go with modest hardware, accessible development tools and a little curiosity.

**This is not a new operating system or custom firmware.** It is a native Android application that provides an alternative TV home experience.

## The origin story

People were using Claude Code to reimagine their smart TVs. I wanted to try a similar challenge with ChatGPT, an older Lenovo G500 running Linux Mint, and a Xiaomi Android TV with approximately 1.44 GB of RAM.

No Android Studio. No emulator. Just Gradle, wireless ADB, AI-assisted development and real-device testing.

The original goal was simple: make the TV home screen feel less cluttered and more cinematic. Then came a harder question: **what should I actually watch tonight?**

That question became AURA Discover.

## Two experiences, one project

### AURA TV — Make the home screen feel like home

- Minimal, Apple TV-inspired interface with cinematic per-app backdrops.
- Native Kotlin UI and remote-first D-pad navigation.
- Quick access to Discover, inputs, apps, networks and settings.
- Dedicated gaming centre and neutral wallpaper view.
- Custom startup branding, focus restoration and lightweight transitions.
- Designed around the constraints of an older Android TV rather than a high-end development machine.

### AURA Discover — Let the movies fight it out

Instead of scrolling through hundreds of recommendations, choose your preferences and let eight candidates enter a knockout tournament.

```text
Choose subscriptions → Content type → Original language → Mood
                              ↓
                       Ranked shortlist
                              ↓
                    8 titles → 4 → 2 → 1
                              ↓
                      Champion / Watch Now
```

You choose the winner of each matchup. The system never automatically crowns a champion. The final screen shows the selected title and eligible streaming services, with an option to open an installed streaming app (not guaranteed direct playback).

Supported preferences include movies, series and anime; English, Hindi, Japanese and Korean original languages; and eight moods: feel-good, mind-bending, emotional, intense, relaxing, adventurous, dark and romantic.

Supported provider filters in India: Netflix, JioHotstar, Amazon Prime Video, Crunchyroll, Sony LIV and ZEE5. Subscription availability is time-sensitive and depends on verified provider data.

## By the numbers

Snapshot from the verified backend status on 25 December 2026 — not a live counter or a performance benchmark.

| Metric | Value |
|---|---:|
| Original curated catalogue | 120 titles |
| Expanded seed catalogue | 382 titles |
| Total catalogue | 618 titles |
| Automatically imported titles | 236 |
| Movies / series | 400 / 218 |
| Titles with poster URLs | 404 |
| Supported provider filters | 6 |
| Original content languages | 4 |

The catalogue grew to 5.15 times its initial size. Provider coverage and artwork availability change over time. Poster URL coverage does not guarantee that every image loads successfully.

## Under the hood

```mermaid
flowchart TD
    U[TV remote] --> A[AURA TV - Native Kotlin]
    A --> D[AURA Discover]
    D -->|Authenticated REST requests| W[Cloudflare Worker - TypeScript]
    W --> R[Preference filtering and ranking]
    R --> K[(Cloudflare KV)]
    W --> S[Scheduled refresh jobs]
    S --> M[Movie of the Night]
    S --> WM[Watchmode]
    S --> K
    C[Curated seed catalogue] --> R
    T[TVmaze and curated ZEE5 evidence] --> C
    R -->|Ranked candidates| D
    D --> B[User-driven knockout tournament]
    B --> P[Installed streaming app]
```

### Technology stack

| Layer | Technologies |
|---|---|
| Android client | Kotlin, Android SDK, Gradle |
| Backend | TypeScript, Cloudflare Workers, REST APIs |
| Storage | Cloudflare KV, local curated JSON catalogue |
| Automation | Scheduled Worker jobs, Python maintenance scripts, Node.js metadata tooling |
| Metadata and availability | Movie of the Night, Watchmode, TVmaze, Wikidata and curated ZEE5 evidence |
| Testing | Vitest, wireless ADB, physical Android TV |
| Version control | Git and GitHub |

### Recommendation logic

AURA Discover is a rule-based recommendation system, not a trained machine learning model. The backend filters candidates by selected subscriptions, content type and original language, then ranks them using preference signals such as mood and ratings. The Android client presents the shortlist and manages the user-driven knockout bracket. Smaller candidate sets are handled without inventing titles or automatically choosing a winner.

### Catalogue autopilot

The backend combines a curated seed catalogue with automatically retrieved metadata and availability. Scheduled Cloudflare jobs run independently of the development laptop. The design includes:

- Deduplication and title matching.
- Subscription-only availability filtering for selected providers.
- Expiring availability records and cached metadata.
- Configurable API request budgets (eight Movie of the Night requests per day in the current deployment).
- Poster retrieval, targeted seed artwork matching and fallback images.
- Failure diagnostics and retry/backoff behavior.
- Authenticated client requests and server-side API secrets.

Automatic bulk imports have been verified in production. Targeted artwork backfill and Watchmode scheduled refresh still require final live verification. External API availability, quotas and licensing may change; this is designed for low maintenance, not guaranteed perpetual operation.

## Repository tour

```text
AURA-TV/
├── app/
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/artwork/
│       ├── java/com/aura/tv/
│       │   ├── MainActivity.kt
│       │   ├── AuraStartup.kt
│       │   └── discover/
│       │       ├── DiscoverActivity.kt
│       │       ├── DiscoverApiClient.kt
│       │       ├── DiscoverConfig.kt
│       │       ├── DiscoverModels.kt
│       │       ├── DiscoverStores.kt
│       │       └── TournamentEngine.kt
│       └── res/
├── aura-discover-api/
│   ├── src/
│   │   ├── data/
│   │   │   ├── catalogue.json
│   │   │   ├── autopilot.ts
│   │   │   └── watchmode.ts
│   │   ├── services/discovery.ts
│   │   ├── index.ts
│   │   └── types.ts
│   ├── scripts/import-metadata.mjs
│   ├── test/
│   ├── wrangler.jsonc
│   └── wrangler.production.jsonc
├── gradle/
├── gradlew
└── README_INSTALL.md
```

## Getting started

This repository is a personal development checkpoint, not a ready-to-distribute consumer release. Review the installation documentation and build configuration before deploying.

### Android development

Prerequisites: Java 17, Android SDK (the original setup used platform 30 and build-tools 30.0.3), ADB and a compatible Android TV with debugging enabled. Configure the SDK path locally and supply your own backend URL and client access token using the configuration expected by `app/build.gradle.kts`. The original setup uses private files under `~/.config/aura-discover/`.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :app:assembleDebug
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.aura.tv/.MainActivity
```

For wireless ADB, connect to your own TV using its debugging settings and address. Do not disable the stock launcher during initial testing.

### Backend development

```bash
cd aura-discover-api
npm ci
npm test -- --run
npx wrangler dev
```

For production, create your own Cloudflare Worker and KV namespace, configure the binding and environment variables, and supply the required secrets using Wrangler. Review `src/index.ts`, `src/data/autopilot.ts` and the production configuration for the exact authentication and provider requirements. Do not deploy using another person's KV namespace or credentials.

```bash
npx wrangler deploy --config wrangler.production.jsonc
```

The existing production configuration schedules jobs at minute 00 and 30 of each hour. Use a request budget compatible with your own API plan. Provider API keys are not included in the repository. Some original one-time maintenance scripts were kept outside the repository; consult the source and installation notes rather than assuming those scripts are bundled.

### API overview

| Method | Route | Purpose |
|---|---|---|
| GET | `/health` | Service health and catalogue information |
| GET | `/providers` | Supported streaming providers |
| GET | `/providers/:id/titles` | Provider catalogue |
| GET | `/titles/:id` | Title details |
| POST | `/discover` | Preference-based candidate discovery |

See the Worker source and tests for request schemas and authentication requirements.

## Engineering lessons

The interesting part wasn't generating code. It was making the pieces work together:

- **Hardware constraints:** developing without an emulator and validating navigation on a physical TV.
- **Data quality:** reconciling title metadata, original languages, provider availability and duplicate records.
- **Reliability:** dealing with API validation failures, expired availability, missing artwork and scheduled-job failures.
- **Cost awareness:** designing around free-tier request budgets rather than unlimited API calls.
- **Security:** keeping provider secrets server-side and excluding credentials and private caches from Git.
- **AI-assisted development:** reviewing generated code, testing assumptions and iterating from actual logs.

The client access token in a personal APK is not a strong security boundary for public distribution. A public release would require a more appropriate authentication design.

## Current status and roadmap

- [x] Native Android TV interface and remote navigation
- [x] Preference-based discovery and knockout tournament
- [x] Authenticated Cloudflare backend
- [x] Automatic catalogue growth and bulk poster retrieval
- [x] GitHub working checkpoint (`v1.0.0`)
- [ ] Verify targeted artwork backfill for existing movies
- [ ] Verify repaired Watchmode scheduled refresh
- [ ] Complete final on-device regression testing
- [ ] Set AURA TV as the default home launcher and verify reboot persistence
- [ ] Measure startup time, memory use and navigation responsiveness
- [ ] Review third-party asset licensing before public distribution

## Credits and responsible use

- [Movie of the Night — Streaming Availability API](https://www.movieofthenight.com/about/api)
- [Watchmode](https://www.watchmode.com/)
- [TVmaze API](https://www.tvmaze.com/api)
- [Wikidata](https://www.wikidata.org/)
- [ZEE5](https://www.zee5.com/)
- [Cloudflare Workers](https://developers.cloudflare.com/workers/)

Streaming service names, logos, posters and other third-party artwork belong to their respective rights holders. AURA TV is an independent personal project and is not affiliated with these services. API access does not automatically grant redistribution rights to artwork or metadata. Respect provider terms, attribution and caching restrictions.

No open-source license is asserted for this checkpoint. Keep the repository private until credentials, metadata and artwork rights have been reviewed.

## About the developer

**Virendra Kshirsagar** — Artificial Intelligence and Data Science graduate, interested in building practical systems across AI/ML, software engineering and data engineering.

[GitHub profile](https://github.com/virendra04032004)

---

**Built with curiosity. Debugged with patience. Designed for the couch.**
