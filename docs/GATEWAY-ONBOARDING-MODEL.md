# Gateway onboarding: session status integrated; activation model only

The existing Android setup still uses **Settings → Intelligence router → Development AI server**, a reviewed HTTPS origin and a temporary memory-only access token. Local commands work when cloud is unavailable. The backend now has authenticated GET `/v1/session/status` and optional private-staging POST `/v1/session/activate` (disabled by default); see [the versioned OpenAPI contract](../backend/openapi.json).

The standalone Java model defines both contracts. The settings-only status check is now connected to the real Android HTTPS transport; activation stays unwired:

- GET status uses only the matching revocable installation bearer from the origin-bound `GatewaySession`; a shared staging token is not a session-status credential. It makes one transport exchange, accepts only exact `active` status, canonical UTC seconds and a nonnegative integral remaining quota. It returns status/expiry/UTC reset/remaining calls, not bearer or installation identity. The result is a snapshot, not admission authority; server authorization remains authoritative. Stale token/origin response is rejected, and 401 maps to explicit re-authentication.
- Activation requires a reviewed valid HTTPS origin and user-provided high-entropy invitation. Its single POST body contains only the invitation; it sends no Authorization header. Each in-memory attempt is one-use, including invalid, cancelled or uncertain outcome; no automatic retries or fallback. A lost activation result may have consumed the invitation. Ask the operator for a fresh approved invitation instead of resending it.
- A new activation credential accepts only the exact one-time response schema and valid installation bearer format. Its token is available only once to a caller that verifies the reviewed origin is still current, then discarded. It is not automatically installed or persisted. All request/response/attempt/credential string descriptions and failure codes are redacted; server error bodies and transport exception strings never become UI errors. Memory-only references and owned byte arrays are cleared where practicable, not a guarantee of JVM memory erasure.
- Both responses are bounded to 4,096 UTF-8 bytes at this model boundary and strictly parsed as flat JSON with exact fields, no duplicate decoded keys, malformed UTF-8, oversized input, nested structures, extra metadata, invalid timestamps or noncanonical numeric values. The backend has its own wider wire cap; these two small schemas need less. The status transport enforces the byte limit while streaming, uses the platform TLS/hostname defaults, disables redirects and caching, ignores error bodies, verifies the resulting URL origin and path, and applies finite connect/read plus a total attempt deadline. Activation transport is still **not implemented**.
- This model creates no accounts, sessions or invitations by itself and makes no provider calls. The operator remains responsible for secure staging setup and private activation; no unrestricted public signup. Do not copy credentials into URLs, reports or CI logs.

## Status check (Settings → Intelligence router → Check session status)

- The single user-triggered check sends only the origin-bound, temporary installation bearer to its configured HTTPS server; it never sends chat, a session identity, a provider credential or a request body. It is disabled in Offline mode and rejects shared staging tokens locally. No app-level retry, fallback, polling, provider call or quota consumption. The platform HTTP stack may perform internal connection recovery for an idempotent GET; this is not an activation or paid API operation.
- Active responses show expiry, remaining AI calls and quota reset (UTC) as a snapshot. Rejected or missing installation credentials ask the user to contact their server operator; other failures are deliberately generic. Neither failure nor success automatically writes, rotates or erases credentials.
- Closing the status dialog, leaving or rerendering settings, changing server credentials, pausing/destroying the activity, or repeating the check invalidates pending work and suppresses stale results. A new check is always explicit. Default HTTPS trust is not overridden and no credential is added to a URL, report, history or log.
- Android [HTTPS](https://developer.android.com/reference/javax/net/ssl/HttpsURLConnection.html) and [HTTP connection](https://developer.android.com/reference/java/net/HttpURLConnection.html) API references govern the transport; real-device TLS/DNS, lifecycle, accessibility and emulator UI validation remain integration gates.

## Verification

Standalone Java tests in `GatewayOnboardingTest.java` use mock transport and no network. The model and test depend only on the existing pure `GatewaySession.java` and JDK classes (Android minimum API 26 supports java.time). Integrate these files and the new GatewayStatusClientTest into the shared Java test harness in the next consolidated batch. GatewayStatusClientTest uses synthetic HTTPS connections only, verifies one explicit exchange, no redirect/error reads, limits, generic timeout, cancellation and stale-session callback suppression.

Suggested standalone command from repository root with a JDK (source-only):

```bash
out=$(mktemp -d)
javac -source 8 -target 8 -d "$out" \
  src/com/phonei/app/GatewaySession.java \
  src/com/phonei/app/GatewayOnboarding.java GatewayOnboardingTest.java \
  src/com/phonei/app/GatewayStatusClient.java GatewayStatusClientTest.java
java -cp "$out" com.phonei.app.GatewayOnboardingTest
java -cp "$out" com.phonei.app.GatewayStatusClientTest
rm -rf "$out"
```

Installed-phone activation/status, lifecycle and live HTTPS verification remain pending. Only the dedicated status client and narrow MainActivity settings/lifecycle hooks are new. Existing CloudClient AI requests, activation, permissions, shared runner, backend runtime, APK and deployment are unchanged.
