"""Keyboard and delayed-read acceptance on the real private synthetic admin console.
Only local loopback synthetic operator and installation data; no provider/production calls.
"""
import unittest
import time
from playwright.sync_api import sync_playwright, expect
from admin.browser_acceptance import configure_browser, local_page, login, message
from admin.test_admin import synthetic_console


class AdminReadNavigationTest(unittest.TestCase):
    def with_fixture(self, callback):
        with synthetic_console() as fixture, sync_playwright() as playwright:
            browser=configure_browser(playwright)
            context,page=local_page(browser,fixture.origin,viewport={"width":320,"height":800})
            try:
                page.goto(fixture.origin+"/admin/")
                login(page,fixture.owner_id,fixture.owner_secret)
                callback(page,fixture)
            finally:
                context.close()
                browser.close()

    def test_stale_owner_read_cannot_replace_support_view(self):
        def work(page,fixture):
            old=[]
            def hold_owner(route):
                response=route.fetch()
                payload=response.json()
                assert response.status==200 and payload["items"]
                # Separate synthetic marker for detecting stale owner data after role change.
                payload["items"][0]["installation_id"]="old-owner-only-fixture"
                old.append((route,payload))
            pattern="**/admin/api/v1/installations*"
            page.route(pattern,hold_owner,times=1)
            page.locator("#nav-installations").click()
            expect(page.locator("#view-installations")).to_be_visible()
            page.wait_for_function("() => document.querySelector('#view-installations').getAttribute('aria-busy') === 'true'",timeout=4000)
            deadline=time.monotonic()+4
            while not old and time.monotonic()<deadline:
                page.wait_for_timeout(25)
            self.assertTrue(old,"owner installation read intercepted")
            expect(page.locator("#installation-list")).to_contain_text(message(page,"loading"))
            expect(page.locator("#next-button")).to_be_disabled()
            page.locator("#logout-button").click()
            expect(page.locator("#login-panel")).to_be_visible()
            login(page,fixture.support_id,fixture.support_secret)
            page.locator("#nav-installations").click()
            expect(page.locator("#installation-list")).to_contain_text(fixture.installation_id)
            expect(page.get_by_role("button",name=message(page,"revoke_confirm",installation=fixture.installation_id),exact=True)).to_have_count(0)
            held,payload=old.pop()
            with page.expect_response(lambda response:"/installations" in response.url):
                held.fulfill(status=200,json=payload)
            page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
            expect(page.locator("#installation-list")).not_to_contain_text("old-owner-only-fixture")
            expect(page.locator("#installation-list")).to_contain_text(fixture.installation_id)
            expect(page.locator("#view-installations")).to_have_attribute("aria-busy","false")
            expect(page.locator("#login-panel")).not_to_be_visible()
        self.with_fixture(work)

    def test_stale_unauthorized_read_does_not_evict_current_view(self):
        def work(page,fixture):
            pending=[]
            page.route("**/admin/api/v1/installations*",lambda route: pending.append(route),times=1)
            page.locator("#nav-installations").click()
            deadline=time.monotonic()+4
            while not pending and time.monotonic()<deadline:
                page.wait_for_timeout(25)
            self.assertTrue(pending,"stale request intercepted")
            page.locator("#nav-audit").click()
            expect(page.locator("#view-audit")).to_be_visible()
            expect(page.locator("#view-audit")).to_have_attribute("aria-busy","false")
            with page.expect_response(lambda response:"/installations" in response.url):
                pending.pop().fulfill(status=401,json={"error":"session_expired"})
            page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
            expect(page.locator("#view-audit")).to_be_visible()
            expect(page.locator("#dashboard")).to_be_visible()
            expect(page.locator("#login-panel")).not_to_be_visible()
        self.with_fixture(work)

    def test_keyboard_focus_after_refresh_language_and_revoke(self):
        def work(page,fixture):
            page.locator("#nav-installations").click()
            expect(page.locator("#installation-list")).to_contain_text(fixture.installation_id)
            refresh=page.locator("#refresh-button")
            refresh.focus()
            page.keyboard.press("Enter")
            expect(refresh).to_be_enabled()
            expect(refresh).to_be_focused()
            revoke=page.get_by_role("button",name=message(page,"revoke_confirm",installation=fixture.installation_id),exact=True)
            revoke.focus()
            page.evaluate("() => PhoneiAdminI18n.setLanguage('hi')")
            expect(page.locator("html")).to_have_attribute("lang","hi")
            translated=page.get_by_role("button",name=message(page,"revoke_confirm",installation=fixture.installation_id),exact=True)
            expect(translated).to_be_focused()
            page.keyboard.press("Enter")
            expect(page.locator("#revoke-cancel")).to_be_focused()
            page.keyboard.press("Escape")
            expect(page.locator("#revoke-dialog")).not_to_be_visible()
            expect(translated).to_be_focused()
            page.keyboard.press("Enter")
            # Require the real authenticated request and explicit step-up; a
            # fresh ordinary login may never revoke directly. Capture only
            # HTTP status, not cookie, credential, CSRF or request body.
            revoke_post=lambda response: response.url.endswith("/admin/api/v1/installations/revoke") and response.request.method=="POST"
            reauth_post=lambda response: response.url.endswith("/admin/api/v1/auth/reauth") and response.request.method=="POST"
            with page.expect_response(revoke_post) as challenge:
                page.locator("#revoke-confirm").click()
            self.assertEqual(challenge.value.status,403)
            expect(page.locator("#reauth-fields")).to_be_visible()
            expect(page.locator("#revoke-auth-error")).to_have_text(message(page,"reauth_required"))
            expect(page.locator("#revoke-password")).to_be_focused()
            self.assertTrue(fixture.store.authorized("Bearer "+fixture.token))
            page.locator("#revoke-password").fill(fixture.owner_secret)
            with page.expect_response(reauth_post) as step_up, page.expect_response(revoke_post) as completed:
                page.locator("#revoke-confirm").click()
            self.assertEqual(step_up.value.status,200)
            self.assertEqual(completed.value.status,200)
            expect(page.locator("#revoke-dialog")).not_to_be_visible()
            expect(page.locator("#notice")).to_have_text(message(page,"revoke_success"))
            expect(page.locator("#dashboard-heading")).to_be_focused()
            self.assertFalse(fixture.store.authorized("Bearer "+fixture.token))
        self.with_fixture(work)


if __name__=="__main__":
    unittest.main()

