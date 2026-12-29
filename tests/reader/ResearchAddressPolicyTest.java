package com.phonei.app;

import java.net.InetAddress;
import java.net.Inet6Address;

public final class ResearchAddressPolicyTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        accept(v4(8, 8, 8, 8));
        accept(v4(100, 63, 255, 255));
        accept(v4(100, 128, 0, 0));
        accept(v4(172, 15, 255, 255));
        accept(v4(172, 32, 0, 0));
        accept(v4(198, 17, 255, 255));
        accept(v4(198, 20, 0, 0));
        accept(v6(0x2001, 0x4860, 0, 0, 0, 0, 0, 1));
        accept(v6(0x2606, 0x4700, 0, 0, 0, 0, 0, 1));

        reject(v4(0, 0, 0, 0));
        reject(v4(10, 1, 2, 3));
        reject(v4(100, 64, 0, 0));
        reject(v4(100, 127, 255, 255));
        reject(v4(127, 0, 0, 1));
        reject(v4(169, 254, 1, 1));
        reject(v4(172, 16, 0, 0));
        reject(v4(172, 31, 255, 255));
        reject(v4(192, 0, 0, 9));
        reject(v4(192, 0, 2, 1));
        reject(v4(192, 88, 99, 1));
        reject(v4(192, 168, 1, 1));
        reject(v4(198, 18, 0, 0));
        reject(v4(198, 19, 255, 255));
        reject(v4(198, 51, 100, 1));
        reject(v4(203, 0, 113, 1));
        reject(v4(224, 0, 0, 1));
        reject(v4(240, 0, 0, 1));
        reject(v4(255, 255, 255, 255));

        reject(v6(0, 0, 0, 0, 0, 0, 0, 0));
        reject(v6(0, 0, 0, 0, 0, 0, 0, 1));
        reject(v6(0, 0, 0, 0, 0, 0xffff, 0x0808, 0x0808));
        reject(v6(0x64, 0xff9b, 0, 0, 0, 0, 0x0808, 0x0808));
        reject(v6(0x2001, 0x0000, 0, 0, 0, 0, 0, 1));
        reject(v6(0x2001, 0x01ff, 0, 0, 0, 0, 0, 1));
        reject(v6(0x2001, 0x0db8, 0, 0, 0, 0, 0, 1));
        reject(v6(0x2002, 0, 0, 0, 0, 0, 0, 1));
        reject(v6(0x3ffe, 0, 0, 0, 0, 0, 0, 1));
        reject(v6(0x3fff, 0x0fff, 0, 0, 0, 0, 0, 1));
        reject(v6(0xfc00, 0, 0, 0, 0, 0, 0, 1));
        reject(v6(0xfd00, 0, 0, 0, 0, 0, 0, 1));
        reject(v6(0xfe80, 0, 0, 0, 0, 0, 0, 1));
        reject(v6(0xfec0, 0, 0, 0, 0, 0, 0, 1));
        reject(v6(0xff00, 0, 0, 0, 0, 0, 0, 1));
        reject(null);

        check(!ResearchAddressPolicy.allPublicCandidates(null));
        check(!ResearchAddressPolicy.allPublicCandidates(new InetAddress[0]));
        check(!ResearchAddressPolicy.allPublicCandidates(new InetAddress[]{
            v4(8, 8, 8, 8), v4(192, 0, 2, 1)}));
        check(!ResearchAddressPolicy.allPublicCandidates(new InetAddress[]{v4(8, 8, 8, 8), null}));
        check(ResearchAddressPolicy.allPublicCandidates(new InetAddress[]{
            v4(8, 8, 8, 8), v6(0x2001, 0x4860, 0, 0, 0, 0, 0, 1)}));

        System.out.println(checks + " research address precheck assertions passed (no network)");
    }

    // Construct addresses from bytes only; no resolution or connections.
    private static InetAddress v4(int... octets) throws Exception {
        byte[] raw = new byte[4];
        for (int i = 0; i < raw.length; i++) raw[i] = (byte) octets[i];
        return InetAddress.getByAddress(raw);
    }
    private static InetAddress v6(int... words) throws Exception {
        byte[] raw = new byte[16];
        for (int i = 0; i < words.length; i++) {
            raw[i * 2] = (byte) (words[i] >> 8);
            raw[i * 2 + 1] = (byte) words[i];
        }
        return Inet6Address.getByAddress(null, raw, -1);
    }

    private static void accept(InetAddress address) { check(ResearchAddressPolicy.isPublicCandidate(address)); }
    private static void reject(InetAddress address) { check(!ResearchAddressPolicy.isPublicCandidate(address)); }
    private static void check(boolean result) {
        if (!result) throw new AssertionError("Address policy check " + (checks + 1) + " failed");
        checks++;
    }
}
