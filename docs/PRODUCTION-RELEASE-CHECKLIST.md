# Phonei production release acceptance

This checklist describes required evidence; a checked source contract or debug
build alone is not a production-ready release.

## Combined candidate
- Preserve the redesigned native shortcuts, verified AI setup and atomic local
  privacy lifecycle from the reviewed app branch.
- Include bounded reader parsing, complete versioned language-cache validation,
  exclusion of private data from Android backup/transfer, and lost reminder-arm
  recovery. Exercise each synthetic suite in source verification and in the
  development packaging harness.
- Keep stable Android API 30, 36, 37 (17.0) and 37.2 smoke jobs required.
  Android 18 beta is separate, nonblocking preview evidence; record actual
  emulator API, full SDK version and codename.
- Run exact-candidate API 36 installed profiles with responsive and keyboard QA
  enabled: compact 320dp/200% font, expanded/tablet, landscape, the actual
  Android IME with visible editable input and navigation, plus voice lifecycle.
  Inspect screenshot metadata and required pass markers; failures remain failures.
- Controlled HTTPS reader evidence is main-only; source tests do not replace it.

## Remaining production gates
- Real incremental gateway/Android streaming, bounded ordered chunks, one terminal
  result, network cancellation, no stale output, and TTS that does not block text.
- Approved live provider setup/status, key safety and error handling. Debug
  provider fixtures never make live provider calls.
- Physical Android accessibility (including TalkBack), lock-screen/wake accuracy,
  battery impact, language and notification scheduling checks.
- Reviewed official native component tooling and locked dependencies; no
  assumption of Material 3 migration from screenshots alone.
- Reproducible unsigned production packages, separately controlled release signing,
  update compatibility, and installed signed release acceptance.
- Production TLS, MFA, authorization, shared cross-host quotas/revocation, backup
  restore and deployment verification before live platform rollout. Do not
  deploy on the basis of synthetic staging tests alone.

Record exact candidate commit, workflow run, required-job and profile outcomes,
artifact metadata and any unresolved release gate. Do not count a preview smoke
or source-only test as verified live behavior.
