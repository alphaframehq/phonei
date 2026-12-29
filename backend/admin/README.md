# Phonei Admin console: isolated local and protected upstream transport

The default console remains **local-only**. An explicit protected upstream transport is available as one production security release gate; it is not a hosted service or a complete production control plane. It requires the current gateway `session_store.py` schema and the companion `static/i18n.js` catalog. No real installation, operator account, provider call, or deployment is created by running the automated tests.

## Local operator onboarding

Run from the repository's `backend/` directory on the trusted staging machine. Use Python 3.11+ and a private directory owned by the process user. Do not use a real production gateway database.

```sh
umask 077
mkdir -p "$HOME/phonei-admin-staging"
chmod 700 "$HOME/phonei-admin-staging"
python3 -m admin.security --file "$HOME/phonei-admin-staging/operators.json" \
  --operator local-owner --role owner
```

The CLI generates a high-entropy operator secret and displays it once; keep it in a trusted password manager. Do not put it in a URL, shell command, source file, screenshot or log. No default account/password, public signup, or browser-side role editing exists. Additional named operators may be provisioned offline using the same CLI with `--add --operator <id> --role admin|support|read_only`. Restart the console after provisioning; never share a named identity. The operator file contains salted scrypt verifiers instead of plaintext credentials.

Create a disposable session database with the existing gateway CLI if testing a fresh local installation (the command displays a synthetic gateway bearer once; it is **not** an Admin password):

```sh
PHONEI_SESSION_DB="$HOME/phonei-admin-staging/gateway.sqlite" python3 session_store.py issue
chmod 600 "$HOME/phonei-admin-staging/gateway.sqlite"
python3 -m admin.server \
  --operators-file "$HOME/phonei-admin-staging/operators.json" \
  --session-db "$HOME/phonei-admin-staging/gateway.sqlite" \
  --audit-db "$HOME/phonei-admin-staging/admin-audit.sqlite" \
  --daily-calls 100 --install-daily-calls 20 --port 8765
```

Use the same configured quota limits as the actual staging gateway; the console displays those configured limits, not a live configuration discovery. If the gateway shares the database, run both under the trusted owning user. The server refuses missing/incompatible/private-file violations and binds only to IPv4 loopback. Open `http://127.0.0.1:8765/admin/` on that machine. Do not proxy, tunnel, port-forward, or expose this cleartext loopback service to other computers. Use a trusted dedicated staging browser/profile without hostile local apps or other untrusted loopback servers (HTTP cookies are not isolated by port). Stop the service when finished; restarting invalidates all console operator sessions.

## Operator workflow

- Sign in with a named operator and generated secret; English/Hindi, system/light/dark and comfortable/compact preferences are local browser preferences only. Reset restores the default preferences.
- Overview displays active/expired current session counts, gateway reservation usage for UTC today and next reset, local database readiness, console-recorded revocation count, and provider configuration **reported** status. These counts are not user counts, billing, live model health or complete lifetime history.
- Owner/admin/support can view paginated pseudonymous installation IDs, state, expiry and today's reservation count. Owner/admin may open the explicit revoke confirmation. Manual revoke requires separate successful password reauthentication within five minutes; ordinary password login is not sufficient. The named session and CSRF are rechecked after reading the body, before admission to the typed service. A logout, expiry or session rotation that occurred before admission is rejected; work already admitted may finish. This is not MFA. Revocation delegates to the typed private `SessionAdminAdapter` and deletes the targeted current gateway session; requests already authorized upstream are not recalled. User invitation issuance and role editing are not UI capabilities.
- Owner/admin can view the latest 25 console actions. New manual revocation, requested event and outcome commit atomically in the private session SQLite transaction. The separately configured audit file retains frozen read-only legacy history, not new writes; latest events and count combine legacy and new without double-copying. Audit failure rolls back the new revoke. On response loss/uncertainty, inspect current state and audit; never automatically replay. This is redacted staging history, not complete/tamper-proof production audit.
- Sign out when done. No provider secret/digest, gateway access/invitation token, chat/request content or request ID is returned by these APIs. The console cannot change a provider, grant user consent, or call an inference model. The optional deterministic Admin Agent beta (below) provides explicitly scoped inspect, proposal, review, decision, and execution for revoke or config preview only.

