#!/usr/bin/env node
/**
 * AURA Discover metadata importer.
 *
 * Sources:
 * - TVmaze public API for television series (CC BY-SA; attribution is retained).
 * - Wikidata Action API for movie descriptions and structured facts (Wikidata data is CC0).
 *
 * Safe by default: only exact title + matching release-year candidates are applied,
 * only currently-empty fields are filled, and --dry-run never edits catalogue.json.
 */
import fs from "node:fs";
import path from "node:path";

const ROOT = process.cwd();
const CATALOGUE_PATH = path.join(ROOT, "src", "data", "catalogue.json");
const REPORT_PATH = path.join(ROOT, "metadata-import-report.json");
const args = new Set(process.argv.slice(2));
const APPLY = args.has("--apply");
const DRY_RUN = !APPLY;
const USER_AGENT = "AURA-Discover-MetadataImporter/1.0 (personal project; contact: aura-discover)";
const DELAY_MS = 550;
const WIKIDATA_MIN_INTERVAL_MS = 3000;
const WIKIDATA_MAX_RETRIES = 5;
let lastWikidataRequestAt = 0;

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const clean = (value) => String(value ?? "")
  .normalize("NFKD")
  .replace(/[\u0300-\u036f]/g, "")
  .toLowerCase()
  .replace(/[^a-z0-9]+/g, " ")
  .trim();

function stripHtml(value) {
  return String(value ?? "")
    .replace(/<br\s*\/?>/gi, "\n")
    .replace(/<\/p>/gi, "\n\n")
    .replace(/<[^>]*>/g, " ")
    .replace(/&nbsp;/g, " ")
    .replace(/&amp;/g, "&")
    .replace(/&quot;/g, '"')
    .replace(/&#39;|&apos;/g, "'")
    .replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(Number(n)))
    .replace(/\s+/g, " ")
    .trim();
}

async function getJson(url) {
  const isWikidata = new URL(url).hostname === "www.wikidata.org";

  for (let attempt = 0; ; attempt++) {
    if (isWikidata) {
      const waitForSpacing = WIKIDATA_MIN_INTERVAL_MS - (Date.now() - lastWikidataRequestAt);
      if (waitForSpacing > 0) await sleep(waitForSpacing);
      lastWikidataRequestAt = Date.now();
    }

    let response;
    try {
      response = await fetch(url, {
        headers: { "User-Agent": USER_AGENT, "Accept": "application/json" },
        signal: AbortSignal.timeout(30000),
      });
    } catch (error) {
      if (isWikidata && attempt < WIKIDATA_MAX_RETRIES) {
        const delay = Math.min(15000 * (2 ** attempt), 180000);
        console.warn(`Wikidata network error; retrying in ${Math.ceil(delay / 1000)}s (${attempt + 1}/${WIKIDATA_MAX_RETRIES})`);
        await sleep(delay);
        continue;
      }
      throw error;
    }

    if (response.ok) return response.json();

    if (isWikidata && (response.status === 429 || response.status === 503) && attempt < WIKIDATA_MAX_RETRIES) {
      const retryAfter = Number(response.headers.get("retry-after"));
      const backoff = Math.min(15000 * (2 ** attempt), 180000);
      const delay = Number.isFinite(retryAfter) && retryAfter > 0
        ? Math.max(retryAfter * 1000, backoff)
        : backoff;
      console.warn(`Wikidata HTTP ${response.status}; retrying in ${Math.ceil(delay / 1000)}s (${attempt + 1}/${WIKIDATA_MAX_RETRIES})`);
      await sleep(delay);
      continue;
    }

    throw new Error(`HTTP ${response.status} for ${url}`);
  }
}

function yearOf(date) {
  if (!date || !/^\d{4}/.test(date)) return null;
  return Number(date.slice(0, 4));
}

function blank(value) {
  return value === null || value === undefined || value === "";
}

function applyIfEmpty(target, source, key, value, changed) {
  if (!blank(value) && blank(target[key])) {
    target[key] = value;
    changed.push(key);
  }
}

