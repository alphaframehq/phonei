package com.phonei.app;

import java.util.Arrays;

/** Owner-thread exact credential filter. No Android, logging, storage, network
 * or exception data. Input is already validated by the bounded queue. */
final class GatewayBearerGuard implements AutoCloseable {
    static final int MAX_BEARER = 2048, MAX_DELTA = 4096;
    static final class Blocked extends RuntimeException {
        Blocked() { super("Private reply rejected"); }
    }
    private final char[] key;
    private final int[] overlap;
    private int pending;
    private boolean closed;

    static boolean contains(String value, String activeBearer) {
        return value != null && activeBearer != null && !activeBearer.isEmpty()
            && value.indexOf(activeBearer) >= 0;
    }
    GatewayBearerGuard(String activeBearer) {
        if (activeBearer == null || activeBearer.isEmpty() || activeBearer.length() > MAX_BEARER)
            throw new Blocked();
        for (int i = 0; i < activeBearer.length(); i++) {
            char c = activeBearer.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' ||
                  c >= '0' && c <= '9' || "._~+/=-".indexOf(c) >= 0))
                throw new Blocked();
        }
        key = activeBearer.toCharArray();
        overlap = new int[key.length];
        for (int i = 1, k = 0; i < key.length; i++) {
            while (k > 0 && key[i] != key[k]) k = overlap[k - 1];
            if (key[i] == key[k]) k++;
            overlap[i] = k;
        }
    }
    /** Returns an append-only safe delta, possibly empty. On an exact full
     * match, throws without returning ANY part of this call's delta. */
    String push(String delta) {
        if (closed || delta == null || delta.length() > MAX_DELTA) {
            close(); throw new Blocked();
        }
        StringBuilder safe = new StringBuilder(delta.length() + pending);
        for (int i = 0; i < delta.length(); i++) {
            char c = delta.charAt(i);
            while (pending > 0 && c != key[pending]) {
                int fallback = overlap[pending - 1];
                safe.append(key, 0, pending - fallback);
                pending = fallback;
            }
            if (c == key[pending]) {
                if (++pending == key.length) {
                    close(); throw new Blocked();
                }
            } else safe.append(c);
        }
        return safe.toString();
    }
    /** Only when protocol COMPLETE has been validated, including EOF.
     * The pending prefix cannot become a full match after successful terminal. */
    String finish() {
        if (closed) throw new Blocked();
        try { return new String(key, 0, pending); }
        finally { close(); }
    }
    @Override public void close() {
        closed = true;
        pending = 0;
        Arrays.fill(key, '\0');
        Arrays.fill(overlap, 0);
    }
}
