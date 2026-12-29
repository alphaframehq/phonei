# Phonei — source-only UX and architecture milestone

## Research and design decisions

| Finding | Phonei decision |
|---|---|
| [Android app architecture for Views](https://developer.android.com/topic/architecture/views/recommendations-views) recommends separate UI/data responsibilities, state ownership and unidirectional updates. | Keep the current lightweight native Views stack and Java build, but extract presentation, navigation, deterministic planning and intent creation. Do not undertake a risky framework migration while the interaction design is still changing. |
| [Responsive/adaptive Views](https://developer.android.com/develop/ui/views/layout/responsive-adaptive-design-with-views) and [window size classes](https://developer.android.com/develop/ui/views/layout/use-window-size-classes) organize by available viewport, rather than assuming a particular phone model. | Compact <600dp, medium 600–839dp, expanded ≥840dp. Card rows reflow; expanded home uses a two-pane hero/actions layout. Device tiles use two columns only when readable. Cap stretched content width. Fold hinge occlusion and real resizing still need physical tests. |
| [Accessibility for Android Views](https://developer.android.com/guide/topics/ui/accessibility/views/apps-views) recommends at least 48dp interactive targets and readable controls. | Tokenized light/dark palettes, checked text contrast, larger touch targets, scaling-aware column/keyboard controls, RTL-aware rows, text status and original vector icons. Actual TalkBack, 200% font scaling, OEM behavior and RTL placement are physical acceptance checks, not certified results. |
| [Offline-first architecture](https://developer.android.com/topic/architecture/data-layer/offline-first) emphasizes a local data source for offline functionality. | Local commands and learned routines remain valid with cloud unavailable. The backend handles AI text only; device/search actions remain reviewed native handoffs. |

## Restored product direction
The earlier approved visual direction was a centered glowing blue-purple Phonei orb, greeting, readiness status, a simple composer and quick entries for phone control, research and automation, with New chat/Past chats/Settings navigation. This replaces the prior generic prompt examples.

- Home: branded orb, contextual frequent action, three task entry points, light/dark, readable responsive composer.
- Device: distinct visual tiles that **prepare** a supported command; no fake Wi-Fi, battery or notification state.
- Research: enter a topic, read a public HTTPS page, open weather search/map. No fake forecast, result cards or hidden web session. AI submission is a separate approval.
- Routines: teach a phrase, preview real saved steps, review in chat and confirm each result. No fabricated routines in the real app.
- Voice: foreground listening focus, actual recognizer RMS-derived visual feedback when provided, transcript review, stop control. No fake waveform in the actual app and no always-on wake guarantee.
- Settings: six operational engines (voice/wake, adaptive language, intelligence, device, action, browser), followed by memory and privacy separately. Smart Auto is the display name for existing local-first/cloud-if-approved behavior, not a newly installed local model.
- Preview: [interactive reference](design/phonei-ui-preview.html) and [board renderer](design/render_board.py). These are visual design artifacts with labeled simulated voice/routine states, not app runtime screenshots. HTML JavaScript syntax was checked; browser interaction/layout testing was blocked by the unavailable local Chromium executable. The visual board was rendered from the design palette/copy and inspected.

## Source structure

| Responsibility | Component |
|---|---|
| Lifecycle, permission dialogs, confirmation/execution sequencing | MainActivity |
| Reusable design tokens, layout policy and graphical components | UiDesign, ScreenWidgets, UiGlyph, GlowOrb, VoiceMeter |
| Screen composition | HomeScreen, WorkspaceScreen, SettingsHub |
| Destination ownership and history | PageTrail |
| Pure decision planning | RequestRouter, Command, RouteBook, WorkflowSession |
| Typed Android intent creation, never launch | DeviceActionFactory |
| Device-local records and preferences | LocalStore, PreferenceProfile, LanguageEngine, UiPack |
| Limited AI/network/audio services with existing boundaries | CloudClient, PhoneReader, PersonalWake, WakeFeatures |

The Activity still coordinates state and existing settings/voice flows; full repository interfaces and unified immutable screen state are follow-up refactors, not claims of finished clean architecture.

## Data and safety boundaries
All workspace buttons prepare reviewable drafts; they do not execute commands. Replacing an existing or shared draft requires confirmation. Shared page text goes to analysis-only routing even if it resembles a command or taught alias. Cloud/model text is never interpreted as an executable command. Native handoffs check foreground and lock state. Each requires review unless a direct, parameter-free screen-opening command matches a local saved approval. Learned routes and routines still require per-step review, and routines require result checks. Model UI packs retain version validation and inert text only; updating the label catalog invalidates older generated packs so additional languages need re-download on a matching gateway. Built-in English/Hindi and mixed Hinglish remain available.

## Verification and release gates
- Source-only `bash check.sh`: 58 retained parser fixtures + existing tests, 54 routing/navigation/adaptive-layout/palette assertions, Android API 36 Java source compile.
- Python gateway tests and generated catalog check.
- No DEX, APK, signing, release or new app build in this milestone. Existing v0.3 APK stays unchanged. GitHub push verification separates pure core, gateway and Android SDK source checks; SDK setup is explicit and version-pinned; `build.sh` remains a deliberate packaging command for a later approved build.
- Before packaging: review the visual reference; then verify on physical devices (compact, large-font, landscape, fold and tablet, light/dark, Hindi/RTL, permission denial, keyboard layout, shared draft replacement, back navigation, wake and recognizer callbacks). Verify native layout pixel/flow parity, not just screenshot resemblance.
- Next engineering gates: service state/lifecycle and local repository split; device capability catalog and real research result presentation; live gateway with auth/quota; optional local model runtime and versioned expert packs; consented privacy-preserving collective learning; background wake/assistant role only after platform and battery validation. Batch related changes and avoid PR flood.
