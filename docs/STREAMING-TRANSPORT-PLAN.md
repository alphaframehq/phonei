# Phonei true streaming transport contract and release gates

## Status and scope

The Android `CloudClient` and development direct-provider tester still need
verified streaming integration. Existing nonstreaming gateway routes remain
unchanged. The first slice added the pure incremental pull-based adapter in
`backend/stream_protocol.py`; the next slice connects it to a **default-off
private gateway route and real HTTPS upstream transport** in
`backend/server.py` and `backend/stream_transport.py`. Actual synthetic TLS
loopback tests prove genuine deltas arrive before provider completion and
cancel/disconnect closes the upstream. No public route, Android integration,
live provider credentials or production deployment is claimed.
Splitting a complete buffered answer or replaying text with a timer is not true
streaming and must not be reported as such.

## API-first private gateway route (opt-in, default disabled)

- Separate opt-in `POST /v1/ai/respond/stream`, initially text conversation only.
  Keep existing `/v1/ai/respond`, `route`, `analyze`, and `localize` contracts
  unchanged. Never stream a partially validated device action, permission,
  localization JSON, structured tool proposal or executable command.
- Reuse the exact existing request JSON (`text`, `language`, canonical
  `request_id` UUID), explicit reviewed user/cloud privacy consent on the
  client, origin-bound installation bearer and independent server-side
  privacy validation. The current consent UX is not a cryptographic proof of
  consent; future explicit service grants/capability policy bind tenant,
  installation and allowed operation. Reject invalid auth, entitlement,
  sensitive content, excessive body, duplicate or exhausted request before
  opening the provider. Do not stream credentials or chat logs.
- Use the same durable quota/dedupe across streaming and non-streaming routes.
  Reserve once after valid request and admitted capacity, before the one
  upstream attempt. Count a failed/uncertain or cancelled provider call as
  reserved; cancellation is not a refund guarantee. No automatic retry,
  fallback, hedge, reconnection, resume or second call on an uncertain
  result. Release the concurrency lease exactly once after upstream closure,
  before a validated terminal or completed pre-stream error socket write;
  cancellation, EOF and setup failures use the final cleanup fallback. The current `SessionStore` uses transactional SQLite dedupe/quota, a shared
  process-local global semaphore, default combined two-active-request cap per
  durable installation, and at most one stream within that cap. Exact opaque
  mode-bound leases preserve the global four-slot default, no waiting queue or
  quota reservation on rejected admission. It is not an implementation of the
  distributed scheduler below.
- Before committing stream headers, map authorization, validation,
  capacity, provider pre-stream HTTP/connection and invalid content-type
  failures to bounded safe HTTP JSON errors. Return `200` and
  `Content-Type: application/x-ndjson; charset=utf-8`, `Cache-Control:
  no-store` only after a genuine upstream SSE response is accepted. No
  compression, proxy response buffering, redirect or raw upstream error
  forwarding. Use manual pull-based parsing (not automatic SSE EventSource
  reconnect) with authenticated POST; if external edge uses HTTP/2, preserve
  real frame flush/order and cancellation. Existing deployment templates
  do not expose this route.

### Version 1 downstream wire format

A UTF-8 JSON object on each LF-terminated line, with **exact** fields by type.
Every record has `v:1`, `request_id` equal to the reviewed request UUID,
`seq` contiguous starting at 0, and `type`. Example synthetic frames:

```json
{"v":1,"request_id":"12345678-1234-4321-8123-123456789abc","seq":0,"type":"start"}
{"v":1,"request_id":"12345678-1234-4321-8123-123456789abc","seq":1,"type":"delta","text":"नमस्ते"}
{"v":1,"request_id":"12345678-1234-4321-8123-123456789abc","seq":2,"type":"delta","text":" दुनिया"}
{"v":1,"request_id":"12345678-1234-4321-8123-123456789abc","seq":3,"type":"done"}
```

