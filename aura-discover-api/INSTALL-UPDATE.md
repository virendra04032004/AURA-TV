# Installing AURA Discover 1.3.0

This update adds an optional batch metadata importer and preserves the existing API routes and 120-title catalogue.

## 1. Back up and install

From your terminal:

```bash
cd ~/AURA-TV
cp -a aura-discover-api aura-discover-api-backup-1.2.0
```

Extract the downloaded ZIP into `~/AURA-TV` so it replaces the `aura-discover-api` folder. If your file manager asks, choose replace/merge. Alternatively, rename the old folder and extract the new one:

```bash
cd ~/AURA-TV
mv aura-discover-api aura-discover-api-backup-1.2.0
unzip ~/Downloads/aura-discover-api-1.3.0.zip
cd aura-discover-api
npm install
npm test
```

Do not delete the backup.

## 2. Run metadata importer in preview mode

Keep your API server stopped while installing. Run:

```bash
cd ~/AURA-TV/aura-discover-api
npm run metadata:dry-run
```

This contacts TVmaze and Wikidata, takes a few minutes, and creates `metadata-import-report.json`. It does NOT edit `catalogue.json`.

Open the report:

```bash
xdg-open metadata-import-report.json
```

The importer only auto-accepts exact title matches with a matching release year (within one year). Uncertain matches are marked `REVIEW_REQUIRED`; they are not applied. It fills empty fields only and preserves existing data.

## 3. Apply accepted metadata

Only after reviewing the report, run:

```bash
npm run metadata:apply
```

This updates `src/data/catalogue.json` with accepted fields and source attribution. Make sure the backup exists first.

## 4. Start and test the API

```bash
npm run dev -- --ip 0.0.0.0
```

In another terminal:

```bash
curl http://localhost:8787/health
curl http://localhost:8787/titles/andor
```

Expected service version: `1.3.0`. Existing Android app configuration does not need to change.

## Data-source and artwork limitations

- TV series metadata uses TVmaze's public API, licensed CC BY-SA. Keep the TVmaze attribution and ShareAlike obligations when distributing the app/catalogue. TVmaze poster URLs are linked directly, not copied.
- Movie descriptions and structured facts use Wikidata (CC0). Movie ratings and posters are not invented; many may remain empty until a suitable source is chosen.
- The importer does not collect or infer streaming availability. Netflix, JioHotstar, Crunchyroll and YouTube Premium remain unverified.
- It does not use TMDB or require an API key.

To roll back, stop Wrangler, rename the new folder, and restore `aura-discover-api-backup-1.2.0`.
