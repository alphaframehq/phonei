# Admin panel: English and Hindi

The admin web panel is intentionally limited to English and Hindi. This does not change the Android app's supported command languages. English is the default. The language selector updates the page's declared language, static labels, placeholders and accessible names. Server identifiers, operator names, timestamps and numeric data remain literal, not translated.

The display preferences are language (English/Hindi), theme (system/light/dark), and density (comfortable/compact). Reset removes only the display preference record and restores English/system/comfortable. The preference helper stores these three whitelisted values under `phonei.admin.preferences.v1` in this browser. It never stores credentials, operator IDs, session tokens, audit records, installation IDs or provider settings. Storage may be denied or disabled; changing the current page display still works.

## UI integration contract

Load the fixed script `/admin/static/i18n.js` before the admin app script. It exposes `window.PhoneiAdminI18n`:

- `t(key, params)` returns a plain string for a fixed message. Interpolated identifiers/values stay literal. Assign it only using `textContent` or a known safe attribute, never HTML parsing.
- `apply(document)` updates `data-i18n` leaf nodes, explicitly marked `data-i18n-aria-label`, `data-i18n-placeholder`, and `data-i18n-title`, page language, theme/density flags, and the three preference selector values. It deliberately does not replace a node with child controls.
- `setLanguage("en"|"hi")`, `setTheme("system"|"light"|"dark")`, `setDensity("comfortable"|"compact")`, `resetPreferences()`, `getPreferences()`. Invalid values are ignored. A language change fires `phonei:admin-language` on the document; the admin app should rerender dynamic messages from its current state. No network calls are made by this helper.
- Map server error/status/action codes to fixed catalog keys. Unknown messages should use the localized generic error/unknown state, never display an arbitrary server message as markup. Do not pass secrets into interpolation.

Each new UI key must receive both English and Hindi strings. Do not relabel the English/Hindi language selector options with the currently selected language; mark the native-language options with `lang="en"`/`lang="hi"` and maintain their native names.

## Regression verification

Run `node --test backend/admin/test_i18n.cjs` for the standalone preference and localization contract. These tests check default English, Hindi switching, accessibility attributes, no replacement of nested controls, malformed/blocked storage, validated preferences and reset, fixed error fallback, and literal interpolation. This is not a certification of screen-reader accessibility.

From the combined `backend/` checkout run `python3 -m unittest admin.test_admin_ui_contract` to check real static markup/catalog coverage and text-only rendering. Run `python3 -m unittest admin.browser_acceptance` with the pinned Playwright package and a compatible installed Chromium (optional `PHONEI_TEST_CHROME` path), on a disposable test runner. The browser acceptance fixture uses the real local synthetic console and in-memory/browser-session access only; it restricts browser requests to that loopback origin, and produces no screenshot or trace containing credentials. It exercises owner, support and read-only roles, localized login/error state, nonsecret preferences/reset, revoke cancel/focus, expired recent-auth challenge, wrong/correct secret and rotated session, confirm and audit, basic visible text contrast, narrow viewport and 200% font resizing. Browser execution is a separate CI acceptance gate. The development environment had no Chromium executable, but [private staging branch CI #52553589800](https://github.com/alphaframehq/phonei/actions/runs/52553589800) passed the two actual synthetic browser acceptance scenarios on Google Chrome 158.0.8127.88 (console owner/read-only and exact Agent review/step-up/decision/execute). This evidence is limited to the exercised browser paths; complete accessibility and assistive-technology support remain unverified.

For the deployed staging UI (synthetic test accounts only), check:

1. The signed-out page and all authorized sections in both languages. Verify the document language, labeled inputs and controls, and localized errors and announcements. Do not translate technical IDs or alter stored data.
2. Keyboard-only sign-in, preference changes, tab movement, refresh, pagination, revoke confirmation/cancel, and sign-out. Focus must be visible and not obscured; dialogs should return focus to the invoking control.
3. Both light/dark and system themes; normal text contrast of at least 4.5:1 (3:1 for large text), non-text control/boundary and focus contrast where applicable. Compact mode must not hide focus or information.
4. At 200% text enlargement and narrow reflow, text must remain readable and controls usable without clipping. An individually scrollable data table can retain its two-dimensional layout; the whole page should not require horizontal scrolling.
5. Reload and reset preferences. A sign-out or language/theme preference change must not change authentication, authorization, installation status, or audit history.

See W3C's [resize text](https://www.w3.org/WAI/WCAG22/Understanding/resize-text.html), [reflow](https://www.w3.org/WAI/WCAG22/Understanding/reflow.html), [contrast](https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html) and [error identification](https://www.w3.org/WAI/WCAG22/Understanding/error-identification.html) guidance. Automated checks and keyboard/accessibility-tree inspection complement, but do not replace, testing with actual assistive technologies.
