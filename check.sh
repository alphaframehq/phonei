#!/usr/bin/env bash
# Source verification only. No DEX, APK, signing, or package output.
set -eu
cd "$(dirname "$0")"
python3 scripts/ui_catalog.py --check
python3 tests/privacy/test_backup_policy.py
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
compile(){
  if [ -n "${ECJ:-}" ]; then java -jar "$ECJ" -1.8 -proc:none "$@"
  else javac -source 8 -target 8 "$@"; fi
}
base=src/com/phonei/app
reader_cp=$(python3 scripts/reader-deps.py prepare "$out/reader-deps")
compile -encoding UTF-8 -classpath "$reader_cp" -d "$out/tests" "$base"/{Command,LanguageEngine,PreferenceProfile,WakeFeatures,WakeInputWatchdog,WakeLaunchPolicy,SpeechSession,OfflineSpeechCapabilities,SpeechCapabilityQuery,AssistantEntryPolicy,AssistantSessionGate,BackgroundWakePolicy,InputPresentationPolicy,LocalLexicon,GlobalCommands,RouteBook,OfflineSkillRouter,TeachSession,WorkflowSession,RoutineReminder,RoutineReminderBook,RoutineReminderLedger,RoutineReadiness,DeviceHandoff,ResearchPage,ResearchResponse,ResearchAddressPolicy,ResearchTransport,GatewaySession,GatewayOnboarding,GatewayStatusClient,DevProviderJson,DevProviderClient,DevProviderSession,ActionApproval,PhoneShortcutPolicy,HistoryBoundary,PrivacyPreferencePolicy,RequestRouter,UiDesign,PageTrail,UiPackPolicy}.java CommandTest.java SourceCheckTest.java GatewaySessionTest.java GatewayOnboardingTest.java GatewayStatusClientTest.java tests/provider/DevProviderClientTest.java tests/privacy/PrivacyPreferencePolicyTest.java tests/language/UiPackPolicyTest.java tests/routines/RoutineReminderBookTest.java tests/routines/TeachSessionTest.java tests/routines/OfflineSkillRouterTest.java tests/routines/RoutineReminderLedgerTest.java tests/routines/RoutineReadinessTest.java tests/wake/WakeStreamTest.java tests/wake/WakeInputWatchdogTest.java tests/wake/SpeechSessionTest.java tests/wake/OfflineSpeechCapabilitiesTest.java tests/wake/SpeechCapabilityQueryTest.java tests/wake/AssistantEntryTest.java tests/wake/AssistantSessionTest.java tests/wake/BackgroundWakeTest.java tests/ux/ResearchAccessibilityTest.java tests/reader/ResearchResponseTest.java tests/reader/ResearchAddressPolicyTest.java tests/reader/ResearchTransportTest.java
java -cp "$out/tests" com.phonei.app.CommandTest
java -cp "$out/tests" com.phonei.app.SourceCheckTest
java -cp "$out/tests" com.phonei.app.PrivacyPreferencePolicyTest
java -cp "$out/tests" com.phonei.app.UiPackPolicyTest
java -cp "$out/tests" com.phonei.app.WakeStreamTest
java -cp "$out/tests" com.phonei.app.WakeInputWatchdogTest
java -cp "$out/tests" com.phonei.app.ResearchResponseTest
java -cp "$out/tests" com.phonei.app.ResearchAddressPolicyTest
java -cp "$out/tests" com.phonei.app.GatewaySessionTest
java -cp "$out/tests" com.phonei.app.GatewayOnboardingTest
java -cp "$out/tests" com.phonei.app.RoutineReminderBookTest
java -cp "$out/tests" com.phonei.app.TeachSessionTest
java -cp "$out/tests" com.phonei.app.OfflineSkillRouterTest
java -cp "$out/tests" com.phonei.app.GatewayStatusClientTest
java -cp "$out/tests:$reader_cp" com.phonei.app.DevProviderClientTest
java -cp "$out/tests" com.phonei.app.RoutineReminderLedgerTest
java -cp "$out/tests" com.phonei.app.RoutineReadinessTest
java -cp "$out/tests" com.phonei.app.SpeechSessionTest
java -cp "$out/tests" com.phonei.app.OfflineSpeechCapabilitiesTest
java -cp "$out/tests" com.phonei.app.SpeechCapabilityQueryTest
java -cp "$out/tests" com.phonei.app.AssistantEntryTest
java -cp "$out/tests" com.phonei.app.AssistantSessionTest
java -cp "$out/tests" com.phonei.app.BackgroundWakeTest
java -cp "$out/tests" com.phonei.app.ResearchAccessibilityTest
java -cp "$out/tests:$reader_cp" com.phonei.app.ResearchTransportTest
if [ -n "${ANDROID_HOME:-}" ]; then
  jar="$ANDROID_HOME/platforms/android-36/android.jar"
  compile -encoding UTF-8 -classpath "$jar:$reader_cp" -d "$out/classes" "$base"/*.java
  echo "Android source type-check passed (no APK packaged)."
else
  echo "ANDROID_HOME not set: pure Java tests only."
fi
