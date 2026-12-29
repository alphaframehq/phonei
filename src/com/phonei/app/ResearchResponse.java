package com.phonei.app;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A deliberately small HTTP representation reader, not a browser or MIME sniffer. */
final class ResearchResponse {
    private static final int MAX_TYPE_HEADER = 1024;
    private static final String TOKEN = "[!#$%&'*+.^_\u0060|~0-9A-Za-z-]+";
    private static final Pattern PARAMETER = Pattern.compile(
        "[ \\t]*;[ \\t]*(" + TOKEN + ")[ \\t]*=[ \\t]*(?:(" + TOKEN
            + ")|\"((?:[^\"\\\\\\r\\n]|\\\\[^\\r\\n])*)\")");

    static final class UnsupportedFormat extends IOException {
        private static final long serialVersionUID = 1L;
    }

    final String mediaType;
    private final Charset declared;

    private ResearchResponse(String mediaType, Charset declared) {
        this.mediaType = mediaType;
        this.declared = declared;
    }

    static ResearchResponse inspect(Map<String, List<String>> headers) throws UnsupportedFormat {
        return inspect(single(headers, "Content-Type"), single(headers, "Content-Encoding"));
    }

    private static String single(Map<String, List<String>> headers, String name) throws UnsupportedFormat {
        String header = null;
        for (Map.Entry<String, List<String>> item : headers.entrySet()) {
            if (!name.equalsIgnoreCase(item.getKey())) continue;
            List<String> values = item.getValue();
            if (header != null || values == null || values.size() != 1 || values.get(0) == null)
                throw new UnsupportedFormat();
            header = values.get(0);
        }
        return header;
    }

    static ResearchResponse inspect(String contentType, String contentEncoding) throws UnsupportedFormat {
        if (contentEncoding != null && !contentEncoding.trim().isEmpty()
                && !contentEncoding.trim().equalsIgnoreCase("identity")) throw new UnsupportedFormat();
        if (contentType == null || contentType.length() > MAX_TYPE_HEADER
                || contentType.indexOf('\r') >= 0 || contentType.indexOf('\n') >= 0) throw new UnsupportedFormat();
        String type = contentType.trim();
        String media = ResearchPage.mediaType(type);
        if (!media.equals("text/html") && !media.equals("text/plain")) throw new UnsupportedFormat();

        Charset charset = null;
        int position = type.indexOf(';');
        if (position >= 0) {
            Matcher param = PARAMETER.matcher(type);
            while (position < type.length()) {
                if (!param.region(position, type.length()).lookingAt()) throw new UnsupportedFormat();
                if (param.group(1).equalsIgnoreCase("charset")) {
                    if (charset != null) throw new UnsupportedFormat();
                    String name = param.group(2);
                    if (name == null) name = param.group(3).replaceAll("\\\\(.)", "$1");
                    try {
                        charset = Charset.forName(name);
                    } catch (IllegalArgumentException e) {
                        throw new UnsupportedFormat();
                    }
                }
                position = param.end();
            }
        }
        return new ResearchResponse(media, charset);
    }

    String decode(byte[] data) throws UnsupportedFormat {
        Charset detected = null;
        int start = 0;
        // Recognize supported Unicode BOMs, checking UTF-32 before the UTF-16 prefix.
        if (prefix(data, 0, 0, 0xfe, 0xff) || prefix(data, 0xff, 0xfe, 0, 0))
            throw new UnsupportedFormat();
        if (prefix(data, 0xef, 0xbb, 0xbf)) {
            detected = StandardCharsets.UTF_8;
            start = 3;
        } else if (prefix(data, 0xfe, 0xff)) {
            detected = StandardCharsets.UTF_16BE;
            start = 2;
        } else if (prefix(data, 0xff, 0xfe)) {
            detected = StandardCharsets.UTF_16LE;
            start = 2;
        }
        if (detected != null && declared != null && !declared.equals(detected)
                && !(declared.equals(StandardCharsets.UTF_16) && start == 2)) throw new UnsupportedFormat();
        Charset charset = detected != null ? detected : declared == null ? StandardCharsets.UTF_8 : declared;
        try {
            // CharsetDecoder's default error action is REPORT, not string replacement.
            String body = charset.newDecoder().decode(ByteBuffer.wrap(data, start, data.length - start)).toString();
            if (body.indexOf('\0') >= 0) throw new UnsupportedFormat();
            return body;
        } catch (CharacterCodingException e) {
            throw new UnsupportedFormat();
        }
    }

    private static boolean prefix(byte[] data, int... bytes) {
        if (data.length < bytes.length) return false;
        for (int i = 0; i < bytes.length; i++) if ((data[i] & 0xff) != bytes[i]) return false;
        return true;
    }
}
