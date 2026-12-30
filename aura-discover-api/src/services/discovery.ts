import type {
  DiscoveryPreferences,
  DiscoveryResponse,
  EntertainmentTitle,
  RecommendedTitle,
} from "../types";

import { CATALOGUE } from "../data/catalogue";
import { WATCHMODE_ATTRIBUTION } from "../data/watchmode";

function normalize(value: string): string {
  return value.trim().toLowerCase();
}

function createSeed(): number {
  return Math.floor(Math.random() * 2_147_483_647);
}

function seededRandom(seed: number): () => number {
  let state = seed >>> 0;

  return () => {
    state += 0x6D2B79F5;
    let value = state;
    value = Math.imul(value ^ (value >>> 15), value | 1);
    value ^= value + Math.imul(value ^ (value >>> 7), value | 61);
    return ((value ^ (value >>> 14)) >>> 0) / 4_294_967_296;
  };
}

function matchesRuntime(
  title: EntertainmentTitle,
  preference: DiscoveryPreferences["runtimePreference"],
): boolean {
  if (preference === "NO_PREFERENCE" || title.runtimeMinutes === null) return true;

  switch (preference) {
    case "UNDER_30": return title.runtimeMinutes < 30;
    case "30_60": return title.runtimeMinutes >= 30 && title.runtimeMinutes <= 60;
    case "1_2_HOURS": return title.runtimeMinutes >= 60 && title.runtimeMinutes <= 120;
    case "2_3_HOURS": return title.runtimeMinutes > 120 && title.runtimeMinutes <= 180;
    default: return true;
  }
}

function matchesSubscription(
  title: EntertainmentTitle,
  subscriptions: string[],
): boolean {
  if (subscriptions.length === 0) return true;
  // Strict rule: only verified subscription-included availability in the
  // requested region qualifies. Rent/buy/ad-supported/unknown never qualify.
  return title.providers.some((provider) =>
    subscriptions.includes(provider.providerId) &&
    provider.availability === "SUBSCRIPTION" &&
    provider.verified &&
    provider.region === "IN",
  );
}

function passesHardFilters(
  title: EntertainmentTitle,
  preferences: DiscoveryPreferences,
): boolean {
  const languages = preferences.languages;
  const excludedGenres = preferences.excludedGenres;
  const includedGenres = preferences.includedGenres;
  const excludedTitles = preferences.excludedTitles;
  const titleGenres = includedGenres.length || excludedGenres.length ? title.genres.map(normalize) : [];

  if (languages.length > 0 && !languages.includes(normalize(title.originalLanguage))) return false;
  if (preferences.contentTypes.length > 0 && !preferences.contentTypes.includes(title.contentType)) return false;
  if (excludedGenres.some((genre) => titleGenres.includes(genre))) return false;
  if (includedGenres.length > 0 && !includedGenres.some((genre) => titleGenres.includes(genre))) return false;
  if (excludedTitles.includes(normalize(title.id))) return false;
  if (!matchesRuntime(title, preferences.runtimePreference)) return false;
  if (!matchesSubscription(title, preferences.subscriptions)) return false;

  return true;
}

function calculateScore(
  title: EntertainmentTitle,
  preferences: DiscoveryPreferences,
  random: () => number,
): RecommendedTitle {
  const reasons: string[] = [];

  const ratingScore = title.rating === null
    ? 12.5
    : Math.min(25, (title.rating / 10) * 25);
  if (title.rating !== null && title.rating >= preferences.preferredRating) {
    reasons.push(`Rating ${title.rating}/10 meets your preferred rating.`);
  } else if (title.rating === null) {
    reasons.push("A reliable rating is not available yet.");
  }

  const selectedGenres = preferences.includedGenres.map(normalize);
  const matchingGenres = title.genres.filter((genre) => selectedGenres.includes(normalize(genre)));
  const genreScore = selectedGenres.length === 0 ? 15 : Math.min(25, matchingGenres.length * 12.5);

  if (matchingGenres.length > 0) {
    reasons.push(`Matches your selected genres: ${matchingGenres.join(", ")}.`);
  }

  const moodKeywords: Record<string, string[]> = {
    "feel-good": ["comedy", "romance", "family"],
    "mind-bending": ["sci-fi", "mystery", "psychological"],
    emotional: ["drama", "romance"],
    intense: ["thriller", "action", "crime"],
    relaxing: ["slice of life", "comedy"],
    inspirational: ["sport", "drama", "inspirational"],
    dark: ["crime", "horror", "thriller"],
    adventurous: ["adventure", "fantasy", "action"],
    funny: ["comedy"],
    suspenseful: ["mystery", "thriller"],
    romantic: ["romance"],
    "thought-provoking": ["drama", "sci-fi", "psychological"],
  };

  const matchingMoods = preferences.moods.filter((mood) => {
    const keywords = moodKeywords[normalize(mood)] ?? [];
    const searchable = [...title.genres, title.synopsis ?? ""].map(normalize);
    return keywords.some((keyword) => searchable.some((value) => value.includes(keyword)));
  });

  const moodScore = preferences.moods.length === 0 ? 15 : Math.min(20, matchingMoods.length * 10);
  if (matchingMoods.length > 0) reasons.push(`Matches your mood: ${matchingMoods.join(", ")}.`);

  const popularityScore = title.popularity === null
    ? 7.5
    : Math.min(15, (title.popularity / 100) * 15);
  const runtimeScore = 10;
  const subscriptionScore = preferences.subscriptions.length === 0 ? 5 : 10;

  if (subscriptionScore > 0 && preferences.subscriptions.length > 0) {
    reasons.push("Verified subscription availability matches a selected service.");
  }

  const diversityScore = random() * 10;
  let score = ratingScore + genreScore + moodScore + popularityScore + runtimeScore + subscriptionScore + diversityScore;

  if (preferences.discoveryMode === "POPULAR") score += popularityScore * 0.5;
  if (preferences.discoveryMode === "HIDDEN_GEMS") score += (100 - (title.popularity ?? 50)) * 0.15;
  if (preferences.discoveryMode === "RANDOM") score = random() * 100;

  if (reasons.length === 0) reasons.push("Selected based on your overall discovery preferences.");

  return { title, score: Math.round(score * 100) / 100, reasons };
}

