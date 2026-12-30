# AURA Discover — Signature UI redesign (first pass)

This package contains replacement Android files based on the source files provided:

- `DiscoverActivity.kt` — refreshed AURA midnight/cyan screen design, cinematic contender cards, two-column face-off, and champion reveal. Existing API calls, preferences, saved tournament progression, and DPAD selection flow are retained.
- `DiscoverModels.kt` — adds `posterUrl` and `backdropUrl` to `DiscoverTitle`, parses those optional API fields, and preserves them in local tournament saves.

## Install

1. Back up your current files.
2. Replace `app/src/main/java/com/aura/tv/discover/DiscoverActivity.kt` and `DiscoverModels.kt` with these files.
3. Rebuild from the Android project root:

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :app:assembleDebug
```

4. Install the APK using your usual ADB connection.

No changes are required to `MainActivity.kt`, `AndroidManifest.xml`, `DiscoverConfig.kt`, `DiscoverApiClient.kt`, `DiscoverStores.kt`, or `TournamentEngine.kt` for this UI pass.

## Artwork data requirement

The Android UI now supports optional `posterUrl` and `backdropUrl` values in each title object. It downloads valid HTTP(S) images asynchronously, caches them in memory, and falls back to a branded gradient composition when a URL is absent or fails.

The Android code cannot manufacture real poster assets. The catalogue API must return genuine image URLs for each title before real artwork appears. The supplied Android files do not establish whether the current Worker catalogue includes usable image URLs; please provide the backend catalogue files before we add or verify those URLs. Keep mock/demo metadata clearly labelled until verified.

## Testing checklist

- Welcome screen and resume/discard flows.
- Provider and preference selections, including focus restoration after each toggle.
- Candidate shortlist at both 8 and 16 titles; scroll through all rows.
- Start tournament; LEFT/RIGHT between contenders; OK selects a winner.
- Pause/resume; close and reopen Discover to confirm saved progress.
- Champion reveal, provider labels, start-new-discovery, and return to AURA TV.
- Confirm no missing-image or slow-network issue blocks navigation.

This is a first visual pass, not a claim that real artwork is already present or that the new files have been compiled against the full project. Build and test on the TV before treating it as the final release.
