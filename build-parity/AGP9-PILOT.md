# AGP 9.5.3 Java parity pilot — prepared, not run

This profile is an additive candidate, not a production or Material3 build. The legacy unsigned comparator remains independent and byte-reproducible. AGP 9.5.3 / Gradle 9.6.1 official resolution-only graph succeeded; its actual Commons Compress 1.27.1 resolves the old graph's identified issue, but the new graph is still missing independent publisher hashes/license evidence and has a bundletool build dependency advisory. Read [exact graph evidence](graph-evidence/README.md). No new code replaces Phonei's existing Java native screens, routes, approval, voice or cloud logic.

## Actual verification so far

- Official distribution root pins and resolution-only graph verified; candidate metadata and selected lock persisted, never applied AGP.
- Independent publisher-sidecar/module audit: 151/167 exact metadata, 49/111 binary SHA256 independently confirmed, 62 binary hashes require official-byte recheck; declared license labels found for 81/110 unique binary coordinates. No observed mismatch, but review is incomplete.
- Exact source `31a20180d743b8a68c62bed7ae53546cff6aa82a` prepared with compile/target 36 and min26, two variant identity/manifest overlays and 17 verified reader resources. Source/staging fingerprints and three synthetic review/lock/CVE gate tests passed; exact new candidate graph metadata and lock accepted structurally, actual missing review rejected.
- Local namespace preflight with inert `true` failed at bringing up loopback in a new user/network namespace (netlink Operation not permitted). **No AGP plugin executed.** Do not use sudo, networking fallback or otherwise bypass this stop. A separately approved dedicated CI/workspace with usable network namespace or equivalent independently reviewed isolation is needed.

## Prepare (no framework execution)

```sh
python3 build-parity/test_agp9_guard.py
python3 build-parity/prepare_agp9.py \
  --repo /path/to/local/phonei --commit EXACT_REVIEWED_40_HEX_SHA \
  --reader-cache /path/to/verified-reader-jars --out /path/to/new-agp9-source \
  --version-code 4 --version-name 0.4.0
```

The test version is not a release version. The preparer snapshots exact tracked source with the existing reader JAR/hash pipeline, changes only the isolated Gradle DSL's AGP pin and provenance (Gradle 9.6.1), retains original Java sources/XML/assets and conservative manifest overlays, and copies the guarded runner into the staged project. Neither current build.sh nor CI nor the app source is rewritten. The AGP9 DSL is a candidate for actual compatibility testing, not an executed build.

## Explicit review before any plugin code