async function importTvmaze(title) {
  const url = `https://api.tvmaze.com/search/shows?q=${encodeURIComponent(title.title)}`;
  const results = await getJson(url);
  const candidates = (Array.isArray(results) ? results : []).map((entry) => {
    const show = entry?.show ?? {};
    const year = yearOf(show.premiered);
    const exact = clean(show.name) === clean(title.title) || clean(show.name) === clean(title.originalTitle);
    const yearMatch = year !== null && Math.abs(year - title.releaseYear) <= 1;
    return { show, year, exact, yearMatch, score: (exact ? 100 : 0) + (yearMatch ? 25 : 0) + (entry.score ?? 0) };
  }).sort((a, b) => b.score - a.score);

  const accepted = candidates.find((item) => item.exact && item.yearMatch);
  if (!accepted) {
    return {
      status: candidates.length ? "REVIEW_REQUIRED" : "NO_MATCH",
      source: "TVMAZE",
      candidates: candidates.slice(0, 3).map((item) => ({
        name: item.show.name ?? null, year: item.year, exactTitle: item.exact,
        yearMatch: item.yearMatch, url: item.show.url ?? null,
      })),
    };
  }

  const show = accepted.show;
  const runtime = show.averageRuntime ?? show.runtime ?? null;
  const languageMap = {
    English: "en", Hindi: "hi", Japanese: "ja", Korean: "ko",
  };
  return {
    status: "MATCHED",
    source: "TVMAZE",
    sourceUrl: show.url ?? `https://www.tvmaze.com/shows/${show.id}`,
    license: "CC BY-SA 4.0",
    attribution: "TVmaze",
    fields: {
      synopsis: stripHtml(show.summary) || null,
      posterUrl: show.image?.original ?? show.image?.medium ?? null,
      rating: typeof show.rating?.average === "number" ? show.rating.average : null,
      ratingSource: typeof show.rating?.average === "number" ? "TVmaze" : null,
      runtimeMinutes: Number.isFinite(runtime) ? runtime : null,
      originalLanguage: languageMap[show.language] ?? null,
    },
  };
}

const WIKIDATA_LANGUAGE = {
  Q1860: "en", Q1568: "hi", Q5287: "ja", Q9176: "ko",
};

async function importWikidataMovie(title) {
  const searchUrl = new URL("https://www.wikidata.org/w/api.php");
  searchUrl.search = new URLSearchParams({
    action: "wbsearchentities", search: title.title, language: "en",
    uselang: "en", type: "item", limit: "8", format: "json",
  }).toString();
  const search = await getJson(searchUrl);
  const ids = (search.search ?? []).map((item) => item.id).filter(Boolean);
  if (!ids.length) return { status: "NO_MATCH", source: "WIKIDATA", candidates: [] };

  const entityUrl = new URL("https://www.wikidata.org/w/api.php");
  entityUrl.search = new URLSearchParams({
    action: "wbgetentities", ids: ids.join("|"), props: "labels|descriptions|claims",
    languages: "en", format: "json",
  }).toString();
  const entityData = await getJson(entityUrl);
  const candidates = ids.map((id) => {
    const entity = entityData.entities?.[id];
    const claims = entity?.claims ?? {};
    const instances = (claims.P31 ?? []).map((x) => x.mainsnak?.datavalue?.value?.id).filter(Boolean);
    const isFilm = instances.includes("Q11424");
    const publication = (claims.P577 ?? [])[0]?.mainsnak?.datavalue?.value?.time ?? null;
    const year = publication ? yearOf(publication.replace(/^\+/, "")) : null;
    const label = entity?.labels?.en?.value ?? search.search?.find((x) => x.id === id)?.label ?? "";
    const exact = clean(label) === clean(title.title) || clean(label) === clean(title.originalTitle);
    const yearMatch = year !== null && Math.abs(year - title.releaseYear) <= 1;
    return { id, entity, isFilm, year, label, exact, yearMatch };
  }).sort((a, b) =>
    Number(b.isFilm) - Number(a.isFilm) +
    Number(b.exact) - Number(a.exact) +
    Number(b.yearMatch) - Number(a.yearMatch)
  );

  const accepted = candidates.find((item) => item.isFilm && item.exact && item.yearMatch);
  if (!accepted) {
    return {
      status: candidates.length ? "REVIEW_REQUIRED" : "NO_MATCH",
      source: "WIKIDATA",
      candidates: candidates.slice(0, 5).map((item) => ({
        id: item.id, label: item.label, year: item.year,
        isFilm: item.isFilm, exactTitle: item.exact, yearMatch: item.yearMatch,
        url: `https://www.wikidata.org/wiki/${item.id}`,
      })),
    };
  }

  const claims = accepted.entity?.claims ?? {};
  const description = accepted.entity?.descriptions?.en?.value ?? null;
  const languageId = (claims.P364 ?? [])[0]?.mainsnak?.datavalue?.value?.id ?? null;
  return {
    status: "MATCHED",
    source: "WIKIDATA",
    sourceUrl: `https://www.wikidata.org/wiki/${accepted.id}`,
    license: "CC0 (Wikidata structured data)",
    attribution: "Wikidata",
    fields: {
      synopsis: description,
      originalLanguage: WIKIDATA_LANGUAGE[languageId] ?? null,
    },
  };
}