`start` and `done` contain no other fields; `delta` has only additional
`text` (actual received text, never a command); `error` has only additional
`code`, one of `cancelled`, `timeout`, `incomplete`, `refusal`, `invalid`,
`unavailable`, `rate_limit`, `limit`. For example, an upstream midstream
error after seq 2 produces seq 3 with `type:error,code:unavailable`, not
`done`. No provider error message, raw metadata, credential, reasoning,
usage, model ID or diagnostic body is forwarded.

Exactly one terminal `done` or `error` for a started stream if the channel
can still deliver it, and no frames after terminal. EOF, connection loss,
missing terminal, gap, duplicate, wrong request or malformed frame is
incomplete, not success; a downstream-disconnect terminal may not be
deliverable. Only provider-profile-confirmed completion generates `done`.
Keep partial text visibly provisional and never mark it successful on HTTP
200 alone. Validate strict UTF-8, JSON, schema, request and seq on both
ends; do not execute or interpret provider text as instructions. The private gateway emits the server side. Client HTTPS consumption/queue
and terminal enforcement remain required integration tasks.

The local Activity conversation ticket adds a local generation/origin/session
binding to the request UUID. Drop stale callbacks, close the old
transport and flush stale output on replacement, timeout, logout, origin
change, cancel or lifecycle exit. The cooperative Java chunk queue may consume
`start` as local state and map each delta/terminal seq to output producer
ordinal `seq-1` (first output ordinal 0); the generation is local, not
provider-controlled. A bounded drain coalesces UI updates on the owner thread;
do not post a task per byte/token, retain a stream beyond cancellation, or
drop accepted text to make the queue appear healthy.

### Bounds and backpressure

The pure adapter enforces the following upper bounds, including escaped JSON
wire bytes rather than only codepoint counts:

| Boundary | Maximum |
| --- | --- |
| One source read | 8192 bytes, nonempty |
| SSE event framing buffer | 32 KiB (conservative CRLF accounting) |
| Total upstream wire | 512 KiB |
| Upstream data events | 2048 |
| One output text delta | 1024 UTF-8 bytes, split only from a genuinely received delta |
| Total output text | 12,000 Unicode codepoints / 48,000 UTF-8 bytes; same character ceiling as existing respond |
| One NDJSON frame | 8192 serialized UTF-8 bytes including LF |
| Total downstream | 1024 frames and 256 KiB wire; one terminal reserved |
| Time | 60 seconds total default, 15 seconds byte idle, 25 seconds meaningful-text idle/first text; operator may tighten, total <=60 |

Strict UTF-8 and bounded provider JSON/SSE parsing rejects malformed input;
CR/LF/CRLF, comments and multiline SSE data are handled. A comment/heartbeat
may reset byte idle only, never the meaningful-text or absolute deadline.
No downstream heartbeat type is defined in v1; the future edge/client read
timeout must accommodate the bounded first-text interval, or a separately
versioned heartbeat contract (no ambiguous seq) must be agreed first.

The private gateway uses bounded partial reads and a single pull producer
per stream: read at most the next provider event, generate its
frame(s), await bounded downstream write/flush or available queue capacity,
then continue. No unbounded background buffer or per-event thread. Start
with no waiting upstream queue when capacity is exhausted. For a future local
producer/consumer boundary, cap pending items (e.g. 8) and pending bytes
(e.g. 32 KiB), stop pulling at the high watermark, resume below low
watermark, close both sides on a bounded backpressure deadline. Slow
consumers may receive a safe error or EOF, never silently lose deltas.
The runtime sets bounded connect/read/write timeouts, a bounded one-per-admitted-
stream disconnect/deadline watcher interrupts established upstream TLS sockets,
and closes/releases on cancellation, failure or completion. The admitted
installation credential is rechecked before opening the upstream and at most
once per second in that existing bounded watcher, using a read-only SQLite
connection and 100ms busy timeout, with no quota reservation. Revocation, rotation, expiry or storage
failure fails closed and aborts active upstream; the connected client can
receive a safe cancelled terminal, or incomplete EOF if an already-framed
record races cancellation. Bytes already delivered cannot be retroactively
recalled, and filesystem I/O/provider billing guarantees remain separate. A validated terminal
or safe pre-stream failure is sent after the upstream has been closed and its
lease released; the active stream holds capacity while producing deltas. A stalled downstream
write has a bounded deadline and may terminate without a deliverable final frame.
The streaming transport now bounds the request's initial DNS/connect/TLS under
this same monotonic deadline. A fixed two-slot daemon OS resolver admits no
waiting queue: an abandoned libc lookup can still occupy a finite slot until
it returns, but the calling stream stops on its deadline/cancellation. Only the
first validated numeric endpoint for the trusted fixed origin is attempted;
nonblocking TCP and verified TLS 1.2+ handshake preserve hostname/SNI and
HTTP/1.1, with raw/TLS socket registration before blocking provider work.
Unspecified/multicast or mismatched numeric literal/port results fail closed;
existing operator-authorized private hybrid destinations remain supported.
No alternate address, provider or paid retry. The nonstream JSON provider also
uses the bounded initial connector and a separately configured absolute
provider I/O timer with remaining socket reads/writes, without ambient proxy
or automatic retry. Already-admitted nonstream requests still are not recalled
by a later auth change. Actual production resolver/load policy and external edge propagation remain gates;
no claim of instant provider cancellation or refund. Some providers bill after abort.

