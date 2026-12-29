# MASTER IMPLEMENTATION PROMPT: phonei (AI Android Autopilot)
## Zero-Block Banking-Safe Autopilot Engine + PC-Less In-App ADB Setup

Dev ne 29 Dec 2026 ko diya. Hybrid plan ke saath padho: Play `com.phonei.app` Tier-1 only (no accessibility/installer), Direct `com.phonei.app.direct` full autopilot, Helper `com.phonei.app.helper` alag. Identity sirf 'Phonei'.

## Core Problem
Indian banking/UPI apps (GPay, PhonePe, Paytm, HDFC, SBI YONO, ICICI, Axis, BHIM) block/flag karte hain agar: (1) AccessibilityService 24/7 on, (2) Developer Options/Wireless Debugging permanently on, (3) Android 13+ sideload Restricted Settings.

## Module 1: PC-Less In-App Wireless ADB Setup
- Dependencies: `com.github.MuntashirAkon:libadb-android:3.1.0`, `org.bouncycastle:bcpkix-jdk15to18:1.78.1` + R8 keep rules.
- `PhoneiAdbManager : AbsAdbConnectionManager`: RSA 2048 + self-signed X.509 once, persist filesDir (`phonei_adb.key/.crt`), reload. `runShellCommand(): Result<String>` IO. `grantAutopilotPermissions()`: `pm grant <pkg> WRITE_SECURE_SETTINGS`, API33+ `appops set <pkg> ACCESS_RESTRICTED_SETTINGS allow`, `dumpsys deviceidle whitelist +<pkg>`.
- `AdbNsdDiscoverer`: NsdManager mDNS `_adb-tls-pairing._tcp.` + `_adb-tls-connect._tcp.` localhost ports, listener cleanup.
- `AdbPairingNotificationReceiver`: RemoteInput Direct Reply notification, launch development settings, code capture -> pair -> discover connect -> grant -> close -> 'Setup Complete! Turn OFF Developer Options now.'

## Module 2: JIT Auto-Toggle Accessibility
- Service OFF 99% time. `AccessibilityController`: WRITE_SECURE_SETTINGS check, ENABLED_ACCESSIBILITY_SERVICES me sirf apni service add/remove, dusri services kabhi overwrite nahi, ACCESSIBILITY_ENABLED sync.
- `withAccessibility {}`: watchdog clear check -> enable -> CompletableDeferred onServiceConnected (5s timeout) -> task -> finally disableSelf + strip setting.
- Hard watchdog timer service ke andar: 20s max bina heartbeat -> disableSelf.

## Module 3: Banking/UPI Watchdog (`FinanceAppGuard.kt`)
- Package list: GPay, PhonePe, Paytm, BHIM, SBI YONO, HDFC, ICICI, Axis, Kotak, Cred, Amazon Pay + finance heuristic.
- UsageStatsManager foreground monitor. Finance app foreground = task abort + disableSelf + setting clean + JIT lock jab tak app foreground me hai.

## Module 4: Intents First, Accessibility Last (`AutopilotActionRouter.kt`)
- Tier 1: Intents/deep links, NotificationListenerService read/reply, WRITE_SECURE_SETTINGS toggles.
- Tier 2: JIT accessibility fallback sirf deep UI ke liye, withAccessibility ke andar.
- Tier 3: ADB Power Mode OFF by default, explicit toggle + warning (Wireless Debugging on = strict banking apps risk), shell: uiautomator dump, input tap/swipe/text, am force-stop.

## Module 5: Setup Wizard + OEM Assistant (`SetupWizardScreen.kt`)
- OEM detection: OnePlus/Oppo/Realme 'Disable permission monitoring'; Xiaomi/POCO 'USB debugging (Security settings)' + battery no restrictions + autostart; Samsung/Pixel standard.
- 4-step checklist live StateFlow: Dev Options/Wireless Debugging on -> pairing notification -> WRITE_SECURE_SETTINGS verify badge -> DEVELOPMENT_SETTINGS_ENABLED == 0 green, banking-safe ready.

## Engineering Requirements
- Coroutines IO/Main sahi jagah. Complete compilable files, manifest declarations, accessibility XML, notification listener, receiver, gradle deps.
- Edge cases: wrong code retry, NSD timeout, POST_NOTIFICATIONS API33+, SecurityException OEM guidance.
- TODO stub/pseudocode nahi — production-ready.
