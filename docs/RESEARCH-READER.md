# On-device research preview

> **Transport verification status:** The reader now uses a dedicated direct HTTPS client whose route selector receives only the exact approved DNS-candidate snapshot, without reconnecting by hostname. JVM synthetic-socket tests verify this connection-selection boundary, and the reader also checks the connected peer before sending HTTP. This is not a network sandbox or a claim about device routing/VPN behavior. The isolated API 36 source compilation and both signed development variants passed; real Android HTTPS and emulator integration still require validation.

## First preview

1. Open Phonei's chat and enter `read https://example.org/` (substitute a public HTTPS page you want to read).
2. Check the complete URL in **Read public web page?**, then tap **Read once**. The phone requests the page directly. The website sees your connection; Phonei does not contact the AI gateway for a preview.
3. Look at the source URL and the plain-text preview. Tap **Open source** to review a separate browser handoff, or **Close** to leave it on the phone.
4. For AI analysis, long-press the preview text, adjust the selection, then choose **Use selected text**. The bottom button can instead use the full short preview or the first 2,000 characters. Confirm replacement if you already have a draft. The excerpt is editable before you send.
5. If you're in cloud mode with a configured AI server, tap Send, check the excerpt and server in **Send to cloud AI?**, then choose **Send once** or **Cancel**. This sends only the reviewed draft as analysis input; the source URL and any unselected page text stay on the phone. Text from a preview cannot run a command. Local previews do not require cloud setup.

## Supported sources and limitations

- The reader accepts ordinary named public HTTPS hosts on port 443 serving `text/html` and `text/plain`; HTTP, redirects, login screens requiring interaction, scripts, images, and other embedded resources are not loaded by the reader. A public landing page may still contain a login prompt as plain text.
- Phonei asks for an uncompressed response and rejects unexpected content codings. It uses a declared charset when the phone supports it, or UTF-8 by default; UTF-8/UTF-16 byte-order marks are handled if they agree with the declared encoding. Unreadable, ambiguously labeled, and NUL-containing payloads do not become drafts. The reader does not infer encodings from HTML metadata.
- The input cap is 512 KiB. The preview displays up to 12,000 UTF-16 units and an excerpt up to 2,000. Clipping never splits a surrogate pair or a generated review marker; it does not guarantee full grapheme-cluster boundaries. Native letters, contextual joiners, combining marks and emoji are preserved.
- Dangerous invisible directional and control characters in the decoded body are rendered as visible code-point markers (for example, `[U+202E]`). Title formatting controls are stripped; plain source URLs containing raw review controls are rejected before network connection. Percent-encoded URL characters are not rewritten. The excerpt is selected from the same marked text displayed for review, not the original hidden controls.
- The static HTML prefilter conservatively drops comments, script/style/head/title/noscript/template sections, explicit `hidden` attributes and simple inline `display:none` / `visibility:hidden` elements before plain-text conversion. Unclosed hidden sections are omitted. This is not a browser, full CSS/layout engine, or general-purpose HTML sanitizer; other browser-hidden content can still appear as untrusted plain text.
- A redirect or unsupported source can be opened in the browser only after review. A browser opened this way has its own network, sign-in, and privacy behavior.
- The reader rejects raw review-control characters in source URLs, numeric hosts, trailing-dot/ambiguous host syntax, empty or mixed public/nonpublic DNS results, and selected IANA special-use IPv4/IPv6 ranges, including mapped/translated candidates. Some IPv6-only translated networks may require the reviewed browser handoff.

## Developer verification

Run the focused tests with JDK 17 or later from the checkout:

```bash
out=$(mktemp -d)
reader_cp=$(python3 scripts/reader-deps.py prepare "$out/reader-deps")
javac -encoding UTF-8 -classpath "$reader_cp" -d "$out/tests" \
  src/com/phonei/app/{Command,LocalLexicon,GlobalCommands,ResearchPage,ResearchResponse,ResearchAddressPolicy,ResearchTransport}.java \
  tests/reader/{ResearchResponseTest,ResearchAddressPolicyTest,ResearchTransportTest}.java
java -cp "$out/tests" com.phonei.app.ResearchResponseTest
java -cp "$out/tests" com.phonei.app.ResearchAddressPolicyTest
java -cp "$out/tests:$reader_cp" com.phonei.app.ResearchTransportTest
rm -rf "$out"
```

This verifies supported media types/encodings, conflicting header fields, charset handling and Unicode text, malformed headers/payloads, unexpected compression, byte-order conflicts, visible directional/control markers and marker-safe excerpts, preserved native RTL/Indic joiners and combining text, conservative inert/hidden markup filtering, raw directional URL refusal, conservative IP classification, and the actual pinned client's route selection through a synthetic DNS resolver and no-network recording socket factory. The fake dialer asserts no connection attempts occur for disallowed answers and only a checked address reaches the valid dial boundary. Still verify real public HTTPS responses, cancellation, wrong-certificate failure, long-press selection, redirects, and the separate analysis approval on supported Android devices.

