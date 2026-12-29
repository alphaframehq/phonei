# Isolated production-shape and official build parity
     
**Not a release, not an installable app.** This additive project does not replace `build.sh`, `check.sh`, CI, or the current development APK. It never creates a signing key, accesses a production keystore, signs, publishes, or installs an APK. There is no automatic network call in the preparation/comparator/verification entrypoints. The optional, isolated official AGP build is offline-only and fails closed without independently reviewed toolchain metadata and cache.

## Verified current baseline and blocker
     
The current legacy packaging runner sets AAPT2 `--debug-mode`, uses `com.phonei.app.dev` and `com.phonei.app.direct.dev`, and signs with the development key. It is intentionally not a production release path. Both proposed production IDs are separately scoped: `com.phonei.app` and `com.phonei.app.direct`, not updates to the development packages. The production-shaped comparator uses the same approved permissions/components in both variants; the Direct flavor does **not** gain privileged automation.
     
The exact immutable source snapshot `31a20180d743b8a68c62bed7ae53546cff6aa82a` was prepared with the existing approved reader dependency cache and official installed Android API 36/Build Tools 36.0.0. The full Java source compiled, D8 release DEX and AAPT2 resource APKs were assembled and aligned without debug-mode or any signing. The illustrative version code `4`, name `0.4.0` is test metadata only, not an assigned publication version.

| Candidate | APK bytes | SHA-256 | Debug / signing |
|---|---:|---|---|
| Play shape | 1,239,783 | `bdf1661f500ae8f73882c52c306b4a10fdbeb3d2a0498521a8222c4c869534d9` | false / unsigned |
| Direct shape | 1,239,783 | `6afdd7ff49736e17f97aea71d24de3569aebe01f4064dea9cae8d6ea18cd6bbe` | false / unsigned |

Two independent full source builds produced byte-identical Play and Direct APKs (same hashes above). The four synthetic offline policy/tamper tests passed, covering archive traversal/link refusal, signature-member refusal, source/build/JAR mutation refusal and strict dependency verification metadata. A separate verifier run rejected four mutated real manifest fields (package, debug, permission and exported receiver) and an existing signed development APK; parsed both compiled backup-policy rule fixtures successfully. Both retained target API 36, minimum API 26, the six exact existing permissions, launcher/assist/share intent filters, non-exported microphone service and reminder, permission-gated Android 12+ voice services, disabled recognition compatibility component, backup disabled and cleartext disabled. The actual compiled JVM development-provider predicate passed 12 package/flag assertions. The provider tester classes remain in DEX, but both production package identities make its existing runtime gate false regardless of debug flag. This is not a claim that the classes were stripped or a device UI test. All four locked reader JAR byte/SHA pins, reader SBOM, all 17 runtime Java resources, license notices and DEX packaging passed the existing independent verifier. No actual device, account or live provider was exercised. The separate backup-rule delta should also be included in the next frozen integration source. When explicit backup rules are present in the source manifest, the verifier checks actual compiled legacy and cloud/device-transfer exclusion XML and their resource references.
     
