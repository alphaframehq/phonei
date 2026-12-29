# Gateway onboarding: explicit session status and invitation activation

The existing Android setup still uses **Settings → Intelligence router → Development AI server**, a reviewed HTTPS origin and a temporary memory-only access token. Local commands work when cloud is unavailable. The backend now has authenticated GET `/v1/session/status` and optional private-staging POST `/v1/session/activate` (disabled by default); see [the versioned OpenAPI contract](../backend/openapi.json).

The standalone Java model defines both contracts. The settings-only status check and reviewed one-time activation now use the dedicated Android HTTPS transport:

- GET status uses only the matching revocable installation bearer from the origin-bound `GatewaySession`; a shared staging token is not a session-status credential. It makes one transport exchange, accepts only exact `active` status, canonical UTC seconds and a nonnegative integral remaining quota. It returns status/expiry/UTC reset/remaining calls, not bearer or installation identity. The result is a snapshot, not admission authority; server authorization remains authoritative. Stale token/origin response is rejected, and 401 maps to explicit re-authentication.
- Activation requires a reviewed valid HTTPS origin and user-provided high-entropy invitation. Its single POST body contains only the invitation; it sends no Authorization header. Each in-memory attempt is one-use, including invalid, cancelled or uncertain outcome; no automatic retries or fallback. A lost activation result may have consumed the invitation. Ask the operator for a fresh approved invitation instead of resending it.
- A new activation credential accepts only the exact one-time response schema and valid installation bearer format. Its token is available only once to a caller that verifies the reviewed origin is still current, then discarded. After a successful explicitly confirmed activation, the settings owner installs it into the current memory-only gateway session; no token is persisted. All request/response/attempt/credential string descriptions and failure codes are redacted; server error bodies and transport exception strings never become UI errors. Memory-only references and owned byte arrays are cleared where practicable, not a guarantee of JVM memory erasure.
- Both responses are bounded to 4,096 UTF-8 bytes at this model boundary and strictly parsed as flat JSON with exact fields, no duplicate decoded keys, malformed UTF-8, oversized input, nested structures, extra metadata, invalid timestamps or noncanonical numeric values. The backend has its own wider wire cap; these two small schemas need less. The dedicated transport enforces the byte limit while streaming, uses the platform TLS/hostname defaults, disables redirects and caching, ignores error bodies, verifies the resulting URL origin and path, and applies finite connect/read plus a total attempt deadline. Activation uses fixed-length streaming POST, no Authorization header, no automatic HTTP authentication/redirect handling, and buffers are cleared where practicable.
- This model creates no accounts, sessions or invitations by itself and makes no provider calls. The operator remains responsible for secure staging setup and private activation; no unrestricted public signup. Do not copy credentials into URLs, reports or CI logs.

## Status check (Settings → Intelligence router → Check session status)

- The single user-triggered check sends only the origin-bound, temporary installation bearer to its configured HTTPS server; it never sends chat, a session identity, a provider credential or a request body. It is disabled in Offline mode and rejects shared staging tokens locally. No app-level retry, fallback, polling, provider call or quota consumption. The platform HTTP stack may perform internal connection recovery for an idempotent GET; this is not an activation or paid API operation.
- Active responses show expiry, remaining AI calls and quota reset (UTC) as a snapshot. Rejected or missing installation credentials ask the user to contact their server operator; other failures are deliberately generic. Neither failure nor success automatically writes, rotates or erases credentials.
- Closing the status dialog, leaving or rerendering settings, changing server credentials, pausing/destroying the activity, or repeating the check invalidates pending work and suppresses stale results. A new check is always explicit. Default HTTPS trust is not overridden and no credential is added to a URL, report, history or log.
- Android [HTTPS](https://developer.android.com/reference/javax/net/ssl/HttpsURLConnection.html) and [HTTP connection](https://developer.android.com/reference/java/net/HttpURLConnection.html) API references govern the transport; real-device TLS/DNS, lifecycle, accessibility and emulator UI validation remain integration gates.

## One-time invitation (Settings → Intelligence router → Use a one-time invitation)

1. Configure the operator's reviewed HTTPS origin first. The server dialog can now save a valid origin with an empty token for invitation onboarding; changing origin still clears the prior credential, and cloud AI remains unavailable before installing a valid token. The gateway's invitation endpoint remains disabled by default and can be enabled only by a staging operator; no public signup. Offline mode disables activation without changing the existing token.
2. Enter the high-entropy operator invitation in the masked local field. Review the canonical target, what data will be sent, that activation itself makes no AI/provider call, that future AI calls may consume the operator's quotas/cost, and that the current temporary token changes only after successful activation. Tap **Activate once**. Nothing is sent on opening the screen, typing or cancelling before confirmation.
3. The app sends one fixed-length JSON POST containing only the invitation, with no current bearer, no chat, no provider keys and no automatic application retry. Fixed-length streaming mode prevents automatic HTTP authentication/redirect handling per [Android's HTTP connection API](https://developer.android.com/reference/java/net/HttpURLConnection.html). The standard platform TLS and hostname checks remain enabled. One application-level attempt does not promise that lower-level connection recovery is absent; an ambiguous result must not be automatically replayed.
4. On a valid response for the still-current reviewed origin, activity and prior session, the new bearer is claimed once and installed in memory only. Expiry is shown, never the bearer. Dismissal, mode/origin/session changes, loss of foreground, invalid response or deadline cancel/discard the result and preserve the previous token. An uncertain or denied activation may already have consumed the invitation; ask the operator for a fresh one rather than resending it. No automatic status call follows.
5. The entry field opts out of Android state saving/autofill and IME personalized learning, masks input, and clears/removes the field on submission/dismissal. The invitation dialog uses secure-window flags as a screenshot mitigation. No programmatic clipboard access, logging, history or credential persistence is implemented. This is not a guarantee against a compromised device, keyboard/accessibility service, platform diagnostics, or JVM memory retention.

## Verification

Standalone Java tests in `GatewayOnboardingTest.java` use mock transport and no network. The model and test depend only on the existing pure `GatewaySession.java` and JDK classes (Android minimum API 26 supports java.time). Integrate these files and the new GatewayStatusClientTest into the shared Java test harness in the next consolidated batch. GatewayStatusClientTest uses synthetic HTTPS connections only, verifies exact GET/POST, fixed-length activation body, no prior bearer, no redirect/error reads, response limits, one-use credentials and attempts, generic uncertainty, cancellation and stale-session callback suppression.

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

Installed-phone activation/status, lifecycle, UI accessibility and live HTTPS verification remain pending. The dedicated gateway client and narrow MainActivity settings/lifecycle hooks are implemented in source; no live activation, provider call, credential issuance, server config change, APK delivery or deployment occurred. Existing CloudClient AI requests, permissions, shared runner and backend runtime are unchanged.
