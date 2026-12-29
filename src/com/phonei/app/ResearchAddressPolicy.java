package com.phonei.app;

import java.net.InetAddress;

/**
 * Conservative public-address candidate classification (not a sandbox by itself).
 * ResearchTransport applies this policy inside its actual connection resolver.
 */
final class ResearchAddressPolicy {
    private ResearchAddressPolicy() {}

    static boolean allPublicCandidates(InetAddress[] addresses) {
        if (addresses == null || addresses.length == 0) return false;
        for (InetAddress address : addresses) if (!isPublicCandidate(address)) return false;
        return true;
    }

    static boolean isPublicCandidate(InetAddress address) {
        if (address == null || address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) return false;

        byte[] raw = address.getAddress();
        if (raw.length != 4 && raw.length != 16) return false;
        int a = raw[0] & 255, b = raw[1] & 255, c = raw[2] & 255, d = raw[3] & 255;
        if (raw.length == 4) {
            // Preserve the native local/multicast checks and reject the IANA special-use
            // blocks as a whole, including exceptions we deliberately do not preview.
            return !(a == 0 || a == 10 || a == 127 || a >= 224
                || (a == 100 && b >= 64 && b <= 127)
                || (a == 169 && b == 254)
                || (a == 172 && b >= 16 && b <= 31)
                || (a == 192 && b == 168)
                || (a == 192 && b == 0 && (c == 0 || c == 2))
                || (a == 192 && b == 88 && c == 99)
                || (a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100)))
                || (a == 203 && b == 0 && c == 113));
        }

        // Admit only ordinary global-unicast candidates; reject special-use, mapped,
        // translated, local, and unspecified addresses instead of interpreting them.
        if ((a & 0xe0) != 0x20) return false; // 2000::/3
        return !(a == 0x20 && b == 0x01 && (c <= 1 || (c == 0x0d && d == 0xb8))
            || a == 0x20 && b == 0x02          // deprecated 6to4
            || a == 0x3f && b == 0xfe         // former 6bone
            || a == 0x3f && b == 0xff && c < 0x10); // documentation 3fff::/20
    }
}
