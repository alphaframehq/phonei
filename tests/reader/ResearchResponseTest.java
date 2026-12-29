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

        String ordinary = "العربية\u200f עברית शि\u200dक्\u200cष ā\u0301 🙂";
        // Directional formatting remains visible while native glyphs/joiners stay intact.
        String risky = "abc\u202Edef\u2067ghi\u2069\u0007\uFEFF";
        ResearchPage reviewed = new ResearchPage("https://example.org/page", "A\u202E title",
            risky + "\n" + ordinary);
        expect("abc[U+202E]def[U+2067]ghi[U+2069][U+0007][U+FEFF]\nالعربية[U+200F] עברית शि\u200dक्\u200cष ā\u0301 🙂", reviewed.text);
        expect("A title", reviewed.title);
        expect(reviewed.text, reviewed.openingExcerpt());
        expect(reviewed.text, reviewed.selectedExcerpt(0, reviewed.text.length()));
        expect("", reviewed.selectedExcerpt(4, 11)); // cannot split generated marker
        expect("[U+202E]", reviewed.selectedExcerpt(3, 11));
        expect("A[U+D800]B", new ResearchPage("https://example.org/", "", "A\uD800B").text);

        check(!ResearchPage.safeSourceUrl("https://example.org/a\u202Eb"));
        check(!ResearchPage.safeSourceUrl("https://example.org/a\u2067b"));
        check(ResearchPage.safeSourceUrl("https://example.org/a%E2%80%AEb"));
        expect("https://example.org/a%E2%80%AEb",
            new ResearchPage("https://example.org/a%E2%80%AEb", "", "visible").sourceUrl);

        String padPreview = repeat('x', ResearchPage.PREVIEW_LIMIT-2);
        ResearchPage markerClipped = new ResearchPage("https://example.org/", "", padPreview + "\u202Eafter");
        expect(padPreview, markerClipped.text);
        check(markerClipped.previewClipped);
        String padExcerpt = repeat('x', ResearchPage.EXCERPT_LIMIT-2);
        ResearchPage markerCut = new ResearchPage("https://example.org/", "", padExcerpt + "\u202Eafter");
        expect(padExcerpt, markerCut.openingExcerpt());
        expect("", markerCut.selectedExcerpt(ResearchPage.EXCERPT_LIMIT-1, ResearchPage.EXCERPT_LIMIT+1));
        expect("[U+202E]", markerCut.selectedExcerpt(ResearchPage.EXCERPT_LIMIT-2, ResearchPage.EXCERPT_LIMIT+6));
        String combining = "क" + repeat('\u0301', ResearchPage.PREVIEW_LIMIT+6);
        ResearchPage boundedCombining = new ResearchPage("https://example.org/", "", combining);
        check(boundedCombining.previewClipped && boundedCombining.text.length()==ResearchPage.PREVIEW_LIMIT);
        expect(combining.substring(0, ResearchPage.EXCERPT_LIMIT), boundedCombining.openingExcerpt());
        check(!boundedCombining.text.contains("[U+"));

        String hidden = "visibleA<!-- <title>SECRET_COMMENT</title> -->"
            + "<ScRiPt data-x='>'>SECRET_SCRIPT</sCrIpT>visibleB"
            + "<style>SECRET_STYLE</style><noscript>SECRET_NOJS</noscript>"
            + "<template><script>var x='</template>';</script><template>SECRET_NESTED</template>SECRET_TEMPLATE</template>"
            + "<div hidden><div>SECRET_HIDDEN</div>SECRET_HIDDEN_TAIL</div>visibleC"
            + "<span style='display : none !important'>SECRET_CSS</span>"
            + "<span style='VISIBILITY:hidden'>SECRET_CSS2</span>"
            + "<img hidden src='x'>visibleD<p title='hidden'>visibleE</p><div data-hidden='true'>visibleF</div>";
        String markup = ResearchPage.staticMarkup(hidden,false);
        check(!markup.contains("SECRET_"));
        for(String visible : new String[]{"visibleA","visibleB","visibleC","visibleD","visibleE","visibleF"})
            check(markup.contains(visible));
        expect("before ", ResearchPage.staticMarkup("before<script>SECRET_UNCLOSED",false));
        expect("before ", ResearchPage.staticMarkup("before<style>SECRET</stylesheet>SECRET",false));
        expect("before ", ResearchPage.staticMarkup("before<template><template>SECRET</template>SECRET",false));
        expect("before ", ResearchPage.staticMarkup("before<div hidden>SECRET<div>SECRET</div>",false));
        expect("before ", ResearchPage.staticMarkup("before<!-- SECRET_UNCLOSED",false));
        expect("before", ResearchPage.staticMarkup("before<script data-x='unterminated",false));
        // A large malformed raw closer must not repeatedly rescan the remaining page.
        StringBuilder malformed=new StringBuilder("before<script>");
        for(int i=0;i<20000;i++)malformed.append("</script x='SECRET");
        expect("before ", ResearchPage.staticMarkup(malformed.toString(),false));
        String hugeStyle="<div style='"+repeat(';',200000)+"'>visible</div>";
        expect(hugeStyle, ResearchPage.staticMarkup(hugeStyle,false));

        String head = "<head><!-- <title>SECRET_COMMENT</title> -->"
            + "<script>var x='<title>SECRET_SCRIPT</title>'</script>"
            + "<title>Real title</title></head><p>body</p>";
        String titleMarkup=ResearchPage.staticMarkup(head,true);
        check(titleMarkup.contains("<title>Real title</title>")&&!titleMarkup.contains("SECRET_"));
        String bodyMarkup=ResearchPage.staticMarkup(titleMarkup,false);
        check(bodyMarkup.contains("<p>body</p>")&&!bodyMarkup.contains("Real title"));

        // Metadata is parsed from an explicit real head, never from quoted attributes
        // or embedded/inert contents. RCDATA literals are escaped for the decoder.
        String genuine = "<!DOCTYPE html><html data-example='<title>FALSE_HTML</title>'><head>"
            + "<meta name='test' content='<title>FALSE_ATTRIBUTE</title>'>"
            + "<!-- <title>FALSE_COMMENT</title> -->"
            + "<script>var x='<title>FALSE_SCRIPT</title>';</script>"
            + "<template><iframe><title>FALSE_IFRAME</title></iframe><title>FALSE_TEMPLATE</title></template>"
            + "<style>title { content:'<title>FALSE_STYLE</title>' }</style>"
            + "<TiTlE data-x='>'>हिन्दी &amp; العربية <b>literal</b></TITLE></head>"
            + "<body><title>FALSE_BODY</title><p>Visible article.</p></body></html>";
        expect("हिन्दी &amp; العربية &lt;b&gt;literal&lt;/b&gt;", ResearchPage.headTitle(genuine));
        String bodyOnly=ResearchPage.staticMarkup(genuine,false);
        check(bodyOnly.contains("Visible article.")&&!bodyOnly.contains("FALSE_BODY")&&!bodyOnly.contains("FALSE_TEMPLATE"));
        expect("Real",ResearchPage.headTitle("<?meta value='<head><title>FALSE</title></head>'?><head><title>Real</title></head>"));
        expect("",ResearchPage.headTitle("<body data-title='<title>FALSE</title>'><head><title>FALSE</title></head></body>"));
        expect("",ResearchPage.headTitle("<head><textarea><title>FALSE</title></textarea></head>"));
        expect("",ResearchPage.headTitle("<head><title hidden>FALSE</title></head>"));
        expect("",ResearchPage.headTitle("<head><title>unclosed"));
        expect("",ResearchPage.headTitle("<head><title>"+repeat('a',1001)+"</title></head>"));
        expect("",ResearchPage.headTitle("<head></head><body><title>FALSE</title></body>"));
        expect("",ResearchPage.headTitle("<title>Ambiguous optional head</title><p>body</p>"));
        expect("",ResearchPage.headTitle("<head><script>unterminated <title>FALSE</title>"));
        expect("",ResearchPage.headTitle("<head><script><!--<script></script><title>FALSE</title></script><title>Real</title></head>"));
        expect("",ResearchPage.headTitle("<head><template><script><!--<script></script></template><title>FALSE</title></script></template></head>"));
        StringBuilder manyHeadTags=new StringBuilder("<head>");
        for(int i=0;i<14000;i++)manyHeadTags.append("<script>x</script>");
        manyHeadTags.append("<title>Bounded</title></head>");
        expect("Bounded",ResearchPage.headTitle(manyHeadTags.toString()));

        String embedded="before<iframe src='https://example.org/never'><title>SECRET_FRAME</title></iframe>"
            + "<object><object>SECRET_NESTED</object>SECRET_OBJECT</object>"
            + "<svg><title>SECRET_SVG</title><text>SECRET_LABEL</text></svg>"
            + "<math><mi>SECRET_MATH</mi></math><textarea>SECRET_FORM</textarea>"
            + "<canvas>SECRET_CANVAS</canvas><audio>SECRET_AUDIO</audio><video>SECRET_VIDEO</video>"
            + "<embed src='x'>after<p>visible</p>";
        String extracted=ResearchPage.staticMarkup(embedded,false);
        check(extracted.contains("before")&&extracted.contains("after")&&extracted.contains("visible"));
        check(!extracted.contains("SECRET_")&&!extracted.contains("example.org"));
        expect("before ",ResearchPage.staticMarkup("before<iframe>SECRET_UNCLOSED",false));
        expect("before ",ResearchPage.staticMarkup("before<plaintext>SECRET</plaintext>SECRET_TAIL",false));
        expect("before after",ResearchPage.staticMarkup("before<![CDATA[<title>SECRET_CDATA</title>]]>after",false));
        expect("before after",ResearchPage.staticMarkup("before<?meta quote='<title>SECRET_DECL</title>'?>after",false));

        expect(" first\nsecond\nthird\n\n\n\tindented  text ",ResearchPage.normalizeBody(" first\r\nsecond\rthird\n\n\n\tindented  text ",false));
        expect("first\n\nsecond item",ResearchPage.normalizeBody(" first\n\n\nsecond\t  item ",true));
        expect("",ResearchPage.normalizeBody(" \r\n\t ",false));
        ResearchPage controls = new ResearchPage("https://example.org/page","",ResearchPage.normalizeBody("\u000bplain\u000c",false));
        expect("[U+000B]plain[U+000C]",controls.text);
        expect(controls.text,controls.openingExcerpt());

        if(args.length==1){
            // Optional offline controlled repo fixture; no DNS, socket or Android required.
            byte[] bytes=java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(args[0]));
            String fixture=ResearchResponse.inspect("text/html; charset=UTF-8",null).decode(bytes);
            expect("Phonei reader QA fixture",ResearchPage.headTitle(fixture));
            String previewMarkup=ResearchPage.staticMarkup(fixture,false);
            check(previewMarkup.contains("PHONEI-READER-QA-VALID")&&!previewMarkup.contains("<title>"));
            String served=ResearchResponse.inspect("text/plain; charset=utf-8",null).decode(bytes);
            expect(served.replace("\r\n","\n").replace('\r','\n'),ResearchPage.normalizeBody(served,false));
        } else if(args.length!=0)throw new IllegalArgumentException("Optional offline fixture path");
        System.out.println(checks + " research reader representation checks passed");
    }

    private static String repeat(char c,int n) {
        char[] data=new char[n];Arrays.fill(data,c);return new String(data);
    }

    private static void check(boolean value) {
        if(!value)throw new AssertionError("Reader preview assertion " + (checks+1) + " failed");
        checks++;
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
