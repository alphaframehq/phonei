#!/usr/bin/env bash
# Source verification only. No DEX, APK, signing, or package output.
set -eu
cd "$(dirname "$0")"
python3 scripts/ui_catalog.py --check
python3 tests/privacy/test_backup_policy.py
python3 -B tests/qa/qa-evidence-fixture-test.py scripts/collect-ux-evidence.py
python3 -B tests/qa/stream-marker-fixture-test.py scripts/run-phonei-stream-emulator-qa.sh
python3 -B tests/streaming/stream-tts-marker-fixture-test.py scripts/run-phonei-stream-tts-emulator-qa.sh
python3 -B build-parity/test_parity.py
python3 -B build-parity/test_agp9_guard.py
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
compile(){
  if [ -n "${ECJ:-}" ]; then java -jar "$ECJ" -1.8 -proc:none "$@"
  else javac -source 8 -target 8 "$@"; fi
}
base=src/com/phonei/app
reader_cp=$(python3 scripts/reader-deps.py prepare "$out/reader-deps")
compile -encoding UTF-8 -classpath "$reader_cp" -d "$out/tests" "$base"/{Command,LanguageEngine,PreferenceProfile,WakeFeatures,WakeInputWatchdog,WakeLaunchPolicy,SpeechSession,OfflineSpeechCapabilities,SpeechCapabilityQuery,AssistantEntryPolicy,AssistantSessionGate,BackgroundWakePolicy,InputPresentationPolicy,LocalLexicon,GlobalCommands,RouteBook,OfflineSkillRouter,TeachSession,WorkflowSession,RoutineReminder,RoutineReminderBook,RoutineReminderLedger,RoutineReadiness,DeviceHandoff,ResearchPage,ResearchResponse,ResearchAddressPolicy,ResearchTransport,GatewaySession,GatewayBearerGuard,GatewayCapabilities,GatewayCapabilityState,GatewayReplyReview,GatewayOnboarding,GatewayStatusClient,DevProviderJson,DevProviderClient,DevProviderSession,ActionApproval,PhoneShortcutPolicy,CoreSessionState,HistoryBoundary,PrivacyPreferencePolicy,RequestRouter,UiDesign,ImeViewportPolicy,TranscriptTailPolicy,HomeEntryFlow,PageTrail,UiPackPolicy,ConversationChunkQueue,StreamingTextSegmenter,TtsPlaybackCoordinator,OfflineTtsVoicePolicy,StreamingTtsAdapter,ProcessingDiagnostics,NdjsonStreamBridge,ConversationReplyUi,GatewayNdjsonIngress,GatewayStreamingCall,CloudReplyTransport,LiveSpeechDraft,LiveReplySpeech}.java CommandTest.java tests/routines/CommandPeriodBoundaryTest.java SourceCheckTest.java GatewaySessionTest.java GatewayOnboardingTest.java GatewayStatusClientTest.java tests/pipeline/GatewayCapabilitiesTest.java tests/pipeline/GatewayReplyReviewTest.java tests/pipeline/GatewayCapabilityFetchTest.java tests/provider/DevProviderClientTest.java tests/lifecycle/CoreSessionStateTest.java tests/privacy/PrivacyPreferencePolicyTest.java tests/language/UiPackPolicyTest.java tests/language/LanguagePayloadEvidenceTest.java tests/pipeline/ConversationChunkQueueTest.java tests/pipeline/NdjsonStreamBridgeTest.java tests/pipeline/ConversationReplyUiTest.java tests/pipeline/GatewayBearerGuardTest.java tests/pipeline/GatewayBearerIntegrationTest.java tests/pipeline/LiveVoiceBargeInCompositionTest.java tests/pipeline/GatewayNdjsonIngressTest.java tests/pipeline/GatewayTerminalBoundaryTest.java tests/pipeline/LiveSpeechDraftTest.java tests/pipeline/LiveReplySpeechTest.java tests/pipeline/GatewayStreamingCallTest.java tests/pipeline/CloudReplyTransportTest.java tests/text/StreamingTextSegmenterTest.java tests/text/TtsPlaybackCoordinatorTest.java tests/text/TtsPlaybackQueueCompositionTest.java tests/text/StreamingTtsAdapterTest.java tests/processing/ProcessingDiagnosticsTest.java build-parity/ProductionGateTest.java tests/routines/RoutineReminderBookTest.java tests/routines/RoutineRestartCompositionTest.java tests/routines/TeachSessionTest.java tests/routines/OfflineSkillRouterTest.java tests/routines/OfflineSuggestionCalibrationTest.java tests/routines/RoutineReminderLedgerTest.java tests/routines/RoutineReadinessTest.java tests/wake/WakeStreamTest.java tests/wake/WakeInputWatchdogTest.java tests/wake/SpeechSessionTest.java tests/wake/OfflineSpeechCapabilitiesTest.java tests/wake/SpeechCapabilityQueryTest.java tests/wake/AssistantEntryTest.java tests/wake/AssistantSessionTest.java tests/wake/AssistantSessionPrivacyTest.java tests/wake/BackgroundWakeTest.java tests/ux/ResearchAccessibilityTest.java tests/ux/AdaptiveCardPolicyTest.java tests/ux/ImeViewportPolicyTest.java tests/ux/TranscriptTailPolicyTest.java tests/ux/HomeEntryFlowTest.java tests/ux/CompactLandscapeHomeTest.java tests/reader/ResearchResponseTest.java tests/reader/ResearchRawTextBoundaryTest.java tests/reader/ResearchAddressPolicyTest.java tests/reader/ResearchTransportTest.java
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
java -cp "$out/tests" com.phonei.app.GatewayTerminalBoundaryTest
java -cp "$out/tests" com.phonei.app.LiveSpeechDraftTest
java -cp "$out/tests" com.phonei.app.LiveReplySpeechTest
# Test-only TLS: ephemeral loopback certificate, no provider or production secrets.
keytool -genkeypair -alias fixture -keyalg EC -groupname secp256r1 -validity 2 -storetype PKCS12 -keystore "$out/local-fixture.p12" -storepass fixture-ephemeral -keypass fixture-ephemeral -dname CN=localhost -ext SAN=IP:127.0.0.1,DNS:localhost >/dev/null 2>&1
java -cp "$out/tests" com.phonei.app.GatewayStreamingCallTest "$out/local-fixture.p12"
java -cp "$out/tests" com.phonei.app.CloudReplyTransportTest "$out/local-fixture.p12"
java -cp "$out/tests" com.phonei.app.GatewayCapabilityFetchTest "$out/local-fixture.p12"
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
if [ -n "${ANDROID_HOME:-}" ]; then
  jar="$ANDROID_HOME/platforms/android-36/android.jar"
  compile -encoding UTF-8 -classpath "$jar:$reader_cp" -d "$out/classes" "$base"/*.java
  echo "Android source type-check passed (no APK packaged)."
else
  echo "ANDROID_HOME not set: pure Java tests only."
fi
