# Phonei Android • 0.1 dev

Offline command prototype. Android 8+ is the build minimum, not a device certification. The Play and Direct test packages have separate .dev IDs and identical capabilities so far. No network permission, cloud service, accessibility automation or stored history.

## Build
Use JDK 17 or 21, Android SDK platform 36, build-tools 36.0.0, zip and Bash. Set ANDROID_HOME and run `bash build.sh`. The script runs parser tests, compiles both variants, creates a local disposable debug key, signs and verifies the APKs under build/. Never use that key for production.

## Device checklist
- Try each sample in airplane mode. Verify the clock time or timer duration in the receiving app. Cancel should perform no action. Ambiguous “alarm 7” should ask for clarification.
- On Android 12+ with an available on-device speech service and installed language, test Speak offline. Deny microphone and confirm typing still works.
- Wake experiment: press Test, say “Hey Phonei” alone and pause. Once the prompt changes say “Open calculator”. Verify transcript before review. This uses two one-shot foreground speech sessions, not a dedicated always-on detector. Test false activations, lock, pause and microphone revocation.
- Record device, OS, speech pack, command, expected and observed results. Cover low-memory devices, multiple OEMs and large screens. No physical results yet.

Next: benchmark a dedicated local wake detector, then cloud routing behind consent. Group work by tested milestone and avoid per-task PRs.
