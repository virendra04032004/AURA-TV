import { readAuto, autoTick, autoStatus, AUTO_ATTRIBUTION, type AutoEnv } from "./data/autopilot";
import { PROVIDERS } from "./data/catalogue";
import { catalogueForRequest, providersFor } from "./data/watchmode";
import { discoverTitles } from "./services/discovery";

import type {
  ContentType,
  DiscoveryPreferences,
  DiscoveryMode,
  RuntimePreference,
} from "./types";

const SERVICE_NAME = "aura-discover-api";
const SERVICE_VERSION = "1.8.0";

const ALLOWED_CONTENT_TYPES: ContentType[] = ["MOVIE", "SERIES"];
const ALLOWED_DISCOVERY_MODES: DiscoveryMode[] = ["POPULAR", "HIDDEN_GEMS", "RANDOM", "BALANCED"];
const ALLOWED_RUNTIME_PREFERENCES: RuntimePreference[] = ["UNDER_30", "30_60", "1_2_HOURS", "2_3_HOURS", "NO_PREFERENCE"];
const ALLOWED_LANGUAGES = ["en", "hi", "ja", "ko"];

const DEFAULT_PREFERENCES: DiscoveryPreferences = {
  subscriptions: [],
  contentTypes: [],
  languages: ["en", "hi", "ja", "ko"],
  includedGenres: [],
  excludedGenres: [],
  moods: [],
  preferredRating: 6,
  runtimePreference: "NO_PREFERENCE",
  excludeWatched: false,
  excludedTitles: [],
  discoveryMode: "BALANCED",
  candidateCount: 8,
  region: "IN",
};

function jsonResponse(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data, null, 2), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}

function normalizeArray(value: unknown, allowedValues?: string[]): string[] {
  if (!Array.isArray(value)) return [];

  const values = value
    .filter((item): item is string => typeof item === "string")
    .map((item) => item.trim().toLowerCase())
    .filter(Boolean);

  if (!allowedValues) return [...new Set(values)];
  return [...new Set(values.filter((item) => allowedValues.includes(item)))];
}

function validatePreferences(input: unknown):
  | { valid: true; preferences: DiscoveryPreferences }
  | { valid: false; message: string } {
  if (input === null || typeof input !== "object" || Array.isArray(input)) {
    return { valid: false, message: "Request body must be a JSON object." };
  }

  const body = input as Record<string, unknown>;
  const candidateCount = body.candidateCount === undefined ? 8 : body.candidateCount;

  if (candidateCount !== 8 && candidateCount !== 16) {
    return { valid: false, message: "candidateCount must be either 8 or 16." };
  }

  const preferredRating = body.preferredRating === undefined ? 6 : body.preferredRating;
  if (typeof preferredRating !== "number" || !Number.isFinite(preferredRating) || preferredRating < 0 || preferredRating > 10) {
    return { valid: false, message: "preferredRating must be a number between 0 and 10." };
  }

  const rawContentTypes = body.contentTypes === undefined ? [] : body.contentTypes;
  if (!Array.isArray(rawContentTypes) || rawContentTypes.some(
    (item) => typeof item !== "string" || !ALLOWED_CONTENT_TYPES.includes(item as ContentType),
  )) {
    return { valid: false, message: "contentTypes may contain only MOVIE and SERIES." };
  }

  const discoveryMode = body.discoveryMode === undefined ? "BALANCED" : body.discoveryMode;
  if (typeof discoveryMode !== "string" || !ALLOWED_DISCOVERY_MODES.includes(discoveryMode as DiscoveryMode)) {
    return { valid: false, message: "Invalid discoveryMode." };
  }

  const runtimePreference = body.runtimePreference === undefined ? "NO_PREFERENCE" : body.runtimePreference;
  if (typeof runtimePreference !== "string" || !ALLOWED_RUNTIME_PREFERENCES.includes(runtimePreference as RuntimePreference)) {
    return { valid: false, message: "Invalid runtimePreference." };
  }

  const subscriptions = normalizeArray(body.subscriptions);
  const knownProviderIds = PROVIDERS.map((provider) => provider.id);
  if (subscriptions.some((id) => !knownProviderIds.includes(id))) {
    return { valid: false, message: "One or more subscription provider IDs are not supported." };
  }

  const languages = normalizeArray(body.languages, ALLOWED_LANGUAGES);
  if (Array.isArray(body.languages)) {
    const unknownLanguages = body.languages.filter(
      (item) => typeof item === "string" && !ALLOWED_LANGUAGES.includes(item.trim().toLowerCase()),
    );
    if (unknownLanguages.length > 0) {
      return { valid: false, message: `Unsupported language codes: ${unknownLanguages.join(", ")}` };
    }
  }

  const region = typeof body.region === "string" ? body.region.trim().toUpperCase() : "IN";
  if (region !== "IN") {
    return { valid: false, message: "The curated catalogue currently supports region IN only." };
  }

  const preferences: DiscoveryPreferences = {
    subscriptions,
    contentTypes: rawContentTypes as ContentType[],
    languages: body.languages === undefined ? DEFAULT_PREFERENCES.languages : languages,
    includedGenres: normalizeArray(body.includedGenres),
    excludedGenres: normalizeArray(body.excludedGenres),
    moods: normalizeArray(body.moods),
    preferredRating,
    runtimePreference: runtimePreference as RuntimePreference,
    excludeWatched: typeof body.excludeWatched === "boolean" ? body.excludeWatched : false,
    excludedTitles: normalizeArray(body.excludedTitles),
    discoveryMode: discoveryMode as DiscoveryMode,
    candidateCount: candidateCount as 8 | 16,
    region,
  };

  if (body.seed !== undefined && (typeof body.seed !== "number" || !Number.isSafeInteger(body.seed))) {
    return { valid: false, message: "seed must be a safe integer." };
  }

  if (typeof body.seed === "number") preferences.seed = body.seed;

  return { valid: true, preferences };
}

