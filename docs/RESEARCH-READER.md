# On-device research preview

> **Development security limitation:** Address checks cover the initial DNS candidates only. The current HTTPS client can resolve the original hostname again when connecting. This does not close DNS rebinding, does not establish the peer address, and is not a network sandbox. Do not release the arbitrary-source in-app fetch as a verified public-only capability before the transport gate below is complete. A separately reviewed browser handoff remains available.

## First preview

1. Open Phonei's chat and enter `read https://example.org/` (substitute a public HTTPS page you want to read).
2. Check the complete URL in **Read public web page?**, then tap **Read once**. The phone requests the page directly. The website sees your connection; Phonei does not contact the AI gateway for a preview.
3. Look at the source URL and the plain-text preview. Tap **Open source** to review a separate browser handoff, or **Close** to leave it on the phone.
4. For AI analysis, long-press the preview text, adjust the selection, then choose **Use selected text**. The bottom button can instead use the full short preview or the first 2,000 characters. Confirm replacement if you already have a draft. The excerpt is editable before you send.
5. If you're in cloud mode with a configured AI server, tap Send, check the excerpt and server in **Send to cloud AI?**, then choose **Send once** or **Cancel**. This sends only the reviewed draft as analysis input; the source URL and any unselected page text stay on the phone. Text from a preview cannot run a command. Local previews do not require cloud setup.

## Supported sources and limitations

- The reader accepts normally hosted public HTTPS `text/html` and `text/plain`; HTTP, redirects, login screens requiring interaction, scripts, images, and other embedded resources are not loaded by the reader. A public landing page may still contain a login prompt as plain text.
- Phonei asks for an uncompressed response and rejects unexpected content codings. It uses a declared charset when the phone supports it, or UTF-8 by default; UTF-8/UTF-16 byte-order marks are handled if they agree with the declared encoding. Unreadable, ambiguously labeled, and NUL-containing payloads do not become drafts. The reader does not infer encodings from HTML metadata.
- The input cap is 512 KiB. The preview displays up to 12,000 characters and an excerpt is limited to 2,000 characters; both enforce Java UTF-16 unit limits without splitting a surrogate pair.
- A redirect or unsupported source can be opened in the browser only after review. A browser opened this way has its own network, sign-in, and privacy behavior.
- The reader rejects empty or mixed public/nonpublic DNS results and conservatively excludes selected IANA special-use IPv4/IPv6 ranges, including mapped/translated IPv6 candidates. The transport limitation above remains.

## Developer verification

Run the focused tests with JDK 17 or later from the checkout:

```bash
out=$(mktemp -d)
javac -encoding UTF-8 -d "$out" \
  src/com/phonei/app/{Command,LocalLexicon,GlobalCommands,ResearchPage,ResearchResponse,ResearchAddressPolicy}.java \
  tests/reader/{ResearchResponseTest,ResearchAddressPolicyTest}.java
java -cp "$out" com.phonei.app.ResearchResponseTest
java -cp "$out" com.phonei.app.ResearchAddressPolicyTest
rm -rf "$out"
```

This verifies supported media types/encodings, conflicting header fields, charset handling and Unicode text, malformed headers/payloads, unexpected compression, byte-order conflicts, and conservative IP classification against synthetic address bytes (no DNS queries or network connections). Still verify real HTTPS responses, long-press selection, redirects, and the separate analysis approval on supported Android devices.

Implementation references: [Android HttpURLConnection](https://developer.android.com/reference/java/net/HttpURLConnection), [Android CharsetDecoder](https://developer.android.com/reference/java/nio/charset/CharsetDecoder), and [RFC 9110 representation metadata](https://www.rfc-editor.org/rfc/rfc9110.html#name-representation-metadata).

## Proposed production transport gate (not implemented)

- Replace only the reader connection with a dedicated, maintained HTTP client; the current API-36 build does not package third-party code/resources. A verified Maven Central candidate for this build is `com.squareup.okhttp3:okhttp:4.12.1`, whose published POM declares Okio 3.6.0 and Kotlin stdlib-jdk8 1.8.21; this release includes a 2026 certificate blocklist update. Reassess available maintained versions when implementing. The newer `okhttp-android:5.5.1` AAR declares minCompileSdk 37, so upgrading to it requires a coordinated SDK/build change.
- Prefer a reproducible standard Android Gradle module (API 36, min API 26, target API 36 unchanged; candidate AGP 8.13.2, Gradle 8.13, JDK 17). Preserve existing flavor package IDs, manifest, resources, debug signing assumptions, source-only checks and emulator entry points. Use the resolved, reviewed transitive dependency lock and artifact checksum verification; ensure runtime resources and dependencies reach both variants. Do not copy only a library JAR into the current D8 invocation or skip AAR metadata checks.
- Bind the approved HTTPS hostname to checked DNS candidates at connection selection using the client's supported DNS hook, rejecting empty or any disallowed answers before sockets connect. Preserve standard certificate chain and hostname verification, no proxy, automatic redirects, cookies, authentication handlers or inherited pooled connections, strict time/byte bounds, and cancellation. Do not change existing source or AI consent semantics.
- Test the actual selection boundary with injected synthetic DNS results and a fake dialer, asserting zero connection attempts when resolution fails or has disallowed answers. Test that allowed candidates are the only addresses handed to the connector. Verify ordinary public HTTPS, cancellation, redirects and TLS failures on APIs 30/36 and representative hardware. Local-network permissions are not a substitute for this policy at the existing SDK target.
- Release only after those transport tests, the app-level consent/preview tests, and signed-build privilege checks pass. No dependency, SDK, networking, or build migration is included in the precheck commit.

References: [IANA IPv4 registry](https://www.iana.org/assignments/iana-ipv4-special-registry), [IANA IPv6 registry](https://www.iana.org/assignments/iana-ipv6-special-registry), [Android network API](https://developer.android.com/reference/android/net/Network), [Android TLS hostname verification](https://developer.android.com/privacy-and-security/risks/unsafe-hostname), [Android local network permission](https://developer.android.com/privacy-and-security/local-network-permission), [OkHttp 4.x release notes](https://raw.githubusercontent.com/square/okhttp/master/docs/changelogs/changelog_4x.md), [OkHttp 4.12.1 POM](https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp/4.12.1/okhttp-4.12.1.pom), [OkHttp 5.5.1 Android artifacts](https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp-android/5.5.1/), [AGP compatibility](https://developer.android.com/build/releases/about-agp), [Gradle dependency locking](https://docs.gradle.org/current/userguide/dependency_locking.html), [dependency verification](https://docs.gradle.org/current/userguide/dependency_verification.html).