**AGP status: blocked, not a migrated build.** The old 8.13.2 graph has since resolved in a controlled workflow, but independent verification is incomplete and its Commons Compress 1.21 build-time dependency has known security advisories. See [graph evidence and current supported-toolchain comparison](graph-evidence/README.md). Do not execute this old graph. The guarded runner additionally rejects the vulnerable selected version and requires an explicit reviewed record; the future 9.5.3 candidate needs a separate complete review before the runner can migrate. Official Gradle 8.13 binary ZIP (136,983,045 bytes) was obtained from the official distribution endpoint, checked against published SHA-256 `20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78`, then extracted and executed only to verify Gradle 8.13/JDK 21.0.13.1. AGP 8.13.2 official Google Maven metadata URLs returned HTTP 200 in the availability check; a separate Gradle resolution-only project using its built-in base plugin, not applying AGP, failed before retrieving the first AGP artifact because the approved environment proxy connection was refused. No complete lock/verification metadata was generated or trusted. Official metadata independently retrieved later by HTTPS identifies AGP JAR SHA-256 `e494f7ce75ca6c1abff301d4a70b18fdd3d6af855875f4f85082bb7608f041de` (13,116,808 bytes) and AAPT2 Linux `8.13.2-14304508` SHA-256 `839609d6d776d6dd60a02aa577d97193ce3e650cf1deaabf062321e23bbd6bf6`. The guarded runner requires both. The separately authorized [research-branch-only workflow](https://github.com/alphaframehq/phonei/actions/runs/52564867197) verifies the official distribution and metadata before collecting a candidate graph without applying AGP. Initial run passed the download/checksum step but stopped because Gradle forbids built-in fail-on-dynamic-versions together with dependency locking; the narrowly corrected resolver rejects dynamic/range/snapshot versions explicitly while retaining its exact lock. The [one approved retry](https://github.com/alphaframehq/phonei/actions/runs/52565252005) passed the distribution/metadata hash step again but stopped at JVM variant attribute selection (a resolution-only base-plugin configuration has no standard Java compatibility rule for AGP JVM11 artifacts consumed by a JDK17 configuration). No full graph/lock was produced, no artifact upload occurred, and no AGP bytes were executed. The next resolution-only design to review would use Gradle's built-in Java ecosystem attribute schema, still without applying AGP. Further retries are not automatic. Any future produced output remains review evidence, not a reviewed dependency lock. No unverified plugin was executed, no alternate proxy or TLS bypass was attempted. The `run_agp.py` command therefore requires the missing reviewed graph/cache rather than pretending migration is complete. No AGP-built APK size or cold-start measurement exists.

## Prepare an exact tracked source snapshot

Python 3.11+, Git, a separate directory for generated evidence, a trusted installed JDK 17+ (the comparator was tested with 21), Android SDK 36 platform revision and Build Tools 36.0.0, and an existing cache with the exact four reader runtime JARs from `deps/reader-lock.json` are required. No project change, git checkout, remote fetch, signer or external account is used. The 40-hex commit must already exist in the local repository object store.

```sh
python3 build-parity/test_parity.py
python3 build-parity/prepare.py \
  --repo /path/to/local/phonei --commit YOUR_REVIEWED_40_HEX_SHA \
  --out /path/to/new-isolated-source \
  --reader-cache /path/to/verified-reader-jars \
  --version-code 4 --version-name 0.4.0
```

The preparer reads only the tracked source paths from `git archive`, refuses links/traversal or an existing output, validates the original manifest security flags and catalog, verifies and stages the reader class JARs and exact Java resources, and writes a fingerprinted source/build input inventory. It preserves the original application permissions, components and backup policies. Manifest overlay changes are confined to package identity, version, label, and explicit unsigned/non-debug candidate flags; the tracked manifest is unchanged.

## Legacy unsigned comparator (works with existing SDK/JAR cache)
     
```sh
python3 /path/to/new-isolated-source/build-parity/legacy_unsigned.py \
  --project /path/to/new-isolated-source/build-parity \
  --sdk /path/to/sdk --java-home /path/to/jdk \
  --out /path/to/new-comparator-output
```

The output must be new and outside the prepared source. It verifies the snapshot fingerprints before compiling, independently rebuilds the reader staging from locked JARs, compiles and runs the production-provider gate test, invokes D8 release + AAPT2 + zipalign, and verifies the two unsigned shapes using a manifest tree parser and exact permission/component allowlists. It checks archive integrity and refuses v1 and APK signing-block material, preserves receiver/voice flags and reader license/resources, and records artifact SHA-256, the source commit and local toolchain fingerprints (not publisher attestations). The script does not invoke any signing or install command. The original app has only its existing platform/native Java views here, not the future Compose UI.

Run independent packaged verification after assembly:

```sh
python3 /path/to/new-isolated-source/build-parity/verify.py \
  --project /path/to/new-isolated-source/build-parity --sdk /path/to/sdk \
  --play /path/to/new-comparator-output/play-unsigned.apk \
  --direct /path/to/new-comparator-output/direct-unsigned.apk
```

The APKs are not suitable to sideload or submit to a store. Use only synthetic/disposable data during later authorized install tests.

## Resume official AGP parity (only after reviewed dependency graph)

Pin **AGP 8.13.2** (officially compatible with SDK through 36.1, JDK 17 minimum, R8 support for Kotlin 2.3) and **Gradle 8.13**. Stay at compile/target SDK 36 for the first parity. The standalone project uses the original Java source, XML resources and assets, verified reader class jars and separated exact resources, production flavor IDs, no signing config, and no UI rewrite. The distribution hash comes from [Gradle official distribution checksums](https://gradle.org/release-checksums/). [AGP 8.13 release notes](https://developer.android.com/build/releases/agp-8-13-0-release-notes) specify this compatibility. Use only Google's official Maven repo and Maven Central.
     
Before invoking AGP:
     
1. Acquire the official Gradle binary ZIP and verify its published SHA-256 before extraction/execution.
2. In a disposable **resolution-only** project (see the [standalone resolution-only project](https://github.com/alphaframehq/phonei/tree/1a1165be685fd0e5e2bb165580b6f27dd21f8e53/build-parity/toolchain-resolution) on the research branch, not the main build), resolve the exact plugin runtime graph without applying AGP; generate candidate dependency lock and SHA-256 metadata, including POM/module metadata. Review artifacts against publisher metadata and signatures/checksums where available. A generated verification file alone is trust-on-first-use, not proof of origin. Include every AGP platform-specific AAPT2/tool needed for the build. Disallow dynamic versions, arbitrary mirrors, broad trusted-artifact/ignored-key rules, unverified extra plugins, and unknown repositories.
3. Preserve the dedicated trusted `caches/modules-2` and reviewed toolchain dependency lock and verification metadata. Record SHA-256 of the reviewed files independently, and have the same approval/verification for any additional required metadata. A resolver failure or new/missing artifact is a **stop gate**, not permission to disable verification.
4. Invoke the following with explicit audited inputs (not the failed or empty metadata generated by the previous blocked attempt). The wrapper copies only the reviewed modules cache into a fresh Gradle home, validates the official distribution, requires SHA-256 for every metadata artifact and exact AGP 8.13.2 pin, runs Gradle offline with strict dependency verification, then independently verifies the unsigned artifacts and compiled predicate. No initialization scripts, signing or store access.

```sh
python3 /path/to/new-isolated-source/build-parity/run_agp.py \
  --project /path/to/new-isolated-source/build-parity --sdk /path/to/sdk \
  --java-home /path/to/jdk --gradle-zip /trusted/gradle-8.13-bin.zip \
  --modules-cache /trusted/dedicated-gradle-home/caches/modules-2 \
  --verification-metadata /trusted/reviewed-verification-metadata.xml \
  --verification-sha256 VERIFIED_64_HEX_SHA \
  --graph-lock /trusted/reviewed-gradle.lockfile --graph-sha256 VERIFIED_64_HEX_SHA \
  --review-record /trusted/independent-review-record.json --review-sha256 VERIFIED_64_HEX_SHA
```

The separately approved review record must explicitly attest artifact publisher/signature verification, metadata checks, licenses and build-tool vulnerability review, and bind the exact verification/lock SHA-256 values. It is not generated automatically from candidate evidence. No such approved record exists for the old graph. The AGP path has not yet executed a valid build. It may need exact resource-merger/packaging fixes once verified dependencies are available; do not alter the reader resource verifier to hide a mismatch. Compare both flavor packages and all checks against the comparator, then build development variants for disposable emulator UI regressions, backup validation, API 26/30/36, and signed update tests only after separate key/device authorization. Do not alter the legacy CI/build path until these are green. R8 optimization and Play `bundlePlayRelease` are later controlled gates.

## Industry-grade native UI after build parity

The original approved phone-side reference is [Phonei UI design](../docs/design/phonei-ui-preview.html). Keep application logic, device action/approval contracts, research, gateway, routines, privacy, voice and learned routes in their Java modules. No WebView or web mock replaces the native app.

- Official [Material Components Android Views 1.14.0](https://github.com/material-components/material-components-android/releases/tag/1.14.0), [tagged integration guide](https://github.com/material-components/material-components-android/blob/1.14.0/docs/getting-started.md), [tagged dependency catalog](https://github.com/material-components/material-components-android/blob/1.14.0/gradle/libs.versions.toml), and [Apache-2.0 license](https://github.com/material-components/material-components-android/blob/1.14.0/LICENSE) show a stable Java-compatible Material3/Expressive native kit, min SDK 23, AppCompat + theme integration, many AndroidX AARs, and resource macros. It fits API 26 devices but is now in [maintenance-only mode](https://github.com/material-components/material-components-android/blob/master/README.md). Do not manually unzip AARs into the current tiny javac/D8 runner.
- The long-term official direction is [incremental Jetpack Compose migration](https://developer.android.com/develop/ui/compose/migrate/strategy) using [Compose Material 3](https://developer.android.com/jetpack/androidx/releases/compose-material3), with a real MaterialTheme, accessibility semantics, stable event callbacks and screen-level components. Current published stable Material 3 is 1.5.0, but [Compose tooling guidance](https://developer.android.com/develop/ui/compose/setup-compose-dependencies-and-compiler) says Compose 1.12+ needs compile SDK 37/AGP 9; first resolve an SDK36-compatible stable BOM and compiler pair, checking all AAR metadata instead of pinning latest blindly. AGP 8.13.2 supports Kotlin 2.3; verify exact Compose compiler and runtime compatibility, transitive Kotlin with reader JARs, Apache/other artifact licenses and the full dependency verification inventory before installation. No Compose dependencies are installed here.
- Once parity is green, pilot a single real ComposeView screen with the original design's hierarchy and actual app callbacks; use Material3 Surface, Text, Button/IconButton, cards, TextField, modal sheet/dialog/nav components where appropriate, preserving accessible names, keyboard/IME, RTL, scaling/reflow, high contrast, dark/light and permission review. Replace screen-by-screen, not a whole logic rewrite. Check screenshot and accessibility tree at API 30/36, physical API 26 minimum/ OEM and >200% font, instrumentation, cold start, memory, and APK/AAB download size after R8 against the comparator. No claim about Compose APK cost until measured.

## Signing, updates and release boundaries

Android requires compatible package identity/signing certificate lineage and version progression for in-place updates ([application ID](https://developer.android.com/build/configure-app-module), [app signing](https://developer.android.com/studio/publish/app-signing), [versioning](https://developer.android.com/studio/publish/versioning), [Play updates](https://developer.android.com/google/play/app-updates)). The existing debug packages are deliberately different identities. A release package will not inherit their private app data automatically. Do not tell users to uninstall, clear data, copy private storage, bypass Android signature checks, restore revoked tokens, or migrate wake/audio/personal history without a separately reviewed opt-in export/import flow. Keep existing user installations intact until that migration is safely designed.

Before signing any real production artifact, establish who owns the application ID and existing certificate/lineage, select a version code higher than any actual published version, verify it against the intended store/channel and approved key fingerprint, protect and back up the key separately, and authorise any signing action through the owner. Never use the default debug certificate/password for distribution, create a new real key implicitly, commit key files, log passwords, or substitute one variant's certificate. For Play, provision the appropriate Play App Signing/upload key and build the required [Android App Bundle](https://developer.android.com/guide/app-bundle); for direct distribution, use the authorized private release key, validate signature/lineage with official `apksigner`, and separately verify a synthetic upgrade on disposable devices before delivery. Check current [Play target API rules](https://developer.android.com/google/play/requirements/target-sdk) at release time, alongside store policy/privacy, backend auth/hosting, physical wake/battery/TLS and UI acceptance. An unsigned artifact passing this comparator is only a local build milestone, never evidence those release gates passed.
