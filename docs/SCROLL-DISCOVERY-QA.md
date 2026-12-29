# Scroll discovery and screenshot evidence follow-up

## Evidence from the second installed QA run

[Run 52528620501](https://github.com/alphaframehq/phonei/actions/runs/52528620501) used API36 dark at 360 × 720dp and 200% font. The initial Home screenshot showed the hero and fixed composer, with all three quick actions below the fold. The visible scrollbar was nearly indistinguishable: dominant thumb RGB 9,11,22 against background 13,16,32, approximately 1.04:1 contrast. The settings and device screens likewise showed a near-black scroll rail. Navigation tests succeeded, so this is an actual discoverability/contrast problem, not a claim that scrolling itself is broken.

The `device-tools` screenshot showed only the top/icon sliver of Calculator at the bottom, while its accessibility node was reported visible. That was inadequate evidence of the complete control's legibility.

## Small follow-up

- Dark API29+ ScrollViews use a 4dp thumb with the existing contrast-checked secondary palette color. Older API26–28 dark views use the native dark scroll context rather than calling an unavailable API. Normal layout, content order, scroll position and light palette remain unchanged.
- Increased font scale keeps the native vertical overflow thumb visible, to expose additional reachable actions. This does not create a fake scroll indicator on non-overflow pages or reduce the user's font size.
- The installed-app QA checkpoint now requires the full Calculator actionable bounds within the viewport, a minimum 48dp target, and a small top/bottom margin. If needed it performs a short real scrolling gesture on the dedicated emulator before screenshot capture. This prevents a partially visible icon/card from counting as the screenshot evidence. Existing navigation and all other checkpoints remain unchanged.

Run `ResearchAccessibilityTest` as described in [SCREENSHOT-ACCESSIBILITY-REPAIR.md](SCREENSHOT-ACCESSIBILITY-REPAIR.md); this adds API-specific fallback, contrast, font-scale and checkpoint wiring checks. Android source and test-class compilation are distinct from actual screenshot execution. In the next CI, visually confirm a readable rail on initial dark 200% Home/Settings, the entire Calculator control in the device-tools screenshot, and unchanged light normal-font navigation. API26–28 theme contrast and physical gesture/accessibility behavior remain unverified.

Voice QA caveat: the earlier screenshot taken shortly after Stop still showed the Android microphone pill. Android may show recent microphone usage for at least five seconds; the image alone neither proves nor disproves an active recording. Check release after the OS grace period on an isolated test device, not by changing/removing the privacy indicator.

References: [View scrollbar thumb API](https://developer.android.com/reference/android/view/View#setVerticalScrollbarThumbDrawable(android.graphics.drawable.Drawable)), [scrollbar fading](https://developer.android.com/reference/android/view/View#setScrollbarFadingEnabled(boolean)), [Android privacy indicators](https://source.android.com/docs/core/permissions/privacy-indicators).
