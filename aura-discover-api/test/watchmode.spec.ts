import { describe, expect, it } from "vitest";
import { CATALOGUE } from "../src/data/catalogue";
import { mergeWatchmode, mergeExtraProviders, mergeOfficialZee5, providersFor, WATCHMODE_TTL_MS } from "../src/data/watchmode";
import worker from "../src/index";
import { discoverTitles } from "../src/services/discovery";
import type { DiscoveryPreferences } from "../src/types";

const now = Date.now();
const example = CATALOGUE[0];
function fixture(checkedAt: string) {
  return { schema: 1, region: "IN", entries: { [example.id]: {
    status: "MATCHED", checkedAt,
    providers: [
      { providerId: "netflix", source: "WATCHMODE", region: "IN", verified: true, availability: "SUBSCRIPTION", checkedAt },
      { providerId: "jiohotstar", source: "WATCHMODE", region: "IN", verified: true, availability: "RENT", checkedAt },
      { providerId: "crunchyroll", source: "WATCHMODE", region: "US", verified: true, availability: "SUBSCRIPTION", checkedAt },
      { providerId: "youtube-premium", source: "WATCHMODE", region: "IN", verified: true, availability: "SUBSCRIPTION", checkedAt },
    ],
    metadata: { rating: 8.3, ratingSource: "Watchmode", runtimeMinutes: 100, synopsis: "Synthetic test plot." },
  } } };
}

describe("Watchmode overlay (synthetic fixtures only)", () => {
  it("fails closed without a secret and never reads KV without authentication", async () => {
    let reads = 0;
    const kv = { get: async () => { reads++; return null; } };
    const req = new Request("https://example.com/providers");
    expect((await worker.fetch(req, { AURA_WATCHMODE: kv } as unknown as Env)).status).toBe(503);
    expect((await worker.fetch(req, { AURA_WATCHMODE: kv, AURA_ACCESS_TOKEN: "synthetic-test-token-not-a-real-secret-1234567890" } as unknown as Env)).status).toBe(401);
    expect(reads).toBe(0);
  });
  it("preserves base catalogue and merges only verified supported sources", () => {
    const base = { ...example, rating: null, ratingSource: null, synopsis: null, runtimeMinutes: null, providers: [] };
    const merged = mergeWatchmode([base], fixture(new Date(now).toISOString()), now)[0];
    expect(merged.rating).toBe(8.3);
    expect(merged.providers.map(p => p.providerId)).toEqual(["netflix"]);
    expect(merged.posterUrl).toBe(base.posterUrl);
    expect(base.rating).toBeNull();
    expect(base.providers).toHaveLength(0);
    expect(providersFor([merged]).find(p => p.id === "netflix")?.availabilitySupported).toBe(true);
  });
  it("adds only fresh verified Indian extra subscriptions without removing existing providers", () => {
    const checkedAt = new Date(now).toISOString();
    const base = mergeWatchmode([{ ...example, providers: [] }], fixture(checkedAt), now);
    const row = { providerId: "prime-video", source: "WATCHMODE", region: "IN", verified: true, availability: "SUBSCRIPTION", checkedAt };
    const payload = { schema: 1, region: "IN", entries: { [example.id]: {
      status: "MATCHED", checkedAt, providers: [row, row, {...row, providerId:"sony-liv", availability:"RENT"},
        {...row, providerId:"zee5", region:"US"}, {...row, providerId:"netflix"}]
    } } };
    const merged = mergeExtraProviders(base, payload, now);
    expect(merged[0].providers.map(p => p.providerId)).toEqual(["netflix", "prime-video"]);
    expect(mergeExtraProviders(base, payload, now + WATCHMODE_TTL_MS)).toEqual(base);
    expect(mergeExtraProviders(base, payload, now - 1)).toEqual(base);
    expect(base[0].providers.map(p => p.providerId)).toEqual(["netflix"]);
  });
  it("keeps existing ratings, descriptions and artwork", () => {
    const base = { ...example, rating: 9, ratingSource: "TVmaze", synopsis: "Original plot", metadataSource: "TVMAZE" as const, providers: [] };
    const merged = mergeWatchmode([base], fixture(new Date(now).toISOString()), now)[0];
    expect(merged.rating).toBe(9);
    expect(merged.ratingSource).toBe("TVmaze");
    expect(merged.synopsis).toBe("Original plot");
    expect(merged.posterUrl).toBe(base.posterUrl);
  });
  it("ignores expired, future and malformed caches", () => {
    const base = { ...example, providers: [] };
    for (const value of [fixture(new Date(now-WATCHMODE_TTL_MS).toISOString()), fixture(new Date(now+1000).toISOString()), null, { schema: 2 }]) {
      expect(mergeWatchmode([base], value, now)[0]).toEqual(base);
    }
  });
  it("uses current overlay in provider, title and discovery routes", async () => {
    const env = { AURA_ACCESS_TOKEN: "synthetic-test-token-not-a-real-secret-1234567890", AURA_WATCHMODE: { get: async () => fixture(new Date().toISOString()) } } as unknown as Env;
    const get = async (path: string) => (await worker.fetch(new Request("https://example.com"+path, { headers: { Authorization: "Bearer synthetic-test-token-not-a-real-secret-1234567890" } }), env)).json() as any;
    const providers = await get("/providers");
    expect(providers.providers.find((p: any) => p.id === "netflix").availabilitySupported).toBe(true);
    const titles = await get("/providers/netflix/titles");
    expect(titles.count).toBe(1);
    expect(titles.titles[0].id).toBe(example.id);
    expect((await get("/titles/"+example.id)).title.providers[0].providerId).toBe("netflix");
    const res = await worker.fetch(new Request("https://example.com/discover", {
      method: "POST", headers: {"Content-Type":"application/json", Authorization: "Bearer synthetic-test-token-not-a-real-secret-1234567890"},
      body: JSON.stringify({ subscriptions: ["netflix"], candidateCount: 8, seed: 42 }),
    }), env);
    expect(res.status).toBe(200);
    const d = await res.json() as any;
    expect(d.availableCount).toBe(1);
    expect(d.titles[0].title.id).toBe(example.id);
  });
});