function getPathId(pathname: string, prefix: string): string | null {
  if (!pathname.startsWith(prefix)) return null;
  const id = pathname.slice(prefix.length);
  if (!id || id.includes("/")) return null;

  try {
    return decodeURIComponent(id);
  } catch {
    return null;
  }
}

export default {
  async scheduled(controller: {scheduledTime:number}, env: Env):Promise<void> {
    await autoTick(env as unknown as AutoEnv, controller.scheduledTime);
  },
  async fetch(request: Request, env: Env): Promise<Response> {
    const secret = (env as Env & { AURA_ACCESS_TOKEN?: string })?.AURA_ACCESS_TOKEN;
    if (typeof secret !== "string" || secret.length < 32) {
      return jsonResponse({ error: "API authentication is not configured" }, 503);
    }
    const auth = request.headers.get("Authorization");
    if (!auth?.startsWith("Bearer ") || auth.length > 512) {
      return jsonResponse({ error: "Unauthorized" }, 401);
    }
    const encoder = new TextEncoder();
    const [provided, expected] = await Promise.all([
      crypto.subtle.digest("SHA-256", encoder.encode(auth.slice(7))),
      crypto.subtle.digest("SHA-256", encoder.encode(secret)),
    ]);
    if (!crypto.subtle.timingSafeEqual(provided, expected)) {
      return jsonResponse({ error: "Unauthorized" }, 401);
    }
    const url = new URL(request.url);
    const pathname = url.pathname;
    const method = request.method;
    const autoEnv = env as unknown as AutoEnv;
    const baseCatalogue = await catalogueForRequest(autoEnv.AURA_WATCHMODE);
    const catalogue = await readAuto(baseCatalogue, autoEnv.AURA_WATCHMODE);
    const autoSource = catalogue.some(t=>t.metadataSources?.includes("MOVIE_OF_THE_NIGHT") || t.providers.some(p=>p.source==="MOVIE_OF_THE_NIGHT"));
    const wmSource = catalogue.some(t=>t.watchmode || t.providers.some(p=>p.source==="WATCHMODE"));
    const attribution = [
      wmSource ? "Availability and additional metadata: Watchmode (https://www.watchmode.com/)." : null,
      autoSource ? AUTO_ATTRIBUTION : null,
      catalogue.some(t=>t.providers.some(p=>p.providerId==="zee5"&&p.source==="MANUAL")) ? "ZEE5 official subscription pages (https://www.zee5.com/)." : null,
    ].filter(Boolean).join(" ") || null;
    const providers = providersFor(catalogue);

    if (pathname === "/") {
      if (method !== "GET") return jsonResponse({ error: "Method not allowed", allowedMethods: ["GET"] }, 405);

      return jsonResponse({
        service: SERVICE_NAME,
        version: SERVICE_VERSION,
        message: "AURA Discover API is running.",
        catalogueMode: "CURATED",
        endpoints: {
          health: "GET /health",
          discover: "POST /discover",
          providers: "GET /providers",
          providerTitles: "GET /providers/:id/titles",
          title: "GET /titles/:id",
        },
      });
    }

    if (pathname === "/health") {
      if (method !== "GET") return jsonResponse({ error: "Method not allowed", allowedMethods: ["GET"] }, 405);

      return jsonResponse({
        status: "ok",
        service: SERVICE_NAME,
        version: SERVICE_VERSION,
        catalogueMode: "CURATED",
        catalogueSize: catalogue.length,
      });
    }

    if (pathname === "/catalogue/status") {
      if (method !== "GET") return jsonResponse({ error: "Method not allowed" }, 405);
      return jsonResponse({version:SERVICE_VERSION, catalogueSize:catalogue.length,
        dynamicTitles:catalogue.filter(t=>t.id.startsWith("auto-")).length,
        moviePosters:catalogue.filter(t=>t.contentType==="MOVIE"&&t.posterUrl).length,
        movies:catalogue.filter(t=>t.contentType==="MOVIE").length,
        seriesPosters:catalogue.filter(t=>t.contentType==="SERIES"&&t.posterUrl).length,
        series:catalogue.filter(t=>t.contentType==="SERIES").length,
        subscriptions:Object.fromEntries(providers.map(p=>[p.id,catalogue.filter(t=>t.providers.some(x=>x.providerId===p.id&&x.verified&&x.region==="IN"&&x.availability==="SUBSCRIPTION")).length])),
        refresh:await autoStatus(autoEnv.AURA_WATCHMODE),attribution});
    }

    if (pathname === "/providers") {
      if (method !== "GET") return jsonResponse({ error: "Method not allowed", allowedMethods: ["GET"] }, 405);

      return jsonResponse({
        region: "IN",
        catalogueMode: "CURATED",
        providers,
        attribution,
      });
    }

    if (pathname.startsWith("/providers/") && pathname.endsWith("/titles")) {
      if (method !== "GET") return jsonResponse({ error: "Method not allowed", allowedMethods: ["GET"] }, 405);

      const parts = pathname.split("/");
      const providerId = parts.length === 4 ? parts[2] : "";
      const provider = providers.find((item) => item.id === providerId);

      if (!provider) return jsonResponse({ error: "Provider not found", providerId }, 404);

      const titles = catalogue.filter((title) =>
        title.providers.some((item) =>
          item.providerId === providerId &&
          item.availability === "SUBSCRIPTION" &&
          item.verified &&
          item.region === "IN",
        ),
      );

      return jsonResponse({
        provider,
        count: titles.length,
        titles,
        attribution,
        warning: "Only current verified subscription-included titles are listed; coverage is partial. Confirm availability in the streaming app.",
      });
    }

    if (pathname.startsWith("/titles/")) {
      if (method !== "GET") return jsonResponse({ error: "Method not allowed", allowedMethods: ["GET"] }, 405);

      const titleId = getPathId(pathname, "/titles/");
      const title = catalogue.find((item) => item.id === titleId);

      if (!title) return jsonResponse({ error: "Title not found", titleId }, 404);
      return jsonResponse({ title, catalogueMode: "CURATED" });
    }

    if (pathname === "/discover") {
      if (method !== "POST") return jsonResponse({ error: "Method not allowed", allowedMethods: ["POST"] }, 405);

      let body: unknown;
      try {
        body = await request.json();
      } catch {
        return jsonResponse({ error: "Invalid JSON request body." }, 400);
      }

      const validation = validatePreferences(body);
      if (!validation.valid) {
        return jsonResponse({
          error: "Invalid discovery preferences",
          message: validation.message,
        }, 400);
      }

      return jsonResponse(discoverTitles(validation.preferences, catalogue));
    }

    return jsonResponse({
      error: "Not found",
      message: `The route ${pathname} does not exist.`,
    }, 404);
  },
} satisfies ExportedHandler<Env>;
