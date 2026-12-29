# Optional expanded/tablet-like landscape installed QA

This extends the existing opt-in API36 emulator profiles, not a new app design or automated claim about physical tablets. It adds no app, CI, packaging or catalog changes.

## Profiles and evidence

Existing `expanded-light` and `expanded-dark-large-font` use a requested 1600 × 1200px display at density 240 (approximately 1067 × 800dp), fontScale 1.0 or 2.0, and light/dark mode respectively. The test now requires the *actual* target configuration to be at least 840dp wide, Android landscape orientation and width greater than height, with the exact requested font scale and night mode. A mismatch is a test setup failure, not a successful landscape run.

For expanded profiles only, the installed app must expose:

- Home composer: a fully visible editable field (at least 100 × 24dp) and fully visible actionable Send control (at least 48 × 48dp); if on-device recognition is available, Speak and Hey Phonei must also be complete 48dp controls. Their bounds must not overlap each other or the editor. Without local recognition, typing remains and voice controls must be absent. The existing initial Home screenshot retains its checkpoint.
- Typed composer: the synthetic “Open calculator” value remains intact; re-check the composer controls and capture `expanded-composer-draft` before tapping Send. No approved system action is executed.
- Settings: the entire actionable Voice & wake word card (existing scroll/readable-target helper) before `expanded-settings-voice`, and the complete Permissions & privacy card before the existing settings-privacy screenshot.
- Approval: all three fully visible actionable controls (Allow once, Always allow, Cancel), minimum 48dp each, and a visible explanation. Their bounds must not overlap. The existing approval screenshot is captured, followed by Cancel; no saved grant or real device handoff is made.

The prior ten mandatory UX checkpoints (including the Home device-target evidence) remain unchanged for compact profiles. For the two expanded profiles, the collector must conditionally allow and require the two additional slugs, for twelve screenshots. No extra target metadata labels are produced, to preserve the existing collector contract. The visual review must still confirm that text really wraps and does not clip at 200%, status/navigation icons are legible, and controls look usable. Accessibility geometry plus an app screenshot cannot by itself prove complete glyph legibility, TalkBack order, soft-keyboard behavior, fold hinges, or rotation on a physical device.

## Run without duplicate packaging

After integrating the test and extending the screenshot collector's required set as described, use the existing GitHub **Verify source and emulator → Run workflow**, enable `full_ux`, or from an authenticated repository CLI:

```sh
gh workflow run verify.yml --ref main -f full_ux=true
```

Existing workflow runs both normal baseline jobs and the optional UX runner; the latter builds/installs once and reuses the same packages across profiles. On a **dedicated disposable** API36 emulator with the app/test APKs from the exact candidate already installed, avoid rebuilding by running directly:

```sh
PHONEI_FULL_UX=true ANDROID_SERIAL=emulator-5554 bash scripts/emulator-ux.sh
```

The existing runner configures size, density, font and night mode and clears only its test app between fixture profiles. It restores overrides at exit. If the image reports an unexpected orientation, correct the test display configuration on the disposable emulator (the equivalent portrait default size with a 90° user rotation may be needed) and re-run; never relabel a portrait capture as landscape. Review the resulting metadata and only allowlisted synthetic PNGs.

Keep the cold-launch decor-before-controller source guard from the startup repair, and the initial Home checkpoint after a clean app launch. Run real emulator jobs before claiming the expanded layouts pass. This source slice adds tests/docs only; no screenshots or APK were generated here.
