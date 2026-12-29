# Foreground wake verification

## What changed

The recorder now preserves partial Android audio reads until it has a complete 20 ms frame. An uninterrupted sound that fills the roughly three-second candidate buffer is discarded until a real quiet gap. The **Hey Phonei** settings row uses trained listening after enrollment. Without saved samples it runs the separately labeled on-device one-shot test. The old feature format and enrollment matching thresholds are unchanged. Working PCM buffers are cleared when capture exits; only the existing acoustic features are retained on-device.

## User onboarding

1. Open **Voice & wake word → Train personal wake word** and grant microphone access if Android asks. If prompted, tap training again after granting access.
2. Say the same phrase in each of the three separate prompts, pausing after each. Train in a quiet room; if the samples are too different, try again.
3. Return to **Voice & wake word** and tap **Hey Phonei**. With three saved samples the app returns Home and listens in the foreground for up to 60 seconds. Without saved samples the row says **One-shot foreground wake phrase test**. If Android asks for microphone access, grant it and tap the row again; no trained capture starts automatically. If the trained phrase matches, speak after the prompt and review the transcript before sending.
4. Leaving the app, locking the device or stopping listening does not enable background wake. Delete the samples under **Voice & wake word → Delete wake training**.

## Verification

Run the deterministic test with a JDK from the repository root:

```sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -d "$out" src/com/phonei/app/{WakeFeatures,WakeLaunchPolicy}.java tests/wake/WakeStreamTest.java
java -cp "$out" com.phonei.app.WakeStreamTest
```

The test compares full and short reads, checks compatibility with existing features, rejects silence and long noise, and verifies recovery after quiet. Launch-policy checks cover trained, one-shot and unavailable modes, plus screen, lock, permission, recognizer and match gating. See the [Android AudioRecord API](https://developer.android.com/reference/android/media/AudioRecord) for read counts and error behavior.

Synthetic tests do not establish wake-word accuracy or microphone support on physical devices. Before beta, record the results on representative Pixel/AOSP, Samsung and Motorola devices: grant and deny, stop/background and lock, speaker and distance, quiet and noisy environments, different microphone routes, true and false detections, time to prompt, battery and thermal impact, and whether a supported offline recognition service is installed. This prototype offers no background/screen-off wake or speaker authentication.
