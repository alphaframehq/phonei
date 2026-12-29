# Installed reader QA (opt-in)

## State

The synthetic JVM route-policy test, signed API 36 app package build, previous positive-mode QA instrumentation build/alignment/signature match, and offline reader packaging checks have passed. The CycloneDX inventory validates against the official 1.5 schema; four verified runtime JARs reproduce all 17 reader Java resources exactly. Both APKs matched those resource digests and bundled license bytes. Deliberately changed PSL bytes and a changed dependency JAR failed verification, and missing or duplicate fixture paths were rejected before ADB. The positive and unsupported fixtures now live in this public repository as a small inert HTML source file and a transparent 1×1 PNG; their immutable raw GitHub URLs can be explicitly supplied without deploying a server. No emulator was available for this fixture batch, and a controlled redirect endpoint remains unavailable. The entrypoint has no default public URL and does not deploy a server or call a paid API. Do not call any mode a live installed-app pass until its instrumentation result is verified; full mode also requires fixture log verification.

## Build the isolated QA package (no device or fixture access)

```bash
# ANDROID_HOME must include platform 36 and Build Tools 36.0.0.
bash scripts/reader-device-qa.sh --build-only
```

This checks the existing development APK resources, manifest-independent DEX structure, reader license assets and SBOM against the lock; if the app has not been built it builds it locally. It compiles and debug-signs a temporary Android instrumentation APK, checks its alignment and verifies its certificate matches the Play development app. No test APK is delivered or published.

## Positive-only smoke: immutable public repo fixture

The fixture at [tests/reader-device/fixtures/valid.html](../tests/reader-device/fixtures/valid.html) contains only synthetic text, the fixed marker and inert HTML. Raw GitHub may deliver HTML source as `text/plain; charset=utf-8`; that is a supported reader representation. This positive smoke checks approved HTTPS retrieval, marker/source visibility and a local analysis draft, not HTML extraction when the server serves plain text.

Verified immutable fixture (commit `a8e413e463c7b88e4894dc8b743b1e2fe7259002`): HTTP 200, `Content-Type: text/plain; charset=utf-8`, no Content-Encoding or redirect, 268 bytes, marker present, SHA-256 `7ff73db6489f099e130bde7f4e4ff3f5b0a04c097c21da2bcb2583a3a10fdb15`. The ordinary cloud availability preflight passed; a direct production-JVM preflight could not resolve the hostname in that cloud environment (before any connection). No DNS/TLS safeguard was bypassed. The final positive-only test package compiled, aligned and matched the target app signing certificate. Installed-device retrieval remains pending.

On the dedicated emulator, use this exact published raw URL:

```bash
export PHONEI_QA_VALID_URL='https://raw.githubusercontent.com/alphaframehq/phonei/a8e413e463c7b88e4894dc8b743b1e2fe7259002/tests/reader-device/fixtures/valid.html'
# Optional local fixture preflight: confirm HTTP 200 and text/plain or text/html.
curl --fail --silent --show-error -D - -o /dev/null -H 'Accept-Encoding: identity' "$PHONEI_QA_VALID_URL"

export ANDROID_SERIAL=emulator-5554
export PHONEI_READER_QA_RESET_DEV=1
bash scripts/reader-device-qa.sh --run-positive
```

Only an explicit 40-hex immutable repo commit URL for this exact fixture is accepted; branch/ref URLs and other paths/hosts are refused before ADB. This mode runs two UI cases (approval cancellation; then positive preview and unsent analysis draft) and expects `PHONEI_READER_QA_PASS cases=2`. It builds a fresh development app, resets only the development app on the explicitly authorized dedicated emulator, and never invokes any negative or cloud AI action. No remote fixture request is added to baseline source checks or build-only mode. The raw repository path is source-controlled, but GitHub CDN request logs are not available here; this positive-only run is a UI smoke, not proof of zero hidden network requests.

## Positive plus unsupported-media smoke (no redirect)

The separate [unsupported.png fixture](../tests/reader-device/fixtures/unsupported.png) is a valid transparent 1×1 synthetic PNG containing no personal data. Its immutable raw GitHub response was checked explicitly: HTTP 200, `Content-Type: image/png`, no redirect or Content-Encoding, 68 bytes, SHA-256 `2aa4fa20701cdd6d8d56046069001186b5267e3ee7d0ef618ad2f4a683723e11`. This is an unsupported media case, not an HTTP error case.

On a disposable API 30/36 English-language emulator, opt in to both repo-controlled fixtures:

```bash
export ANDROID_SERIAL=emulator-5554
export PHONEI_READER_QA_RESET_DEV=1
export PHONEI_QA_VALID_URL='https://raw.githubusercontent.com/alphaframehq/phonei/a8e413e463c7b88e4894dc8b743b1e2fe7259002/tests/reader-device/fixtures/valid.html'
export PHONEI_QA_UNSUPPORTED_URL='https://raw.githubusercontent.com/alphaframehq/phonei/6b4055fe68a46b1a45f39d7f1f97aad029486b51/tests/reader-device/fixtures/unsupported.png'
bash scripts/reader-device-qa.sh --run-positive-unsupported
```

