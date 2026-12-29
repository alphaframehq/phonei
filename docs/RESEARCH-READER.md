# On-device research preview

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
- The reader checks the hostname and DNS address ranges before opening the connection. It does not enforce that the checked DNS address is the address ultimately connected to. Do not treat the preview as a network sandbox.

## Developer verification

Run the focused test with JDK 17 or later from the checkout:

```bash
out=$(mktemp -d)
javac -encoding UTF-8 -d "$out" \
  src/com/phonei/app/{Command,LocalLexicon,GlobalCommands,ResearchPage,ResearchResponse}.java \
  tests/reader/ResearchResponseTest.java
java -cp "$out" com.phonei.app.ResearchResponseTest
rm -rf "$out"
```

This verifies supported media types/encodings, conflicting header fields, charset handling and Unicode text, malformed headers/payloads, unexpected compression, and byte-order conflicts. Still verify real HTTPS responses, long-press selection, redirects, and the separate analysis approval on supported Android devices.

Implementation references: [Android HttpURLConnection](https://developer.android.com/reference/java/net/HttpURLConnection), [Android CharsetDecoder](https://developer.android.com/reference/java/nio/charset/CharsetDecoder), and [RFC 9110 representation metadata](https://www.rfc-editor.org/rfc/rfc9110.html#name-representation-metadata).
