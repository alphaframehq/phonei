# Signed offline skill data updates (development)

Phonei's built-in offline skill policy is unchanged. This local pack manager verifies and atomically caches a compatible signed **data-only** skill index, supports separate explicit activation of the current verified version, and offers rollback. Activated data supplements evidence for existing parameter-free reviewed settings suggestions only. It does not add actions, change permissions, bypass command review, or provide a downloadable generative model. KWS model artifacts are not accepted by this schema; the voice model needs its own explicit compatibility, quality and activation gate.

## Test on a development Android build

1. Open **Settings → Intelligence router → Offline pack manager**. A debuggable development package may verify the signed synthetic test fixtures; a normal release has no provisioned signing anchor and cannot import.
2. Copy the test documents `tests/packs/fixtures/offline-skills-dev-v1.phpack`, `offline-skills-dev-v2.phpack`, and `offline-skills-dev-v3.phpack` to your test device using your own file workflow. These contain only synthetic settings-suggestion weights and a signature. Do not use a production key or user data.
3. Tap **Choose signed pack**, select v1 in Android's single-document picker, and review the verified type/schema, version, SHA-256, signing channel and data row count. Nothing is written until you tap **Install verified data**. The status then says *verified cached pack, not active*. Installing a pack never activates it.
4. Import v2 similarly. v1 is now the previous verified cache. Tap **Roll back previous**, review v2 → v1, and confirm. The maximum accepted version remains 2; reimporting v1 or v2 is rejected. A future newly signed version must be greater than 2. Rollback disables the active data until separately reviewed and activated.
5. Import v3 (new synthetic signed fixture). In **Offline** mode, try 'how to change screen luminance' before activation: built-in evidence alone abstains. In Offline pack manager, tap **Activate verified suggestions**, review the exact v3 digest/version and confirm. The same typed query can now produce a reviewed **Open display settings** suggestion. Review or cancel; no action runs automatically and no saved approval is reused. Ambiguous, negated, private, shared/externally supplied or direct command requests retain their normal host behavior.
6. Tap **Deactivate signed suggestions** to return to built-in evidence only. A verified active selection survives restart only after re-verification; update, rollback or deactivation clears it. Canceling a document selection, review, or rollback does not change state. Malformed, unsigned, incompatible, tampered, unknown-key or stale-version documents are rejected. A selected document URI is not retained or granted persistent access. The app makes no network request, automatically downloads no pack, and uploads no file or telemetry. Android's document picker may itself include installed cloud document providers; choose a local file if desired.

Production key provisioning is a release engineering step. The test public key is accepted only when the actual Android debuggable flag is true **and** the package ID exactly matches one of the two Phonei development packages. The v1/v2 example packs and later v3 update were signed with two separate ephemeral synthetic P-256 keys that were never serialized. Only their fixed public anchors (both development-gated), identifiers and signatures are retained. The repository cannot sign new packs with either key. Release builds must provision their own reviewed public anchor and policy, and must never accept the development anchor.

## Fixed v1 container

An uncompressed, strictly ordered ASCII document with exactly these lines (one final LF, no extra fields or whitespace):

```text
PHONEI-PACK-1
key=dev-fixture-p256-v1
type=offline-skill-index
id=phonei-offline-skills
version=1
schema=1
device=android
minSdk=26
maxSdk=99
bytes=<canonical positive decimal payload length>
sha256=<64 lowercase hex SHA-256>
payload=<canonical standard base64 of UTF-8 data>
signature=<canonical base64 DER ECDSA P-256 signature>
```

The v3 fixture uses the second fixed development key ID `dev-fixture-p256-v2`. The signer signs the exact ASCII bytes from the first line through the LF following `sha256`, using SHA256withECDSA. The entire container is limited to 48,000 bytes and payload to 32,768 bytes; UTF-8, base64 and DER scalar encoding are strict. A document read is bounded and canceled on foreground loss or timeout. The digest and signature must both verify before parsing data. Only the fixed type/ID/device/schema and compatible SDK range are accepted. No ZIP, compression, dynamic path, script, native binary, serialized object, class loader or executable format is involved.

Payload rows are bounded canonical UTF-8, sorted by target then phrase, each form `TARGET<TAB>phrase<TAB>weight<LF>`. At most 64 unique phrases, NFC/lowercase, 1–3 words consisting only of Latin or Devanagari letters/marks (existing EN/Hindi/Hinglish host scope; no mixed-script tokens), max 40 code points, int8 weights 4–7. The target enum is restricted to WIFI, BLUETOOTH, DISPLAY, SOUND, BATTERY, STORAGE, NOTIFICATIONS, CALCULATOR and SETTINGS. These are the existing built-in parameter-free suggestion domains; the pack cannot carry command arguments, action permissions, cues, thresholds, executable code or model instructions. The offline router combines at most the validated feature evidence with existing built-in domains; it never constructs commands from payload text. Host cues, negation, privacy, direct-command precedence, scope, minimum score, domain ambiguity, and fresh review remain unchanged. Conflicting evidence, unreviewed scripts, or hidden-format controls in the active suggestion path cause abstention, not override. Signed data does not change arithmetic/conversion code, action arguments, or the allowed command set.

The app stores the original verified package bytes in a single private Android AtomicFile with current and previous verified versions and a high-water version. All packages are reverified when reading storage; transactions check the version again just before committing. Only previously verified data may be rolled back explicitly, with the high-water mark preserved. Activation binds to exact currently verified version and digest in the same atomic state; legacy cache-only state is migrated inactive. Each install and rollback writes an inactive selection, so there is no silent model switch. Storage errors fail closed, and readback checks the committed state. App data reset or an attacker with privileged modification of app-private storage is outside the persistent anti-rollback guarantee; the format is not a hardware monotonic counter.

## Regression verification

Run the pure `com.phonei.app.OfflinePackTest` from the repository root with `OfflinePackVerifier.java` and `OfflinePackManager.java` compiled in the test runner. Also run `com.phonei.app.OfflineSignedSkillTest` with the actual built-in router and its normal dependencies. Fixed fixtures and the in-memory ephemeral signer exercise development/release trust separation, signature and digest tampering, strict canonical format, model/type/schema/device checks, bounded data, target allowlist, rejection of invalid/duplicated rows, no-write preview, failed atomic write, stale reviews, prior-version rollback and retained high water, explicit activation, stale review rejection, migration, and signed-only evidence under unchanged safety gates. Actual Android source compiles against API 36; installed SAF import/AtomicFile UI behavior still requires the integrated emulator run. No real model, external signing service or network was used. The signed fixture updates a small intent-suggestion table, not a generative or wake-word model.

Platform references: [Android Signature](https://developer.android.com/reference/java/security/Signature), [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files), [AtomicFile](https://developer.android.com/reference/android/util/AtomicFile).
