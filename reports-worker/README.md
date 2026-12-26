# Reports Worker

Receives the launcher's opt-in anonymous reports (crashes, daily summaries) into your own
Cloudflare D1 database and shows them on a private page. Free tier is plenty.

Setup (once):
1. `npx wrangler login`
2. `npx wrangler d1 create the-launcher-reports` → put the printed `database_id` in `wrangler.toml`
3. `npx wrangler d1 execute the-launcher-reports --remote --file schema.sql`
4. `npx wrangler secret put INGEST_KEY` and `npx wrangler secret put VIEW_TOKEN` (random strings)
5. `npx wrangler deploy` → note the `https://the-launcher-reports.<you>.workers.dev` address
6. GitHub secrets for the app build: `REPORTS_URL` (that address) and `REPORTS_KEY` (the INGEST_KEY)

Analysis (JSON): `https://the-launcher-reports.<you>.workers.dev/export?token=<VIEW_TOKEN>&days=30`
(optional `&kind=crash` or `&kind=summary`). Overview page: `/?token=<VIEW_TOKEN>`.
As text, per TV and day, with every film: `python read-reports.py 7 --films`. Method names are
shortened in released apps; each build's `mapping-<version>.txt.gz` (beside the APK) turns them back.
Keep the ones of test builds in `~/the-launcher-mappings/`; those of releases are fetched by themselves.
Direct SQL: `npx wrangler d1 execute the-launcher-reports --remote --command "SELECT ..."`.
