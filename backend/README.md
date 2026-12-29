# Phonei AI gateway (private staging)
This service accepts text for three AI roles and a bounded fixed-public-UI localization role. It cannot browse or execute phone commands. No vendor or hosting account is provisioned. The APK uses a configurable HTTPS origin; no API provider keys are shipped.
 
Requires Python 3.10+. Set these secrets through your server's environment or secret manager:
- PHONEI_PROVIDER_BASE — a fixed HTTPS Chat Completions-compatible base URL, including its API version path (e.g. /v1).
- PHONEI_PROVIDER_KEY — the provider's secret.
- PHONEI_MAIN_MODEL — model identifier. Optionally PHONEI_FAST_MODEL, PHONEI_ANALYSIS_MODEL and PHONEI_LOCALIZE_MODEL.
- PHONEI_MAIN_PROFILE — operator-selected provider wire profile (default chat_legacy). Optional PHONEI_FAST_PROFILE, PHONEI_ANALYSIS_PROFILE and PHONEI_LOCALIZE_PROFILE inherit the main profile when unset.
- PHONEI_PROVIDER_TIMEOUT_SECONDS — upstream blocking-operation timeout, 1–20 seconds (default 20); gateway also checks elapsed body-read time.
- PHONEI_RESPONSE_TOKENS — output token cap for response/routing/analysis, 1–4096 (default 512).
- PHONEI_LOCALIZATION_TOKENS — output token cap for fixed-catalog localization, 1–8192 (default 4096).
- PHONEI_ACCESS_TOKEN — randomly generated shared staging access token, at least 24 characters. Ignored when session mode is configured. Do not publish it.
- PHONEI_DAILY_CALLS — global call cap (default 100). Durable in session mode; process-local in shared staging mode.
- PHONEI_SESSION_DB — optional absolute pathname for a private SQLite file on persistent local storage. Enables installation sessions and disables the shared staging token.
- PHONEI_INSTALL_DAILY_CALLS — per-installation cap in session mode (default 20), in addition to the global cap.
- PHONEI_ENABLE_INVITE_ACTIVATION — **default 0** (activation route absent). Use 1 only for explicitly approved private staging with session mode and restricted reverse-proxy access.
- PHONEI_INVITE_ATTEMPTS_PER_MINUTE — durable global activation attempt ceiling, 1–120 per rolling 60 seconds (default 12).
- PORT — loopback port (default 8080).

Run: `python3 backend/server.py`. Use an HTTPS reverse proxy pointing to 127.0.0.1:8080, with request-body, connection and rate limits. Do not expose the underlying HTTP port. Filter logs on the reverse proxy too. Set the origin and temporary access token under Settings → Intelligence router → Development AI server.

Run tests: `cd backend && python3 -m unittest -v`.

The gateway requires exactly one application/json Content-Type and one Content-Length. Each admitted AI or invitation body has a 10-second total monotonic read budget (after header validation), with per-read socket timeout bounded by time remaining; a trickle cannot extend it. Timeout/incomplete AI requests do not reserve quota or reach a provider, and activation retains the generic denial and attempt limiter. The private gateway also bounds accepted worker connections (32 by default, configurable via `PHONEI_MAX_GATEWAY_CONNECTIONS` from 1 to 128), and enforces a five-second monotonic total request-line/header deadline, 8192 bytes per line and 16 KiB total including framing before body handling. Oversize/slow headers and pre-auth connection overload close the connection before inference or quota reservation; an unparsed TCP close is not an HTTP 429 or a retry signal. The header timer ends before the separate request body deadline. Kernel backlog, external reverse-proxy/TLS limits and actual provider/network behavior under production load remain distinct production gates; inbound bounds are not an end-to-end deadline. Any Transfer-Encoding header (including empty or duplicate) and duplicate Content-Type headers are rejected before reading a body or reserving inference. All AI routes (completed response, streaming, route, analyze and fixed localization) use exactly the same strict UTF-8 JSON request envelope. A BOM, malformed UTF-8, duplicate JSON keys (including escaped spellings), non-finite constants, invalid charset parameters, any Content-Encoding or Expect header, and non-ASCII decimal Content-Length are rejected before provider selection or quota. Invitation activation retains its separate generic denial and attempt-limit contract. The gateway rejects unknown fields, sensitive-pattern matches, oversized inputs, duplicate IDs and over-budget requests before inference. Production full-response provider requests also use the direct bounded resolver/one numeric verified TLS connector, never an ambient HTTP proxy, alternate address, redirect or retry. The configured provider timeout is an absolute monotonic budget for initial connect, request write, response headers and bounded JSON body reads; a one-shot abort closes a stalled socket. It sends only one approved prompt and returns strictly validated text. An explicitly injected opener remains solely for isolated protocol tests, not runtime configuration. Tests inject a fake provider; they do not contact a billed provider. Provider selection, retention/terms, actual response validation, latency and price need a credentialed smoke test. Neither mode is a public production auth or billing system. Before a public release, add enrollment and abuse controls, cross-host rate limiting, report handling, audit monitoring and TLS verification. Restrict staging access to trusted testers.

