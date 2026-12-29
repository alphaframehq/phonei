"""Real loopback admin UI acceptance (run from backend/ with pinned Playwright).

The test server fixture is synthetic, never calls a provider, and is destroyed
after the run. No screenshots, traces, passwords, or tokens are logged.
"""
from pathlib import Path
import os
import unittest
from urllib.parse import urlsplit

from playwright.sync_api import sync_playwright, expect
from admin.test_admin import synthetic_console
from admin.server import SESSION_COOKIE


PREF_KEY = "phonei.admin.preferences.v1"


def message(page, key, **params):
    return page.evaluate("([key, params]) => PhoneiAdminI18n.t(key, params)", [key, params])


def configure_browser(playwright):
    binary = os.environ.get("PHONEI_TEST_CHROME")
    options = {"headless": True, "args": ["--disable-dev-shm-usage"]}
    if binary:
        options["executable_path"] = str(Path(binary))
    return playwright.chromium.launch(**options)


def local_page(browser, origin, *, viewport=None):
    # Browser may never reach external pages or services. Only the synthetic
    # loopback origin supplied by the real test fixture is permitted.
    assert urlsplit(origin).hostname == "127.0.0.1"
    context = browser.new_context(viewport=viewport or {"width": 1280, "height": 800})
    context.route("**/*", lambda route: route.continue_() if route.request.url.startswith(origin + "/") else route.abort())
    page = context.new_page()
    page.set_default_timeout(6000)
    return context, page


def open_preferences(page):
    if not page.locator(".preferences").evaluate("e => e.open"):
        page.locator(".preferences > summary").click()


def login(page, operator, secret):
    page.locator("#operator").fill(operator)
    page.locator("#password").fill(secret)
    page.locator("#login-button").click()
    expect(page.locator("#dashboard")).to_be_visible()


def check_no_page_overflow(page):
    assert page.evaluate("""() => {
      const root = document.documentElement;
      return root.scrollWidth <= root.clientWidth + 2;
    }"""), "the page itself overflows horizontally"


def check_visible_text_contrast(page):
    # Calculate contrast for visible, plain-color, non-disabled translated
    # leaf text. Complex gradients/background images require manual review.
    failures = page.evaluate("""() => {
      const parse = value => {
        const match = value.match(/^rgba?\\(([^)]+)\\)$/);
        if (!match) return null;
        const numbers = match[1].split(/[,\\s/]+/).filter(Boolean).map(Number);
        return numbers.length >= 3 && numbers.every(Number.isFinite)
          ? [numbers[0], numbers[1], numbers[2], numbers[3] ?? 1] : null;
      };
      const compose = (top, below) => [
        top[0] * top[3] + below[0] * (1-top[3]),
        top[1] * top[3] + below[1] * (1-top[3]),
        top[2] * top[3] + below[2] * (1-top[3]), 1
      ];
      const linear = component => {
        const value = component / 255;
        return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
      };
      const luminance = rgb => 0.2126*linear(rgb[0]) + 0.7152*linear(rgb[1]) + 0.0722*linear(rgb[2]);
      const failures = [];
      let checked = 0;
      for (const el of document.querySelectorAll("[data-i18n], button, label, h1, h2, p, dt, dd, summary")) {
        if (!el.getClientRects().length || el.childElementCount || !el.textContent.trim() ||
            el.matches(":disabled, option") || el.closest("[hidden], [inert]")) continue;
        const style = getComputedStyle(el);
        if (style.visibility !== "visible") continue;
        const text = parse(style.color);
        if (!text) continue;
        const ancestors = [];
        let supported = true;
        for (let node = el; node; node = node.parentElement) {
          const css = getComputedStyle(node), bg = parse(css.backgroundColor);
          if (css.backgroundImage !== "none" || !bg || Number(css.opacity) !== 1) { supported = false; break; }
          ancestors.push(bg);
          if (bg[3] === 1) break;
        }
        if (!supported) continue;
        let bg = [255,255,255,1];
        for (const color of ancestors.reverse()) bg = compose(color, bg);
        const fg = compose(text, bg);
        const a = luminance(bg), b = luminance(fg);
        const ratio = (Math.max(a,b)+0.05)/(Math.min(a,b)+0.05);
        const size = parseFloat(style.fontSize), weight = parseFloat(style.fontWeight);
        const threshold = size >= 24 || (size >= 18.66 && weight >= 700) ? 3 : 4.5;
        checked++;
        if (ratio + 0.01 < threshold) failures.push({
          key: el.getAttribute("data-i18n") || el.tagName.toLowerCase(), ratio: Number(ratio.toFixed(2)), threshold
        });
      }
      return {checked, failures};
    }""")
    assert failures["checked"] >= 3, "contrast fixture sampled too little visible translated text"
    assert not failures["failures"], f"plain-color text contrast failures: {failures['failures']}"


