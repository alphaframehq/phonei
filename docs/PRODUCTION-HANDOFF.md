# Phonei production readiness handoff

This branch carries runtime acceptance and focused Android regression checks on
Dot's `phonei/next-batch` candidate at `34f68418534cbdb42f4d0657addcdb1f9ea21653`. The [Android production
parity workflow](../.github/workflows/production-parity.yml) remains the shared
build path for the unsigned Play and Direct packages.

| Area | Evidence |
| --- | --- |
| Android build | Use the candidate's production parity run for the exact commit and artifact hashes. |
| Backend package | The runtime acceptance job verifies the staging archive and boots its gateway and admin from the packaged files. |
| Gateway sessions | The job verifies active session expiry metadata, duplicate request handling, quota limits, and revoked access with a loopback HTTPS provider. |
| Android compatibility | The [candidate's full emulator run](https://github.com/alphaframehq/phonei/actions/runs/52622314544) identified two follow-ups. The focused branch workflow checks the API 26 smoke suites and repeats the API 36 streaming TTS fixture. |
| Release QA | Record the Android workflow results and physical-device sign-off before promotion. |

Record the approved Android signing identity, sign and verify the selected
distribution packages, and exercise the update on an installed build. Validate
wake, lock-screen behavior, permissions, and accessibility on representative
phones. Use the approved staging environment for real provider and TLS checks
and a backup and restore rehearsal before scheduling a production rollout.
