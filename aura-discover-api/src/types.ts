export type ContentType = "MOVIE" | "SERIES";

export type AvailabilityType =
  | "SUBSCRIPTION"
  | "RENT"
  | "BUY"
  | "FREE_WITH_ADS"
  | "UNKNOWN";

export type DiscoveryMode =
  | "POPULAR"
  | "HIDDEN_GEMS"
  | "RANDOM"
  | "BALANCED";

export type RuntimePreference =
  | "UNDER_30"
  | "30_60"
  | "1_2_HOURS"
  | "2_3_HOURS"
  | "NO_PREFERENCE";

export interface ProviderAvailability {
  providerId: string;
  providerName: string;
  region: string;
  availability: AvailabilityType;
  verified: boolean;
  source: "UNKNOWN" | "MANUAL" | "WATCHMODE" | "JUSTWATCH" | "MOVIE_OF_THE_NIGHT";
  checkedAt?: string;
  availableUntil?: string;
}

export interface EntertainmentTitle {
  id: string;
  title: string;
  originalTitle: string;
  contentType: ContentType;
  originalLanguage: string;
  genres: string[];
  isAnime: boolean;
  releaseYear: number;
  synopsis: string | null;
  posterUrl: string | null;
  backdropUrl: string | null;
  rating: number | null;
  ratingSource: string | null;
  popularity: number | null;
  runtimeMinutes: number | null;
  seasons: number | null;
  episodes: number | null;
  providers: ProviderAvailability[];
  metadataSource: "EDITORIAL_SEED" | "WIKIDATA" | "TVMAZE" | "MANUAL" | "MOVIE_OF_THE_NIGHT";
  metadataSources?: string[];
  metadataSourceUrl?: string;
  metadataLicense?: string;
  metadataAttribution?: string;
  metadataUpdatedAt?: string;
  watchmode?: { checkedAt: string; expiresAt: string; metadataFields: string[]; attribution: string };
}

export interface DiscoveryPreferences {
  subscriptions: string[];
  contentTypes: ContentType[];
  languages: string[];
  includedGenres: string[];
  excludedGenres: string[];
  moods: string[];
  preferredRating: number;
  runtimePreference: RuntimePreference;
  excludeWatched: boolean;
  excludedTitles: string[];
  discoveryMode: DiscoveryMode;
  candidateCount: 8 | 16;
  region: string;
  seed?: number;
}

export interface RecommendedTitle {
  title: EntertainmentTitle;
  score: number;
  reasons: string[];
}

export interface DiscoveryResponse {
  sessionId: string;
  requestedCount: number;
  availableCount: number;
  seed: number;
  catalogueMode: "CURATED";
  titles: RecommendedTitle[];
  warnings: string[];
}

export interface StreamingProvider {
  id: string;
  name: string;
  region: string;
  availabilitySupported: boolean;
  metadataSource: "EDITORIAL_SEED" | "WIKIDATA" | "TVMAZE" | "MANUAL" | "WATCHMODE" | "MOVIE_OF_THE_NIGHT";
}