Optional operator-reported provider configuration metadata is a separate 0600 JSON file in the private directory passed with `--provider-status-file <path>`. Use exactly this shape, where `checked_at_utc` is the actual UTC epoch seconds when the operator checked configuration:
```json
{"checked_at_utc": 0, "roles": {"main": false, "fast": false, "analysis": false, "localize": false}}
```
The example is only a shape, not actual provider status. Absent or invalid metadata displays unknown. No provider key or endpoint is read and no provider request is made.

## API and access boundaries

All routes are under `/admin/api/v1`; no browser database connection. Fixed schema-bound server queries expose only typed projections. Server-side permission checks apply even if a browser manually sends a hidden action.

| Route | Method | Access |
| --- | --- | --- |
| `/auth/challenge` | GET | Public login challenge only, short-lived and single-use |
| `/auth/login` | POST | Exact operator/password JSON + challenge cookie and CSRF |
| `/auth/session` | GET | Valid operator session; returns public role/scopes and CSRF |
| `/auth/logout` | POST | Valid cookie + CSRF, empty JSON |
| `/auth/reauth` | POST | Valid cookie + CSRF, exact password JSON; rotates cookie and CSRF |
| `/overview` | GET | All four named roles |
| `/installations?cursor=<id>` | GET | owner/admin/support, at most 50 per page |
| `/installations/revoke` | POST | owner/admin; explicit recent password reauthentication; current session and CSRF rechecked before admission; exact installation ID and confirm:true |
| `/audit` | GET | owner/admin |

Only the staging origin and Host are accepted on writes, and cross-origin reads, forwarded identity/host headers, duplicate selected headers/JSON fields, transfer encoding, non-JSON writes, and oversized bodies are rejected. No CORS grants. Auth sessions use independent randomly generated, server-side hashed handles, HttpOnly and SameSite=Strict cookies, bounded 15-minute absolute and 5-minute idle expiration, rotating CSRF/handle on reauthentication, and bounded login verification rate/concurrency. CSRF is held only in application memory. Static assets have a restrictive same-origin CSP and API responses are no-store. Password verification uses constant-time digest comparison; a gateway bearer does not authorize the console. Cookie Secure flag is not enabled for this local-only HTTP listener. It is mandatory in the separately configured protected transport below.

## Protected upstream transport (production security gate, not a deployment)

The default staging run above is unchanged: HTTP on `127.0.0.1`, exact
loopback Host, no forwarding and no public access. Do not tunnel or proxy that
default listener. The protected transport provides a separate opt-in mode for a
future dedicated HTTPS admin origin behind a trusted reverse proxy. It still
binds **only** to IPv4 loopback and never launches a public listener or changes a
firewall, certificate, DNS record, proxy, VPS or operator identity.

In a separately approved provisioning workflow, pass **all five** additional
options together; illustrative names below are not active hosts or installed
certificates:

```text
--https-origin https://admin.example.invalid
--tls-cert <private-upstream-server-certificate-pem-path>
--tls-key <private-upstream-server-key-pem-path>
--proxy-client-ca <dedicated-proxy-client-ca-pem-path>
--proxy-client-sha256 <64-lowercase-hex-SHA256-of-proxy-client-leaf-DER>
```

The origin must be a canonical lowercase ASCII DNS hostname at default HTTPS
port, with no path, explicit port, credentials, query, fragment or trailing dot.
Reserve it exclusively for Admin (cookies are not isolated by port). The three
PEM paths point to existing regular non-symlink files owned by the process user,
mode 0600 (or stricter) within a private directory; passphrase-protected key files
are not supported by this unattended loader. No file contents or credential
values should be passed as command arguments, committed, copied to browser UI,
or logged. All options are mandatory if any is present; configuration errors
fail before loading operator or session data. The proxy client leaf pin is
obtained from the authorized certificate's DER-encoded SHA256, not a
user-supplied header or arbitrary CA trust. It is an identifier, not the
private key.