The separately approved [strict provenance review](https://github.com/alphaframehq/phonei/actions/runs/52569049286) and [one narrow corrected run](https://github.com/alphaframehq/phonei/actions/runs/52569398828) both independently retrieved the selected 111 binaries with strict verification and unchanged exact lock in 14s and 11s. The first inspector refused absent unselected initial POM metadata; the corrected inspector verified enumerated selected entries and explicitly classified absent unselected metadata, but stopped on a full-cache-inventory discrepancy outside candidate metadata. No license scan/upload or AGP application occurred, no further retry authorized. The exact discrepant cache file was not recorded, so it is not assumed benign. Review remains incomplete and execution disallowed.

The branch-only review source is [provenance-review](https://github.com/alphaframehq/phonei/tree/be90261edfbf80226edaf9bae80f6fd0d751c1d6/build-parity/provenance-review). Its design is resolution-only: fixed official Google Maven/Maven Central group mapping, exact candidate checksum and graph lock, no regenerated/accepted hashes, fresh isolated Gradle home and checksum-verified distribution, no AGP plugin application. It independently verifies actual retrieved JAR/POM/module bytes against the prior candidate and inspects bounded archive LICENSE/NOTICE indicators as inert data. An independent exact official byte recheck is distinct from a publisher signature. It still requires human review of licenses/unknowns, relevant CVEs, exact source and trusted execution boundary. No JAR/cache/signing material is uploaded.

For **non-signing isolated APK Java parity only**, the review record must be independently approved (not produced by the candidate workflow) and bind these exact source/metadata/lock hashes, the AGP/Gradle profile, complete binary and metadata provenance, license and build-tool CVE exposure review, dedicated disposable workspace with no user data/credentials, trusted immutable source and no external/JWT/hostile input, and the explicit scoped bundletool/jose4j decision. The record's status must be `reviewed_for_unsigned_isolated_java_parity`, and `production_signing_approved` must be false. The guard checks the full exact field set; see `validate_review`. No such actual approved review record is provided here. Candidate evidence must never substitute for it.

If the reviewed fixed graph/cache and explicit approval are available, the gated entrypoint is:

```sh
python3 /path/to/new-agp9-source/build-parity/run_agp9.py \
  --project /path/to/new-agp9-source/build-parity \
  --sdk /path/to/sdk36 --java-home /path/to/jdk \
  --gradle-zip /trusted/gradle-9.6.1-bin.zip \
  --modules-cache /trusted/verified-gradle-home/caches/modules-2 \
  --verification-metadata /trusted/exact-reviewed-verification-metadata.xml \
  --verification-sha256 472cc3de98d15de60e882c236b3a9341141638ac1c5e5f330fde58e0618bd1fc \
  --graph-lock /trusted/exact-reviewed-gradle.lockfile \
  --graph-sha256 dda5a066a295351bcee77bbcac63c1326cc205f30fe6fe46733976aaede83a90 \
  --review-record /trusted/independent-reviewed-pilot-record.json \
  --review-sha256 EXACT_APPROVED_REVIEW_SHA256
```

No network or plugin execution before the review and namespace gates. The runner verifies actual approved distribution, exact graph/metadata hashes, approved profile, source/staging fingerprints (change requires a new review), refuses unknown/mismatched security selections, copied cache links/special files, and any missing review decision. It requires a new Linux user/network namespace with loopback enabled; no `sudo` or online fallback. It strips host HOME, credentials, proxy/init and Java/Gradle environment options by passing an explicit environment, copies only the reviewed modules cache, sets Gradle --offline strict verification and runs ONLY assemblePlayRelease/assembleDirectRelease. This is network isolation, not a filesystem sandbox; the host/workspace must itself be separately reviewed disposable and contain no credentials/user data. No JWT, bundle/AAB, store, signature, device install or provider action.

Verify actual unsigned APK manifests, package identity, debug/test-only false, exact permissions, backup/cleartext/service boundaries, reader resources/notices/SBOM, compiled API tester predicate, package integrity and size. Compare against the known reproducible comparator and run source regressions; if packaging/D8 class paths or resource differences occur, stop and resolve under review. A network, review, graph, hash or package failure is a stop gate. No output path becomes an installable production artifact. Cold start, emulator/physical UI, data upgrade, signed release and store/AAB are separate later authorization.

## Native UI next only after actual Java parity

Follow the original approved Phonei visual reference in `docs/design/phonei-ui-preview.html`, not a web mock. Official Jetpack Compose Material3 is the maintained direction. Choose a stable SDK36-compatible BOM by actual AAR metadata verification (Compose UI 1.12+ requires SDK37/AGP9 rather than blindly selecting latest). Verify exact compiler/plugin compatibility with AGP9.5.3's Kotlin2.2.10 baseline, Kotlin app-runtime resolution relative to reader's pinned Kotlin1.9.10 and all AndroidX licenses/checksums before adding a dependency. Compile/target SDK36 stays until separate target review. Use a single ComposeView/M3 screen with Java MainActivity/domain state and typed callback events, no duplicated command, persistence, permissions, wake or gateway engines; test real button/dialog/nav flows and accessibility/IME/RTL/theme before screen-by-screen native migration. No Compose dependency or UI skeleton has been executed/added here because Java parity is still blocked.
