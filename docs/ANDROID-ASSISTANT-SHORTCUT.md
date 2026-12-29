# Android assistant shortcut (Activity only)

Phonei can qualify as an Android assistant app through a visible Activity. The optional API31+ system-selected voice session is documented separately in [ANDROID-VOICE-SESSION.md](ANDROID-VOICE-SESSION.md); the Activity fallback itself never arms background listening. Phonei does not choose itself or request a role. In **Settings → Voice & wake word → Android assistant shortcut**, the app reports Android's current role status (selected/not selected/unavailable/unknown); if supported, the user may choose **Open Android settings**, then select or change the digital assistant themselves. The app first tries the platform's public voice input/assistant settings action, then Default apps. Only matching system activities are launched; unavailable settings are reported, with normal app icon as fallback. Android may describe privileges associated with selecting a default assistant. Phonei does not request or use call-log, SMS or overlay access. Role selection isn't an authorization to record, send or execute anything.

## Platform contract and limits

- [AndroidX ROLE_ASSISTANT](https://developer.android.com/reference/androidx/core/role/RoleManagerCompat#ROLE_ASSISTANT()) documents either a voice interaction service or Activity declaring ACTION_ASSIST. [AOSP AssistantRoleBehavior](https://android.googlesource.com/platform/packages/apps/PackageInstaller.git/+/7ea915a0d8d91346fd05aca30362f17bfb780f6c/src/com/android/permissioncontroller/role/model/AssistantRoleBehavior.java) probes matching default activities; manifest declares ACTION_ASSIST and CATEGORY_DEFAULT. [Intent.ACTION_ASSIST](https://developer.android.com/reference/android/content/Intent#ACTION_ASSIST) can contain optional current-app context. Phonei deliberately ignores every extra, context, URI and ClipData, and replaces the incoming intent rather than retaining it. Do not add assist-data ingestion or trust the external caller.
- [Android RoleManager](https://developer.android.com/reference/android/app/role/RoleManager) is API29+. Availability is checked before membership; pre29 and provider exceptions are honestly UNKNOWN. AOSP [Android 16 role definition](https://android.googlesource.com/platform/packages/modules/Permission/+/refs/heads/android16-qpr2-release/PermissionController/res/xml/roles.xml) marks the assistant role non-requestable, so this path only opens user-controlled Settings, not a role-request prompt. Public fallback actions: [VOICE_INPUT_SETTINGS](https://developer.android.com/reference/android/provider/Settings#ACTION_VOICE_INPUT_SETTINGS), [MANAGE_DEFAULT_APPS_SETTINGS](https://developer.android.com/reference/android/provider/Settings#ACTION_MANAGE_DEFAULT_APPS_SETTINGS).
- OEMs, device policies/work profiles, navigation mode and launch gesture may vary. Activity-only selection is not a VoiceInteractionService, hotword enrollment, background capture, locked-screen assistant, screenshot/foreground context integration or automated assist action. There is no manifest permission addition, role-management write, or recording until the user explicitly taps an existing available voice control and the microphone permission/session checks pass. Typing always remains available.
- An exported implicit ACTION_ASSIST or explicit forged action simply opens the same existing Home composer; it preserves the user's typed/shared draft, discards any external payload, dismisses stale approval/menu and uses the existing cancellation/navigation path. The separate ACTION_SEND path remains analysis-only. Activity recreation preserves existing saved state and does not replay the old assist intent. Pending routines are not executed or granted fresh approval.

## Verification

Run the standalone source boundary and role-policy fixture from the repository root:

```sh
tmp=$(mktemp -d)
javac -source 8 -target 8 -d "$tmp" src/com/phonei/app/AssistantEntryPolicy.java tests/wake/AssistantEntryTest.java
java -cp "$tmp" com.phonei.app.AssistantEntryTest
rm -rf "$tmp"
```

Compile all Android sources and both installed instrumentation entrypoints against API36; integration regenerates the shared language catalog and adds this fixture to the aggregate source suite. No app package is a deliverable.

Optional installed `assistant-entry` profile, fresh isolated dev emulator: prepare normal compact light device, clear app data and ensure mic permission not granted; use the development app and test packages already installed by the runner, then:

```sh
adb shell am instrument -w -r -e profile assistant-entry com.phonei.emulator.tests/com.phonei.emulator.PhoneiUxSmoke
```

The test starts the exported Activity **cold** with a package-scoped implicit ACTION_ASSIST and forged context/text/package extras; verifies empty visible composer and no auto permission/recording/cloud/action; types a synthetic draft, opens the real onboarding status dialog, explicitly opens system Settings or observes honest unavailable fallback, but never chooses a default role. **Warm** explicit ACTION_ASSIST with hostile extras/data/type restores the existing draft and composer. It also checks that an open command-approval dialog is dismissed without accepting it. Android role membership is unchanged when verifiable; application UID microphone AppOps is checked when supported, otherwise UNAVAILABLE, not a claimed proof. No account details, screenshots of system Settings, real audio or role changes.

Required screenshots in this optional profile: `assistant-cold`, `assistant-onboarding`, `assistant-warm`, `assistant-approval-dismissed`. JSON evidence prefix `PHONEI_QA_ASSISTANT` includes profile/sdk/membershipBefore/membershipAfter/settings/microphoneOp. The shared API36 UX runner invokes this profile on the dedicated emulator and collects only the four fixed PNG checkpoints and validated metadata. Source verification is not installed test evidence. Real physical navigation gesture, actual user selection, Android provider availability and OEM behaviors require device validation with user consent; this profile deliberately does not change the emulator's configured assistant.
