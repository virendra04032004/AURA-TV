import type { EntertainmentTitle, StreamingProvider } from "../types";
import catalogueData from "./catalogue.json";

export const CATALOGUE: EntertainmentTitle[] = catalogueData as unknown as EntertainmentTitle[];

// Provider availability is deliberately not guessed. These providers are
// selectable, but no title is marked as included until a source verifies it.
export const PROVIDERS: StreamingProvider[] = [
  { id: "netflix", name: "Netflix", region: "IN", availabilitySupported: false, metadataSource: "MANUAL" },
  { id: "jiohotstar", name: "JioHotstar", region: "IN", availabilitySupported: false, metadataSource: "MANUAL" },
  { id: "crunchyroll", name: "Crunchyroll", region: "IN", availabilitySupported: false, metadataSource: "MANUAL" },
  { id: "prime-video", name: "Prime Video", region: "IN", availabilitySupported: false, metadataSource: "MANUAL" },
  { id: "sony-liv", name: "Sony LIV", region: "IN", availabilitySupported: false, metadataSource: "MANUAL" },
  { id: "zee5", name: "ZEE5", region: "IN", availabilitySupported: false, metadataSource: "MANUAL" },
];