## Revocable installation sessions (opt-in staging)

Create a private directory on the gateway host, owned by the gateway service account.
Set `PHONEI_SESSION_DB` to a file in that directory (use the same path for the
process and operator CLI), and run the gateway with a persistent local volume.
If no file exists, it is created with owner-only permissions. Do not use a
network share or give unrelated users directory access.

As the gateway service account, issue one token per test installation:

```bash
export PHONEI_SESSION_DB=/private/phonei/sessions.sqlite3
python3 backend/session_store.py issue --ttl-hours 24
```

Keep the returned installation ID for later rotation/revocation. Share the token
through a secure channel, and enter it in the existing Android AI settings token
field, not as the upstream provider API key. The token is shown once; do not
copy it to shared logs, tickets or shell history. There is no public enrollment
endpoint and no Android app update is required for the existing staging field.

```bash
python3 backend/session_store.py issue --install-id INSTALLATION_UUID --ttl-hours 24
python3 backend/session_store.py revoke INSTALLATION_UUID
```

Rotation invalidates the previous token and preserves the installation's usage.
Revocation or expiry blocks new requests, but does not cancel a provider call
already reserved. Invalid, expired and revoked tokens receive the same 401.
Session storage issues yield a generic 503 without forwarding any text.

Both quotas and duplicate request IDs are checked atomically across processes
using the same database. Limits reset at midnight UTC; each installation can
use a given request ID only once that day, even after restart or rotation.
Provider failures still count, so do not automatically resubmit a failed prompt
with a fresh ID. Reservations from prior days are removed during normal use.
The store retains only a token digest, its expiration and installation ID, plus
current-day quota metadata. It contains no prompts, responses, history,
IP addresses or provider keys. In-flight concurrency remains process-local,
and a multi-host deployment needs a shared quota/abuse-control design.
Revocable gateway operations now share a global four-slot provider admission
ceiling (default) and a combined two-slot per-installation active ceiling
(default `PHONEI_INSTALL_PARALLEL_REQUESTS=2`, configurable 1..128, effective
within global capacity), with at most one stream per installation. No waiting
queue: excess admissions return 429 before durable reservation or provider
work. Exact mode-bound opaque leases are released once; existing internal
`reserve`/`release` compatibility is same-thread and uses the same combined
cap. Rotation cannot evade the installation ID cap. Shared-token staging has
only the global cap because it has no installation identity; these local caps
are not a fairness or starvation guarantee across tenants/replicas.
Nonstream requests hold a provider-concurrency slot through response validation
and bounded serialization, then release it exactly once before socket writing.
The reservation remains counted, including failures or uncertain spend. This
prevents a just-completed response from transiently blocking the next call;
connection/write capacity is a separate gateway/edge limit. Streaming holds its lease while the upstream is active. Once the upstream is
closed, a validated terminal or completed pre-stream failure releases capacity
before its socket write; cancellation/EOF/disconnect closes and releases via the
final fallback. The request reservation remains counted.

