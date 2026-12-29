package com.phonei.reader.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/** Opt-in UI QA for explicitly supplied, operator-controlled public HTTPS fixtures. */
public final class ReaderDeviceQa extends Instrumentation {
    private static final String PHONEI = "com.phonei.app.dev";
    private static final String MARKER = "PHONEI-READER-QA-VALID";
    private static final long TIMEOUT = 45000;
    private static final Pattern HOST = Pattern.compile(
        "(?i)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern PATH = Pattern.compile("(?:/[A-Za-z0-9][A-Za-z0-9._~-]*)+");

    private Bundle arguments;
    private UiAutomation ui;
    private int cases;
    private String phase = "fixture validation";

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        arguments = args;
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            String mode = arguments == null ? "all" : arguments.getString("mode", "all");
            boolean positiveOnly = "positive".equals(mode);
            boolean repoPair = "positive_unsupported".equals(mode);
            if (!positiveOnly && !repoPair && !"all".equals(mode)) throw new AssertionError("Unrecognized QA mode");
            String valid = fixture("valid_url"), redirect = null, unsupported = null;
            if (positiveOnly || repoPair) {
                if (!immutableRawFixture(valid, "valid.html"))
                    throw new AssertionError("Positive mode requires the immutable repository fixture URL");
                if (repoPair) {
                    unsupported = fixture("unsupported_url");
                    if (!immutableRawFixture(unsupported, "unsupported.png"))
                        throw new AssertionError("Unsupported mode requires the immutable repository PNG fixture URL");
                }
            } else {
                redirect = fixture("redirect_url");
                unsupported = fixture("unsupported_url");
                String host = URI.create(valid).getHost().toLowerCase(Locale.ROOT);
                if (!host.equals(URI.create(redirect).getHost().toLowerCase(Locale.ROOT))
                        || !host.equals(URI.create(unsupported).getHost().toLowerCase(Locale.ROOT))
                        || URI.create(valid).getRawPath().equals(URI.create(redirect).getRawPath())
                        || URI.create(valid).getRawPath().equals(URI.create(unsupported).getRawPath())
                        || URI.create(redirect).getRawPath().equals(URI.create(unsupported).getRawPath()))
                    throw new AssertionError("Provide three distinct public fixture paths on the same controlled host");
            }

            ui = getUiAutomation();
            phase = "launch";
            getTargetContext().startActivity(new Intent(Intent.ACTION_MAIN)
                .setClassName(PHONEI, "com.phonei.app.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
            expect("Send ↑", false);

            phase = "review cancellation";
            review(valid);
            tap("Cancel");
            expect("Send ↑", false);
            absent("Use page text");
            pass("Read approval can be cancelled");

            phase = "valid static preview";
            review(valid);
            tap("Read once");
            expect(MARKER, true);
            expect(valid, false);
            expect("Open source", false);
            expect("Use page text", false);
            tap("Use page text");
            expect("Analyze ↑", false);
            expect("Page excerpt · analysis only", true);
            waitEditableContains(MARKER);
            absent("Send to cloud AI?");
            // This is an editable local draft only; never tap Analyze or Send once.
            // The minimal native home exposes New chat in its Menu drawer.
            tap("Menu");
            expect("New chat", false);
            tap("New chat");
            expect("Start a new chat?", false);
            tap("Start new chat");
            expect("Send ↑", false);
            absent("Analyze ↑");
            pass("Valid public preview and local-only analysis draft");

            if (!positiveOnly && !repoPair) {
                phase = "redirect refusal";
                review(redirect);
                tap("Read once");
                expect("This page redirects.", true);
                expect("Open source", false);
                absent("Use page text");
                absent("PHONEI-READER-QA-REDIRECT-TARGET");
                tap("Close");
                expect("Send ↑", false);
                pass("Redirect reported without opening source or creating a preview");
            }

            if (!positiveOnly) {
                phase = "unsupported content refusal";
                review(unsupported);
                tap("Read once");
                expect("This file type cannot be previewed as page text.", true);
                expect("Open source", false);
                absent("Use page text");
                tap("Close");
                expect("Send ↑", false);
                pass("Unsupported media reported without opening source or creating a preview");
            }

            report(result, "PHONEI_READER_QA_PASS cases=" + cases);
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            // Do not dump page contents, URLs or user data into automated diagnostics.
            report(result, "PHONEI_READER_QA_FAIL phase=" + phase + " reason=" + error.getClass().getSimpleName());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private String fixture(String key) {
        String value = arguments == null ? null : arguments.getString(key);
        if (value == null || value.length() > 1000) throw new AssertionError("Missing fixture");
        URI uri = URI.create(value);
        String host = uri.getHost(), path = uri.getRawPath();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || host.length() > 253
                || !HOST.matcher(host).matches() || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null
                || (uri.getPort() != -1 && uri.getPort() != 443) || path == null || !PATH.matcher(path).matches())
            throw new AssertionError("Fixture must be a named HTTPS host and simple public test path");
        return value;
    }

    private static boolean immutableRawFixture(String value, String file) {
        return value.matches("https://raw\\.githubusercontent\\.com/alphaframehq/phonei/[0-9a-f]{40}/tests/reader-device/fixtures/" + Pattern.quote(file));
    }

    private void review(String address) {
        enter("read " + address);
        tap("Send ↑");
        expect("Read public web page?", false);
        expect(address, true);
        expect("Read once", false);
    }

    private void pass(String value) {
        cases++;
        Bundle step = new Bundle();
        step.putString("stream", "\n" + value + "\n");
        sendStatus(0, step);
    }

    private void report(Bundle result, String value) {
        result.putString("stream", "\n" + value + "\n");
    }

    private AccessibilityNodeInfo root() {
        AccessibilityNodeInfo node = ui.getRootInActiveWindow();
        if (node == null || node.getPackageName() == null || !PHONEI.contentEquals(node.getPackageName())) return null;
        return node;
    }

    private void enter(String value) {
        long until = SystemClock.uptimeMillis() + TIMEOUT;
        while (SystemClock.uptimeMillis() < until) {
            AccessibilityNodeInfo field = editable(root());
            if (field != null) {
                Bundle text = new Bundle();
                text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
                if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text)) return;
            }
            SystemClock.sleep(180);
        }
        throw new AssertionError("No Phonei input field");
    }

