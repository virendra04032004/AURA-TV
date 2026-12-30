import type { EntertainmentTitle, ProviderAvailability, StreamingProvider } from "../types";
import { CATALOGUE, PROVIDERS } from "./catalogue";
import zee5Evidence from "./zee5-evidence.json";

export const WATCHMODE_KEY = "india-catalogue-v1";
export const EXPANSION_KEY = "india-expanded-catalogue-v1";
export const EXTRA_PROVIDER_KEY = "india-extra-providers-v1";
export const WATCHMODE_ATTRIBUTION = "Availability and additional metadata: Watchmode (https://www.watchmode.com/).";
export const WATCHMODE_TTL_MS = 25 * 24 * 60 * 60 * 1000;
const providerNames: Record<string, string> = {
  netflix: "Netflix", jiohotstar: "JioHotstar", crunchyroll: "Crunchyroll",
  "prime-video": "Prime Video", "sony-liv": "Sony LIV", zee5: "ZEE5",
};

type RecordValue = Record<string, unknown>;
function object(value: unknown): RecordValue | null {
  return value !== null && typeof value === "object" && !Array.isArray(value) ? value as RecordValue : null;
}

/** No network calls, no changes to the base catalogue, no expired data. */
export function mergeWatchmode(base: EntertainmentTitle[], payload: unknown, now = Date.now()): EntertainmentTitle[] {
  const raw = object(payload);
  const entries = raw?.schema === 1 && raw.region === "IN" ? object(raw.entries) : null;
  return base.map(title => {
    const row = object(entries?.[title.id]);
    if (!row || row.status !== "MATCHED" || typeof row.checkedAt !== "string") return title;
    const checked = Date.parse(row.checkedAt);
    if (!Number.isFinite(checked) || checked > now || now - checked >= WATCHMODE_TTL_MS) return title;
    const providers = title.providers.filter(p => p.source !== "WATCHMODE");
    const seen = new Set(providers.map(p => p.providerId + ":" + p.availability + ":" + p.region));
    for (const value of Array.isArray(row.providers) ? row.providers : []) {
      const p = object(value);
      if (!p || typeof p.providerId !== "string" || !Object.hasOwn(providerNames, p.providerId)
        || p.region !== "IN" || p.source !== "WATCHMODE" || p.availability !== "SUBSCRIPTION"
        || p.verified !== true || p.checkedAt !== row.checkedAt) continue;
      const key = p.providerId + ":SUBSCRIPTION:IN";
      if (seen.has(key)) continue;
      seen.add(key);
      const record: ProviderAvailability = {
        providerId: p.providerId, providerName: providerNames[p.providerId], region: "IN",
        availability: "SUBSCRIPTION", verified: true, source: "WATCHMODE", checkedAt: row.checkedAt,
      };
      providers.push(record);
    }
    const merged: EntertainmentTitle = { ...title, providers };
    const meta = object(row.metadata);
    const fields: string[] = [];
    if (meta) {
      if ((!title.synopsis || title.metadataSource === "WIKIDATA") && typeof meta.synopsis === "string" && meta.synopsis.trim()) {
        merged.synopsis = meta.synopsis.trim(); fields.push("synopsis");
      }
      if (title.rating === null && typeof meta.rating === "number" && Number.isFinite(meta.rating)
        && meta.rating > 0 && meta.rating <= 10 && meta.ratingSource === "Watchmode") {
        merged.rating = meta.rating; merged.ratingSource = "Watchmode"; fields.push("rating");
      }
      if (title.runtimeMinutes === null && typeof meta.runtimeMinutes === "number"
        && Number.isSafeInteger(meta.runtimeMinutes) && meta.runtimeMinutes > 0) {
        merged.runtimeMinutes = meta.runtimeMinutes; fields.push("runtimeMinutes");
      }
    }
    merged.watchmode = {
      checkedAt: row.checkedAt,
      expiresAt: new Date(checked + WATCHMODE_TTL_MS).toISOString(),
      metadataFields: fields,
      attribution: WATCHMODE_ATTRIBUTION,
    };
    return merged;
  });
}