Implementation references: [Android HttpURLConnection](https://developer.android.com/reference/java/net/HttpURLConnection), [Android CharsetDecoder](https://developer.android.com/reference/java/nio/charset/CharsetDecoder), and [RFC 9110 representation metadata](https://www.rfc-editor.org/rfc/rfc9110.html#name-representation-metadata).

See [installed-reader QA and offline package verification](RESEARCH-READER-QA.md) for the separate opt-in fixture test and reader SBOM verification. Live public fixture execution remains pending.

## Implemented transport and reproducible dependency staging

- The reader uses the dedicated HTTPS client from `com.squareup.okhttp3:okhttp:4.12.1`. This version includes a certificate blocklist update and retains API 36 build compatibility. Lock file `deps/reader-lock.json` records the full POM graph and reviewed JAR SHA-256 pins. Metadata-only wrapper artifacts are distinguished from the four executable JVM jars. The newer Android 5.5.1 AAR requires compile SDK 37; this change does not migrate SDKs.
- `scripts/reader-deps.py prepare` downloads only explicit Maven Central runtime coordinates (or verifies copies from a local folder specified by `PHONEI_READER_DEPS_CACHE`). It checks byte size and SHA-256 even for cached artifacts, creates deterministic class-only staging jars, rejects duplicate classes, and prints the verified JVM classpath. `package` preserves Java runtime resources and all contiguous DEX outputs, rejects collisions, and verifies packaged license assets before signing.
- The dedicated reader approves one textual HTTPS hostname, checks the parsed client authority against the approved URI, disables proxies, cookies, auth handlers, automatic redirects and connection retry, and allocates its own zero-idle connection pool. It uses a resolver which returns a defensive snapshot of only checked candidates to the actual route selector, rather than calling a separate precheck. The network interceptor verifies the connected peer belongs to that snapshot and blocks HTTP follow-up requests. Platform TLS certificate and hostname checks remain unchanged. Requests are cancellable and retain strict call/read and 512 KiB body limits.
- The build runner must compile reader code and synthetic route tests against the prepared JVM classpath, include the normalized runtime jars as D8 program inputs, preserve every DEX and Java resource before zipalign and signing, and verify both original package IDs and privilege boundaries. No Android SDK, manifest permission, or release signing migration is needed. License assets are under `assets/third-party/reader/`, including the exact MPL source reference for the included public-suffix resource.
- Verification on integration source snapshot `b875480` with the reader candidate and proposed runner hunks: 46 real-library synthetic route tests, 49 address-policy tests, 30 representation tests, API 36 source build, D8/AAPT2 and both aligned signed variants passed. Both APKs retained min API 26, target API 36, cleartext disabled and the existing three permissions. Archive inspection verified all required resources, MPL source notice, and exact PSL bytes. A deliberately corrupted dependency cache failed before class staging. No APK was published or delivered and no private-network requests were made.
- Follow-up synthetic sanitizer verification: 67 representation/preview assertions, 50 no-network transport assertions, and existing 125 source, 49 address and 124 parser checks passed. Official API 36 reader source type-check passed. No live HTML/device preview was exercised in this follow-up.
- Release gate: in addition to the source, synthetic dial-policy and signed build tests, run device tests for ordinary public HTTPS, cancellation, redirects and certificate mismatch, and ensure the preview/excerpt consent flow remains intact. No live private-network tests or broad local-network permission are required. Do not describe the reader as a network sandbox.

References: [IANA IPv4 registry](https://www.iana.org/assignments/iana-ipv4-special-registry), [IANA IPv6 registry](https://www.iana.org/assignments/iana-ipv6-special-registry), [Android network API](https://developer.android.com/reference/android/net/Network), [OkHttp 4.12.1 connector selection](https://raw.githubusercontent.com/square/okhttp/parent-4.12.1/okhttp/src/main/kotlin/okhttp3/internal/connection/RouteSelector.kt), [Android TLS hostname verification](https://developer.android.com/privacy-and-security/risks/unsafe-hostname), [Android local network permission](https://developer.android.com/privacy-and-security/local-network-permission), [OkHttp 4.x release notes](https://raw.githubusercontent.com/square/okhttp/master/docs/changelogs/changelog_4x.md), [OkHttp 4.12.1 POM](https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp/4.12.1/okhttp-4.12.1.pom), [OkHttp 5.5.1 Android artifacts](https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp-android/5.5.1/), [AGP compatibility](https://developer.android.com/build/releases/about-agp), [Gradle dependency locking](https://docs.gradle.org/current/userguide/dependency_locking.html), [dependency verification](https://docs.gradle.org/current/userguide/dependency_verification.html).
