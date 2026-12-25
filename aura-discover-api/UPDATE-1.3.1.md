# AURA Discover 1.3.1 update

This is a focused patch to the 1.3.0 metadata importer.

- Adds a 3-second minimum interval between Wikidata API requests.
- Retries Wikidata HTTP 429/503 responses with exponential backoff (up to five retries), honoring a longer Retry-After value when supplied.
- Retries transient Wikidata network errors with the same backoff.
- Does not change catalogue entries or loosen automatic title/year matching rules.

Install over a copy of your existing 1.3.0 folder, run `npm install`, `npm test`, then `npm run metadata:dry-run`. Do not run `metadata:apply` until the new report has been reviewed.