class AdminBrowserTest(unittest.TestCase):
    def test_real_owner_and_read_only_flow(self):
        with synthetic_console() as fixture, sync_playwright() as playwright:
            browser = configure_browser(playwright)
            try:
                self.owner_and_read_only(browser, fixture)
            finally:
                browser.close()

    def owner_and_read_only(self, browser, fixture):
        context, page = local_page(browser, fixture.origin)
        try:
            response = page.goto(fixture.origin + "/admin/")
            self.assertEqual(response.status, 200)
            expect(page.locator("#login-button")).to_be_visible()
            expect(page.locator("html")).to_have_attribute("lang", "en")
            # Actual keyboard focus starts somewhere actionable, not body.
            page.keyboard.press("Tab")
            focused = page.evaluate("""() => {
              const e = document.activeElement, s = getComputedStyle(e);
              return e !== document.body && !!e.getClientRects().length &&
                (s.outlineStyle !== 'none' && s.outlineWidth !== '0px' || s.boxShadow !== 'none');
            }""")
            self.assertTrue(focused, "keyboard focus must be visible")
            # Labels include the actual accessible names of the inputs.
            expect(page.get_by_label(message(page, "operator"), exact=True)).to_be_visible()
            expect(page.get_by_label(message(page, "password"), exact=True)).to_be_visible()
            open_preferences(page)
            for theme in ("light", "dark"):
                page.locator("#admin-theme").select_option(theme)
                expect(page.locator("html")).to_have_attribute("data-theme", theme)
                check_visible_text_contrast(page)
            page.locator("#admin-density").select_option("compact")
            expect(page.locator("html")).to_have_attribute("data-density", "compact")
            page.locator("#admin-language").select_option("hi")
            expect(page.locator("html")).to_have_attribute("lang", "hi")
            expect(page.get_by_role("button", name=message(page, "sign_in"), exact=True)).to_be_visible()
            expect(page.get_by_label(message(page, "operator"), exact=True)).to_be_visible()
            expect(page.get_by_label(message(page, "password"), exact=True)).to_be_visible()
            self.assertEqual(page.evaluate("() => JSON.parse(localStorage.getItem('phonei.admin.preferences.v1'))"),
                             {"language":"hi","theme":"dark","density":"compact"})
            page.reload()
            open_preferences(page)
            expect(page.locator("html")).to_have_attribute("lang", "hi")
            expect(page.locator("#admin-theme")).to_have_value("dark")
            expect(page.locator("#admin-density")).to_have_value("compact")
            # Responsive width and text enlargement are distinct checks.
            page.set_viewport_size({"width": 320, "height": 740})
            check_no_page_overflow(page)
            expect(page.locator("#login-button")).to_be_visible()
            page.set_viewport_size({"width": 800, "height": 1000})
            page.evaluate("document.documentElement.style.fontSize='200%'")
            check_no_page_overflow(page)
            expect(page.locator("#login-button")).to_be_visible()
            page.evaluate("document.documentElement.style.fontSize=''")
            page.set_viewport_size({"width":1280,"height":800})
            # Bad sign-in has localized visible error, not raw server text.
            page.locator("#operator").fill(fixture.owner_id)
            page.locator("#password").fill("synthetic-invalid-password")
            page.locator("#login-button").click()
            expect(page.locator("#notice")).to_have_attribute("role", "status")
            expect(page.locator("#notice")).to_have_attribute("aria-live", "polite")
            expect(page.get_by_text(message(page, "bad_login"), exact=True)).to_be_visible()
            login(page, fixture.owner_id, fixture.owner_secret)
            page.locator("#nav-installations").click()
            expect(page.locator("#installation-list")).to_contain_text(fixture.installation_id)
            check_visible_text_contrast(page)
            page.set_viewport_size({"width":320,"height":740})
            check_no_page_overflow(page)
            expect(page.locator("#nav-installations")).to_be_visible()
            page.set_viewport_size({"width":800,"height":1000})
            page.evaluate("document.documentElement.style.fontSize='200%'")
            check_no_page_overflow(page)
            expect(page.locator("#nav-installations")).to_be_visible()
            page.evaluate("document.documentElement.style.fontSize=''")
            page.set_viewport_size({"width":1280,"height":800})
            # Test read-only operator while installation is active.
            readonly_context, readonly = local_page(browser, fixture.origin)
            try:
                readonly.goto(fixture.origin + "/admin/")
                login(readonly, fixture.read_only_id, fixture.read_only_secret)
                expect(readonly.locator("#nav-installations")).not_to_be_visible()
                expect(readonly.locator("#nav-audit")).not_to_be_visible()
                expect(readonly.get_by_role("button", name=message(readonly, "revoke_confirm", installation=fixture.installation_id), exact=True)).to_have_count(0)
                readonly.locator("#logout-button").click()
                expect(readonly.locator("#login-button")).to_be_visible()
            finally:
                readonly_context.close()
            support_context, support = local_page(browser, fixture.origin)
            try:
                support.goto(fixture.origin + "/admin/")
                login(support, fixture.support_id, fixture.support_secret)
                support.locator("#nav-installations").click()
                expect(support.locator("#installation-list")).to_contain_text(fixture.installation_id)
                expect(support.get_by_role("button", name=message(support, "revoke_confirm", installation=fixture.installation_id), exact=True)).to_have_count(0)
                expect(support.locator("#nav-audit")).not_to_be_visible()
                support.locator("#logout-button").click()
                expect(support.locator("#login-button")).to_be_visible()
            finally:
                support_context.close()
            revoke = page.get_by_role("button", name=message(page, "revoke_confirm", installation=fixture.installation_id), exact=True)
            expect(revoke).to_be_visible()
            revoke.click()
            expect(page.get_by_role("dialog", name=message(page, "confirm_revoke"), exact=True)).to_be_visible()
            expect(page.locator("#revoke-cancel")).to_be_focused()
            page.locator("#revoke-cancel").click()
            expect(page.locator("#revoke-dialog")).not_to_be_visible()
            expect(revoke).to_be_focused()
            # Reset is presentation-only and must not revoke or sign out.
            open_preferences(page)
            page.locator("#admin-preferences-reset").click()
            expect(page.locator("html")).to_have_attribute("lang", "en")
            expect(page.locator("#nav-installations")).to_be_visible()
            expect(page.locator("#installation-list")).to_contain_text(fixture.installation_id)
            self.assertIsNone(page.evaluate("(key) => localStorage.getItem(key)", PREF_KEY))
            revoke = page.get_by_role("button", name=message(page, "revoke_confirm", installation=fixture.installation_id), exact=True)
            expect(revoke).to_be_visible()
            # Synthetic fixture only: simulate recent-auth having elapsed without
            # waiting five minutes. Never print cookies, CSRF, passwords or tokens.
            old_handle = next(c["value"] for c in context.cookies() if c["name"] == SESSION_COOKIE)
            row = fixture.server.auth.session(old_handle)
            row.authenticated -= 301
            revoke.click()
            expect(page.locator("#revoke-dialog")).to_be_visible()
            page.locator("#revoke-confirm").click()
            expect(page.locator("#reauth-fields")).to_be_visible()
            expect(page.locator("#revoke-auth-error")).to_have_text(message(page, "reauth_required"))
            expect(page.locator("#revoke-password")).to_be_focused()
            self.assertTrue(fixture.store.authorized("Bearer " + fixture.token))
            page.locator("#revoke-password").fill("synthetic-invalid-operator-secret")
            page.locator("#revoke-confirm").click()
            expect(page.locator("#revoke-auth-error")).to_have_text(message(page, "reauth_failed"))
            self.assertTrue(fixture.store.authorized("Bearer " + fixture.token))
            page.locator("#revoke-password").fill(fixture.owner_secret)
            page.locator("#revoke-confirm").click()
            expect(page.locator("#revoke-dialog")).not_to_be_visible()
            expect(page.get_by_text(message(page, "revoke_success"), exact=True)).to_be_visible()
            new_handle = next(c["value"] for c in context.cookies() if c["name"] == SESSION_COOKIE)
            self.assertTrue(new_handle != old_handle, "recent authentication must rotate session handle")
            self.assertFalse(fixture.store.authorized("Bearer " + fixture.token))
            page.locator("#nav-audit").click()
            expect(page.get_by_text(message(page, "audit_revoked"), exact=True)).to_be_visible()
            # Ensure no credentials/tokens in web storage after authenticated actions.
            self.assertEqual(page.evaluate("Object.keys(localStorage)"), [])
            self.assertEqual(page.evaluate("Object.keys(sessionStorage)"), [])
            page.locator("#logout-button").click()
            expect(page.locator("#login-button")).to_be_visible()
        finally:
            context.close()


if __name__ == "__main__":
    unittest.main()
