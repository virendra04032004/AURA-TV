import { CATALOGUE } from "../src/data/catalogue";
import { SELF } from "cloudflare:test";
import { describe, it, expect } from "vitest";

const authorizedFetch = (url: string, init: RequestInit = {}) => {
  const headers = new Headers(init.headers);
  headers.set("Authorization", "Bearer synthetic-test-token-not-a-real-secret-1234567890");
  return SELF.fetch(url, { ...init, headers });
};

describe("AURA Discover API", () => {
  it("blocks unauthenticated requests to every data route", async () => {
    for (const path of ["/", "/health", "/providers", "/providers/netflix/titles", "/titles/andor", "/discover"]) {
      expect((await SELF.fetch("https://example.com"+path)).status).toBe(401);
    }
  });

  it("rejects an incorrect bearer token", async () => {
    expect((await SELF.fetch("https://example.com/health", {
      headers: { Authorization: "Bearer incorrect" },
    })).status).toBe(401);
  });
  it("returns service information at the root route", async () => {
    const response = await authorizedFetch("https://example.com/");
    expect(response.status).toBe(200);
    const body = await response.json() as Record<string, unknown>;
    expect(body.service).toBe("aura-discover-api");
    expect(body.version).toBe("1.8.0");
    expect(body.catalogueMode).toBe("CURATED");
  });

  it("reports the curated catalogue size", async () => {
    const response = await authorizedFetch("https://example.com/health");
    const body = await response.json() as Record<string, unknown>;
    expect(response.status).toBe(200);
    expect(body.status).toBe("ok");
    expect(body.catalogueSize).toBe(CATALOGUE.length);
    expect(CATALOGUE.length).toBeGreaterThan(350);
  });

  it("returns supported providers without inventing availability", async () => {
    const response = await authorizedFetch("https://example.com/providers");
    const body = await response.json() as { providers: Array<{ id: string; availabilitySupported: boolean }> };
    expect(body.providers.map(p => p.id)).toEqual(["netflix", "jiohotstar", "crunchyroll", "prime-video", "sony-liv", "zee5"]);
    expect(body.providers.every(p => typeof p.availabilitySupported === "boolean")).toBe(true);
  });

  it("returns only verified Netflix subscription titles", async () => {
    const response = await authorizedFetch("https://example.com/providers/netflix/titles");
    const body = await response.json() as { count: number; titles: Array<{ providers: Array<{ providerId: string; verified: boolean; availability: string; region: string }> }> };
    expect(response.status).toBe(200);
    expect(body.titles).toHaveLength(body.count);
    expect(body.titles.every(t => t.providers.some(p => p.providerId === "netflix" && p.verified && p.availability === "SUBSCRIPTION" && p.region === "IN"))).toBe(true);
  });

  it("rejects unsupported languages", async () => {
    const response = await authorizedFetch("https://example.com/discover", {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ languages: ["de"] }),
    });
    expect(response.status).toBe(400);
  });

  it("returns a curated candidate set without fake ratings", async () => {
    const response = await authorizedFetch("https://example.com/discover", {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ languages: ["en", "hi", "ja", "ko"], candidateCount: 8, seed: 42 }),
    });
    const body = await response.json() as { catalogueMode: string; titles: Array<{ title: { rating: number | null; ratingSource: string | null; providers: Array<{ verified: boolean; region: string; availability: string }> } }> };
    expect(response.status).toBe(200);
    expect(body.catalogueMode).toBe("CURATED");
    expect(body.titles).toHaveLength(8);
    expect(body.titles.every(({ title }) =>
      (title.rating === null || (Number.isFinite(title.rating) && title.rating > 0 && title.rating <= 10 && Boolean(title.ratingSource?.trim()))) &&
      title.providers.every(p => p.verified && p.region === "IN" && p.availability === "SUBSCRIPTION")
    )).toBe(true);
  });

  it("returns 404 for unknown routes", async () => {
    const response = await authorizedFetch("https://example.com/unknown");
    expect(response.status).toBe(404);
  });

  it("returns 405 for unsupported methods", async () => {
    const response = await authorizedFetch("https://example.com/health", { method: "POST" });
    expect(response.status).toBe(405);
  });
});
