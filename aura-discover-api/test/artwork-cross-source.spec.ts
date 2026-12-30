import { describe, it, expect, vi } from "vitest";
import { CATALOGUE } from "../src/data/catalogue";
import { GROUPS, matchSeedArtwork, readAuto, refreshMotn, convertShow } from "../src/data/autopilot";

const now = Date.parse("2026-12-30T12:00:00Z");
const checkedAt = new Date(now).toISOString();
const target = CATALOGUE.find(t => t.contentType === "MOVIE" && !t.posterUrl)!;
const row = {showType:"movie", title:target.title, originalTitle:target.originalTitle,
  releaseYear:target.releaseYear, imdbId:"tt999999999",
  imageSet:{verticalPoster:{w480:"https://example.com/fallback.svg",w360:"https://example.com/actual.jpg"},
  horizontalBackdrop:{w720:"https://example.com/backdrop.jpg"}}};
describe("Cross-provider artwork", () => {
  it("accepts alternate raster poster sizes, not SVG placeholders or wrong works", () => {
    expect(matchSeedArtwork(target,[row],row.imdbId,now)?.posterUrl).toBe("https://example.com/actual.jpg");
    expect(matchSeedArtwork(target,[row],"tt1234567",now)).toBeNull();
    expect(matchSeedArtwork(target,[{...row,releaseYear:1901}],undefined,now)).toBeNull();
    expect(matchSeedArtwork(target,[row,row],undefined,now)).toBeNull();
    expect(matchSeedArtwork(target,[{...row,imageSet:{verticalPoster:{w480:"https://example.com/fallback.svg"}}}],undefined,now)).toBeNull();
  });
  it("enriches Watchmode titles using IMDb, preserving provider evidence and the daily ledger", async () => {
    const evidence = {providerId:"netflix",providerName:"Netflix",region:"IN",source:"WATCHMODE",
      verified:true,availability:"SUBSCRIPTION",checkedAt};
    const entries = new Map<string,unknown>([
      ["aura-auto-wm-seed-v1",{schema:1,checkedAt,entries:{[target.id]:[evidence]},imdbIds:{[target.id]:row.imdbId}}],
      ["aura-auto-state-v1:budget:2026-12-30:0",1],
      ["aura-auto-state-v1:budget:2026-12-30:1",1]
    ]);
    const kv = {
      get:async(key:string|string[])=>Array.isArray(key)?new Map(key.map(k=>[k,entries.get(k)??null])):entries.get(key)??null,
      put:async(key:string,value:string)=>{entries.set(key,JSON.parse(value));},
      delete:async(key:string)=>{entries.delete(key);}
    };
    const mock=vi.fn(async(url:URL)=>{expect(url.pathname).toBe("/v4/shows/"+row.imdbId);return new Response(JSON.stringify(row));});
    vi.stubGlobal("fetch",mock);
    try {
      await refreshMotn({AURA_WATCHMODE:kv as any,AURA_MOTN_KEY:"mock",AURA_AUTO_ARTWORK:"1"},now);
      const found=(await readAuto([target],kv as any,now))[0];
      expect(found.posterUrl).toBe("https://example.com/actual.jpg");
      expect(found.providers).toContainEqual(evidence);
      expect(found.metadataSources).toContain("MOVIE_OF_THE_NIGHT");
      await refreshMotn({AURA_WATCHMODE:kv as any,AURA_MOTN_KEY:"mock",AURA_AUTO_ARTWORK:"1"},now);
      expect(mock).toHaveBeenCalledTimes(1);
      // Artwork has a separate URL-only lifetime; availability still expires.
      const later=(await readAuto([target],kv as any,now+26*86400000))[0];
      expect(later.posterUrl).toBe("https://example.com/actual.jpg");
      expect(later.providers.some(p=>p.source==="WATCHMODE")).toBe(false);
    } finally { vi.unstubAllGlobals(); }
  });
});