async function main() {
  if (!fs.existsSync(CATALOGUE_PATH)) {
    throw new Error(`Cannot find ${CATALOGUE_PATH}. Run this command from the aura-discover-api folder.`);
  }

  const catalogue = JSON.parse(fs.readFileSync(CATALOGUE_PATH, "utf8"));
  const report = {
    generatedAt: new Date().toISOString(),
    mode: DRY_RUN ? "DRY_RUN" : "APPLY",
    sources: {
      TVMAZE: { license: "CC BY-SA 4.0", attribution: "TVmaze", url: "https://www.tvmaze.com/api" },
      WIKIDATA: { license: "CC0", attribution: "Wikidata", url: "https://www.wikidata.org/wiki/Wikidata:Licensing" },
    },
    totals: { catalogue: catalogue.length, matched: 0, reviewRequired: 0, noMatch: 0, failed: 0, fieldsFilled: 0 },
    results: [],
  };

  for (let index = 0; index < catalogue.length; index++) {
    const title = catalogue[index];
    let result;
    try {
      result = title.contentType === "SERIES"
        ? await importTvmaze(title)
        : await importWikidataMovie(title);
    } catch (error) {
      result = { status: "FAILED", source: title.contentType === "SERIES" ? "TVMAZE" : "WIKIDATA", error: String(error?.message ?? error) };
    }

    const changed = [];
    if (result.status === "MATCHED") {
      const fields = result.fields ?? {};
      for (const key of ["synopsis", "posterUrl", "rating", "ratingSource", "runtimeMinutes", "originalLanguage"]) {
        applyIfEmpty(title, fields, key, fields[key], changed);
      }
      if (changed.length > 0) {
        title.metadataSource = result.source;
        title.metadataSources = [...new Set([...(title.metadataSources ?? []), result.source])];
        title.metadataSourceUrl = result.sourceUrl;
        title.metadataLicense = result.license;
        title.metadataAttribution = result.attribution;
        title.metadataUpdatedAt = new Date().toISOString();
      }
      report.totals.matched++;
      report.totals.fieldsFilled += changed.length;
    } else if (result.status === "REVIEW_REQUIRED") {
      report.totals.reviewRequired++;
    } else if (result.status === "NO_MATCH") {
      report.totals.noMatch++;
    } else {
      report.totals.failed++;
    }

    report.results.push({
      id: title.id, title: title.title, contentType: title.contentType,
      status: result.status, source: result.source, changedFields: changed,
      sourceUrl: result.sourceUrl ?? null, candidates: result.candidates ?? [],
      error: result.error ?? null,
    });

    console.log(`[${index + 1}/${catalogue.length}] ${title.title}: ${result.status}${changed.length ? ` (+${changed.join(", ")})` : ""}`);
    await sleep(DELAY_MS);
  }

  fs.writeFileSync(REPORT_PATH, JSON.stringify(report, null, 2) + "\n");
  if (APPLY) {
    fs.writeFileSync(CATALOGUE_PATH, JSON.stringify(catalogue, null, 2) + "\n");
    console.log(`\nUpdated ${CATALOGUE_PATH}`);
  } else {
    console.log("\nDry run only: catalogue.json was NOT changed.");
    console.log("Review metadata-import-report.json, then run npm run metadata:apply to save accepted matches.");
  }
  console.log(`Report: ${REPORT_PATH}`);
  console.log(JSON.stringify(report.totals, null, 2));
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
