# Phonei production readiness handoff

This branch adds runtime acceptance to Dot's `phonei/next-batch` candidate at
`0c0ced094b65a11788f2135d2f79eec0d6043803`. The [Android production
parity workflow](../.github/workflows/production-parity.yml) remains the shared
build path for the unsigned Play and Direct packages.

| Area | Evidence |
| --- | --- |
| Android build | Use the candidate's production parity run for the exact commit and artifact hashes. |
| Backend package | The runtime acceptance job verifies the staging archive and boots its gateway and admin from the packaged files. |
| Gateway sessions | The job verifies active session expiry metadata, duplicate request handling, quota limits, and revoked access with a loopback HTTPS provider. |
| Release QA | Attach the exact candidate's emulator results alongside physical-device sign-off before promotion. |

Record the approved Android signing identity, sign and verify the selected
distribution packages, and exercise the update on an installed build. Validate
wake, lock-screen behavior, permissions, and accessibility on representative
phones. Use the approved staging environment for real provider and TLS checks
and a backup and restore rehearsal before scheduling a production rollout.
