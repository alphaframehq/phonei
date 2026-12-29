# Phonei AI gateway (private staging)
This service accepts text for three AI roles and a bounded fixed-public-UI localization role. It cannot browse or execute phone commands. No vendor or hosting account is provisioned. The APK uses a configurable HTTPS origin; no API provider keys are shipped.
 
Requires Python 3.10+. Set these secrets through your server's environment or secret manager:
- PHONEI_PROVIDER_BASE — a fixed HTTPS Chat Completions-compatible base URL, including its API version path (e.g. /v1).
- PHONEI_PROVIDER_KEY — the provider's secret.
- PHONEI_MAIN_MODEL — model identifier. Optionally PHONEI_FAST_MODEL and PHONEI_ANALYSIS_MODEL.
- PHONEI_ACCESS_TOKEN — randomly generated staging access token, at least 24 characters. The app's development server dialog expects this access token, not the provider key. Do not publish it.
- PHONEI_DAILY_CALLS — process-local global call cap (default 100).
- PORT — loopback port (default 8080).

Run: `python3 backend/server.py`. Use an HTTPS reverse proxy pointing to 127.0.0.1:8080, with request-body, connection and rate limits. Do not expose the underlying HTTP port. Filter logs on the reverse proxy too. Set the origin and temporary access token under Settings → AI & intelligence.

Run tests: `cd backend && python3 -m unittest -v`.

The gateway rejects unknown fields, sensitive-pattern matches, oversized inputs, duplicate IDs and over-budget requests before inference. Provider redirects are disabled. It sends only one approved prompt and returns text. Tests inject a fake provider; they do not contact a billed provider. Provider selection, retention/terms, actual response validation, latency and price need a credentialed smoke test. The process-local cap and shared staging token are **not a public production auth or billing system**. Before release, deploy durable rate limits and quotas, revocable per-install sessions, report handling, token rotation, audit monitoring and TLS verification. Restrict staging access to trusted testers.

## Language API and UI packs
Conversation requests accept Auto plus English, Hindi, Hinglish, bn, mr, gu, ta, te, kn, ml, pa, ur, or, as, es, fr, de, pt, ar, id, and ja. Auto asks the provider to match the latest prompt's language and script. There is no server-side device control. The client and gateway share the versioned static catalog at assets/ui_catalog.json. Deploy it alongside the backend in the repository tree.

POST /v1/ai/localize uses the same authenticated envelope, but text must be the exact catalog-version:chunk identifier, not an arbitrary prompt. Requests accept only the additional downloadable locale codes. The gateway resolves the fixed public labels, validates translation keys, type, length and control characters, and returns a JSON string map. All chunks count against the existing quota. The app caches only a complete matching pack. No user history, commands or profile is required for UI localization. Translation fidelity and right-to-left layout need live provider and device testing; strings remain untrusted display data.