The server requires TLS 1.2 or greater, a client certificate validated against the
explicit dedicated CA, **and** an exact constant-time leaf fingerprint comparison
before any HTTP handling. TLS handshakes occur in the existing 16-slot bounded
worker pool with a five-second handshake deadline, not the main accept loop.
Untrusted, absent, replaced or expired certificates and cleartext connections
do not reach login/application endpoints. Pin rotation requires updating the
authorized pin with the new CA/leaf configuration and restarting the upstream,
which invalidates operator sessions. No automatic trust-on-first-use, broad
system CA fallback, plain HTTP downgrade or stale certificate acceptance.

Protected mode uses separate `__Host-phonei_admin_challenge` and
`__Host-phonei_admin_session` cookie names and sends `Secure; Path=/; HttpOnly;
SameSite=Strict` on issuance, rotation and deletion; no Domain attribute.
It also sends HSTS (one year, no includeSubDomains/preload) with the existing
no-store, CSP and browser security headers. Only the exact configured Host and
Origin are accepted; state-changing requests require Origin and CSRF. Forwarded
or proxy identity metadata is not trusted, and common forwarding/identity
headers are rejected. The mTLS client is the infrastructure proxy, not a
human operator: operator authentication, role/step-up and audit remain independent.

### Required future edge configuration, not included or activated here

- Use a dedicated externally verified HTTPS admin hostname with restricted
  authorized ingress. Reject unknown host/SNI and non-admin routes; do not share
  that hostname with API, unrelated services or untrusted alternate ports.
  Never accept cleartext login or credentials before TLS. The existing staging
  NGINX template intentionally continues to deny Admin rather than expose it.
- Connect exclusively to the protected `https://127.0.0.1:<admin-port>` upstream.
  For an NGINX implementation, use `proxy_ssl_verify on`, a dedicated upstream
  server CA (`proxy_ssl_trusted_certificate`), certificate-name verification
  (`proxy_ssl_name` and `proxy_ssl_server_name on` matching server SAN), and a
  dedicated issued proxy client certificate/key (`proxy_ssl_certificate`,
  `proxy_ssl_certificate_key`). Keep that private key inaccessible to unrelated
  services. Never disable verification, downgrade or automatically retry.
- Enforce exact incoming admin Host before setting the fixed upstream Host;
  preserve the browser's actual Origin, Cookie and CSRF values without
  synthesizing authority or identity. Allowlist the necessary HTTP headers
  and strip forwarding/proxy metadata; reject duplicate/ambiguous framing,
  enforce bounded headers/body, connections and deadlines at the edge. Do not
  terminate TLS into the local-only HTTP mode. Disable secret-bearing access
  logs and all response caching. Validate this entire policy in integration,
  not just a proxy syntax check.

The protected mode is a **transport boundary only**, not production release
approval: real edge certificate issuance/trust/expiry/rotation and external
HTTPS/Host/Origin behavior, restricted ingress, phishing-resistant named
operator MFA and recovery, deploy authorization/rollback, real shared database
tenant isolation/audit/backup, rate/resource/load and request deadlines at the
edge, and independent abuse-case/security review are still separate required
gates. Do not expose this password-only staging identity service to the
Internet. No real host or provider has been connected or deployed.

