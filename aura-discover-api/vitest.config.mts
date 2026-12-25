import { cloudflareTest } from "@cloudflare/vitest-plugin";
import { defineConfig } from "vitest/config";

export default defineConfig({
	plugins: [
		cloudflareTest({
			wrangler: { configPath: "./wrangler.jsonc" },
			miniflare: { bindings: { AURA_ACCESS_TOKEN: "synthetic-test-token-not-a-real-secret-1234567890" } },
		}),
	],
});
