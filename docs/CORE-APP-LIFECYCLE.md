# Module 1: Core App Engine lifecycle

The native entry point remains MainActivity, using the existing PageTrail, HistoryBoundary, WorkflowSession, request and speech owners. A restored screen is a view, not permission to restart a previous operation.

| Transition | Restored | Never restarted by restoration |
|---|---|---|
| Cold process / normal new task | Home; only already opted-in saved history or a routine checkpoint awaiting review | Mic, playback, provider request, pending approval, previous device action |
| Foreground unlocked Activity configuration change | Page and trail, bounded composer text and valid selection, complete displayed messages with their previous history consent cutoff | Uncommitted stream text, speech recognition, callbacks, developer session, teaching steps, dialogs |
| Real process death with Android saved instance state | Existing supported draft and page/trail; only the previously consented chat suffix from private storage; routine recovery remains review-only | Any in-memory-only chat, capture, cloud request or device handoff |
| Home button / external app, screen lock, task finish | Existing Activity may resume its UI. If Android discards it there is no configuration-only chat handoff. | Automatic send, wake, review acceptance or speech |

The conversation handoff is not stored in the Android Bundle, on disk, or in a singleton. The framework passes it only to the replacement Activity. It contains up to 80 completed display rows (user/assistant strings, each capped at 65,536 UTF-16 units), no View or execution context. One read consumes it, even on rejection. The replacement must be unlocked in the same task within 30 seconds on the monotonic clock and have the same in-process history-consent generation. If an ordinary displayed row later matches an enrolled provider credential, the old Activity declines its configuration-only transcript handoff even after the credential is erased. This check retains only a boolean: it never rewrites archives or otherwise changes the existing history-consent decision. Without the transient handoff, normal cold/durable recovery remains authoritative. A history reset or consent change invalidates older writers as well as old handoffs. Enabling history later never retroactively saves the visible pre-consent prefix.

Run `bash check.sh` for the actual state-policy regressions and existing suites; set ANDROID_HOME to a local SDK containing platform 36 for the Android entry-point compile. Host checks are not evidence of an installed rotation, OS process kill, microphone quality or signed release. Installed foreground rotation, mixed-consent persistence, background recreation and non-replay should be exercised on an isolated Android emulator.

Complete gateway and development replies also recheck interactive screen, foreground Home and unlocked state before terminal delivery, not merely the last Activity lifecycle callback; a locked/noninteractive completion is cancelled and is not appended or spoken.

Screen-off also cancels outstanding reader, language-pack and gateway status/activation work; it invalidates developer-session and pending modal owners before a delayed onPause. Reader, each language-download stage and gateway/dev dialog terminal paths recheck the live interactive, unlocked expected foreground page before displaying, storing or chaining a result. An already reviewed network attempt may have reached its server, so cancellation does not imply remote rollback or a safe automatic retry.
