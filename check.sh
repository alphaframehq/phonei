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
compile -encoding UTF-8 -d "$out/tests" "$base"/{Command,LanguageEngine,PreferenceProfile,WakeFeatures,WakeLaunchPolicy,LocalLexicon,GlobalCommands,RouteBook,WorkflowSession,RoutineReminder,DeviceHandoff,ResearchPage,ResearchResponse,ResearchAddressPolicy,GatewaySession,ActionApproval,RequestRouter,UiDesign,PageTrail}.java CommandTest.java SourceCheckTest.java GatewaySessionTest.java tests/wake/WakeStreamTest.java tests/reader/ResearchResponseTest.java tests/reader/ResearchAddressPolicyTest.java
java -cp "$out/tests" com.phonei.app.CommandTest
java -cp "$out/tests" com.phonei.app.SourceCheckTest
java -cp "$out/tests" com.phonei.app.WakeStreamTest
java -cp "$out/tests" com.phonei.app.ResearchResponseTest
java -cp "$out/tests" com.phonei.app.ResearchAddressPolicyTest
java -cp "$out/tests" com.phonei.app.GatewaySessionTest
if [ -n "${ANDROID_HOME:-}" ]; then
  jar="$ANDROID_HOME/platforms/android-36/android.jar"
  compile -encoding UTF-8 -classpath "$jar" -d "$out/classes" "$base"/*.java
  echo "Android source type-check passed (no APK packaged)."
else
  echo "ANDROID_HOME not set: pure Java tests only."
fi
