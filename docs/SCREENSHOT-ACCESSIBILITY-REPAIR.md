# Targeted Android UX repair after installed screenshot review

## Objective evidence

[CI run 52528620501](https://github.com/alphaframehq/phonei/actions/runs/52528620501) produced actual installed-app screenshots on the API 36 emulator. The verified `compact-dark-large-font` profile was 360 × 720dp, fontScale 2.0, dark mode. This was not a design mockup.

- `compact-dark-large-font-home.png`: at initial Home, the status icons and gesture handle were nearly black (dominant foreground RGB 5,6,13 on background 13,16,32). The research screen subsequently showed white icons on the same background, so the initial window appearance was inconsistent.
- `compact-dark-large-font-research.png`: the single-line topic prompt clipped after “What do you want to fi”.
- `compact-dark-large-font-research-dialog.png`: the public-HTTPS example and underline were nearly black (RGB 12,12,15 over dialog panel 30,31,37).

## Narrow corrections

- Apply status and navigation icon appearance with the Android 30+ masked WindowInsetsController API; reapply after content attachment and on window focus so initial theme flags cannot win. Keep the existing older-device flag fallback, preserving unrelated flags and all existing system bar / keyboard insets.
- At narrow widths or increased font scale, provide a persistent wrapping label for the research topic. Keep the original single-line query, length/empty validation, and review flow. Standard compact layout keeps its existing inline hint.
- Create the URL/address input using the actual light/dark dialog context, set the Phonei text and secondary colors explicitly, and replace the low-contrast native underline with a visible outlined surface. The original example prompt is a persistent wrapping label associated with the editable field for accessibility; typed URI/address remains single-line and validation is unchanged. No search or web request is issued without the existing review.

## Verification

From repository root:

```sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -d "$out" src/com/phonei/app/{InputPresentationPolicy,UiDesign}.java tests/ux/ResearchAccessibilityTest.java
java -cp "$out" com.phonei.app.ResearchAccessibilityTest
```

The fixtures verify policy thresholds, nominal light/dark contrast, masked platform flag usage and attach/focus reapplication, label association, and original single-line URL/input validation. They do not assert the appearance of a new screenshot.

Next installed QA run: compare API 36 dark 200% initial Home (readable clock/status/gesture), Research (entire topic label), and public-HTTPS dialog (visible example and input outline); type synthetic `https://example.org` then Cancel without sending. Compare API 30/light normal-font and a wide layout to ensure no regression. Keep actual visual and TalkBack/IME/device review separate from automated source tests. Use only CI-safe synthetic screenshot artifacts; no customer data, audio, APK, or source screenshot mockups are deliverable here.

References: [WindowInsetsController](https://developer.android.com/reference/android/view/WindowInsetsController), [edge-to-edge Views](https://developer.android.com/develop/ui/views/layout/edge-to-edge), [Android maximum font scale](https://developer.android.com/about/versions/14/features#non-linear-font-scaling), [accessible Views](https://developer.android.com/guide/topics/ui/accessibility/views/apps-views).