// Independent cache: only the three new providers can be added.
export function mergeExtraProviders(base: EntertainmentTitle[], payload: unknown, now = Date.now()): EntertainmentTitle[] {
  const raw = object(payload);
  const entries = raw?.schema === 1 && raw.region === "IN" ? object(raw.entries) : null;
  const extraIds = new Set(["prime-video", "sony-liv", "zee5"]);
  return base.map(title => {
    const row = object(entries?.[title.id]);
    if (!row || row.status !== "MATCHED" || typeof row.checkedAt !== "string") return title;
    const checked = Date.parse(row.checkedAt);
    if (!Number.isFinite(checked) || checked > now || now - checked >= WATCHMODE_TTL_MS) return title;
    const providers = [...title.providers];
    const seen = new Set(providers.map(p => p.providerId + ":" + p.availability + ":" + p.region));
    for (const value of Array.isArray(row.providers) ? row.providers : []) {
      const p = object(value);
      if (!p || typeof p.providerId !== "string" || !extraIds.has(p.providerId)
        || p.region !== "IN" || p.source !== "WATCHMODE" || p.availability !== "SUBSCRIPTION"
        || p.verified !== true || p.checkedAt !== row.checkedAt) continue;
      const key = p.providerId + ":SUBSCRIPTION:IN";
      if (seen.has(key)) continue;
      seen.add(key);
      providers.push({ providerId: p.providerId, providerName: providerNames[p.providerId],
        region: "IN", availability: "SUBSCRIPTION", verified: true, source: "WATCHMODE", checkedAt: row.checkedAt });
    }
    if (providers.length === title.providers.length) return title;
    return { ...title, providers, watchmode: title.watchmode ?? {
      checkedAt: row.checkedAt, expiresAt: new Date(checked + WATCHMODE_TTL_MS).toISOString(),
      metadataFields: [], attribution: WATCHMODE_ATTRIBUTION,
    } };
  });
}

export function providersFor(catalogue: EntertainmentTitle[]): StreamingProvider[] {
  return PROVIDERS.map(provider => {
    const supported = catalogue.some(title => title.providers.some(p =>
      p.providerId === provider.id && p.verified && p.region === "IN" && p.availability === "SUBSCRIPTION"));
    return { ...provider, availabilitySupported: supported,
      metadataSource: supported && catalogue.some(t => t.providers.some(p => p.providerId === provider.id && p.source === "MOVIE_OF_THE_NIGHT")) ? "MOVIE_OF_THE_NIGHT" : supported && catalogue.some(t => t.providers.some(p => p.providerId === provider.id && p.source === "WATCHMODE")) ? "WATCHMODE" : provider.metadataSource };
  });
}

// Official ZEE5 pages were checked independently; expire rather than guess.
export function mergeOfficialZee5(base: EntertainmentTitle[], payload: unknown = zee5Evidence, now = Date.now()): EntertainmentTitle[] {
  const raw = object(payload);
  const entries = raw?.schema === 1 && raw.region === "IN" ? object(raw.entries) : null;
  return base.map(title => {
    const row = object(entries?.[title.id]);
    if (!row || row.title !== title.title || row.releaseYear !== title.releaseYear ||
        row.contentType !== title.contentType || title.originalLanguage !== "hi" ||
        typeof row.checkedAt !== "string" || typeof row.sourceUrl !== "string" ||
        !/^https:\/\/www\.zee5\.com\/(?:hi\/)?(?:movies|web-series)\/details\//.test(row.sourceUrl)) return title;
    const checked = Date.parse(row.checkedAt);
    if (!Number.isFinite(checked) || checked > now || now - checked >= WATCHMODE_TTL_MS) return title;
    if (title.providers.some(p => p.providerId === "zee5" && p.region === "IN" && p.verified && p.availability === "SUBSCRIPTION")) return title;
    const provider = { providerId: "zee5", providerName: "ZEE5", region: "IN",
      availability: "SUBSCRIPTION" as const, verified: true, source: "MANUAL" as const,
      checkedAt: row.checkedAt, sourceUrl: row.sourceUrl };
    return { ...title, providers: [...title.providers, provider] };
  });
}

export function availabilityAttribution(catalogue: EntertainmentTitle[]): string | null {
  const values: string[] = [];
  if (catalogue.some(t => t.watchmode)) values.push(WATCHMODE_ATTRIBUTION);
  if (catalogue.some(t => t.providers.some(p => p.providerId === "zee5" && p.source === "MANUAL")))
    values.push("ZEE5 subscription evidence: official ZEE5 title pages (https://www.zee5.com/).");
  return values.join(" ") || null;
}

export async function catalogueForRequest(kv?: { get(key: string, type: "json"): Promise<unknown> }): Promise<EntertainmentTitle[]> {
  if (!kv) return mergeOfficialZee5(CATALOGUE);
  let catalogue = CATALOGUE;
  try {
    catalogue = mergeWatchmode(catalogue, await kv.get(WATCHMODE_KEY, "json"));
  } catch { /* Missing availability never relaxes subscription filters. */ }
  try {
    catalogue = mergeExtraProviders(catalogue, await kv.get(EXTRA_PROVIDER_KEY, "json"));
  } catch { /* Preserve the existing catalogue if the extra cache is unavailable. */ }
  try {
    const raw = object(await kv.get(EXPANSION_KEY, "json"));
    const rows = raw?.schema === 1 && raw.region === "IN" ? object(raw.entries) : null;
    // Only expansion IDs may be affected; original caches remain independent.
    if (rows) catalogue = mergeWatchmode(catalogue, { schema: 1, region: "IN",
      entries: Object.fromEntries(Object.entries(rows).filter(([id]) => id.startsWith("exp-"))) });
  } catch { /* Expired or missing expansion leaves the permanent seed intact. */ }
  return mergeOfficialZee5(catalogue);
}
