#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
tools="$ANDROID_HOME/build-tools/36.0.0"
jar="$ANDROID_HOME/platforms/android-36/android.jar"
python3 scripts/ui_catalog.py --check
python3 tests/privacy/test_backup_policy.py
mkdir -p build
out=$(mktemp -d build/run.XXXXXXXX)
compile(){
  if [ -n "${ECJ:-}" ]; then java -jar "$ECJ" -1.8 -proc:none "$@"
  else javac -source 8 -target 8 "$@"; fi
}
reader_cp=$(python3 scripts/reader-deps.py prepare "$out/reader-deps")
compile -encoding UTF-8 -classpath "$reader_cp" -d "$out/tests" src/com/phonei/app/Command.java src/com/phonei/app/LanguageEngine.java src/com/phonei/app/PreferenceProfile.java src/com/phonei/app/WakeFeatures.java src/com/phonei/app/WakeInputWatchdog.java src/com/phonei/app/WakeLaunchPolicy.java src/com/phonei/app/SpeechSession.java src/com/phonei/app/OfflineSpeechCapabilities.java src/com/phonei/app/SpeechCapabilityQuery.java src/com/phonei/app/AssistantEntryPolicy.java src/com/phonei/app/AssistantSessionGate.java src/com/phonei/app/BackgroundWakePolicy.java src/com/phonei/app/InputPresentationPolicy.java src/com/phonei/app/LocalLexicon.java src/com/phonei/app/GlobalCommands.java src/com/phonei/app/RouteBook.java src/com/phonei/app/OfflineSkillRouter.java src/com/phonei/app/TeachSession.java src/com/phonei/app/WorkflowSession.java src/com/phonei/app/RoutineReminder.java src/com/phonei/app/RoutineReminderBook.java src/com/phonei/app/RoutineReminderLedger.java src/com/phonei/app/RoutineReadiness.java src/com/phonei/app/DeviceHandoff.java src/com/phonei/app/ResearchPage.java src/com/phonei/app/ResearchResponse.java src/com/phonei/app/ResearchAddressPolicy.java src/com/phonei/app/ResearchTransport.java src/com/phonei/app/GatewaySession.java src/com/phonei/app/GatewayBearerGuard.java src/com/phonei/app/GatewayCapabilities.java src/com/phonei/app/GatewayCapabilityState.java src/com/phonei/app/GatewayReplyReview.java src/com/phonei/app/GatewayOnboarding.java src/com/phonei/app/GatewayStatusClient.java src/com/phonei/app/DevProviderJson.java src/com/phonei/app/DevProviderClient.java src/com/phonei/app/DevProviderSession.java src/com/phonei/app/ActionApproval.java src/com/phonei/app/PhoneShortcutPolicy.java src/com/phonei/app/CoreSessionState.java src/com/phonei/app/HistoryBoundary.java src/com/phonei/app/PrivacyPreferencePolicy.java src/com/phonei/app/RequestRouter.java src/com/phonei/app/UiDesign.java src/com/phonei/app/ImeViewportPolicy.java src/com/phonei/app/TranscriptTailPolicy.java src/com/phonei/app/HomeEntryFlow.java src/com/phonei/app/PageTrail.java src/com/phonei/app/UiPackPolicy.java src/com/phonei/app/ConversationChunkQueue.java src/com/phonei/app/StreamingTextSegmenter.java src/com/phonei/app/TtsPlaybackCoordinator.java src/com/phonei/app/OfflineTtsVoicePolicy.java src/com/phonei/app/StreamingTtsAdapter.java src/com/phonei/app/ProcessingDiagnostics.java src/com/phonei/app/NdjsonStreamBridge.java src/com/phonei/app/ConversationReplyUi.java src/com/phonei/app/GatewayNdjsonIngress.java src/com/phonei/app/GatewayStreamingCall.java src/com/phonei/app/CloudReplyTransport.java src/com/phonei/app/LiveSpeechDraft.java src/com/phonei/app/LiveReplySpeech.java CommandTest.java tests/routines/CommandPeriodBoundaryTest.java SourceCheckTest.java GatewaySessionTest.java GatewayOnboardingTest.java GatewayStatusClientTest.java tests/pipeline/GatewayCapabilitiesTest.java tests/pipeline/GatewayReplyReviewTest.java tests/provider/DevProviderClientTest.java tests/lifecycle/CoreSessionStateTest.java tests/privacy/PrivacyPreferencePolicyTest.java tests/language/UiPackPolicyTest.java tests/language/LanguagePayloadEvidenceTest.java tests/pipeline/ConversationChunkQueueTest.java tests/pipeline/NdjsonStreamBridgeTest.java tests/pipeline/ConversationReplyUiTest.java tests/pipeline/GatewayBearerGuardTest.java tests/pipeline/GatewayBearerIntegrationTest.java tests/pipeline/LiveVoiceBargeInCompositionTest.java tests/pipeline/GatewayNdjsonIngressTest.java tests/pipeline/CloudReplyTransportTest.java tests/pipeline/GatewayTerminalBoundaryTest.java tests/pipeline/LiveSpeechDraftTest.java tests/pipeline/LiveReplySpeechTest.java tests/text/StreamingTextSegmenterTest.java tests/text/TtsPlaybackCoordinatorTest.java tests/text/TtsPlaybackQueueCompositionTest.java tests/text/StreamingTtsAdapterTest.java tests/processing/ProcessingDiagnosticsTest.java build-parity/ProductionGateTest.java tests/routines/RoutineReminderBookTest.java tests/routines/RoutineRestartCompositionTest.java tests/routines/TeachSessionTest.java tests/routines/OfflineSkillRouterTest.java tests/routines/OfflineSuggestionCalibrationTest.java tests/routines/RoutineReminderLedgerTest.java tests/routines/RoutineReadinessTest.java tests/wake/WakeStreamTest.java tests/wake/WakeInputWatchdogTest.java tests/wake/SpeechSessionTest.java tests/wake/OfflineSpeechCapabilitiesTest.java tests/wake/SpeechCapabilityQueryTest.java tests/wake/AssistantEntryTest.java tests/wake/AssistantSessionTest.java tests/wake/AssistantSessionPrivacyTest.java tests/wake/BackgroundWakeTest.java tests/ux/ResearchAccessibilityTest.java tests/ux/AdaptiveCardPolicyTest.java tests/ux/ImeViewportPolicyTest.java tests/ux/TranscriptTailPolicyTest.java tests/ux/HomeEntryFlowTest.java tests/ux/CompactLandscapeHomeTest.java tests/reader/ResearchResponseTest.java tests/reader/ResearchRawTextBoundaryTest.java tests/reader/ResearchAddressPolicyTest.java tests/reader/ResearchTransportTest.java
java -cp "$out/tests" com.phonei.app.CommandTest
java -cp "$out/tests" com.phonei.app.CommandPeriodBoundaryTest
java -cp "$out/tests" com.phonei.app.SourceCheckTest
java -cp "$out/tests" com.phonei.app.CoreSessionStateTest
java -cp "$out/tests" com.phonei.app.PrivacyPreferencePolicyTest
java -cp "$out/tests" com.phonei.app.UiPackPolicyTest
java -cp "$out/tests" com.phonei.app.LanguagePayloadEvidenceTest
java -cp "$out/tests" com.phonei.app.ConversationChunkQueueTest
java -cp "$out/tests" com.phonei.app.NdjsonStreamBridgeTest
java -cp "$out/tests" com.phonei.app.ConversationReplyUiTest
java -cp "$out/tests" com.phonei.app.GatewayBearerGuardTest
java -cp "$out/tests" com.phonei.app.GatewayBearerIntegrationTest
java -cp "$out/tests" com.phonei.app.LiveVoiceBargeInCompositionTest
java -cp "$out/tests" com.phonei.app.GatewayNdjsonIngressTest
java -cp "$out/tests" com.phonei.app.CloudReplyTransportTest
java -cp "$out/tests" com.phonei.app.GatewayTerminalBoundaryTest
java -cp "$out/tests" com.phonei.app.LiveSpeechDraftTest
java -cp "$out/tests" com.phonei.app.LiveReplySpeechTest
java -cp "$out/tests" com.phonei.app.StreamingTextSegmenterTest
java -cp "$out/tests" com.phonei.app.TtsPlaybackCoordinatorTest
java -cp "$out/tests" com.phonei.app.TtsPlaybackQueueCompositionTest
java -cp "$out/tests" com.phonei.app.StreamingTtsAdapterTest
java -cp "$out/tests" com.phonei.app.ProcessingDiagnosticsTest
java -cp "$out/tests:$reader_cp" com.phonei.app.ProductionGateTest
java -cp "$out/tests" com.phonei.app.WakeStreamTest
java -cp "$out/tests" com.phonei.app.WakeInputWatchdogTest
java -cp "$out/tests" com.phonei.app.ResearchResponseTest
java -cp "$out/tests" com.phonei.app.ResearchRawTextBoundaryTest
java -cp "$out/tests" com.phonei.app.ResearchAddressPolicyTest
java -cp "$out/tests" com.phonei.app.GatewaySessionTest
java -cp "$out/tests" com.phonei.app.GatewayOnboardingTest
java -cp "$out/tests" com.phonei.app.RoutineReminderBookTest
java -cp "$out/tests" com.phonei.app.RoutineRestartCompositionTest
java -cp "$out/tests" com.phonei.app.TeachSessionTest
java -cp "$out/tests" com.phonei.app.OfflineSkillRouterTest
java -cp "$out/tests" com.phonei.app.OfflineSuggestionCalibrationTest
java -cp "$out/tests" com.phonei.app.GatewayStatusClientTest
java -cp "$out/tests" com.phonei.app.GatewayCapabilitiesTest
java -cp "$out/tests:$reader_cp" com.phonei.app.GatewayReplyReviewTest
java -cp "$out/tests:$reader_cp" com.phonei.app.DevProviderClientTest
java -cp "$out/tests" com.phonei.app.RoutineReminderLedgerTest
java -cp "$out/tests" com.phonei.app.RoutineReadinessTest
java -cp "$out/tests" com.phonei.app.SpeechSessionTest
java -cp "$out/tests" com.phonei.app.OfflineSpeechCapabilitiesTest
java -cp "$out/tests" com.phonei.app.SpeechCapabilityQueryTest
java -cp "$out/tests" com.phonei.app.AssistantEntryTest
java -cp "$out/tests" com.phonei.app.AssistantSessionTest
java -cp "$out/tests" com.phonei.app.AssistantSessionPrivacyTest
java -cp "$out/tests" com.phonei.app.BackgroundWakeTest
java -cp "$out/tests" com.phonei.app.ResearchAccessibilityTest
java -cp "$out/tests" com.phonei.app.AdaptiveCardPolicyTest
java -cp "$out/tests" com.phonei.app.ImeViewportPolicyTest
java -cp "$out/tests" com.phonei.app.TranscriptTailPolicyTest
java -cp "$out/tests" com.phonei.app.HomeEntryFlowTest
java -cp "$out/tests" com.phonei.app.CompactLandscapeHomeTest
java -cp "$out/tests:$reader_cp" com.phonei.app.ResearchTransportTest
compile -encoding UTF-8 -classpath "$jar:$reader_cp" -d "$out/classes" src/com/phonei/app/*.java
mkdir -p "$out/dex"
"$tools/d8" --min-api 26 --lib "$jar" --output "$out/dex" "$out"/classes/com/phonei/app/*.class "$out"/reader-deps/classes/*.jar
if [ ! -f build/debug.jks ]; then
 keytool -genkeypair -alias dev -keystore build/debug.jks -storepass android -keypass android -keyalg RSA -dname CN=PhoneiDev -validity 3650
fi
"$tools/aapt2" compile --dir res -o "$out/res.zip"
for variant in play direct; do
 id=com.phonei.app.dev
 if [ "$variant" = direct ]; then id=com.phonei.app.direct.dev; fi
 "$tools/aapt2" link -I "$jar" --manifest AndroidManifest.xml --debug-mode --rename-manifest-package "$id" -A assets -o "$out/$variant.apk" "$out/res.zip"
 python3 scripts/reader-deps.py package "$out/reader-deps" "$out/dex" "$out/$variant.apk"
 "$tools/zipalign" -f 4 "$out/$variant.apk" "$out/aligned.apk"
 "$tools/apksigner" sign --ks build/debug.jks --ks-pass pass:android --out "build/$variant.apk" "$out/aligned.apk"
 "$tools/apksigner" verify "build/$variant.apk"
 # The app tester requires both explicitly development package IDs and actual debug mode.
 badging=$("$tools/aapt" dump badging "build/$variant.apk")
 printf '%s\n' "$badging" | grep -Fq "package: name='$id'"
 printf '%s\n' "$badging" | grep -Fxq 'application-debuggable'
 if grep -Fq 'android:debuggable' AndroidManifest.xml; then echo "Unexpected shared manifest debug flag" >&2; exit 1; fi
 # Verify the packaged privilege boundary for both current development variants.
 permissions=$("$tools/aapt" dump permissions "build/$variant.apk")
 if printf '%s\n' "$permissions" | grep -Eq 'BIND_ACCESSIBILITY_SERVICE|WRITE_SECURE_SETTINGS|REQUEST_INSTALL_PACKAGES|QUERY_ALL_PACKAGES|SYSTEM_ALERT_WINDOW|READ_SMS|SEND_SMS|CALL_PHONE|READ_CONTACTS|BIND_NOTIFICATION_LISTENER_SERVICE|SCHEDULE_EXACT_ALARM|USE_EXACT_ALARM|USE_FULL_SCREEN_INTENT|WAKE_LOCK|RECEIVE_BOOT_COMPLETED'; then
   echo "Unexpected privileged permission in $variant" >&2; exit 1
 fi
 for permission in POST_NOTIFICATIONS FOREGROUND_SERVICE FOREGROUND_SERVICE_MICROPHONE; do
   printf '%s\n' "$permissions" | grep -Fq "android.permission.$permission"
 done
 service=$("$tools/aapt" dump xmltree "build/$variant.apk" AndroidManifest.xml | grep -A4 'A: android:name.*com.phonei.app.BackgroundWakeService')
 printf '%s\n' "$service" | grep -Eq 'A: android:exported.*0x0$'
 printf '%s\n' "$service" | grep -Eq 'A: android:foregroundServiceType.*0x80$'
 printf '%s\n' "$service" | grep -Eq 'A: android:stopWithTask.*0xffffffff$'
 for name in PhoneiVoiceService PhoneiVoiceSessionService; do
   voice_service=$("$tools/aapt" dump xmltree "build/$variant.apk" AndroidManifest.xml | grep -A4 "A: android:name.*com.phonei.app.$name\"")
   printf '%s\n' "$voice_service" | grep -Fq 'android.permission.BIND_VOICE_INTERACTION'
   printf '%s\n' "$voice_service" | grep -Eq 'A: android:enabled.*=@0x'
   printf '%s\n' "$voice_service" | grep -Eq 'A: android:exported.*0xffffffff$'
 done
 compatibility=$("$tools/aapt" dump xmltree "build/$variant.apk" AndroidManifest.xml | grep -A2 'A: android:name.*com.phonei.app.PhoneiRecognitionCompatibilityService')
 printf '%s\n' "$compatibility" | grep -Eq 'A: android:enabled.*0x0$'
 printf '%s\n' "$compatibility" | grep -Eq 'A: android:exported.*0x0$'
 voice_metadata=$("$tools/aapt" dump xmltree "build/$variant.apk" res/xml/phonei_voice_interaction.xml)
 printf '%s\n' "$voice_metadata" | grep -Eq 'A: android:supportsLaunchVoiceAssistFromKeyguard.*0x0$'
 printf '%s\n' "$voice_metadata" | grep -Eq 'A: android:supportsLocalInteraction.*0x0$'
 resource=$("$tools/aapt" dump resources "build/$variant.apk" | grep -A4 'spec resource.*bool/phonei_voice_session_supported')
 printf '%s\n' "$resource" | grep -Fq 'config (default)'
 printf '%s\n' "$resource" | grep -Fq 'd=0x00000000'
 printf '%s\n' "$resource" | grep -Fq 'config v31:'
 printf '%s\n' "$resource" | grep -Fq 'd=0xffffffff'
 receiver=$("$tools/aapt" dump xmltree "build/$variant.apk" AndroidManifest.xml | grep -A1 'A: android:name.*com.phonei.app.RoutineReminderReceiver')
 printf '%s\n' "$receiver" | grep -Eq 'A: android:exported.*0x0$'
 "$tools/aapt" dump badging "build/$variant.apk" | grep -E "package:|launchable-activity|uses-permission:"
done
python3 tests/reader/verify_reader_packaging.py --apk build/play.apk --apk build/direct.apk --deps "$out/reader-deps/jars"
