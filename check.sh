#!/usr/bin/env bash
# Source verification only. No DEX, APK, signing, or package output.
set -eu
cd "$(dirname "$0")"
python3 scripts/ui_catalog.py --check
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
compile(){
  if [ -n "${ECJ:-}" ]; then java -jar "$ECJ" -1.8 -proc:none "$@"
  else javac -source 8 -target 8 "$@"; fi
}
base=src/com/phonei/app
compile -encoding UTF-8 -d "$out/tests" "$base"/{Command,LanguageEngine,PreferenceProfile,WakeFeatures,LocalLexicon,GlobalCommands,RouteBook,WorkflowSession,TeachSession,OneTimeActionPlan,OfflineSkillRouter,RoutineReminder,RoutineReminderBook,RoutineReminderLedger,RoutineReadiness,ConversationChunkQueue,NdjsonStreamBridge,DeviceHandoff,ResearchPage,ActionApproval,RequestRouter,UiDesign,PageTrail}.java CommandTest.java SourceCheckTest.java tests/routines/RoutineReminderBookTest.java tests/routines/RoutineReminderLedgerTest.java tests/routines/RoutineReadinessTest.java tests/pipeline/ConversationChunkQueueTest.java tests/pipeline/NdjsonStreamBridgeTest.java tests/routines/TeachSessionTest.java tests/routines/OfflineSkillRouterTest.java tests/routines/OneTimeActionPlanTest.java
java -cp "$out/tests" com.phonei.app.CommandTest
java -cp "$out/tests" com.phonei.app.SourceCheckTest
java -cp "$out/tests" com.phonei.app.RoutineReminderBookTest
java -cp "$out/tests" com.phonei.app.RoutineReminderLedgerTest
java -cp "$out/tests" com.phonei.app.RoutineReadinessTest
java -cp "$out/tests" com.phonei.app.ConversationChunkQueueTest
java -cp "$out/tests" com.phonei.app.NdjsonStreamBridgeTest
java -cp "$out/tests" com.phonei.app.TeachSessionTest
java -cp "$out/tests" com.phonei.app.OfflineSkillRouterTest
java -cp "$out/tests" com.phonei.app.OneTimeActionPlanTest
if [ -n "${ANDROID_HOME:-}" ]; then
  jar="$ANDROID_HOME/platforms/android-36/android.jar"
  compile -encoding UTF-8 -classpath "$jar" -d "$out/classes" "$base"/*.java
  echo "Android source type-check passed (no APK packaged)."
else
  echo "ANDROID_HOME not set: pure Java tests only."
fi
