# Build-tool dependency graph evidence — not an approved build graph

## Old AGP 8.13.2 / Gradle 8.13

The [resolution-only workflow](https://github.com/alphaframehq/phonei/actions/runs/52565726143) used the checksum-verified official Gradle distribution and Gradle's built-in Java resolver without applying AGP. It resolved 126 binary files and produced 181 components / 308 checksum entries. The uploaded artifact ZIP SHA-256 is `4bf792c2846632bcb2b403a727d9561bc450a38a760ac3e43969f9ee486c8fb4`; candidate verification SHA `b97a83acecf61e43bdbdf331ea2871d59b17638fcdb39377a285b1fd8254110f`; lock SHA `4f08fed5909e55c2f714dc04e60b4eb80b94ba624441ab5e4084421263030936`. Earlier [configuration stop](https://github.com/alphaframehq/phonei/actions/runs/52564867197) and [variant-schema stop](https://github.com/alphaframehq/phonei/actions/runs/52565252005) remain in history.

The exact candidate metadata and lock are retained under `agp-8.13.2/` as **CANDIDATE ONLY**. The separate bounded `audit_graph.py` used HTTPS to exact official Google Maven and Maven Central coordinate URLs, never fetched or executed binary JARs, and compared metadata bytes plus independently retrieved publisher module SHA-256 or publisher artifact SHA-256 sidecars. See `audit-result.json` for every artifact's status and source. Results:

| Item | Confirmed | Not confirmed |
|---|---:|---:|
| POM/module metadata bytes | 159 / 182 exact official bytes | 23 timed out |
| JAR SHA-256 | 60 / 126 (10 official module hashes, 50 direct SHA-256 sidecars) | 66 remain TOFU (60 HTTP404 sidecars, 6 timeouts) |
| Declared/inherited license records | 98 / 126 in candidate POM metadata | 28 without a resolved declaration; separate verified AGP root POM declares Apache 2.0, leaving 27 needing additional review |

No observed digest mismatch among the available authoritative metadata/sidecars; absence of a mismatch is not complete trust. The scope does not include independently checking every PGP signature/release source or auditing license obligations beyond declared metadata. Identifiable license declarations include Apache 2.0, BSD, MIT, Bouncy Castle, CDDL/GPL classpath-exception and LGPL; verify exact notices and terms of tooling before execution/distribution. This is the build-tool classpath, not the Android app runtime or a full app SBOM.

**Known security stop:** old resolved `org.apache.commons:commons-compress:1.21` falls in affected ranges for [Apache's CVE-2024-25710 and CVE-2024-26308 advisory](https://commons.apache.org/proper/commons-compress/security.html) fixed in 1.26.0. The existing Android app reader does not package this AGP toolchain dependency. Do not execute the old graph or arbitrarily override individual libraries to pretend a migration is approved. No AGP artifact was executed, no APK was built using AGP, and no installer/signature/release was made.

## Supported alternative candidate

The official [AGP 9.5.3 patch line](https://developer.android.com/build/releases/agp-9-5-0-release-notes) supports current Android Build Tools 36.0.0 and JDK 17; Gradle 9.6.0 minimum/default. Use compile and target SDK 36 for initial Java parity; keeping SDK 36 is independent of newer toolchain availability. The reviewed [Gradle publisher checksum](https://gradle.org/release-checksums/) for the 9.6.1 binary distribution is `9c0f7faeeb306cb14e4279a3e084ca6b596894089a0638e68a07c945a32c9e14`. Official Google Maven metadata examined before resolution:

- AGP 9.5.3 POM SHA `dee29ade82bed203dd7f111adf611cf5f4748df1bf7d26738bb4ddc6a017770c`; module SHA `db3d5b05c656ec40396effe1293298e2b13104e316c4bcb6a19dbafad8c86d05`; publisher declared AGP runtime JAR SHA `1fe359f8e9cd9dcd8d54c4f6547e43a24cf3a968064e34755a472c4eb410adcd`, 12,344,248 bytes.
- AAPT2 Linux `9.5.3-16666295` publisher SHA `fa1014cb1431622d292ef55ba870e75882ea19987bec541698b912f446a2d08f`, POM SHA `969c8502435057e4e55abf0c31de8ae2e915719846e43b0736ce3e8eb6099062`.
- Official `sdk-common:32.5.3`, `sdklib:32.5.3`, `repository:32.5.3` POMs declare Commons Compress 1.27.1; this is above the published known fixes. The resolved graph still must prove the actual selected version and pass complete provenance, license and CVE review. No automatic dependency override was used.

The new branch-only resolution job [commit 886ac78](https://github.com/alphaframehq/phonei/commit/886ac7835d7f5a23f312c743b120990d64930f56) retains the same official pinned actions and read-only scope, verifies exact publisher checksums, resolves without applying AGP, and requires the lock to include a Commons Compress version at least 1.26.0 before candidate evidence upload. The new [resolution-only run](https://github.com/alphaframehq/phonei/actions/runs/52566949459) succeeded: 111 binary files, 163 components, 278 artifact/metadata hashes; actual Commons Compress 1.27.1. Candidate verification SHA `472cc3de98d15de60e882c236b3a9341141638ac1c5e5f330fde58e0618bd1fc`, lock SHA `dda5a066a295351bcee77bbcac63c1326cc205f30fe6fe46733976aaede83a90`, public metadata ZIP SHA `59d21e6e174c5adc228bd635932bd5b9990dd079eae639ba9c689e5ebcf0c6e0`. This is discovery, not approval.

### New candidate independent publisher audit

The exact new graph and bounded per-artifact audit are retained in `agp-9.5.3/`. Reused only identical coordinate + file + SHA evidence from the prior pass, to avoid duplicate requests. Rechecked publisher POM/module/sidecars for remaining entries. No binary downloads or execution in this independent sidecar audit.

| Item | Confirmed | Not confirmed |
|---|---:|---:|
| Metadata bytes | 151 / 167 | 16 timed out |
| Binary SHA-256 | 49 / 111 (17 official module, 32 sidecar) | 62 remain TOFU (54 sidecar HTTP404, 8 timeouts) |
| Declared/inherited POM license | 81 / 110 unique binary coordinates | 29 unresolved (one coordinate provides multiple binary artifacts) |

No observed mismatch. Old Netty/gRPC coordinates are absent in the new resolved lock. Commons Compress actual selection is patched 1.27.1, but the new bundletool 1.18.3 official POM directly declares build-time `org.bitbucket.b_c:jose4j:0.9.5`, also in the resolved lock; the [reviewed CVE-2024-29371 advisory](https://github.com/advisories/GHSA-3677-xxcr-wjqv) covers versions before 0.9.6. This is not part of the existing Android reader/runtime. The ordinary isolated APK assembly proposal excludes bundle/AAB tasks, JWT/hostile inputs, signing, credentials and user data, and requires a separately reviewed risk/exposure decision; reachability is not inferred from the presence of this JAR. Production signing still needs patched/approved mitigation and full vulnerability review.

### Independent strict official byte re-retrieval, no plugin execution

The approved [first strict provenance run](https://github.com/alphaframehq/phonei/actions/runs/52569049286) resolved all 111 selected JARs in 14 seconds in a fresh official-only Gradle cache, with the exact pre-existing verification metadata and dependency lock unchanged. Its post-inspector stopped on absent initial conflict-loser metadata `com.google.errorprone:error_prone_annotations:2.18.0` (the lock actually selects 2.36.0). No mismatch was reported, but no complete audit/license result was uploaded.

The [one approved corrected run](https://github.com/alphaframehq/phonei/actions/runs/52569398828) once again verified the exact distribution/candidate lock/metadata pins and strictly resolved all 111 selected binaries in 11 seconds, without executing AGP. Its inspector checked enumerated selected artifacts/metadata against their exact hashes and classified absent initial unselected metadata explicitly. It then stopped on the stronger full-cache-inventory assertion: unexpected or missing cache artifact outside exact candidate metadata. The log does not identify the additional/discrepant file, so it is not assumed benign. No complete license archive scan/upload occurred. The independent selected artifact byte retrieval is positive evidence, distinct from the 49 publisher SHA-256-confirmed binaries; it does not eliminate the unknown full-cache-inventory condition or certify licenses/CVE exposure. Further retries are stopped. The strict review workflow is branch-only and must not be merged as an automatic main build.

The standalone [AGP9 guarded profile](../AGP9-PILOT.md) prepares the trusted immutable SDK36 Java snapshot but refuses unreviewed graph/license/CVE decisions and failure of actual Linux network namespace isolation. Local namespace preflight failed with netlink Operation not permitted; no AGP class was executed. No real M3 component code or dependency has been introduced.

## Guarded parity proposal (not yet executed)

Freeze an exact Android source commit, approved toolchain graph/verification/independent review SHA values, exact official Gradle distribution, and installed JDK/SDK36 provenance. Resolve **only** the reviewed fixed toolchain graph into a disposable modules cache using strict verification and locking; never regenerate/accept hashes on a build run. Reuse existing pinned reader JAR staging and explicit app variant manifest overlays. Only after the independent graph review is complete, port the guarded build config to the supported AGP version and perform an offline, non-debug unsigned Java parity build. Verify APK package IDs, version/SDK, debug/test-only/security/voice/backup gates, existing six permissions, app/reader DEX classes and reader lock/SBOM/17 resources/notices, no leaked build-tool classes, actual compiled development tester gate, APK size and reproducibility; run source regressions. Publish evidence metadata only, no APK/signing/installation. Any unknown hash, unsupported source, unsafe or unreviewed binary/license/vulnerability or package mismatch stops. Device cold start, real Material3 Compose pilot (SDK36-compatible BOM/metadata and Kotlin runtime reconciliation) and production key/store release are later separate authorized gates.