function selectWithDiversity(
  recommendations: RecommendedTitle[],
  count: number,
  random: () => number,
): RecommendedTitle[] {
  const selected: RecommendedTitle[] = [];
  const remaining = [...recommendations];

  while (selected.length < count && remaining.length > 0) {
    const genreCounts = new Map<string, number>();

    for (const item of selected) {
      for (const genre of item.title.genres) {
        const key = normalize(genre);
        genreCounts.set(key, (genreCounts.get(key) ?? 0) + 1);
      }
    }

    const adjusted = remaining.map((item) => ({
      item,
      adjustedScore: item.score - item.title.genres.reduce(
        (total, genre) => total + (genreCounts.get(normalize(genre)) ?? 0),
        0,
      ) * 5,
    }));

    adjusted.sort((a, b) => b.adjustedScore - a.adjustedScore);
    const topPool = adjusted.slice(0, Math.min(3, adjusted.length));
    const chosen = topPool[Math.floor(random() * topPool.length)].item;

    selected.push(chosen);

    const index = remaining.findIndex((item) => item.title.id === chosen.title.id);
    if (index >= 0) remaining.splice(index, 1);
  }

  return selected;
}

// A large live catalogue should not repeatedly choose the same highest-ranked
// titles. Keep exact eligibility counts but sample a varied scored pool.
function sampleEligible(pool: EntertainmentTitle[], preferredRating: number, random:()=>number):EntertainmentTitle[] {
  if (pool.length<=240) return pool;
  const high=pool.filter(t=>t.rating!==null && t.rating>=preferredRating);
  const rest=pool.filter(t=>t.rating===null || t.rating<preferredRating);
  function sample(a:EntertainmentTitle[],n:number){
    const result=a.slice(0,n);
    for(let i=n;i<a.length;i++){const j=Math.floor(random()*(i+1));if(j<n)result[j]=a[i];}
    return result;
  }
  return [...sample(high,180),...sample(rest,60)];
}

export function discoverTitles(preferences: DiscoveryPreferences, catalogue: EntertainmentTitle[] = CATALOGUE): DiscoveryResponse {
  const seed = preferences.seed ?? createSeed();
  const random = seededRandom(seed);

  const normalized = {...preferences, languages:preferences.languages.map(normalize), includedGenres:preferences.includedGenres.map(normalize), excludedGenres:preferences.excludedGenres.map(normalize), excludedTitles:preferences.excludedTitles.map(normalize)};
  const eligibleTitles = catalogue.filter((title) => passesHardFilters(title, normalized));
  const recommendations = sampleEligible(eligibleTitles, preferences.preferredRating, random).map((title) => calculateScore(title, preferences, random));

  recommendations.sort((a, b) => b.score - a.score);

  // Prefer rated titles without making the rating a hard eligibility filter.
  const preferred = recommendations.filter(({ title }) =>
    title.rating !== null && Number.isFinite(title.rating) && title.rating >= preferences.preferredRating);
  const first = selectWithDiversity(preferred, Math.max(0, preferences.candidateCount - 1), random);
  const used = new Set(first.map(item => item.title.id));
  const titles = [...first, ...selectWithDiversity(recommendations.filter(item => !used.has(item.title.id)),
    preferences.candidateCount - first.length, random)];

  const missingSynopsis = catalogue.filter((title) => !title.synopsis).length;
  const missingPoster = catalogue.filter((title) => !title.posterUrl).length;
  const missingRating = catalogue.filter((title) => title.rating === null).length;
  const warnings = [
    `Catalogue metadata is progressively sourced. Missing fields across the catalogue: ${missingSynopsis} synopses, ${missingPoster} posters and ${missingRating} ratings.`,
    catalogue.some(t => t.watchmode || t.providers.some(p=>p.source==="WATCHMODE"))
      ? WATCHMODE_ATTRIBUTION + " Availability is partial and may change; confirm in the streaming app."
      : "No current Watchmode availability data is loaded. Unknown titles are not assumed to be included.",
  ];

  if (catalogue.some(t=>t.providers.some(p=>p.source==="MOVIE_OF_THE_NIGHT"))) {
    warnings.push("Streaming Availability API by Movie of the Night (https://www.movieofthenight.com/about/api).");
  }

  if (preferences.subscriptions.length > 0 && titles.length === 0) {
    warnings.push("No verified subscription matches are currently in the catalogue. Try different services or filters; unknown availability is excluded.");
  }

  if (titles.length < preferences.candidateCount) {
    warnings.push(`Only ${titles.length} eligible titles were found. The requested ${preferences.candidateCount} candidates could not be filled.`);
  }

  return {
    sessionId: `aura-${seed.toString(36)}`,
    requestedCount: preferences.candidateCount,
    availableCount: eligibleTitles.length,
    seed,
    catalogueMode: "CURATED",
    titles,
    warnings,
  };
}
