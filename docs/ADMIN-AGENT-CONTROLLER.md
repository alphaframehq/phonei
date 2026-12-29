# Admin Agent controller: private-staging prototype (no public route)

This is an isolated, tested backend control plane for the separate Admin Agent. It is **not the end-user Phonei assistant**, does not expose a listening HTTP server, and is not yet connected to the admin web UI or an AI provider. The planner accepts typed requests only, never free-form prompts, arbitrary shell/SQL, provider keys, broad data access, releases, deployment, configuration application, user deletion or unapproved mutations.

## Staging boundary and authentication

- Instantiate `AdminAgentController` with the same private `SessionStore` as the gateway, exactly one configured tenant durably bound to that private database by the [typed session administration boundary](SESSION-ADMIN-BOUNDARY.md), explicitly provisioned agent and operator grants, optional trusted config snapshot callback, and trusted human-auth adapter. SQLite is single-VPS/private staging only; production multi-tenant or multi-replica deployment requires transactional shared database, actual per-row tenant ownership and independently reviewed authorization.
- Agent credentials are independent high-entropy `pa1_` bearer tokens (32 random bytes, URL-safe), provisioned securely by an operator; only their SHA-256 digest is supplied to the in-memory `AgentGrant` registry. Never share a gateway session/provider bearer, raw credential, digest, cookie or one-time invitation in chat, logs, URLs, GitHub or configuration source. Operator grants bind a separate named human, exact target scopes, tenant membership and action scopes. Every proposed action is checked against both principals; no wildcard/default write privilege.
- Human review/decision/audit uses an independent operator-auth adapter. The adapter must verify the signed-in operator cookie/session, same-origin/CSRF protection and expiry on each request and for approval provide a recent server-recorded reauthentication timestamp (password re-check, MFA or a stronger mechanism). It returns `HumanContext(operator_id, csrf_verified, reauthenticated_at)` internally. This is trusted transport metadata, not an accepted JSON field; do **not** deserialize a caller-supplied identity or timestamp into this object. Without a verified adapter, deny human calls and do not expose routes. The current private staging admin console bridge implements this cookie/CSRF/explicit step-up boundary; production authentication and tenant isolation are still release gates.
- No automatic provider calls or paid model fallback. The deterministic structured planner validates allowlisted tool names/fields only. Future AI-produced proposals are untrusted and must use the same exact typed controller. A prompt cannot grant scopes or supply an approval.

## Controller API contract (future HTTP adapter)

`handle(route, body: bytes, agent_authorization=None, human_transport_context=None)` returns `(status, JSON object)`. The route suffixes below are intended under private `POST /v1/admin-agent/`; **not installed** on the public gateway. JSON ≤8 KiB, strict fields/duplicates, generic errors. Require HTTPS or authenticated private local access, no redirect or cache, bounded HTTP headers/body/concurrency/deadline, one Authorization header, origin/CSRF, rate limits and redacted audit logs at the eventual HTTP boundary. Do not map this controller to an unrestricted route.

| Route | Auth & scope | Exact request |
| --- | --- | --- |
| `inspect` | agent; `sessions.read` + exact target | `{tenant_id, installation_id}` |
| `propose` | agent, paired operator; exact target + `sessions.revoke` OR `config.preview` plus all patch scopes | `{action, tenant_id, target_id, arguments}` |
| `view` | proposing agent with current scopes | `{proposal_id}` |
| `review` | paired authenticated human with current scopes | `{proposal_id}` |
| `decision` | paired human; approve requires fresh reauth | `{proposal_id, decision:"approve" or "deny", payload_sha256}` |
| `execute` | same proposing authenticated agent; approved exact operation | `{proposal_id, payload_sha256}` |
| `audit` | named human; `agent.audit`, exact current target scopes | `{tenant_id}` |

Only these two actions can be proposed:

1. `session.revoke`: exact canonical v4 installation UUID, empty `arguments:{ }`. Read-only inspection returns only installation ID, active flag and expiry. The proposal shows exact installation/expiry/revocation effect. The typed session data layer privately fingerprints state using the stored token digest + expiry; the opaque revision is a bounded nonmonotonic hint, while the complete domain-separated operation digest binds the full state and arguments. Neither bearer nor stored token digest is returned. A rotation at the same expiry changes the bound state. Execute only after the named operator approves the exact digest; the durable configured tenant and current state are revalidated within the same transaction as revoke and audit. Revocation removes the current session; quota reservations are retained by existing gateway semantics.
2. `config.preview`: exact configured pool ID and typed patch proposal as `arguments` using `config_patcher.prepare_patch`. Both principals must have preview, prepare and all field scopes, entry grants and tenant scope. The snapshot comes from the backend; agents cannot supply a base manifest, endpoints, keys, adapters or permissions outside the existing allowlist. Show only affected changes, base/candidate hashes and rollback reference; the result is preview-only and never applies, publishes, signs or deploys a config. Any changed revision/digest, scope or target is stale. No full candidate manifest or unrelated entries are returned.

## Approval, execution and audit

1. The structured controller creates a proposal with server-generated UUID/nonce, designated operator, bound agent, exact action/target/revision/digest and short expiry (120 seconds). It returns the review metadata and digest, **never the nonce**. The human review UI must render significant typed details, actor/target, effect, expiry and exact digest and ask explicit approve/deny; no agent can approve itself.
2. Decisions are persisted. Denial is terminal, approval requires recent trusted human reauth (within 300 seconds), and expired/changed state cannot execute. The client cannot forge decision timestamp, scope or identity.
3. On execution, the same private SQLite `BEGIN IMMEDIATE` transaction re-checks current principal scopes, exact state/digest/revision, proposal state, receipt, expiry and reauth; then performs the fixed revoke or no-apply config preview, consumes the proposal and appends the audit event. Concurrent replay and restart see the committed terminal state. Failed audit/DB writes roll back the revoke and consumption together; an unavailable outcome is not a grant to retry automatically. Query proposal state explicitly before any human-directed recovery. No arbitrary DB interface is available.
4. Audit records only actor/agent, operator, action/target/tenant, revision/digest, proposal ID, event and server timestamp (read inspections have no proposal ID). No raw secrets, prompts, responses, request bodies or session token hashes in audit. Append-only SQLite triggers reject update/delete; this is not protection against a database owner altering the file/schema. Production needs separately protected tamper-evident audit, durable backup, retention and incident review. Proposal creation has per-agent pending/day limits; HTTP auth/read/failed-request rate limits and retention policy are still release gates.

The design is informed by [OWASP transaction authorization](https://cheatsheetseries.owasp.org/cheatsheets/Transaction_Authorization_Cheat_Sheet.html), [OWASP REST security](https://cheatsheetseries.owasp.org/cheatsheets/REST_Security_Cheat_Sheet.html), and [SQLite transaction/isolation](https://sqlite.org/lang_transaction.html). No public endpoint, provider credential, live AI, actual deployment or production authorization claim is included.

## Verification

From `backend/`:

```bash
python -m unittest -v test_admin_agent_service test_admin_approval test_config_patcher test_service_pool
```

Tests use disposable private SQLite files, synthetic credentials and a trusted mock human-auth adapter. They cover independent authentication, strict payloads, tenant/target scopes, stale revision/token rotation, review/deny, reauth/CSRF rejection, atomic approval/revoke/audit, interrupted audit rollback, concurrent one-use replay, restart, config preview/no apply, scope and pending limits. The real admin cookie/CSRF/reauth bridge, UI confirmation, live service principal provisioning, threat model, production shared database and integration security tests remain required before release.
