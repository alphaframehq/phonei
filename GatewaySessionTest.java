package com.phonei.app;

final class GatewaySessionTest {
    static int count;

    static void check(boolean condition, String label) {
        count++;
        if (!condition) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        String host = "https://gateway.example";
        GatewaySession session = new GatewaySession();
        check(session.tokenFor(host).isEmpty(), "first use requires token");
        session.set(host, "test-token-one");
        for (String equivalent : new String[] {
            host, host + "/", host + ":443", "HTTPS://GATEWAY.EXAMPLE:443/"
        }) {
            check(GatewaySession.sameOrigin(host, equivalent), "equivalent origin");
            check(session.tokenFor(equivalent).equals("test-token-one"), "equivalent origin token");
        }
        for (String different : new String[] {
            "https://other.example", host + ":444", "https://gateway.example."
        }) {
            check(!GatewaySession.sameOrigin(host, different), "different origin");
            check(session.tokenFor(different).isEmpty(), "no cross-origin credential");
        }
        for (String invalid : new String[] {
            "", "http://gateway.example", host + "/path", host + "?query",
            host + "#fragment", "https://user@gateway.example", "https://@gateway.example",
            "https://gateway.example:", host + ":0", host + ":65536",
            "https://gâtewày.example", "https://[fe80::1%25wlan0]", "https:///",
            "https:gateway.example", null
        }) {
            check(GatewaySession.originOf(invalid) == null, "reject invalid origin: " + invalid);
            check(session.tokenFor(invalid).isEmpty(), "reject credential lookup: " + invalid);
        }
        check(GatewaySession.sameOrigin("https://[2001:db8::1]", "HTTPS://[2001:DB8::1]:443/"), "IPv6 origin");
        check(GatewaySession.sameOrigin("https://xn--bcher-kva.example", "HTTPS://XN--BCHER-KVA.EXAMPLE"), "ASCII IDN");
        session.set(host + ":444", "test-token-two");
        check(session.tokenFor(host).isEmpty(), "old origin invalid after replacement");
        check(session.tokenFor(host + ":444").equals("test-token-two"), "newly entered token");
        check(session.tokenFor(host + ":444").equals("test-token-two"), "same-origin retry");
        session.set(host + ":444", "");
        check(session.tokenFor(host + ":444").isEmpty(), "clear current token");
        session.set(host, "test-token-three");
        session.set("", "not-retained");
        check(session.tokenFor(host).isEmpty(), "disabled gateway forgets token");
        check(session.tokenFor("").isEmpty(), "invalid endpoint never has token");
        check(new GatewaySession().tokenFor(host).isEmpty(), "restart does not persist credential");
        System.out.println(count + " gateway origin and credential checks passed");
    }
}