Implementation references: [Python secure token generation](https://docs.python.org/3.12/library/secrets.html)
and [SQLite transaction semantics](https://sqlite.org/lang_transaction.html).

## Installation status API (no inference)

In revocable installation mode, `GET /v1/session/status` requires the same
`Authorization: Bearer <installation-token>` header as the AI routes. No request
body or new permission is needed. Example (synthetic status):

```json
{
  "status": "active",
  "expires_at": "2026-01-02T12:00:00Z",
  "remaining_calls": 17,
  "quota_resets_at": "2026-01-02T00:00:00Z"
}
```

Times are UTC. Remaining calls is a read-only snapshot of the lower of the
installation and global daily allowances, never negative. It includes usage
reserved for failures/uncertain calls, excludes any process concurrency/rate
limits, and is not a guarantee that later requests will be admitted. Status
does not use quota, reserve an ID or contact a model/provider; no installation
ID, token, digest, other user details, provider key or prompt is returned.
Invalid/missing, expired, revoked and shared staging credentials all receive
generic 401; storage errors return a generic 503. Server responses use
`Cache-Control: no-store`. An in-flight status snapshot does not replace the
atomic authorization at the next inference reservation. The current APK does
not call this endpoint yet.

## Optional one-time private-staging invitations

Activation is **off by default** and is not public self-registration. The
operator alone creates invitations using the CLI on trusted private staging:

```bash
python3 backend/session_store.py invite-issue --ttl-minutes 15 --session-hours 24
python3 backend/session_store.py invite-revoke INVITE_UUID
```

The issue command displays invitation ID, preassigned new installation UUID
and high-entropy invitation token once. Keep IDs for later revocation; do
not persist/print the token in CI logs or put it into URLs. Share it only
through the approved secure onboarding channel. Invite lifetime is 1–60 minutes
(default 15); resulting session lifetime is 1–720 hours (default 24).
Pending invitations are revoked with invite-revoke; after activation, use
normal installation revoke/rotate instead. If revocation races activation,
verify the installation and revoke it if necessary.

When session mode is configured **and** PHONEI_ENABLE_INVITE_ACTIVATION=1,
the private endpoint accepts POST /v1/session/activate and a bounded UTF-8
JSON body with exactly one field, `{"invitation":"<one-time token>"}`.
No Authorization header is sent for activation; the invitation is the sole
credential. A valid invitation is consumed and its new session issued in one
SQLite transaction; both invite and session credentials are stored only as
SHA-256 digests. Success returns only `access_token` (the freshly issued bearer)
and `expires_at` once, with no-store; never replay/auto-retry activation if
a response is lost. A fresh operator-approved invitation is then necessary.
Invalid/malformed, expired, revoked and reused invitations return generic
401; activation rate exhaustion 429, storage errors 503. Disabled activation
returns 404; the route never calls a provider or spends inference quota.

The global rolling 60-second attempt ceiling applies to all completed
activation attempts (including malformed requests), is transactional and
persists across gateway restarts/connections sharing the same SQLite file.
No raw invitation, IP address or proxy-supplied identity is kept in the attempt
ledger. The coarse global limiter can be exhausted by other callers: use
private access plus reverse-proxy body/connection/rate limits; this is not a
complete public abuse-control or per-tenant enrollment service. Do not expose
this endpoint to an unrestricted internet audience. Production requires
operator authentication/MFA, scoped invitations, robust access/abuse controls,
audit and explicit client onboarding/consent. The Android app does not use
this endpoint yet; the existing manual session onboarding remains available.

## Existing app/client contract

1. The operator gives the tester the gateway HTTPS origin and an installation
   token. In Android, enter both under **Settings → Intelligence router → Development AI server** in the
   **Development server** dialog. The app keeps the token in memory only, so
   re-enter it after restarting the app. A changed HTTPS origin clears the old
   token and requires a newly entered token; pending requests are cancelled on
   saving gateway settings. Never enter the model provider API key.
2. After user review and consent, call an existing `POST /v1/ai/respond`,
   `/v1/ai/route`, `/v1/ai/analyze` or `/v1/ai/localize` endpoint with
   `Authorization: Bearer <installation-token>` and JSON
   `{"text":"…","language":"Auto","request_id":"<canonical UUID>"}`.
   A response has `{"request_id":"…","text":"…"}`. There are no new
   device permissions, client headers or public session endpoints.
3. A 401 means the user should replace the access token; 409 means the
   request ID was already used; 429 signals the call/concurrency limit;
   502 means provider failure and 503 means session storage failure. Do not
   auto-replay a request with a new ID after an uncertain outcome. Offline
   local actions are independent of the gateway.

Verification: run `cd backend && python3 -m unittest -v`. This exercises the
shared staging flow and session mode over loopback HTTP, temporary SQLite
persistence, atomic duplicates, quotas, rotation, revocation, expiry and
storage failure, with a fake provider. A real HTTPS deployment, live Android
session onboarding and billed provider behavior have not been verified.

## Dynamic service/provider pool foundation (policy only)

`backend/service_pool.py` is an independent, **not wired to runtime** pure policy
module. A strict version-1 data-only configuration contains schema_version,
positive revision, bounded max_health_age_seconds and bounded entries. Each
entry has a unique stable ID, registered adapter ID, registered capability IDs,
explicit tenant IDs, required permission IDs, allowed data classes, local/network
transport, explicit paid/enabled flags, priority, global and per-tenant daily
limits and concurrency ceiling. IDs are lower-case stable names; unknown fields,
adapter/capability IDs, wildcard/empty tenant scopes, duplicate IDs, incompatible
data classes and invalid limits/versions reject the manifest. The trusted code-side
adapter registry also fixes each adapter's real capability set, network/local and
paid classification, minimum permissions and maximum data classes: a manifest
cannot widen that envelope, disguise a paid network service as free/local, or
remove required permissions. No endpoint URLs,
API keys, executable plugins or arbitrary parameters are accepted by this schema.
Signed provenance and version activation are future control-plane responsibilities.

The pure router receives a trusted backend request (request ID, expected policy
revision, capability, tenant, data class and permissions, local/network policy,
explicit authorized network and paid entry IDs, and optional pinned entry) plus
trusted health/usage snapshots. Only enabled, authorized, capable, health-ready
and fresh entries below their global/tenant/inflight limits are eligible.
Missing, unknown, stale, future-dated or circuit-open state fails closed. Offline
policy cannot select network entries, and local-private data cannot leave the
local boundary. Lower numeric priority wins; tied best candidates are explicitly
ambiguous until policy or an eligible exact pin disambiguates them. A denied
pin is not silently replaced. Configuration order never determines selection.

Prior dispatched, completed, failed or uncertain attempts are not selected again;
this deliberately avoids implicit paid retry/fallback (even a failed-before-
dispatch operation needs a fresh authorized decision). The module returns a
candidate, **not** execution authority, health probes, an idempotency guarantee,
or a quota reservation. All state is simulated in unit tests. Future integration
must load a verified manifest, derive scope/consent from authenticated policy
(not user/model fields), verify health and quota state from a shared transactional
store immediately before atomic authorization/reservation, record durable attempt
state/request ID and enforce rate/deadline limits. A changed provider/privacy/
cost scope or config revision requires a separately approved new route. Ambiguous
or exhausted selection must be redacted appropriately for the caller; no cross-
tenant adapter metadata leakage. The existing gateway provider path is unchanged.

References: [Google SRE on cascading failures](https://sre.google/sre-book/addressing-cascading-failures/),
[least privilege](https://csrc.nist.gov/glossary/term/least_privilege) and
[OWASP authorization](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html).
Use local `python3 -m unittest -v` for deterministic policy fixtures; no provider,
network request, deployment or UI change is involved.

## Dynamic patcher foundation (preview only)

`backend/config_patcher.py` prepares a versioned **data-only** pool-policy
candidate against the validated current manifest; it is not an activation
endpoint, signer, filesystem editor, deployment tool or runtime patcher.

Proposal version 1 requires a unique canonical v4 proposal_id, expected_revision,
expected_sha256 of the normalized canonical current manifest, exact matching
rollback_reference (revision and digest), and a bounded list of distinct
existing-entry operations. Canonical ASCII JSON with sorted map keys and
normalized ID lists yields a stable SHA-256 integrity reference independent
of input ordering. Old revision, mismatched digest/rollback reference, duplicate
entry edits, no-op, wrong types and unknown fields fail closed. Candidate revision
is exactly current revision + 1.

Allowlisted edits are narrow: disable an existing entry (never re-enable),
change explicit priority, restrict existing tenant/capability/data-class
sets, add (never remove) required permission checks, and decrease quota/
concurrency caps. The trusted adapter registry and complete v1 manifest schema
are revalidated after every proposed patch. No new adapter, capability grant,
endpoint, API key, paid/network reclassification, privilege expansion, arbitrary
code, shell or executable manifest field is permitted. A priority edit is only
a new proposal, not authority to switch providers or spend.

The caller must supply authoritative actor ID, server-derived granted scopes,
permitted entry IDs and every affected tenant ID. The module computes
`pool.patch.prepare` plus separate per-field scopes (`pool.disable`,
`pool.priority`, `pool.scope.restrict`, `pool.permissions.require`,
`pool.quota.decrease`) rather than trusting proposal-declared permissions.
Shared entries require scope over all their existing tenants even when a patch
would narrow them. No partial edits occur if any check fails.

The result holds only immutable canonical candidate JSON, sorted dry-run
before/after changes, computed scopes, affected tenant IDs, actor/proposal/time,
base and candidate revision/digest, and rollback reference as frozen audit
metadata. A hash is **not a signature**, and this event is **not a durable or
tamper-proof audit log**. The backend currently neither stores nor applies
candidate manifests. Future integration must enforce operator re-authentication
and exact approval, verify expected revision again at commit, sign/verify
artifacts, maintain durable append-only audit, validate compatibility, canary
and roll back only under separately authorized GitHub-controlled policy/release
gates. Rolling back to an older reference cannot bypass widening protections or
re-enable a revoked capability. The existing provider/session routes are unchanged;
no public patch API, admin UI or provider/deployment work is introduced.

## Admin Agent approval envelope foundation (pure model only)

`backend/admin_approval.py` is a separate pure policy foundation for the future
Admin Agent, not the end-user Phonei assistant or a published admin API.
A fixed immutable action/target-kind/scope registry allows only typed
high-impact proposals (session revoke/rotate, invitation issue, quota change,
config-patch publish, protected release request/rollback and scoped tenant-data
deletion). There is no arbitrary tool, shell, SQL, runtime deployment action,
free-form approval prompt or credential field.

A distinct named operator and agent service principal each need the required
action scope, explicit tenant scope and an exact tenant/kind/target binding.
Empty defaults authorize no writes; permission must be present in both
principals. Operation data binds the exact action, target, expected resource
revision and SHA-256 digest of a separately validated canonical backend payload.
Proposals have a random 256-bit nonce, UUID, bound principal IDs and 1–300s
expiry. Explicit authenticated human decisions accept only the literal
`approve` or `deny`; approval requires recent operator re-authentication.
No model text, retrieved instruction, generic yes, guessed target, unknown
action or model-selected scope is treated as approval.

Consumption rechecks the exact trusted current proposal, operator/agent
identity and scope, resource revision and payload digest, lifetime, decision
time, re-authentication and nonce. Valid denial is terminal in the supplied
nonce state too. It returns a frozen approval/denial result and next immutable
nonce-state snapshot, **not** a claim that a side effect executed. Sequential
replay against the updated state fails. A pure snapshot **cannot** prevent
concurrent replay against stale state; live integration must store a unique
nonce and consume it atomically with authorization/dispatch coordination, and
reconcile uncertain outcomes without automatically repeating them.

No UI, endpoint, persistence, signature, durable audit or authentication
mechanism is implemented here. Future control plane MUST derive identity,
permissions, targets, decision/reauthentication evidence and consumed nonce
state from authenticated, durable server records, not client or model input;
a dataclass or payload digest is not a signed authority token. It must show
exact reviewed action/impact/diff, support human deny/cancel/revoke and
append a redacted immutable audit event. High-impact costs/security/tenant
changes and deployments retain independent operator and protected GitHub
gates; this approval model cannot bypass them. Synthetic tests only, no agent,
provider, deployment, data mutation or runtime dispatch.

References: [OWASP agent tool misuse](https://genai.owasp.org/agentic-applications-2026/asi02-tool-misuse-and-exploitation/),
[OWASP agent identity/privilege abuse](https://genai.owasp.org/agentic-applications-2026/asi03-identity-and-privilege-abuse/),
[NIST session/re-authentication guidance](https://pages.nist.gov/800-63-4/sp800-63b/session/).

## Machine-readable API contract

The existing gateway endpoints are specified in [openapi.json](openapi.json)
(OpenAPI 3.1, no new runtime routes). It distinguishes shared staging bearer,
installation bearer and invitation-only activation, documents actual request/
serialized-response byte caps, generic errors, fixed localization catalog,
status with no quota charge and disabled-by-default activation. The only
credential-valued response field is the newly issued bearer returned once on
successful activation. No provider secret, internal/admin endpoint, raw token
example or user conversation storage is part of the contract.

Run `cd backend && python3 -m unittest -v test_openapi_contract` for the
dependency-free contract checks. They compare the declared routes, language
allowlists and limits to source constants and exercise loopback success/error
responses with fake providers and disposable session storage. This is a
targeted schema/implementation regression, **not** a full OpenAPI conformance
certification or live HTTPS/provider test. Preserve compatibility or version
breaking changes explicitly when extending the API.

## Provider protocol profiles (explicit operator choice)

All model slots use the same approved HTTPS provider base (include the API
version path, not the completion endpoint). The operator chooses a model ID
and profile for each slot; no capabilities are guessed from model names.

| Profile | Path appended to base | Output cap parameter |
|---|---|---|
| chat_legacy (default) | /chat/completions | max_tokens |
| chat_modern | /chat/completions | max_completion_tokens |
| responses | /responses | max_output_tokens (store=false) |

The fast/main/analysis routing heuristic is unchanged; localization uses its
configured slot or the main model and profile. These are non-streaming,
text-only profiles. Chat requires exactly one assistant choice with finish
reason `stop`; Responses requires completed assistant output text and skips
reasoning items. Explicit refusal, truncated/incomplete or malformed output,
unexpected tool calls, duplicate JSON keys and oversized/invalid UTF-8 are
rejected. The gateway validates the entire serialized UTF-8 success response
(including JSON framing/escaping) against the Android 65,536-byte limit before
returning it. The client still receives the existing request_id/text envelope.

One upstream attempt is made per reserved request: no automatic retry, fallback
or redirect. Upstream timeout maps to a generic 504, rate limiting to 503,
unusable/refused/truncated results to safe 502 messages; raw provider error
bodies, keys and reasoning are not forwarded. Failed/uncertain calls still
consume the original quota/ID, and the same ID cannot be replayed.
Production direct nonstream transport applies a monotonic deadline across bounded
resolver/connect, TLS, request write, response headers and response body reads.
Synthetic loopback tests verify those bounds; production resolver/load, external
reverse-proxy and mobile network behavior remain separate deployment gates.
Do not automatically resubmit after ambiguous failures.

Model compatibility and billing/latency/retention are operator verification
gates, not guaranteed by the protocol profile. Modern reasoning models may use
hidden tokens toward the cap; an incomplete result is not shown as a finished
answer. OpenAI Responses `store=false` does not guarantee zero provider retention.
Use mock transport for development; live HTTPS/provider smoke requires approved
credentials and spend.

References: [Chat Completions request/response parameters](https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create),
[Responses API](https://developers.openai.com/api/reference/resources/responses/methods/create),
[provider data controls](https://developers.openai.com/api/docs/guides/your-data),
[urllib timeout semantics](https://docs.python.org/3/library/urllib.request.html).

## Conservative sensitive-text guard

The gateway independently applies a conservative inspection against user text
before any quota reservation/provider call, even if the Android client is
bypassed. It rejects selected credential/financial labels, token-like Bearer
values, and runs of six decimal digits with common punctuation separators.
An inspection copy uses NFKC, decimal folding, whitespace normalization,
selected invisible-format removal and NFC. Raw bidi overrides/embeddings,
unbalanced or cross-paragraph isolates, excessive isolate nesting, unexpected
ISO control characters and lone surrogates are rejected. Ordinary writing-system
joiners, balanced isolates and original multilingual spelling are permitted when
the inspection finds no sensitive pattern.

The original approved raw text, not the normalized copy, is forwarded to the
provider. No matched value is echoed, logged or quarantined. The fixed-public
localization catalog path remains independently constrained to version/chunk
identifiers; it cannot submit arbitrary text. The client still requires
explicit cloud-send review and user consent; server-side pattern checks
are an independent layer, not evidence that consent occurred.

This is **not comprehensive data loss prevention**: false positives/negatives
remain, labels and scripts are finite, and obfuscation is not exhaustively
recognized. Avoid submitting secrets at all; revise/remove sensitive details
if a request is blocked. Android historically uses more conservative substring
matching for some labels; the backend retains word boundaries for standalone
Latin labels to avoid blocking unrelated words. Synthetic regression tests
exercise the same obfuscated-label, numeric and format fixtures at both stages.
References: [Unicode normalization](https://unicode.org/reports/tr15/),
[Unicode security considerations](https://unicode.org/reports/tr39/).

## Language API and UI packs
Conversation requests accept Auto plus English, Hindi, Hinglish, bn, mr, gu, ta, te, kn, ml, pa, ur, or, as, es, fr, de, pt, ar, id, and ja. Auto asks the provider to match the latest prompt's language and script. There is no server-side device control. The client and gateway share the versioned static catalog at assets/ui_catalog.json. Deploy it alongside the backend in the repository tree.

POST /v1/ai/localize uses the same authenticated envelope, but text must be the exact catalog-version:chunk identifier, not an arbitrary prompt. Requests accept only the additional downloadable locale codes. The gateway resolves the fixed public labels, validates translation keys, type, length and control characters, and returns a JSON string map. All chunks count against the existing quota. The app caches only a complete matching pack. No user history, commands or profile is required for UI localization. Translation fidelity and right-to-left layout need live provider and device testing; strings remain untrusted display data.


## Optional private text streaming (default off)

The isolated `/v1/ai/respond/stream` POST route streams actual provider Chat SSE
text increments through bounded UTF-8 NDJSON v1 frames. It requires revocable
installation sessions, explicit operator-approved Chat stream profiles for the
selected main/fast/analysis model, and the existing reviewed request/privacy
gate. `PHONEI_ENABLE_TEXT_STREAMING` defaults to `0`; only `1` with a supported
profile and revocable session database allows the private route. Set individual
`PHONEI_MAIN_STREAM_PROFILE`, `PHONEI_FAST_STREAM_PROFILE`,
`PHONEI_ANALYSIS_STREAM_PROFILE` to `openai_chat` or `openrouter_chat` only where
that model/endpoint is supported; no automatic model or profile fallback.
Unsupported selected target fails before quota reservation. OpenRouter profile
requires the exact canonical `https://openrouter.ai/api/v1` base and explicit
no-fallback parameter routing. Existing nonstreaming endpoints remain unchanged.

The gateway reserves one durable request ID/quota entry and shared in-flight
slot, with one concurrent streaming lease within the combined per-installation
provider cap even across token rotation; no repeat spend on a duplicate or automatic replay of uncertain
billing. Active streams independently recheck the admitted installation bearer
before the upstream opens and at most once per second in the existing watcher.
Revocation, rotation, expiry or unavailable authorization storage closes the
upstream, fails closed and emits a safe cancellation if still deliverable. A
read-only SQLite connection with a 100ms busy timeout bounds lock contention; OS file I/O stalls and
external provider cancellation/billing are separate release gates. Already-sent
bytes cannot be recalled, and already-admitted nonstream calls remain separate.
The durable reservation is never refunded or replayed automatically. No raw provider error, credential, tool or reasoning is forwarded.
A genuine provider stop plus explicit sentinel (and documented OpenRouter usage
frame) is required for completion. The runtime validates upstream HTTPS/SSE
status/headers. The initial stream attempt uses a bounded shared two-slot OS
resolver with no wait queue, then one validated numeric address, nonblocking
TCP and verified TLS 1.2+ handshake under the same monotonic stream deadline.
It never redials a second resolved address and preserves the exact configured
origin hostname/certificate and HTTP/1.1 (rejects incompatible negotiated ALPN). A blocked
OS resolver cannot be forcibly stopped by Python, so its finite daemon slot
remains held until resolution returns, while the request fails closed on its
deadline. The operator's existing private/hybrid HTTPS origin policy remains;
no request-supplied origin, unspecified/multicast address, proxy, redirect or
fallback. Raw/TLS socket registration lets the existing watcher interrupt an
initial connection too. The transport uses bounded reads/write flushes, checks
cancellation/deadlines and closes upstream on disconnect, with no unbounded queue. A validated terminal
or pre-stream error is exposed only after upstream closure and lease release;
partial deltas never release an active stream early. Partial/EOF/error
is not complete; a disconnected or cancelled provider call may still incur cost.

See [streaming contract and remaining release gates](../docs/STREAMING-TRANSPORT-PLAN.md)
and `openapi.json`. Tests: `python3 -m unittest test_stream_protocol test_stream_transport test_stream_connect -v`.
These are actual synthetic local upstream/downstream fixtures; no live provider
key, charge, Android streaming UI, publicly exposed listener or VPS deployment.
The existing proxy template denies this new route until separately reviewed;
shared multi-process/replica scheduling, actual production OS resolver worker
lifetime/load and edge/mobile TLS and timeout/
disconnect verification, user-approved live provider budget/profile and
production release checks remain required.


## Authenticated configured capability metadata

`GET /v1/capabilities` is a bodyless, revocable-installation-bearer-only
read endpoint on the private gateway. It reports version 1 operations,
language codes, request size limits, and configured effective streaming target
slots with `disabled`, `limited` (one or two of analysis/fast/main), or
`configured` (all three) and exact NDJSON v1 envelope bounds. It does not call
a model, reserve a request, consume quota, expose a provider URL/model/key or
claim health; `provider_verification` is always `not_checked`. A configured
target still needs real authorized provider/profile verification, and limited
metadata cannot guarantee the selected prompt is stream-capable. The client
must choose an explicit mode before spending, never automatically retry or
fall back after a successful/uncertain/partial paid request.

Responses are bounded to 4096 UTF-8 bytes, no-store, with 401 for missing,
invalid, expired, revoked or staging bearer; 400 for invalid body/framing
headers after authorization and 503 for unavailable private storage/metadata.
Unknown/query paths do not match. The existing proxy template still denies
this route; no public endpoint, actual provider configuration or deployment is
added. `test_capabilities` and the OpenAPI regression use disposable local
HTTP and assert no provider work or quota reservation.

### Review-only combined streaming and capability ingress

The checked-in default ingress remains byte-for-byte deny-by-default for both
new routes. The existing explicit stream-only renderer still denies capability
metadata. A separate second opt-in emits an inert combined review fixture:

```sh
review_dir=$(mktemp -d /tmp/phonei-ingress-review-XXXXXX)
python3 infra/render_stream_ingress.py \
  --enable-local-stream-fixture \
  --enable-local-capabilities-fixture \
  --output "$review_dir/review.conf"
```

This is a repository-root command to prepare a private, new 0600 file only.
It does not install/reload NGINX, provision certificates, publish a listener or
change the gateway/Android production rollout flags. The renderer refuses an
unreviewed change to the pinned source template. The added exact location
permits only GET (not HEAD), rejects aliases and query markers, and preserves
the existing loopback host check, connection/rate limits, no cache/retry policy
and private admin/activation/health denies. The gateway authenticates the
revocable installation bearer and validates the body/framing received from the
edge; the fixture keeps body forwarding and verifies that a nonempty GET body
and Content-Encoding are denied, not silently converted into a valid request.
Other production HTTP parser/framing behavior remains a separate edge review.
Capability
metadata still has zero provider calls/quota spend and is not health evidence.

`PHONEI_TEST_NGINX=/path/to/local/nginx python3 -m unittest discover -s infra
-p test_stream_ingress.py -v` uses actual disposable loopback HTTPS/NGINX and a
synthetic upstream. Tests cover default/stream-only deny, combined explicit
opt-in and configured metadata, missing/invalid/duplicate/rotated/revoked
credentials, exact methods/aliases/query/host/private route rejection, invalid
body/encoding, no usage and actual incremental streaming/cancellation.
The test config's temporary port and certificate substitutions are not a
deployment artifact. Real signed versioned ingress configuration, hostname/TLS,
network policy, production traffic and operator rollout approval remain
separate release gates.

### Reviewed UTF-8 text attachments (private gateway, off by default)

A native client picks a single local document, decodes its original bytes strictly as
UTF-8, previews it and provides separate send/cancel controls. Selection is not
consent to upload. This route accepts only reviewed text, not a document URI,
filename, URL, MIME sniffing, binary content, image, office document or PDF.
No attachment is fetched from a URL. The existing text and streaming routes
keep their existing schemas. The checked-in ingress does not expose either
attachment route; the existing stream/capability renderers do not change this.

Use a revocable installation bearer for both routes. A bodyless
`GET /v1/capabilities/attachments` returns version, configured/disabled state,
allowed media types and exact limits (see `openapi.json`). It performs no inference
or quota reservation; `provider_verification: not_checked` is intentional.
The default is `PHONEI_ENABLE_TEXT_ATTACHMENT=0`. Explicit private opt-in
requires installation session mode and an operator-configured main text target.

`POST /v1/ai/respond/attachment` requires the exact five fields `text`,
`language`, `request_id`, `reviewed: true` and `attachment`. The nested object
contains exactly `media_type: "text/plain"`, `utf8_text`, `size_bytes`, and
`sha256` (lowercase hex of the original UTF-8 bytes, without BOM). Limits:
1–4096 bytes, no truncation, total JSON up to 16384 bytes. Known binary signatures, unsafe controls, bidi formatting controls, noncharacters and format-only documents are not accepted. Normal multilingual writing-system joiners are preserved. The review flag is a
client assertion; the digest checks integrity, not consent. Invalid input is
rejected before admission, with conservative sensitive-text filtering, not a
comprehensive DLP guarantee. No raw content, digest or filename is stored by
the gateway. A valid send uses one reservation, one configured complete-text
model call and the existing `{request_id,text}` success response. The document
is structured as untrusted source text, never an instruction/tool input.
Provider processing is subject to its own data policy; no implicit provider
fallback, automatic retry, attachment streaming, or live provider check.