describe("Official ZEE5 verification", () => {
  it("only accepts matching recent evidence, without duplicates", () => {
    const base = CATALOGUE.find(t => t.id.startsWith("exp-") && t.title === "Haddi")!;
    expect(base).toBeDefined();
    const checkedAt = "2026-12-24T00:00:00Z";
    const now = Date.parse(checkedAt) + 1000;
    const row = { title: base.title, releaseYear: base.releaseYear, contentType: base.contentType,
      checkedAt, sourceUrl: "https://www.zee5.com/movies/details/haddi/0-0-1z5418670" };
    const payload = { schema: 1, region: "IN", entries: { [base.id]: row } };
    const merged = mergeOfficialZee5([base], payload, now);
    expect(merged[0].providers).toHaveLength(1);
    expect(merged[0].providers[0]).toMatchObject({providerId:"zee5", source:"MANUAL", verified:true});
    expect(mergeOfficialZee5(merged, payload, now)).toEqual(merged);
    expect(mergeOfficialZee5([base], payload, now + WATCHMODE_TTL_MS)).toEqual([base]);
    expect(mergeOfficialZee5([base], payload, now - 2000)).toEqual([base]);
    expect(mergeOfficialZee5([base], {...payload, region:"US"}, now)).toEqual([base]);
    expect(mergeOfficialZee5([{...base, releaseYear:2000}], payload, now)[0].providers).toHaveLength(0);
  });
});

describe("Rating preference", () => {
  it("prefers at least seven rated titles when enough exist, and permits exceptions", () => {
    const base = CATALOGUE.slice(0, 12).map((t, i) => ({...t, rating: i < 8 ? 6 : 4, providers: []}));
    const prefs: DiscoveryPreferences = {
      subscriptions: [], contentTypes: [], languages: [], includedGenres: [], excludedGenres: [], moods: [],
      preferredRating: 6, runtimePreference: "NO_PREFERENCE", candidateCount: 8, discoveryMode: "BALANCED",
      excludedTitles: [], excludeWatched: false, region: "IN", seed: 42,
    };
    const result = discoverTitles(prefs, base);
    expect(result.titles).toHaveLength(8);
    expect(result.titles.filter(t => (t.title.rating ?? 0) >= 6).length).toBeGreaterThanOrEqual(7);
    expect(discoverTitles(prefs, base.slice(8)).titles).toHaveLength(4);
  });
});
