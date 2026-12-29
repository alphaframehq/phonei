"""Opt-in private staging Agent launcher, no live provider, no public endpoint."""
from collections import defaultdict, deque
import hashlib
import hmac
import json
import threading
import time

from admin_agent_bridge import AdminAgentBridge, parse_demo_grants
from admin_agent_service import ConfigSnapshot
from service_pool import AdapterSpec, PoolConfig
from .security import private_read

# Code-owned demo policy, not a registered runtime/provider. No network path.
DEMO_CAPS = frozenset(("ai.respond.v1",))
DEMO_ADAPTERS = {"demo.local": AdapterSpec(DEMO_CAPS, "local", False,
                     frozenset(("ai.respond",)), frozenset(("public","local_private")))}


def strict_json(raw):
    def unique(pairs):
        result = {}
        for name, value in pairs:
            if name in result:
                raise ValueError("Duplicate field")
            result[name] = value
        return result
    return json.loads(raw.decode("utf-8"), object_pairs_hook=unique)


def load_demo_pool(path, tenant):
    manifest = strict_json(private_read(path, 32_768))
    pool = PoolConfig.parse(manifest, registered_adapters=DEMO_ADAPTERS,
                           registered_capabilities=DEMO_CAPS)
    if any(entry.tenant_ids != frozenset((tenant,)) for entry in pool.entries):
        raise ValueError("Demo pool is restricted to configured staging tenant")
    return ConfigSnapshot(manifest, DEMO_ADAPTERS, DEMO_CAPS)


class AgentAccess:
    """Server adapter; changed/replaced grant config denies until trusted restart."""
    def __init__(self, store, grants_path, tenant, pool_path=None):
        self.path = grants_path
        self.tenant = tenant
        self.pool_path = pool_path
        raw = private_read(grants_path, 8192)
        grants = parse_demo_grants(raw, tenant_id=tenant)
        self.fingerprint = hashlib.sha256(raw).digest()
        if pool_path:
            self.snapshot()
        self.bridge = AdminAgentBridge(store, tenant_id=tenant, operator_grants=grants,
                                      config_snapshot=self.snapshot if pool_path else None)
        self.lock = threading.Lock()
        self.requests = defaultdict(deque)

    def snapshot(self):
        return load_demo_pool(self.pool_path, self.tenant)

    def handle(self, route, body, *, principal, csrf_verified, reauthenticated_at):
        if csrf_verified is not True or principal is None:
            return 401, {"error":"unauthorized"}
        try:
            raw = private_read(self.path, 8192)
            if not hmac.compare_digest(self.fingerprint, hashlib.sha256(raw).digest()):
                return 503, {"error":"agent_unavailable"}
        except (ValueError, OSError):
            return 503, {"error":"agent_unavailable"}
        # Bound authenticated use (including reads/failed operations); independent of
        # controller's proposal/day limits. Never maintain a client-supplied key.
        with self.lock:
            now = time.monotonic()
            queue = self.requests[principal.operator_id]
            while queue and queue[0] <= now - 60:
                queue.popleft()
            if len(queue) >= 60:
                return 429, {"error":"limit_reached"}
            queue.append(now)
        return self.bridge.handle(route, body, principal=principal, csrf_verified=True,
                                  reauthenticated_at=reauthenticated_at)
