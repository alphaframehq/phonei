# Phonei production readiness handoff

This branch carries runtime acceptance and focused Android regression checks and a disposable Direct APK update rehearsal on
Dot's `phonei/next-batch` candidate at `34f68418534cbdb42f4d0657addcdb1f9ea21653`. The [Android production
parity workflow](../.github/workflows/production-parity.yml) remains the shared
build path for the unsigned Play and Direct packages.

| Area | Evidence |
| --- | --- |
| Android build | Use [production packaging evidence](../.github/workflows/production-parity.yml) for exact reviewed inputs and the Direct update rehearsal. |
| Backend package | The runtime acceptance job verifies the staging archive and boots its gateway and admin from the packaged files. |
| Gateway sessions | The job verifies active session expiry metadata, duplicate request handling, quota limits, and revoked access with a loopback HTTPS provider. |
| Android compatibility | The [candidate's full emulator run](https://github.com/alphaframehq/phonei/actions/runs/52622314544) identified two follow-ups. The focused branch workflow checks the API 26 smoke suites and repeats the API 36 streaming TTS fixture. |
| Direct APK upgrade | A fresh API 36 emulator installs version 4, updates to version 5 with a disposable signer, and checks that synthetic local state survives. It also verifies Android rejects a mismatched signer and a version downgrade. |
| Release QA | Record the Android workflow results and physical-device sign-off before promotion. |

The rehearsal keys and APKs are temporary CI inputs. The Play App Bundle still requires the approved Play build and upload path.

Record the approved Android signing identity, sign and verify the selected
distribution packages, and exercise the update on an installed build. Validate
wake, lock-screen behavior, permissions, and accessibility on representative
phones. Use the approved staging environment for real provider and TLS checks
and a backup and restore rehearsal before scheduling a production rollout.
