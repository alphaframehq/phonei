"""Explicit browser acceptance: synthetic private loopback only, no model calls.

Run from backend/ using the same pinned Playwright/Chromium setup as
admin.browser_acceptance. This file is excluded from ordinary test discovery.
"""
import unittest
from playwright.sync_api import sync_playwright, expect
from .test_admin import synthetic_console
from .browser_acceptance import configure_browser, local_page, login, open_preferences, check_no_page_overflow


class AgentBrowserAcceptance(unittest.TestCase):
    def test_exact_review_step_up_decision_execute(self):
        with synthetic_console(agent_enabled=True) as f, sync_playwright() as p:
            browser=configure_browser(p)
            try:
                context,page=local_page(browser,f.origin,viewport={"width":320,"height":760})
                errors=[]
                page.on("pageerror",lambda _:errors.append("page error"))
                page.goto(f.origin+"/admin/")
                expect(page.locator("#nav-agent")).to_be_hidden()
                login(page,f.owner_id,f.owner_secret)
                expect(page.locator("#nav-agent")).to_be_visible()
                page.locator("#nav-agent").click()
                expect(page.locator("#view-agent")).to_be_visible()
                expect(page.locator("#view-agent")).to_contain_text("Deterministic demo planner")
                check_no_page_overflow(page)
                # Valid locale preference: Agent labels are real translated markup, no extra storage.
                open_preferences(page)
                page.locator("#admin-language").select_option("hi")
                expect(page.locator("#nav-agent")).to_have_text("एडमिन एजेंट")
                check_no_page_overflow(page)
                page.locator("#admin-language").select_option("en")
                page.locator("#agent-inspect").click()
                expect(page.locator("#view-agent")).to_contain_text(f.installation_id)
                expect(page.locator("#view-agent")).not_to_contain_text(f.other_installation)
                # Config preview is real, authorized, and explicitly no-apply.
                before=f.pool_path.read_bytes()
                page.locator("#agent-propose-preview").click()
                expect(page.locator("#agent-review")).to_be_visible()
                expect(page.locator("#agent-approve")).to_have_count(0)
                page.locator("#agent-review").click()
                expect(page.locator("#agent-approve")).to_be_disabled()
                page.locator("#agent-stepup-secret").fill("invalid")
                page.locator("#agent-stepup").click()
                expect(page.locator("#agent-status")).to_have_text("Password verification failed.")
                page.locator("#agent-stepup-secret").fill(f.owner_secret)
                page.locator("#agent-stepup").click()
                expect(page.locator("#agent-approve")).to_be_enabled()
                page.locator("#agent-approve").click()
                expect(page.locator("#agent-execute")).to_be_enabled()
                self.assertEqual(f.pool_path.read_bytes(),before)
                page.locator("#agent-execute").click()
                expect(page.locator("#agent-status")).to_have_text("Executed (terminal)")
                self.assertEqual(f.pool_path.read_bytes(),before)
                self.assertTrue(f.store.authorized("Bearer "+f.token))
                # Reject a proposal without executing or invalidating the real synthetic session.
                page.locator("#agent-propose-revoke").click()
                page.locator("#agent-review").click()
                page.locator("#agent-deny").click()
                expect(page.locator("#agent-status")).to_have_text("Denied (terminal)")
                self.assertTrue(f.store.authorized("Bearer "+f.token))
                # A new proposal requires separate explicit identity verification in this UI.
                page.locator("#agent-propose-revoke").click()
                page.locator("#agent-review").click()
                expect(page.locator("#agent-approve")).to_be_disabled()
                page.locator("#agent-stepup-secret").fill(f.owner_secret)
                page.locator("#agent-stepup").click()
                page.locator("#agent-approve").click()
                expect(page.locator("#agent-execute")).to_be_enabled()
                self.assertTrue(f.store.authorized("Bearer "+f.token))
                page.locator("#agent-execute").click()
                expect(page.locator("#agent-status")).to_have_text("Executed (terminal)")
                self.assertFalse(f.store.authorized("Bearer "+f.token))
                self.assertTrue(f.store.authorized("Bearer "+f.other_token))
                expect(page.locator("#agent-execute")).to_have_count(0)
                page.locator("#agent-audit").click()
                expect(page.locator("#view-agent")).to_contain_text("Agent audit")
                # App never stores credentials, CSRF, proposal IDs or agent tokens.
                self.assertEqual(page.evaluate("Object.keys(localStorage)"),["phonei.admin.preferences.v1"])
                self.assertEqual(page.evaluate("Object.keys(sessionStorage)"),[])
                self.assertNotIn("pa1_",page.evaluate("document.cookie"))
                self.assertEqual(errors,[])
                page.locator("#logout-button").click()
                expect(page.locator("#dashboard")).to_be_hidden()
                expect(page.locator("#view-agent")).to_be_empty()
                context.close()
                # Support can inspect exactly one granted target but can't propose/review/execute.
                context,page=local_page(browser,f.origin)
                page.goto(f.origin+"/admin/");login(page,f.support_id,f.support_secret)
                expect(page.locator("#nav-agent")).to_be_visible();page.locator("#nav-agent").click()
                expect(page.locator("#agent-inspect")).to_be_visible()
                expect(page.locator("#agent-propose-revoke")).to_have_count(0)
                expect(page.locator("#agent-propose-preview")).to_have_count(0)
                context.close()
                context,page=local_page(browser,f.origin)
                page.goto(f.origin+"/admin/");login(page,f.read_only_id,f.read_only_secret)
                expect(page.locator("#nav-agent")).to_be_hidden()
                context.close()
            finally:
                browser.close()


if __name__=="__main__":unittest.main()