### Global resource scheduling (future integration, not per-user isolated compute)

Use the same global API/service/provider pools for all authorized work:
gateway streaming, non-streaming text, planned voice and other bounded
capabilities. Admission must first validate the tenant/install/capability
grant, per-tenant and global daily quota, duplicate request identity and
configured provider health/capability/cost permissions. Then atomically
reserve bounded shared per-service/provider/concurrency slots and aggregate
queued bytes/event budgets. One noisy tenant must not monopolize the
shared pool. Start with a bounded no-wait overload response (429 and
Retry-After only when known); later use capped weighted fair tenant queues
with per-tenant ceilings, deadline expiry before upstream spend and
cancellation removal, retaining no raw prompt/voice contents in the
global coordination record. Never bind scheduling metadata or results
across tenants/requests or reuse another tenant's credential. Queue and
lease state use scoped opaque tenant/request IDs, sizes, time, capability
and safe state only. Explicit user retry after review is a separate
request, not automatic replay of a possibly billed call.

For single-VPS process deployment, enforce actual global queue/inflight
limits across services so voice/streaming cannot starve admin, auth or
ordinary requests. The present SQLite/session-store global semaphore and combined per-installation
cap (default two, at most one stream) protect one gateway process; admitted
nonstream work shares the same global slots. Rejected capacity admissions do not
consume durable quota; one noisy installation cannot fill the default four slots
alone. These are local caps, not distributed scheduling or guaranteed tenant fairness. The
pure service pool policy is not a running scheduler. For replicas, use shared transactional lease/quota/dedupe and
pool-health state, tenant isolation, bounded lease/fencing/expiry and
idempotent release/reconciliation; a lease expiry or node crash is not
proof a provider stopped, and must not trigger a paid replay. Keep each
live stream affinity to its admitted request and never migrate it via
blind reconnection. Require actual multi-process/replica overload,
no-starvation, tenant isolation, cancellation, crash and failover tests
before calling scale-out production-ready. Measure aggregate harmless
queue/latency/error counts, not prompts, transcript/audio, token values
or raw provider errors.

## Provider-specific protocol profiles

Select a reviewed stream capability/profile on an authorized operator
target, never infer or probe at the cost of a request. The implemented explicit profiles are `openai_chat` and `openrouter_chat` only.
The default-off private route requires installation sessions and at least one
explicit configured Chat target. Set `PHONEI_ENABLE_TEXT_STREAMING=1` only in
a separately authorized private test environment; `PHONEI_MAIN_STREAM_PROFILE`,
`PHONEI_FAST_STREAM_PROFILE`, and `PHONEI_ANALYSIS_STREAM_PROFILE` explicitly
select eligible slots, each `openai_chat` or `openrouter_chat`. No profile
inheritance or automatic model reroute. Missing selected slot returns 422 before
quota/provider work. Only the canonical OpenRouter base `https://openrouter.ai/api/v1`
can use its profile, with fallback disabled and required parameters; unrelated
compatible providers are not proven merely by configuring them. The actual
upstream uses verified HTTPS, a single bounded numeric connection attempt,
explicit no redirects/automatic fallback, identity encoding and SSE
Content-Type/framing validation before downstream HTTP 200:

