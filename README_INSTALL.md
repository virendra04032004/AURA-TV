# AURA Discover — Native Android UI package

This package adds a native, programmatic Android TV interface under the existing application package `com.aura.tv`. It uses standard Android Views and platform JSON classes. It does not add Compose, AndroidX, Retrofit, Gson or other dependencies.

## Included source files

Copy the `app/` directory from this archive into the root of your existing AURA-TV project and allow the folders to merge:

```text
app/src/main/java/com/aura/tv/discover/
  DiscoverConfig.kt
  DiscoverModels.kt
  DiscoverApiClient.kt
  DiscoverStores.kt
  TournamentEngine.kt
  DiscoverActivity.kt
```

Also included:
- `integrate_mainactivity.py` applies the small launcher changes to your existing MainActivity after checking its expected insertion points. It creates a `.discover.bak` backup first.
- `MainActivity_Integration.txt` describes those edits manually, if you prefer not to run the script.
- `AndroidManifest_Additions.xml` lists the manifest additions. Merge these into your existing manifest; do not replace it.

## Important: configure the API address

`DiscoverConfig.kt` initially uses `http://10.0.2.2:8787`, which is the special host address for the Android emulator. Your Xiaomi/Redmi TV is a physical device, so change `API_BASE_URL` to your Linux PC's LAN IPv4 address. For example:

```kotlin
const val API_BASE_URL = "http://192.168.1.20:8787"
```

Use your actual PC address; the address above is only an example. On Linux Mint, find it with:

```bash
hostname -I
```

Both the TV and PC must be connected to the same local network.

## Start Wrangler for TV access

In the backend project, run:

```bash
cd ~/AURA-TV/aura-discover-api
npm run dev -- --ip 0.0.0.0
```

If your Linux firewall blocks inbound LAN connections, allow TCP port `8787` on your trusted local network. Do not expose this development server to the public internet.

## AndroidManifest changes

Open `app/src/main/AndroidManifest.xml`.

1. Add `android.permission.INTERNET` directly inside the root `<manifest>` element if it is not already present. MainActivity already calls a weather API, so this permission may already exist.
2. Add the Discover Activity entry inside the existing `<application>` element.
3. Add `android:usesCleartextTraffic="true"` to the existing `<application>` opening tag while using the local HTTP development API. Do not create a second `<application>` element.

Example only — keep every attribute already in your current application tag:

```xml
<application
    android:allowBackup="true"
    android:label="AURA TV"
    android:usesCleartextTraffic="true">
```

Keep all your existing application attributes and children. This example is not a replacement manifest.

## Connect it to the existing launcher

From the AURA-TV project root, run the included patch script:

```bash
python3 integrate_mainactivity.py
```

The script expects `app/src/main/java/com/aura/tv/MainActivity.kt`, checks the insertion points before writing, and creates `MainActivity.kt.discover.bak`. It does not replace the file. If it reports that an insertion point cannot be found, stop and use `MainActivity_Integration.txt` to make the equivalent edits manually.

The integration adds a Discover pill to the top bar and maps DPAD RIGHT from the neutral home anchor to Discover. Existing LEFT/Gaming Centre, UP and DOWN behaviour is left intact.

## Included functionality

- AURA Discover welcome screen.
- Streaming service selection, preselected from the previous selection each time Discover opens.
- Preference selection for Movies/Series, original languages, genres, moods, preferred rating, runtime preference, discovery style and 8/16 candidates.
- Background POST request to `/discover`.
- Candidate shortlist with synopsis, language, genres and rating.
- DPAD-first head-to-head knockout tournament.
- No automatic winner selection in real matchups; only the user's choices advance titles.
- Automatic byes when the backend returns a non-power-of-two number of candidates, such as seven titles in an eight-slot bracket.
- Local tournament persistence after every choice, allowing the bracket to be resumed after leaving Discover or restarting the app.
- Winner screen with provider associations marked unverified when they are mock data.

## Current limitations

- This is a functional first UI pass, not the final artwork-heavy tvOS visual polish.
- The mock backend's metadata, ratings and provider associations are simulated. They must not be treated as verified catalogue or streaming facts.
- The current mock titles have null poster/backdrop URLs, so the UI uses typography and dark cards rather than poster art.
- Watched-title history is not yet connected to local viewing history.
- The winner screen does not automatically launch a streaming app.

## Build

Use your existing Gradle project. No new Gradle dependency is required by these source files. Build with your existing Gradle wrapper. If compilation fails, capture the first complete Kotlin/Gradle error and share it before changing SDK or dependency versions.
