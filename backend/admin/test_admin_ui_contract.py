"""Static checks of the real admin markup and fixed catalog; no network/browser required."""

from html.parser import HTMLParser
from pathlib import Path
import re
import unittest

STATIC = Path(__file__).resolve().parent / "static"


class Markup(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.keys = set()
        self.duplicate_ids = set()
        self.ids = set()
        self.stack = []
        self.nested_translation = []
        self.void = {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"}

    def handle_starttag(self, tag, attrs):
        attributes = dict(attrs)
        if attributes.get("id"):
            key = attributes["id"]
            if key in self.ids:
                self.duplicate_ids.add(key)
            self.ids.add(key)
        self.keys.update(value for name, value in attrs if name in {
            "data-i18n", "data-i18n-aria-label", "data-i18n-placeholder", "data-i18n-title"
        } and value)
        for parent, marker in self.stack:
            if marker:
                self.nested_translation.append((parent, marker, tag))
        if tag not in self.void:
            self.stack.append((tag, attributes.get("data-i18n")))

    def handle_endtag(self, tag):
        for index in reversed(range(len(self.stack))):
            if self.stack[index][0] == tag:
                self.stack = self.stack[:index]
                break


class AdminUIContractTest(unittest.TestCase):
    def test_markup_and_script_use_catalog(self):
        catalog_source = (STATIC / "i18n.js").read_text(encoding="utf-8")
        html_source = (STATIC / "index.html").read_text(encoding="utf-8")
        app_source = (STATIC / "app.js").read_text(encoding="utf-8")
        catalog = re.findall(r"^\s{4}([a-z_]+): \[", catalog_source, re.MULTILINE)
        self.assertEqual(len(catalog), len(set(catalog)), "duplicated message keys")
        self.assertTrue(catalog)
        markup = Markup()
        markup.feed(html_source)
        js_keys = set(re.findall(r"\bt\(\s*['\"]([a-z_]+)['\"]\s*[,)]", app_source))
        # The app also selects these fixed tables/prefix families at runtime.
        js_keys.update({
            "session_expired", "bad_login", "forbidden", "invalid_request", "busy",
            "generic_error", "network_error", "revoke_not_found", "audit_pending",
            "reauth_required", "reauth_password", "reauth_help", "reauth_failed",
            "overview", "installations", "audit", "daily_calls", "health",
            "reserved_calls", "global_limit", "install_limit", "resets_at",
            "active", "expired", "total", "revoked_console", "database", "ready",
            "unavailable", "provider_status", "provider_unknown", "provider_configured",
            "provider_not_configured", "provider_reported", "last_checked", "status",
            "provider_role_main", "provider_role_fast", "provider_role_analysis", "provider_role_localize",
            "role_owner", "role_admin", "role_support", "role_read_only",
            "expiry", "usage", "audit_requested", "audit_revoked", "audit_missing", "audit_failed",
            "when", "actor", "action", "target"
        })
        self.assertTrue(markup.keys)
        self.assertTrue(js_keys)
        self.assertEqual((markup.keys | js_keys) - set(catalog), set(), "missing translations")
        self.assertEqual(markup.duplicate_ids, set(), "duplicated IDs")
        self.assertEqual(markup.nested_translation, [], "translation node must remain a text-only leaf")
        self.assertLess(html_source.index("i18n.js"), html_source.index("app.js"), "locale script must load first")
        # All labels are rendered as text, never as dynamic HTML, even when interpolating IDs.
        for needle in ("innerHTML", "outerHTML", "insertAdjacentHTML", "document.write("):
            self.assertNotIn(needle, app_source)
            self.assertNotIn(needle, catalog_source)


if __name__ == "__main__":
    unittest.main()