- OpenAI Chat: explicit `stream:true`, one choice, approved existing
  legacy/modern token cap profile. SSE data-only text from assistant
  `choices[0].delta.content`; require consistent bounded generation ID,
  expected object, index 0 and a documented finish reason. Success
  requires `stop`, nonempty meaningful text and explicit `[DONE]`.
  Optional final usage record has empty choices and is not text. Missing
  sentinel, length/filter/refusal/tool/unknown finish, wrong shape,
  unexpected choice, errors or malformed data are incomplete/error.
- OpenRouter Chat: explicit stream request with approved no fallback
  routing and required parameter/cost constraints. Ignore bounded SSE
  comments. Midstream error (even HTTP 200) fails safely. Its documented
  final usage record repeats the content-free stop choice immediately
  before `[DONE]`; accept that as accounting, not a second answer. Require
  that documented usage record, stop and sentinel before success.
  Provider cancellation support varies; no billing claim.
- OpenAI Responses and OpenRouter Responses are **not implemented** by
  this adapter. Future separate state machine verifies typed SSE lifecycle
  (stable response/item/content identity and sequence), emits only
  `response.output_text.delta`, excludes internal reasoning/tools/audio,
  checks completed assistant final content and `response.completed`;
  failed/incomplete/refusal or EOF does not complete. No inferred
  `[DONE]` or generic Chat parsing.
- Gemini native is **not implemented** by this adapter. Future explicit
  `streamGenerateContent?alt=sse` with its own API-key auth and target
  contract, candidate text-only deltas, one supported index, prompt and
  candidate safety/blocked checks, documented `STOP` and completed SSE
  framing. No thinking parts, tool calls, audio, automatic CONTINUATION
  or treating `MAX_TOKENS`/unknown status as success. Gemini Live or
  Interactions streaming are separate wire protocols, not Chat SSE.
- An arbitrary compatible, unsupported or non-streaming provider remains
  explicitly non-stream-capable until a reviewed profile/test verifies
  it. Offer the existing whole-response route as a user-selected mode
  **before** spending on a streaming request, never after partial output
  or failure automatically. No real provider connection/billing/API-key
  verification occurred in either slice.

## Voice input/output stages

Local Android on-device recognizer partial callbacks are replaceable
preview revisions, not final transcript fragments to blindly append.
They can be absent or revised; use final reviewed text once under current
permission/consent, or a local grammar for approved offline commands.
Show microphone state, permit interruption, never execute a partial
recognized command or send raw audio by default. If a capability requires
real streamed raw speech input/output, use a separate explicit
user-approved audio/duplex adapter with authenticated scoped session,
ordered bounded sample/chunk sizes, format/rate negotiation, local
ephemeral buffering, silence/commit/cancel, privacy retention controls,
and provider-specific audio billing/interrupt semantics. Do not call
preview text updates raw audio streaming.

Text response output can feed a bounded language-aware segmentation and
local TTS queue separately from text presentation. Preserve grapheme
boundaries across real deltas, speak complete safe sentence chunks only
when the user requests playback and policy permits provisional speech;
high-risk/command/uncertain content waits for verified complete review.
Use bounded utterance count and bytes, one owner generation and
utterance IDs, callbacks `onDone/onError/onStop` to drain, stop/flush
on interruption, never auto-execute model text or auto-download/cloud
voice fallback. If TTS cannot keep up, backpressure safely or stop
voice output while retaining bounded text, never queue unlimited speech.
Incomplete/refused/error/cancelled output is not automatically spoken
as a completed answer. These are client integration requirements, not
implemented by the Python framing module.

## Tests and remaining release gates

