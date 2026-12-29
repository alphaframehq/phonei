#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
tools="$ANDROID_HOME/build-tools/36.0.0"
jar="$ANDROID_HOME/platforms/android-36/android.jar"
python3 scripts/ui_catalog.py --check
mkdir -p build
out=$(mktemp -d build/run.XXXXXXXX)
compile(){
  if [ -n "${ECJ:-}" ]; then java -jar "$ECJ" -1.8 -proc:none "$@"
  else javac -source 8 -target 8 "$@"; fi
}
compile -encoding UTF-8 -d "$out/tests" src/com/phonei/app/Command.java src/com/phonei/app/LanguageEngine.java src/com/phonei/app/PreferenceProfile.java src/com/phonei/app/WakeFeatures.java src/com/phonei/app/LocalLexicon.java src/com/phonei/app/GlobalCommands.java src/com/phonei/app/RouteBook.java src/com/phonei/app/WorkflowSession.java src/com/phonei/app/TeachSession.java src/com/phonei/app/OneTimeActionPlan.java src/com/phonei/app/OfflineSkillRouter.java src/com/phonei/app/RoutineReminder.java src/com/phonei/app/RoutineReminderBook.java src/com/phonei/app/RoutineReminderLedger.java src/com/phonei/app/RoutineReadiness.java src/com/phonei/app/ConversationChunkQueue.java src/com/phonei/app/NdjsonStreamBridge.java src/com/phonei/app/DeviceHandoff.java src/com/phonei/app/ResearchPage.java src/com/phonei/app/ActionApproval.java src/com/phonei/app/RequestRouter.java src/com/phonei/app/UiDesign.java src/com/phonei/app/PageTrail.java CommandTest.java SourceCheckTest.java tests/routines/RoutineReminderBookTest.java tests/routines/RoutineReminderLedgerTest.java tests/routines/RoutineReadinessTest.java tests/pipeline/ConversationChunkQueueTest.java tests/pipeline/NdjsonStreamBridgeTest.java tests/routines/TeachSessionTest.java tests/routines/OfflineSkillRouterTest.java tests/routines/OneTimeActionPlanTest.java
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
compile -encoding UTF-8 -classpath "$jar" -d "$out/classes" src/com/phonei/app/*.java
"$tools/d8" --min-api 26 --lib "$jar" --output "$out" "$out"/classes/com/phonei/app/*.class
if [ ! -f build/debug.jks ]; then
 keytool -genkeypair -alias dev -keystore build/debug.jks -storepass android -keypass android -keyalg RSA -dname CN=PhoneiDev -validity 3650
fi
"$tools/aapt2" compile --dir res -o "$out/res.zip"
for variant in play direct; do
 id=com.phonei.app.dev
 if [ "$variant" = direct ]; then id=com.phonei.app.direct.dev; fi
 "$tools/aapt2" link -I "$jar" --manifest AndroidManifest.xml --rename-manifest-package "$id" -A assets -R "$out/res.zip" -o "$out/$variant.apk"
 (cd "$out" && zip -q "$variant.apk" classes.dex)
 "$tools/zipalign" -f 4 "$out/$variant.apk" "$out/aligned.apk"
 "$tools/apksigner" sign --ks build/debug.jks --ks-pass pass:android --out "build/$variant.apk" "$out/aligned.apk"
 "$tools/apksigner" verify "build/$variant.apk"
 # Verify the packaged privilege boundary for both current development variants.
 permissions=$("$tools/aapt" dump permissions "build/$variant.apk")
 if printf '%s\n' "$permissions" | grep -Eq 'BIND_ACCESSIBILITY_SERVICE|WRITE_SECURE_SETTINGS|REQUEST_INSTALL_PACKAGES|QUERY_ALL_PACKAGES|SYSTEM_ALERT_WINDOW|READ_SMS|SEND_SMS|CALL_PHONE|READ_CONTACTS|BIND_NOTIFICATION_LISTENER_SERVICE|SCHEDULE_EXACT_ALARM|USE_EXACT_ALARM|USE_FULL_SCREEN_INTENT'; then
   echo "Unexpected privileged permission in $variant" >&2; exit 1
 fi
 "$tools/aapt" dump badging "build/$variant.apk" | grep -E "package:|launchable-activity|uses-permission:"
done
