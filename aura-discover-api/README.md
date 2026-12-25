# AURA Discover API

Cloudflare Worker backend for the AURA TV Discover tournament.

## Current catalogue milestone

- 120 editorially curated titles across movies and series, including anime as a separate classification flag.
- Supported original-language filters: English (`en`), Hindi (`hi`), Japanese (`ja`), Korean (`ko`).
- Titles, release years, language codes and genre tags are editorial starter data. They are not represented as an externally verified metadata feed.
- Ratings, synopses, runtimes, artwork, popularity and episode/season counts are intentionally `null` until sourced. No ratings are fabricated.
- Provider list includes Netflix, JioHotstar, Crunchyroll and YouTube Premium, but availability is not populated. Provider filters are strict: only verified `SUBSCRIPTION` records in India qualify. Rent, buy, free-with-ads and unknown records never qualify. With no provider selected, provider availability does not restrict discovery.

## Run locally

```bash
npm install
npm test
npm run dev -- --ip 0.0.0.0
```

The local API is normally available at `http://localhost:8787`. To test from another device on your LAN, use the computer's LAN IP and allow TCP port 8787 in your firewall.

## Routes

- `GET /` service information
- `GET /health` health and catalogue size
- `GET /providers` supported provider list
- `GET /providers/:id/titles` only verified subscription-included titles
- `GET /titles/:id` title details
- `POST /discover` filtered discovery candidates

## Data policy

Do not add a provider association, rating, synopsis, poster URL or other source-derived fact unless its source and region/date are recorded and the data can be checked. Provider availability must be confirmed as included in the subscription tier, not merely available to rent, buy or watch with ads. YouTube Premium membership does not mean arbitrary YouTube uploads are included.

The catalogue is a starter seed, not a live streaming availability service.

`excludeWatched` remains a reserved preference; pass known title IDs in `excludedTitles` to exclude them.

## Metadata importer (version 1.3.0)

The importer enriches the existing 120-title catalogue in batches. It does not add or remove catalogue titles.

- TV series: TVmaze public API. Data is CC BY-SA and the importer stores source URLs, attribution and license details. TVmaze image URLs are retained as provided by TVmaze.
- Movies: Wikidata Action API. Structured data is CC0. The importer only accepts an exact title match, a film entity, and a release year within one year of the curated entry.
- The importer fills empty fields only. Existing editorial or manually entered values are not overwritten.
- Uncertain matches are listed for review and are not automatically applied.
- Ratings are populated only when the source provides one. Movie ratings will often remain empty; no rating is inferred.
- Movie poster artwork is not scraped from copyrighted sources. Movie posters remain empty unless a suitable reusable source is added later.

Run from this folder:

```bash
npm run metadata:dry-run
```

This contacts the public metadata APIs and creates `metadata-import-report.json`; it does not modify `catalogue.json`.

Review the report. Only then run:

```bash
npm run metadata:apply
```

This writes accepted matches to `src/data/catalogue.json`. Back up that file before applying. Run the dry-run again later to find newly available or previously unmatched metadata. The importer never overwrites populated fields.

Attribution and license information is stored with enriched records. TVmaze's CC BY-SA terms require attribution and ShareAlike compliance; retain the TVmaze credit in any distributed version of the app/catalogue. See [TVmaze API licensing](https://www.tvmaze.com/api) and [Wikidata data access and reuse](https://www.wikidata.org/wiki/Wikidata:Data_access).