Run `cd backend && python3 -m unittest -v test_stream_protocol`. The
13 synthetic tests cover actual incremental first delta before another
source pull or terminal, strict IDs/seq/exact terminal wire fields,
fragmented multilingual UTF-8 and SSE separators, OpenAI and OpenRouter
accounting and errors, refusal/truncation/unknown/tool/audio/malformed
failure, bound enforcement reserving terminal, source closure before
terminal and on downstream close, cancellation before and during stream,
safe fixed error codes, and meaningful-idle/absolute timing under a fake
clock. No external network/provider request or real user data.
`test_stream_connect` separately proves synthetic blocked DNS deadline and finite
resolver saturation/recovery, no alternate address or numeric substitution,
actual raw TCP/TLS handshake stall/cancel, certificate hostname verification,
negotiated ALPN rejection, and revocation while the DNS lookup is abandoned.
Actual gateway streaming and ingress fixtures use the bounded connection with
only disposable trusted synthetic CA context injection. `test_provider_transport`
verifies real synthetic direct JSON TLS Chat legacy/modern and Responses profiles,
no ambient proxy/redirect/retry, absolute header/body trickle timeouts, framing
and envelope bounds, DNS saturation and certificate hostname verification.

The actual private route is additionally covered by `python3 -m unittest -v
test_stream_transport`: disposable upstream TLS and gateway HTTP sockets and
SQLite. Tests cover a true first delta before the upstream terminal, client
disconnect while upstream waits before headers and after a delta, bounded idle
and slow downstream behavior, shared quota/dedupe, combined per-installation
active caps with opaque mode-bound leases (rotation/revocation), active stream revocation, rotation,
expiry, SQLite exclusive-lock failure, bounded recheck cadence and cross-installation
isolation, strict auth/privacy/default-off/
unsupported profile/header/error handling, no provider retry, and unchanged
nonstream route. The default proxy template still denies both the streaming
and capability paths; no host or real provider has been touched. The
review-only stream renderer accepts a separate explicit capability opt-in for
exact GET /v1/capabilities, not HEAD/aliases/query, using the unchanged gateway
bearer validation and existing edge limits. Actual temporary loopback TLS/NGINX
tests prove zero provider work/quota for metadata, default and stream-only deny,
combined metadata plus actual incremental streaming, and private route
isolation. This inert output is not an approved deployment configuration or
production rollout. See [backend ingress fixture instructions](../backend/README.md#review-only-combined-streaming-and-capability-ingress).
Active stream rechecks close an upstream
after detected rotation/revocation/expiry or authorization storage failure;
new access is denied and the durable reservation remains counted. Already
admitted nonstream requests and already-delivered stream bytes are not recalled.

Still required before production: actual global resource scheduler/fairness and
replica coordination, client decoder and cancellation tied to actual mobile
HTTPS transport, real Android UI/TTS/speech interruption/accessibility/device
checks, production resolver/transport load and external edge proxy no buffering/no
retry/connection-limit/disconnect propagation, reviewed additional provider
profiles (Responses/Gemini), approved live credential/models/cost validation
with budget, security review and deployment approval. Default route remains
disabled and nothing is deployed.

Primary references: [OpenAI streaming guide](https://developers.openai.com/api/docs/guides/streaming-responses),
[Chat SSE events](https://developers.openai.com/api/reference/resources/chat/subresources/completions/streaming-events/),
[Responses events](https://developers.openai.com/api/reference/resources/responses/streaming-events),
[OpenRouter streaming and cancellation](https://openrouter.ai/docs/api_reference/streaming),
[OpenRouter errors](https://openrouter.ai/docs/api_reference/errors-and-debugging),
[Gemini streaming generate content](https://aistudio.google.com/api-reference/generate-content/stream-generate-content),
[Gemini result schema](https://aistudio.google.com/api-reference/generate-content),
[WHATWG SSE wire format](https://html.spec.whatwg.org/multipage/server-sent-events.html),
[Android RecognitionListener](https://developer.android.com/reference/android/speech/RecognitionListener),
[Android TTS](https://developer.android.com/reference/android/speech/tts/TextToSpeech),
[utterance progress](https://developer.android.com/reference/android/speech/tts/UtteranceProgressListener).
