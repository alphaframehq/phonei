package com.phonei.app;

import java.net.URI;
import java.util.Locale;

/** Plain text with provenance taken from the approved request URL. */
final class ResearchPage {
    static final int PREVIEW_LIMIT = 12000;
    static final int EXCERPT_LIMIT = 2000;

    final String sourceUrl;
    final String title;
    final String text;
    final boolean previewClipped;

    ResearchPage(String sourceUrl, String title, String plainText) {
        if (!Command.safeWebUrl(sourceUrl)) throw new IllegalArgumentException("Invalid source URL");
        this.sourceUrl = sourceUrl;
        this.title = prefix(title.replaceAll("[\\p{Cc}\\u202a-\\u202e\\u2066-\\u2069]", " ")
            .replaceAll("\\s+", " ").trim(), 160);
        this.text = prefix(plainText, PREVIEW_LIMIT);
        this.previewClipped = this.text.length() < plainText.length();
    }

    static String sourceHost(String sourceUrl) {
        return URI.create(sourceUrl).getHost();
    }

    static String mediaType(String header) {
        return header == null ? "" : header.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }

    String openingExcerpt() {
        return prefix(text, EXCERPT_LIMIT).trim();
    }

    /** The empty result means the selection must be made again. */
    String selectedExcerpt(int start, int end) {
        int left = Math.min(start, end);
        int right = Math.max(start, end);
        if (left < 0 || right > text.length() || left == right) return "";
        if (Character.isLowSurrogate(text.charAt(left))
                || Character.isHighSurrogate(text.charAt(right - 1))) return "";
        String excerpt = text.substring(left, right).trim();
        return excerpt.length() <= EXCERPT_LIMIT ? excerpt : "";
    }

    private static String prefix(String text, int limit) {
        int end = Math.min(text.length(), limit);
        if (end > 0 && end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return text.substring(0, end);
    }
}
