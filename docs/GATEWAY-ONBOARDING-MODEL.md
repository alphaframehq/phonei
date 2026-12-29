# Gateway onboarding client model (pure source; not wired)

The existing Android setup still uses **Settings → Intelligence router → Development AI server**, a reviewed HTTPS origin and a temporary memory-only access token. Local commands work when cloud is unavailable. The backend now has authenticated GET `/v1/session/status` and optional private-staging POST `/v1/session/activate` (disabled by default); see [the versioned OpenAPI contract](../backend/openapi.json).

This new standalone Java model is a contract foundation, not an installed UI or live network client:

- GET status uses only the matching revocable installation bearer from the origin-bound `GatewaySession`; a shared staging token is not a session-status credential. It makes one transport exchange, accepts only exact `active` status, canonical UTC seconds and a nonnegative integral remaining quota. It returns status/expiry/UTC reset/remaining calls, not bearer or installation identity. The result is a snapshot, not admission authority; server authorization remains authoritative. Stale token/origin response is rejected, and 401 maps to explicit re-authentication.
- Activation requires a reviewed valid HTTPS origin and user-provided high-entropy invitation. Its single POST body contains only the invitation; it sends no Authorization header. Each in-memory attempt is one-use, including invalid, cancelled or uncertain outcome; no automatic retries or fallback. A lost activation result may have consumed the invitation. Ask the operator for a fresh approved invitation instead of resending it.
- A new activation credential accepts only the exact one-time response schema and valid installation bearer format. Its token is available only once to a caller that verifies the reviewed origin is still current, then discarded. It is not automatically installed or persisted. All request/response/attempt/credential string descriptions and failure codes are redacted; server error bodies and transport exception strings never become UI errors. Memory-only references and owned byte arrays are cleared where practicable, not a guarantee of JVM memory erasure.
- Both responses are bounded to 4,096 UTF-8 bytes at this model boundary and strictly parsed as flat JSON with exact fields, no duplicate decoded keys, malformed UTF-8, oversized input, nested structures, extra metadata, invalid timestamps or noncanonical numeric values. The backend has its own wider wire cap; these two small schemas need less. A future transport must enforce the limit while streaming, not merely after allocating the response. It must verify TLS/hostname, refuse redirects even same-origin, derive actual response origin from the network connection, bound connect/read/deadline, avoid token logging, and cancel/discard results on origin or lifecycle changes. Those live integrations are **not implemented** here.
- This model creates no accounts, sessions or invitations by itself and makes no provider calls. The operator remains responsible for secure staging setup and private activation; no unrestricted public signup. Do not copy credentials into URLs, reports or CI logs.

## Verification

Standalone Java tests in `GatewayOnboardingTest.java` use mock transport and no network. The model and test depend only on the existing pure `GatewaySession.java` and JDK classes (Android minimum API 26 supports java.time). Integrate these files into the shared Java test harness in the next consolidated batch.

Suggested standalone command from repository root with a JDK (source-only):

```bash
out=$(mktemp -d)
javac -source 8 -target 8 -d "$out" \
  src/com/phonei/app/GatewaySession.java \
  src/com/phonei/app/GatewayOnboarding.java GatewayOnboardingTest.java
java -cp "$out" com.phonei.app.GatewayOnboardingTest
rm -rf "$out"
```

Real installed-phone client activation/status, lifecycle and HTTPS verification remain pending. No MainActivity, existing CloudClient, permission, runner, backend runtime, APK or deployment change is included in this module.
