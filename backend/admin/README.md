# Phonei private-staging Admin console

This is the first working **local-only** web administration slice, not a hosted service or a production control plane. It requires the current gateway `session_store.py` schema and the companion `static/i18n.js` catalog. No real installation, operator account, provider call, or deployment is created by running the automated tests.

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
- Owner/admin/support can view paginated pseudonymous installation IDs, state, expiry and today's reservation count. Owner/admin may open the explicit revoke confirmation. A recent operator login or successful password reauthentication within five minutes is required for manual revoke. Revocation deletes the targeted gateway session through the existing `SessionStore.revoke`; requests already authorized upstream are not recalled. User invitation issuance and role editing are not UI capabilities.
- Owner/admin can view the latest 25 console actions. Before revocation, an audit `requested` event is recorded in a separate private SQLite file; outcome is recorded afterward. If the audit outcome write fails, the response is uncertain and the console never automatically retries. Check current installation state and audit before proceeding. This is not a transactionally unified audit ledger or complete gateway audit history.
- Sign out when done. No provider secret/digest, gateway access/invitation token, chat/request content or request ID is returned by these APIs. The console cannot change a provider, grant user consent, or call an inference model.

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
| `/installations/revoke` | POST | owner/admin; recent auth; exact installation ID and confirm:true |
| `/audit` | GET | owner/admin |

Only the staging origin and Host are accepted on writes, and cross-origin reads, forwarded identity/host headers, duplicate selected headers/JSON fields, transfer encoding, non-JSON writes, and oversized bodies are rejected. No CORS grants. Auth sessions use independent randomly generated, server-side hashed handles, HttpOnly and SameSite=Strict cookies, bounded 15-minute absolute and 5-minute idle expiration, rotating CSRF/handle on reauthentication, and bounded login verification rate/concurrency. CSRF is held only in application memory. Static assets have a restrictive same-origin CSP and API responses are no-store. Password verification uses constant-time digest comparison; a gateway bearer does not authorize the console. Cookie Secure flag is not enabled for this local-only HTTP listener.

## Verification

From `backend/`:
```sh
python3 -m unittest admin.test_admin -v
node --check admin/static/app.js
```
Ten actual HTTP integration tests run on disposable private synthetic SQLite files and loopback ports: authentication/expiry/logout, strict Origin/Host and CSRF, roles/unauthorized effects, body/header rejection, redaction/provider metadata, explicit revoke/audit, operator provisioning, rate limiting, and stale-auth/rotating cookie and CSRF. Local results: 10 passed; JavaScript syntax passed. Companion catalog and browser acceptance are separate integration gates. No hosted browser or live provider credentials are required. The local browser executable was unavailable; actual browser accessibility and complete interaction acceptance must pass on a controlled CI browser before wider staging use.

## Planned capability expansions (unavailable now)

The administration surface will add capabilities only when their real typed service APIs, authorization, tests and audit are available. The visible UI is deliberately limited to working capabilities: no nonfunctional controls, simulated live status, or hidden privileged browser API. Next capability boundaries:

- Scoped one-time invitations and named operator lifecycle with explicit issue/revoke review; public self-signup remains disabled by default.
- Agent proposals with a separate bounded service principal; inspect only typed redacted data, propose exact action/target/digest, named human review with fresh explicit step-up, and explicit single-use execution under rechecked authorization; no free-form shell, arbitrary query or live provider by default.
- Offline/local/global model catalog and lifecycle, model versions/benchmarks/evaluation, controlled canary and rollback with authenticated signed manifests and approval; no fake rollout controls.
- Provider pools and routing policy, failover and budgets; only redacted summaries and explicit authorized changes, no provider keys in browser.
- Consent summaries limited to scoped opt-in aggregate telemetry; do not add collection or raw records merely to populate this panel, and never expose prompts, chat or device contents. Consent and retention need independent controls.
- Patch proposals as immutable reviewable diffs with validation and separately approved deployment, never unreviewed agent changes.

Production release remains gated on independently reviewed transport (TLS and Secure cookies with dedicated origin), MFA/identity lifecycle, tenant- and target-scoped authorization, narrow internal admin/gateway service interface rather than direct schema access, durable distributed session/rate-limit controls, atomic or reconciled tamper-resistant audit, security monitoring and retention, accessibility/browser acceptance, backup/recovery and rollback tests. This local slice must not be publicly deployed.