    private void waitEditableContains(String marker) {
        long until = SystemClock.uptimeMillis() + TIMEOUT;
        while (SystemClock.uptimeMillis() < until) {
            AccessibilityNodeInfo field = editable(root());
            if (field != null && field.getText() != null && field.getText().toString().contains(marker)) return;
            SystemClock.sleep(180);
        }
        throw new AssertionError("Marker absent from local draft");
    }

    private void expect(String label, boolean partial) {
        long until = SystemClock.uptimeMillis() + TIMEOUT;
        while (SystemClock.uptimeMillis() < until) {
            if (find(root(), label, partial) != null) return;
            SystemClock.sleep(180);
        }
        throw new AssertionError("Expected label not found");
    }

    private void absent(String label) {
        AccessibilityNodeInfo node = root();
        if (node == null || find(node, label, true) != null)
            throw new AssertionError("Unexpected action or other app");
    }

    private void tap(String label) {
        long until = SystemClock.uptimeMillis() + TIMEOUT;
        while (SystemClock.uptimeMillis() < until) {
            AccessibilityNodeInfo node = find(root(), label, false);
            for (AccessibilityNodeInfo current = node; current != null; current = current.getParent()) {
                if (current.isEnabled() && current.isClickable()
                        && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
            }
            SystemClock.sleep(180);
        }
        throw new AssertionError("Expected action not available");
    }

    private static AccessibilityNodeInfo editable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isVisibleToUser() && node.isEditable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo match = editable(node.getChild(i));
            if (match != null) return match;
        }
        return null;
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node, String label, boolean partial) {
        if (node == null) return null;
        if (node.isVisibleToUser() && (matches(node.getText(), label, partial) || matches(node.getContentDescription(), label, partial)))
            return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo match = find(node.getChild(i), label, partial);
            if (match != null) return match;
        }
        return null;
    }

    private static boolean matches(CharSequence value, String label, boolean partial) {
        if (value == null) return false;
        String text = value.toString().toLowerCase(Locale.ROOT), expected = label.toLowerCase(Locale.ROOT);
        return partial ? text.contains(expected) : text.equals(expected) || text.startsWith(expected + ", ");
    }
}
