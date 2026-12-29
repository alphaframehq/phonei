# Admin Agent bridge: explicit deterministic local beta

The [Admin Agent controller](ADMIN-AGENT-CONTROLLER.md) now has a dedicated adapter `backend/admin_agent_bridge.py` for the private admin console. It uses the actual durable controller and session database, not a simulated revoke or fake model response. The adapter is a **deterministic structured demo planner**, no live LLM or provider. The admin console's authenticated HTTP route and UI must call this bridge; this module alone installs no listener or public gateway endpoint.

## Secure opt-in provisioning

`parse_demo_grants(raw_bytes, tenant_id=...)` parses the strict versioned server-side grant file (≤8 KiB). It must be provisioned outside GitHub source in a private, operator-controlled file via the eventual CI/CD configuration process. Example placeholders only, replace installation UUIDs and named operator with valid private-staging values:

```json
{
  "schema_version": 1,
  "tenant_id": "staging",
  "operators": [
    {
      "operator_id": "operator-a",
      "installation_ids": ["00000000-0000-4000-8000-000000000001"],
      "config_ids": [],
      "entry_ids": [],
      "scopes": ["sessions.read", "sessions.revoke", "agent.audit"]
    }
  ]
}
```

The grant file contains explicit target and action authorization; no token, password, wildcard, endpoint, provider key or cross-tenant permission. The launcher must validate private regular-file permissions before reading. Without an opt-in grant file and verified operator auth adapter, the feature is unavailable. Configuration preview requires an explicitly provisioned `default-pool` target, named patch entry IDs, `config.preview`, `pool.patch.prepare`, specific field scopes, a server-owned validated config snapshot, and owner/admin role scope `config_preview`. The minimal UI advertises disable-only preview when the server-owned snapshot parses successfully, the operator also has `pool.disable`, and at least one explicitly granted entry is currently enabled and wholly scoped to this staging tenant. No preview is advertised otherwise. No configuration is applied or published.

Create `AdminAgentBridge(store, tenant_id=..., operator_grants=..., config_snapshot=...)` using the **same private SessionStore** as the console/gateway. It provisions separate named deterministic agent identities and fresh high-entropy `pa1_` bearers in server memory; the controller receives only credential digests. Browser calls use existing human operator cookie/session only. Agent credentials are never returned, stored in source or exposed to the browser; process restart rotates each credential.

## HTTP integration contract (private admin console only)

Expose private `POST /admin/api/v1/agent/{route}` only after verifying a real named operator login, current role, strict request framing/body size and CSRF/same-origin checks. Pass the actual authenticated `admin.security.Principal` and server-side values:

```python
status, result = bridge.handle(
    route, body_bytes,
    principal=session.principal,
    csrf_verified=True,
    reauthenticated_at=session.reauthenticated_at,
)
```

`session.reauthenticated_at` must start as `None` and be set only by the explicit same-operator password re-check (and cookie/CSRF rotation) endpoint, never from JSON, wall-clock claims by clients or an ordinary initial login. Require step-up no older than 300 seconds for approve and execute. Return generic errors, no-store and existing secure response headers. The bridge rechecks operator role and independently configured action/target/tenant grants; it does not accept identity, role, scope, reauth timestamp or agent bearer from browser JSON.

- `capabilities`, body `{}`: shows `planner: deterministic-demo`, `live_llm:false`, available tool IDs, explicitly allowed installation/config IDs, and audit access. When an actual disable-only preview is eligible, `config_preview` contains only authorized `entry_ids`, `base_revision`, `base_sha256`, `rollback_reference:{revision,sha256}`, and `fields:["enabled"]`. Use that exact base and rollback reference when preparing an `enabled:false` patch; a changed revision requires refreshing the capability. The full manifest, unrelated entries, transport endpoints, provider secrets and parser errors are not returned. This describes the current authenticated human's capabilities only. Do not show unavailable features as working.
- `inspect`, `propose`, `view`, `review`, `decision`, `execute`, `audit`: exact JSON contracts in [controller API](ADMIN-AGENT-CONTROLLER.md). The bridge requires current operator role `installations` for inspect, `revoke` for revoke proposal/review/decision/execution, `config_preview` for config preview, and `audit` for audit. The stored action—not the caller's asserted action—determines permission for subsequent proposal operations. A reduced role or grant fails closed.
- UI flow: show permission-aware tools, exact canonical approved target, structured deterministic proposal/review including effect, expiry and digest; require explicit human deny or approve. Approval requires step-up; a separate explicit execute control requires the same exact approved digest and recent step-up. No automatic execute/retry, provider fallback, or broad tool. Show final committed result or stale/uncertain state with an explicit refresh action. Direct manual admin revoke remains separate.

## Evidence and release limits

```bash
cd backend
python -m unittest -v test_admin_agent_bridge test_admin_agent_service
```

Bridge tests exercise real private SQLite controller operations behind synthetic authenticated principals, independent current role and exact target grants, no-CSRF/no-reauth failures, separate operator/agent identities, denied and replayed proposals, restart, redacted responses, real atomic session revoke, and no-apply config preview. The existing admin-console HTTP cookie/CSRF/password step-up adapter, UI interaction, secure grant-file launcher and integrated browser tests are the next required integration gate; no live provider, remote deployment or production authorization guarantee is implied.
