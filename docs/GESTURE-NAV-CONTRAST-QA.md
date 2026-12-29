# Installed gesture-navigation contrast diagnostic

This is an optional instrumented observation, not a production UI change or a claim that the system handle is fixed.

## Actual evidence

Repaired installed API36 run [52533965019](https://github.com/alphaframehq/phonei/actions/runs/52533965019), artifact `phonei-ux-api36` (18150785715), compact dark at 200% font (360 × 720dp; 720 × 1440px):

| App-owned screen | Observed gesture-handle RGB | Background RGB | Relative contrast |
| --- | --- | --- | --- |
| Initial Home | `#05060d` | `#0d1020` | 1.07:1 |
| Same Home, after scroll to device card | `#ececee` | `#0d1020` | 16.01:1 |
| Device controls | `#ececee` | `#0d1020` | 16.01:1 |

These are actual central handle/background colors sampled from the full, uncropped PNGs, not source-palette estimates. Initial status-bar icons are already white and readable. The initial gesture handle is not.

The manifest targets API36. [Android system-bar design guidance](https://developer.android.com/design/ui/mobile/guides/foundations/system-bars) describes transparent gesture navigation and dynamically adapting handle color on Android 15+. [Android 15 target behavior](https://developer.android.com/about/versions/15/behavior-changes-15) also distinguishes gesture navigation from three-button contrast enforcement. The system may adapt asynchronously as the launch surface changes to dark Home; similarity of the later background makes a stale initial tint plausible. Neither that timing nor the light platform launch theme is a proven root cause. App appearance flags in the repaired Activity are already applied after decor installation, content, attach/focus. Do not move the modern insets-controller call ahead of decor initialization or add arbitrary app delays/forced navigation modes.

## Optional diagnostic run

Use a fresh isolated development emulator, normal existing compact-dark-large-font fixture with API35+ and actual gesture navigation selected (document whether this was the navigation mode). The regular app package and fixture are unchanged; compile/install the test-only update and add the argument to the existing runner invocation after its usual emulator configuration and fresh app-data setup:

```
adb shell am instrument -w -r -e profile compact-dark-large-font -e nav_diagnostic true com.phonei.emulator.tests/com.phonei.emulator.PhoneiUxSmoke
```


The normal `compact-dark-large-font-home.png` is retained, before any scroll. Immediately after it, the instrumented test waits untouched for at least 1500ms, checks the active Phonei Home, and captures one optional additional screenshot:

- `compact-dark-large-font-home-nav-settled.png`

`PHONEI_QA_NAV_DIAGNOSTIC` JSON contains profile, sdk, earlyCaptureCompleteMs, settledCaptureCompleteMs, minimumUntouchedWaitMs (time since launch request measured on the monotonic clock). Capture completion includes accessibility readiness and screenshot I/O; it is not exact compositor-frame timing. No user gesture or app window rebuild happens before the settled screenshot. The regular ten screenshots and assertions still run. This extra screenshot and JSON are opt-in; the shared collector must explicitly allow them when integrating, never silently drop the original Home.

Inspect the exact same pixel region on both PNGs (center 30% width, from 30 to 12 px above the bottom for this exact portrait fixture); log common background and handle RGB values and standard luminance contrast. Compare the later untouched capture before examining post-scroll screenshot. If the early handle is dark but the untouched settled handle becomes bright, the evidence supports asynchronous adaptation; if both are dark and later scroll is bright, report unchanged until interaction and investigate SystemUI/system-nav state. If not in gesture mode, or capture does not contain the handle, mark contrast observation unavailable; do not call it a pass. This does not test physical gestures, change the Android navigation mode, modify the app, or verify OEM behavior.