Expected: `PHONEI_READER_QA_PASS cases=3` (approval cancellation, valid preview/local draft, then explicit unsupported-media refusal). Only immutable 40-hex commit URLs for the exact `valid.html` and `unsupported.png` fixture paths are allowed in this mode, with no redirect probes, private endpoints, user data, browser/source handoff execution, or AI sends. The test accepts the reader's unsupported-media dialog only, not generic unavailable or a preview. The approved main CI positive-only job remains unchanged; this pair mode is opt-in and not added to any automatic network step.

The PNG MIME/hash and an explicit synthetic `image/png` representation rejection (31 representation assertions passed) were checked, and the updated instrumentation source was type-checked against official API 36. The live installed-app unsupported case remains pending until an actual emulator run; the cloud fixture availability preflight is not that result.

## Full mode fixture contract

Prepare four small inert responses at an already-owned, normally resolving, publicly hosted HTTPS domain, port 443, with valid public TLS, no auth, no query parameters or secrets, no compression, and no access to private services. Use distinct simple paths:

| Path role | Expected response |
| --- | --- |
| Valid | HTTP 200, `Content-Type: text/html; charset=UTF-8`, plain HTML under 2,000 characters containing the visible marker `PHONEI-READER-QA-VALID`; no scripts, images, forms or redirects. |
| Redirect | HTTP 302 (or other 3xx) with an absolute or same-host relative Location to the inert redirect target. |
| Redirect target | HTTP 200 static text containing `PHONEI-READER-QA-REDIRECT-TARGET`; the test must not request this page. |
| Unsupported | HTTP 200, `Content-Type: application/json`, small inert JSON (not HTML text). |

No fixture response should perform a side effect, offer a login, contain personal information or embed an action. Do not point these checks at private or unfamiliar endpoints. This repository does not host these fixtures; arrange the controlled fixtures before the opt-in run.

## Run on an English-language development emulator only

Use a dedicated disposable API 30 or API 36 Android emulator. The explicit reset flag authorizes clearing only the Play development app package on that emulator. The script refuses a non-emulator device and performs no cloud AI request. Replace the example placeholders with your own controlled HTTPS host before running.

```bash
export ANDROID_SERIAL=emulator-5554
export PHONEI_READER_QA_RESET_DEV=1
export PHONEI_QA_VALID_URL=https://your-controlled-host.example/reader-valid
export PHONEI_QA_REDIRECT_URL=https://your-controlled-host.example/reader-redirect
export PHONEI_QA_UNSUPPORTED_URL=https://your-controlled-host.example/reader-unsupported
bash scripts/reader-device-qa.sh --run
```

Expected instrumentation result: `PHONEI_READER_QA_PASS cases=4`. The runner first rebuilds the target app and packages the separate QA instrumentation. It checks:

1. The public-read approval dialog can be cancelled, leaving the app ready without a preview.
2. A valid static page approved with **Read once** shows the fixture marker and source URL; **Use page text** produces an editable, source-labelled **analysis only** draft. The test never taps Analyze, Send once, or Open source.
3. A 3xx response is reported as a redirect, not a preview, with only a separately reviewed source handoff available. The browser is not opened.
4. An unsupported media response is reported as such, without turning it into a preview or opening a browser.

Review the controlled fixture's request log for this test run before marking the live gate passed: valid exactly once after approval (cancel generated no request), redirect exactly once, unsupported exactly once, and redirect target zero. The UI assertions alone cannot prove the absence of a hidden HTTP request. Do not log user content or credentials. Public-server fixture availability or TLS/network failure should fail the test, not falsely pass a fallback.

Physical-device validation, timeout/cancellation behavior on active networks, and negative TLS hostname/certificate tests are separate release checks. No live private-network tests are required or authorized by this entrypoint.

## Offline reproducible package checks

`deps/reader-sbom.cdx.json` is a CycloneDX 1.5 inventory of the reader's resolved dependency graph. Wrapper metadata entries are marked excluded from executable runtime; all packaged Java resources have a fixed origin coordinate and SHA-256 in `deps/reader-resource-lock.json`. The embedded PSL file is separately recorded as MPL-2.0, with its exact tagged source reference. The test does not claim this reader-only SBOM is an exhaustive SBOM of the entire app or Android platform.

Verify actual artifacts with:

```bash
python3 tests/reader/verify_reader_packaging.py \
  --apk build/play.apk --apk build/direct.apk \
  --deps build/run.YOUR_RUN/reader-deps/jars
```

The optional --deps path must be the prepared runtime JAR directory. This rechecks all four byte-size/SHA-256 pins and reconstructs the Java resource inventory directly from those JARs. It checks every locked reader resource byte-for-byte in both APKs, no duplicate ZIP members, no raw JAR/class files, contiguous DEX output, and exact license/notice assets. Existing `build.sh` continues to check app package IDs, permissions and signatures; use `apksigner verify` and `zipalign -c 4` for independent Android signature/alignment checks. A metadata-only SBOM match is not a vulnerability scan. Schema reference: [CycloneDX 1.5](https://github.com/CycloneDX/specification/blob/master/schema/bom-1.5.schema.json).
