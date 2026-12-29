# Get started with Phonei

This guide describes the Android development source, not a store release. The last distributed APK is v0.3 dev; newer features require a matching development build. Emulator builds are temporary test packages.

## First use

1. Open Phonei. In the composer, type `Open calculator`, `wifi ki settings kholo`, or `५ मिनट का टाइमर लगाओ`. Typed/transcribed number words such as `Set a timer for five minutes` or `paanch minute ka timer lagao` also work for the explicit 1–10 minute-timer patterns. Tap **Send ↑**, then read the review before allowing the handoff. Common offline phrases in supported languages do not need an AI server. See [language examples and Auto behavior](LANGUAGE-AND-PREFERENCES.md).
2. Open **Menu → Settings → Adaptive language** to set **App language** and **AI reply language** separately. Set **Voice language** in **Voice & wake word** if your device supports local recognition. English, Hindi and Hinglish UI are built in; other available UI packs need a configured gateway for the initial download. An installed matching pack can be used offline.
3. Try the microphone only if you want to use voice. Grant access in Android when asked, review the transcript, and send it yourself. If the local speech service is unavailable or you decline access, type instead. The personal **Hey Phonei** experiment stores three acoustic feature samples locally and listens only during a foreground test. Follow the [training steps](FOREGROUND-WAKE.md). It is not always-on wake or speaker verification.

## What happens when you approve

- **Allow once** applies to the current request. **Always allow → Save and open** appears for eligible direct, parameter-free commands, such as opening system settings. It saves only that action after a successful handoff. Remove it from **Settings → Permissions & privacy → Action approvals**. An Android microphone grant is separate and managed by Android.
- **Automate my tasks → Teach a command** saves a local phrase and up to five supported steps. For example, teach `शुरू काम` with `Open Wi-Fi settings; abre los ajustes`. Review each step, check the result in the other app, then confirm or stop. To change a saved route without running it, use **Edit steps**. See the [routine guide](OFFLINE-ROUTINES.md). A saved direct-action approval does not bypass routine review. Reopening after an interruption restores the pending review or asks you to check an uncertain result. It never replays an external action; confirm only a verified result or stop. Abrupt process-kill and storage-failure behavior still need device verification. Notification-only routine reminders are a foundation; they are not scheduled in this app build.
- **Research anything → Read a public page** prepares a static public HTTPS page preview. After **Read once**, the site receives your phone connection, not a cloud AI request. Long-press the preview and choose **Use selected text** (up to 2,000 characters) to prepare an editable analysis draft. **Open source** is a separate handoff. Redirects, logins and scripts are not supported by the reader. See [preview limits and troubleshooting](RESEARCH-READER.md), including the development-only transport security limitation. Do not distribute arbitrary-source in-app fetching as a verified public-only feature until the transport gate is closed.
- Phonei treats shared Android text and selected excerpts as analysis, not commands. With a staging server configured, review the draft and server in **Send to cloud AI?** before choosing **Send once**. The preview source stays on the phone for excerpt analysis. Leave sensitive text out of a cloud prompt. Device and gateway independently reject selected sensitive patterns and malformed text; these checks are not comprehensive and can miss sensitive details.

## Privacy and device limits

Chat history is off by default. Manage history and reset or turn off local preference learning in **Settings → Memory & learning**. Wake training can be deleted in **Voice & wake word**. Phonei has no hidden recording, background wake or automatic device automation. Native actions depend on the installed Android apps, permissions, lock state and OS.

Android 8 (API 26) is the development build minimum, not a promise of feature parity. Use the [verification matrix](TEST-MATRIX.md) for tested flows. Physical-device microphone and wake accuracy, live web/AI behavior, vendor-specific UI and release distribution are not covered by emulator smoke tests.

## Client setup for developers

- See the [repository build requirements](../README.md#build-and-emulator-tests) for SDK, tools and the separate Play/Direct development packages. Build locally from a trusted checkout only when you need a test package; there is no production APK or public backend in this milestone.
- Run core and Android source checks with `ANDROID_HOME=/path/to/sdk bash check.sh`. For an isolated emulator, run `ANDROID_SERIAL=emulator-5554 bash scripts/emulator-smoke.sh`; it resets Phonei's dev app data. CI uses API 30 and API 36. Prefer test accounts and devices.
- Local commands work with no server. For private AI staging, follow [backend setup](../backend/README.md). In the app use **Settings → Intelligence router → Development AI server** and enter the HTTPS origin plus the operator-issued, revocable installation token (or the operator's shared token in legacy staging mode). Re-enter the token after restarting the app, because Phonei does not save it. Changing the HTTPS origin clears the token field; enter only the token for the new gateway. Keep provider credentials on the server. Do not put tokens, real chat content or personal data in test reports.

See the [roadmap](ROADMAP.md) and the planned [admin/VPS architecture](ADMIN-PANEL-PLAN.md) for remaining gates. The admin plan is not a deployed panel.
