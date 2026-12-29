# Optional exact streaming ingress review gate

## Verified scope

The checked-in `infra/staging/nginx.conf.template` remains the original
**deny-by-default** loopback fixture. It still denies
`/v1/ai/respond/stream`, Admin, activation and unknown routes. No host,
certificate, active NGINX config, firewall, systemd unit, runtime bundle or
public listener is changed by this gate.

`infra/render_stream_ingress.py` is a test/review-only deterministic renderer.
It validates the exact reviewed default template SHA-256 before adding a
separate exact POST-only streaming location and dedicated connection budget.
An unknown template revision fails closed. The renderer requires an explicit
opt-in and creates a new private file only in an owned, non-symlinked,
mode-0700 review directory under `/tmp`, refusing overwrite:

```sh
review_dir=$(mktemp -d /tmp/phonei-ingress-review.XXXXXX)
python3 infra/render_stream_ingress.py --enable-local-stream-fixture \
  --output "$review_dir/streaming-review.conf"
```

This output is not an installed configuration or permission to deploy.
The runtime itself also requires revocable installation sessions, the
operator's explicit compatible streaming profile for the selected model,
and `PHONEI_ENABLE_TEXT_STREAMING=1`; it remains disabled by default. Client
review/consent, auth, quota and dedupe gates remain unchanged.

## Ingress policy

- The optional route matches only raw `/v1/ai/respond/stream` and POST.
  Even a normalized alias, encoded separator, double slash or query marker
  is rejected. Existing loopback-only TLS origin and exact host check, fixed
  local gateway target, header/body/time bounds, no access logs and private
  route denials are preserved.
- Requests are buffered at ingress and validated by the gateway before provider transmission;
  responses disable proxy buffering, cache and gzip. The edge ignores
  upstream attempts to change `X-Accel-Buffering` and permits client
  disconnect to cancel the connection. No upstream retries, automatic
  fallback, redirects or alternate target. Existing inherited header
  stripping and fixed Host remain.
- Read inactivity is 35 seconds, exceeding the current runtime's bounded
  first-meaningful-text interval. The gateway owns its actual total/body/
  stream deadlines; a proxy read timeout is not a total deadline. The
  edge bounds connect, write and client-send inactivity too.
- The location repeats both original per-IP and total connection limits
  because NGINX location-level `limit_conn` replaces inherited limits.
  It adds a conservative review-only stream budget of 2 total and 1 per
  IP, leaving room for other requests. The gateway independently enforces
  installation-scoped concurrency, quotas and durable dedupe. This is
  not multi-tenant fairness; clients behind shared NAT may hit the
  conservative test limit, and production settings need load review.

## Local synthetic verification

```sh
PHONEI_TEST_NGINX=<trusted-local-nginx-executable> \
  python3 -m unittest discover -s infra -p test_stream_ingress.py -v
```

Six tests passed in the scoped local review fixture: deterministic
renderer, fail-closed template revisions and private temporary output/no overwrite; actual `nginx -t` and local
TLS reverse proxy tests keeping default stream deny and rejecting alias,
query, method, wrong Host, Admin and activation; first real text delta
before upstream completion; concurrent second-installation IP-limit
429 without consuming quota; paused consumer disconnect closing the
stalled synthetic TLS upstream, followed by a new request reusing
edge/gateway capacity. The preceding gateway tests separately verify
tiny-buffer write backpressure and incomplete output instead of false
completion. The test fixture creates temporary certificates and loopback
ports and stops the local process; no provider, internet-facing endpoint,
production credentials or deployment.

Actual external TLS/edge/DNS, request ambiguity and header abuse under
production proxy version, global load/fairness and replica coordination,
sustained slow-client load, mobile HTTPS streaming/voice acceptance,
approved live model budget/cancellation semantics, and independent
security/deployment approval remain release gates. Do not use this
review-only renderer to expose a private service publicly.
