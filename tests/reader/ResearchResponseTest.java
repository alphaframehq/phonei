package com.phonei.app;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ResearchResponseTest {
    private interface Attempt { void run() throws Exception; }
    private static int checks;

    public static void main(String[] args) throws Exception {
        String sample = "नमस्ते · 日本語 · مرحبًا · 🙂";
        byte[] utf8 = sample.getBytes(StandardCharsets.UTF_8);
        ResearchResponse plain = ResearchResponse.inspect("text/plain", null);
        expect("text/plain", plain.mediaType);
        expect(sample, plain.decode(utf8));
        expect(sample, plain.decode(withPrefix(utf8, 0xef, 0xbb, 0xbf)));
        ResearchResponse html = ResearchResponse.inspect(
            "Text/HTML; note=\"not; charset=weird\"; CHARSET = \"UTF-8\"", "IDENTITY");
        expect("text/html", html.mediaType);
        expect(sample, html.decode(utf8));

        byte[] legacy = "café".getBytes(StandardCharsets.ISO_8859_1);
        expect("café", ResearchResponse.inspect("text/plain; charset=ISO-8859-1", "identity").decode(legacy));

        byte[] little = sample.getBytes(StandardCharsets.UTF_16LE);
        byte[] big = sample.getBytes(StandardCharsets.UTF_16BE);
        expect(sample, plain.decode(withPrefix(little, 0xff, 0xfe)));
        expect(sample, plain.decode(withPrefix(big, 0xfe, 0xff)));
        expect(sample, ResearchResponse.inspect("text/html; charset=UTF-16", null)
            .decode(withPrefix(little, 0xff, 0xfe)));
        expect(sample, ResearchResponse.inspect("text/plain; charset=UTF-16LE", null).decode(little));

        Map<String, List<String>> headers = new LinkedHashMap<>();
        headers.put(null, Collections.singletonList("HTTP/1.1 200 OK"));
        headers.put("content-type", Collections.singletonList("text/plain"));
        headers.put("CONTENT-ENCODING", Collections.singletonList("identity"));
        expect(sample, ResearchResponse.inspect(headers).decode(utf8));
        headers.put("Content-Type", Collections.singletonList("text/html"));
        reject(() -> ResearchResponse.inspect(headers));
        headers.remove("Content-Type");
        headers.put("content-type", Arrays.asList("text/plain", "text/html"));
        reject(() -> ResearchResponse.inspect(headers));

        reject(() -> ResearchResponse.inspect(null, null));
        reject(() -> ResearchResponse.inspect("application/pdf", null));
        reject(() -> ResearchResponse.inspect("image/png", null));
        reject(() -> ResearchResponse.inspect("text/html-extra", null));
        reject(() -> ResearchResponse.inspect("text/plain, text/html", null));
        reject(() -> ResearchResponse.inspect("text/plain\r\n; charset=UTF-8", null));
        reject(() -> ResearchResponse.inspect("text/plain; note=\"" + new String(new char[1025]) + "\"", null));
        reject(() -> ResearchResponse.inspect("text/html; charset=unknown_encoding", null));
        reject(() -> ResearchResponse.inspect("text/html; charset=\"\"", null));
        reject(() -> ResearchResponse.inspect("text/plain; charset=UTF-8; charset=UTF-16", null));
        reject(() -> ResearchResponse.inspect("text/plain; charset=\"UTF-8", null));
        reject(() -> ResearchResponse.inspect("text/plain", "gzip"));
        reject(() -> ResearchResponse.inspect("text/plain", "identity, br"));
        reject(() -> plain.decode(new byte[]{(byte) 0xc3}));
        reject(() -> plain.decode(new byte[]{'a', 0, 'b'}));
        reject(() -> plain.decode(new byte[]{(byte) 0xff, (byte) 0xfe, 0, 0, 'a', 0, 0, 0}));
        reject(() -> ResearchResponse.inspect("text/plain; charset=UTF-8", null)
            .decode(withPrefix(little, 0xff, 0xfe)));
        reject(() -> ResearchResponse.inspect("text/plain; charset=UTF-16BE", null)
            .decode(withPrefix(little, 0xff, 0xfe)));

        System.out.println(checks + " research reader representation checks passed");
    }

    private static byte[] withPrefix(byte[] data, int... prefix) {
        byte[] result = new byte[prefix.length + data.length];
        for (int i = 0; i < prefix.length; i++) result[i] = (byte) prefix[i];
        System.arraycopy(data, 0, result, prefix.length, data.length);
        return result;
    }

    private static void expect(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
        checks++;
    }

    private static void reject(Attempt attempt) throws Exception {
        try {
            attempt.run();
            throw new AssertionError("Unsupported response was accepted");
        } catch (ResearchResponse.UnsupportedFormat expected) {
            checks++;
        }
    }
}
