package com.phonei.app;

import java.net.URI;
import java.util.Locale;

/** Memory-only development credential, never usable for a different HTTPS origin. */
final class GatewaySession {
    private String origin = null;
    private String token = "";

    static String originOf(String endpoint) {
        try {
            URI uri = new URI(endpoint);
            String host = uri.getHost();
            int port = uri.getPort();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || host.contains("%")
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || uri.getRawAuthority().endsWith(":")
                || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))
                || port == 0 || port > 65535) return null;
            return "https://" + host.toLowerCase(Locale.ROOT)
                + (port == -1 || port == 443 ? "" : ":" + port);
        } catch (Exception e) {
            return null;
        }
    }

    static boolean sameOrigin(String first, String second) {
        String normalized = originOf(first);
        return normalized != null && normalized.equals(originOf(second));
    }

    void set(String endpoint, String value) {
        origin = originOf(endpoint);
        token = origin != null && value != null ? value : "";
    }

    boolean containsActiveBearer(String value){return GatewayBearerGuard.contains(value,token);}

    String tokenFor(String endpoint) {
        return origin != null && origin.equals(originOf(endpoint)) ? token : "";
    }
}