References: [Python SSL](https://docs.python.org/3/library/ssl.html),
[secure cookie configuration](https://developer.mozilla.org/en-US/docs/Web/Security/Practical_implementation_guides/Cookies),
[HSTS](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Strict-Transport-Security),
[NGINX upstream TLS verification](https://nginx.org/en/docs/http/ngx_http_proxy_module.html).

`python3 -m unittest admin.test_admin_transport -v` runs the real protected
loopback entry point with OpenSSL-generated, disposable, synthetic private
CA/server/proxy certificates. It covers malformed or partial config, invalid
key permissions/symlink/mismatch, cleartext, wrong server trust, absent/wrong
client CA, same-CA wrong pin, rotation, wrong or duplicate Host, Origin/forwarded
headers, secure challenge/login/rotation/logout, stale cookie and CSRF, a stalled
TLS handshake deadline, and unchanged default staging HTTP behavior. OpenSSL is
a test dependency; no certificate or key is committed. The upstream test client
verifies server TLS and presents the test proxy client cert. It does not simulate
or certify a live external reverse proxy, DNS, public CA or browser HSTS behavior.

## Verification

From `backend/`:
```sh
python3 -m unittest admin.test_admin -v
node --check admin/static/app.js
```
Ten actual HTTP integration tests run on disposable private synthetic SQLite files and loopback ports: authentication/expiry/logout, strict Origin/Host and CSRF, roles/unauthorized effects, body/header rejection, redaction/provider metadata, explicit revoke/audit, operator provisioning, rate limiting, and stale-auth/rotating cookie and CSRF. Local results: 10 passed; JavaScript syntax passed. Companion catalog and browser acceptance are separate integration gates. No hosted browser or live provider credentials are required. The local browser executable was unavailable, but [private staging branch CI #52553589800](https://github.com/alphaframehq/phonei/actions/runs/52553589800) passed both jobs: 120 backend tests, 8 Node tests, 6 infrastructure checks and the two real synthetic browser acceptance scenarios on Google Chrome 158.0.8127.88. These are loopback-only staging checks; they do not certify complete accessibility, deployed security or production operation.

## Optional deterministic Admin Agent beta

No Agent tools/routes are enabled by default. This is a structured deterministic planner, not a live model, chat agent, provider, or deployment service. Provision an exact named operator/target/scope grant file privately and offline (see [bridge contract](../../docs/ADMIN-AGENT-BRIDGE.md)). Example shape only; replace operator and installation IDs with your authorized disposable staging identities:

```json
{"schema_version":1,"tenant_id":"staging","operators":[{"operator_id":"local-owner","installation_ids":["00000000-0000-4000-8000-000000000001"],"config_ids":[],"entry_ids":[],"scopes":["sessions.read","sessions.revoke","agent.audit"]}]}
```

Set file mode 0600 inside the private 0700 staging directory, never commit credentials or actual grant files to source. Start the same local console with additional `--agent-grants-file /private/path/agent-grants.json --agent-tenant staging`. The configured `--agent-tenant` now binds the entire private session/admin DB to one staging tenant (default `staging`), even when Agent is disabled; a changed/mismatched tenant or old foreign-tenant control metadata fails closed. Only explicitly granted operators whose current role permits an operation see tools. The server reads a bounded, private regular grant file (rejects symlink/nonprivate permissions), validates exact named grants, provisions independent server-memory agent credentials, and never exposes these credentials to the browser. A detected grant-file change or disappearance fails closed until a trusted restart; stop the service before provisioning/updating it. In-flight already authorized operations are not recalled. Restart also invalidates all cookie sessions.

To opt into configuration **preview only**, add `"default-pool"` to the granted config IDs, an explicitly allowed demo entry ID to the entry IDs and scopes `config.preview`, `pool.patch.prepare`, `pool.disable`. Pass `--agent-demo-pool-file /private/path/pool.json` to the console. The manifest is a strict data-only local demo snapshot, not the live provider routing configuration. This example is a single disposable demo entry, not an actual provider:

```json
{"schema_version":1,"revision":1,"max_health_age_seconds":30,"entries":[{"id":"demo-one","adapter_id":"demo.local","capability_ids":["ai.respond.v1"],"tenant_ids":["staging"],"required_permissions":["ai.respond"],"data_classes":["public"],"transport":"local","paid":false,"enabled":true,"priority":10,"global_daily_limit":10,"tenant_daily_limit":3,"max_inflight":2}]}
```

The only code-side registered demo policy is local, unpaid and data-only. No model runtime or provider call is installed. Keep the manifest private and change it only offline/through a future trusted config manager. Capability metadata exposes only currently enabled explicitly granted entry IDs, safe base/rollback digest and revision, and disable-preview field scope. Invalid/missing/unauthorized manifest removes the preview capability. When a snapshot changes between proposal and execution, exact revision/digest checks fail stale. No preview writes or applies the config file.

**Agent operator flow:** if granted, the Admin Agent navigation appears after authenticated capability discovery. Pick an exact allowed installation (inspect or propose revoke) or demo entry (disable preview). No unstructured prompt or arbitrary target input exists. Review the structured exact action, target, server expiry, revision, effect, and operation SHA-256 digest. Explicitly verify the operator secret; a fresh ordinary login is not step-up. Password verification rotates the cookie and CSRF but does not approve. Separately approve or deny; denial is terminal. Approval is not execution: press the separate execute control only after checking the approved exact operation. The server rechecks authorization, state, digest, expiry, independent agent principal, and trusted fresh step-up and atomically consumes the operation with its audit. No automatic execute or retry. If state changed, expired, or outcome is unclear, refresh the proposal by exact ID or inspect scoped audit before any further action. The preview result is explicitly no-apply; revoke removes the current gateway session. Agent audit is separate from manual console audit, stored transactionally in staging gateway SQLite, with redacted actor/target/event/digest only.

All eight Agent routes are `POST /admin/api/v1/agent/{capabilities,inspect,propose,view,review,decision,execute,audit}`. Each enforces actual operator cookie, strict Host/Origin, CSRF, exact bounded JSON and named server scopes; session identity and CSRF are rechecked after body parsing, before Agent service admission. Agent bearer Authorization is rejected at the browser boundary. Explicit step-up time is server-recorded only after password re-check and valid for up to five minutes; no body-supplied identity or timestamp. Per-operator request limit and controller pending/day limits apply. API details and exact shape are in [controller contract](../../docs/ADMIN-AGENT-CONTROLLER.md). Private staging only; no production MFA, tenant isolation, live LLM, release, or config apply is provided.

Verification:
```sh
cd backend
python3 -m unittest admin.test_admin admin.test_agent_http -v
node --check admin/static/agent.js
node --test admin/test_agent_ui.cjs
# With pinned Playwright/Chromium installed, separate real browser gate:
python3 -m admin.agent_browser_acceptance
```

Seventeen real loopback tests (including seven Agent tests), two deterministic Node DOM-control contract tests, the existing catalog contract and JavaScript syntax passed locally. The synthetic loopback tests exercise current authorized targets, cookie/CSRF/Origin boundary, unconfigured service, roles and grant modification, rejection of client identity/timestamps, ordinary-login versus explicit step-up, cookie/CSRF rotation, real one-use revoke, denial/stale/replay, redacted audit and actual preview without manifest apply. The browser suite checks actual controls, English/Hindi labels, narrow viewport, incorrect/correct reauth, separate decision/execution, owner/support/read-only differences and no persistent secret/agent credentials. Actual browser acceptance passed both the console owner/read-only flow and the exact Agent review, step-up, decision and execute flow in [private staging branch CI #52553589800](https://github.com/alphaframehq/phonei/actions/runs/52553589800), using installed Chrome 158.0.8127.88 and pinned Playwright. No deployed endpoint, live LLM or provider call was used.

## Planned capability expansions (unavailable now)

The administration surface will add capabilities only when their real typed service APIs, authorization, tests and audit are available. The visible UI is deliberately limited to working capabilities: no nonfunctional controls, simulated live status, or hidden privileged browser API. Next capability boundaries:

- Scoped one-time invitations and named operator lifecycle with explicit issue/revoke review; public self-signup remains disabled by default.
- Future live-model assistance on the existing deterministic Agent control plane only after separate provider, consent, evaluation and security gates; no free-form shell, arbitrary query or automatic execution.
- Offline/local/global model catalog and lifecycle, model versions/benchmarks/evaluation, controlled canary and rollback with authenticated signed manifests and approval; no fake rollout controls.
- Provider pools and routing policy, failover and budgets; only redacted summaries and explicit authorized changes, no provider keys in browser.
- Consent summaries limited to scoped opt-in aggregate telemetry; do not add collection or raw records merely to populate this panel, and never expose prompts, chat or device contents. Consent and retention need independent controls.
- Patch proposals as immutable reviewable diffs with validation and separately approved deployment, never unreviewed agent changes.

See [typed session administration boundary](../../docs/SESSION-ADMIN-BOUNDARY.md) for single-tenant binding, typed scope, additive migration/legacy audit history and rollback gates. Production release remains gated on independently reviewed transport (TLS and Secure cookies with dedicated origin), MFA/identity lifecycle, tenant- and target-scoped authorization, authenticated remote private admin/gateway service boundary and row-level shared-store tenant isolation (the staging in-process typed adapter is not production isolation), durable distributed session/rate-limit controls, atomic or reconciled tamper-resistant audit, security monitoring and retention, accessibility/browser acceptance, backup/recovery and rollback tests. This local slice must not be publicly deployed.
