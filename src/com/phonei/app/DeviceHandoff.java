package com.phonei.app;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

final class DeviceHandoff {
    enum Outcome { OPENED, NO_HANDLER, BLOCKED }

    /**
     * Returns the web destination to offer after a missing handler.
     * The caller displays the destination and waits for approval.
     */
    static String webAlternative(Command command, Outcome outcome) {
        if (outcome != Outcome.NO_HANDLER) return null;

        switch (command.kind) {
            case WEATHER:
                return "https://www.google.com/search?q=weather";
            case SEARCH:
                return "https://www.google.com/search?q=" + encode(command.arg);
            case MAP:
                String url = "https://www.google.com/maps/search/?api=1&query=" + encode(command.arg);
                return url.length() <= 2048 ? url : null;
            default:
                return null;
        }
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    private DeviceHandoff() {}
}
