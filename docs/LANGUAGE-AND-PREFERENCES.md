# Phonei languages and preferences

Phonei's local command parser recognizes a fixed set of phrases. It is not a general-purpose translator or a promise that every app, phone, or phrase is supported.

## First use

1. In Phonei's settings, open **Language & appearance**. Leave **App language** and **AI reply language** on **Auto**, or select the language you want for each.
2. In **Voice & wake word**, choose **Voice language** (shown when on-device recognition is available) if you want a fixed recognizer language. Voice still depends on Android's available recognition service and sound/language packs. Typing does not require microphone access.
3. Try a typed command below. Check the proposed action and any argument before proceeding. Phonei may ask for an Android permission, may open another app or settings page, or may report that no compatible handler is installed.
4. When a non-bundled interface language is selected, Phonei shows an English fallback if its UI pack is missing. The optional pack download requires a configured cloud gateway and confirmation. It requests translations only for Phonei's fixed public UI labels; the downloaded pack can then be used offline.

## What to try

| Typed example | Parsed intent |
|---|---|
| Open Wi-Fi settings | Wi-Fi settings |
| calculator kholo | Calculator |
| सुबह ७ बजे का अलार्म लगाओ | Alarm at 7:00 a.m. |
| Abre la calculadora | Calculator |
| minuteur de 7 minutes | Seven-minute timer |
| Suche nach Café Berlin | Search with “Café Berlin” |
| pesquise por Museu do Amanhã | Search with “Museu do Amanhã” |
| مؤقت لمدة ٥ دقائق | Five-minute timer |
| buka pengaturan | System settings |
| 東京を検索。 | Search with “東京” |

The seven global command modules (Spanish, French, German, Portuguese, Arabic, Indonesian and Japanese) cover documented subsets of calculator, camera, settings, Wi-Fi settings, weather, cancel, minute timers, search and maps. Selected fixed phrases also exist in Bengali, Marathi, Gujarati, Tamil, Telugu, Kannada, Malayalam, Punjabi, Urdu, Odia and Assamese. English, Hindi and Hinglish have the original command patterns, including alarm and timer. The local parser does not add new communications, phone permissions or device privileges in this update.

### Supported command and voice coverage

| Language group | Typed/confirmed transcript coverage | Requested speech locale |
|---|---|---|
| English | Original exact controls, numeric alarm/timer, query and communication patterns; explicit 1–10 spoken-number minute timer | en-IN |
| Hindi | Original local commands, numeric alarm/timer; explicit 1–10 spoken-number minute timer | hi-IN |
| Hinglish | Original mixed Roman command patterns; explicit 1–10 spoken-number minute timer with ka timer or timer lagao | hi-IN (not a separate bilingual model) |
| Bengali, Marathi | Fixed calculator/camera/settings/weather/cancel phrases; exact numeric 1–180 minute timer forms | bn-IN, mr-IN |
| Gujarati, Tamil, Telugu, Kannada, Malayalam, Punjabi, Urdu, Odia, Assamese | Fixed calculator/camera/settings/weather/cancel phrases, not full grammar for each language | gu-IN, ta-IN, te-IN, kn-IN, ml-IN, pa-IN, ur-IN, or-IN, as-IN |
| Spanish, French, German, Portuguese, Arabic, Indonesian, Japanese | Fixed control/weather/cancel/Wi-Fi, numeric timer, explicit 1–10 number-word minute timer, search/map | es-ES, fr-FR, de-DE, pt-BR, ar-SA, id-ID, ja-JP |

The development checks have verified at least one typed local control phrase in each of the 21 labels. That is limited parser coverage, not proof of fluent transcription or arbitrary commands. Auto language recognition can remain uncertain on short or shared phrases. An already recognized local command ending with an explicit Hinglish imperative such as calculator kholo or paanch minute ka timer lagao can inform language preference even when it contains only one Hindi cue; a supplied language preference still takes precedence over this single-cue inference. It must not assign a language just because two scripts share a word.

Examples of typed or transcribed number words: "Set a timer for five minutes", "पाँच मिनट का टाइमर लगाओ", "paanch minute ka timer lagao", "temporizador de cinco minutos", "minuteur de cinq minutes", "temporizador de três minutos", "Timer für fünf Minuten", "setel timer selama lima menit", "五分のタイマー", "مؤقت لمدة خمس دقائق". Only positive integers one through ten and these explicit minute-timer forms are recognized in this word grammar. Spanish, French, German and Portuguese require the supported singular/plural wording (for example un minuto, d’une minute, eine Minute, um minuto). Indonesian keeps the unit menit for all supported counts. Japanese accepts canonical Kanji 一–十 followed by 分 in the fixed timer phrase, not inferred phonetic readings. Standard Arabic accepts the unvocalized explicit duration phrase with دقيقة واحدة (one), دقيقتين (two after لمدة or على), and exact numeral + دقائق forms for three to ten. Other Arabic cases, spellings, or dialect variants are not assumed. Shared Spanish/Portuguese wording such as cinco minutos resolves to the same reviewed timer, not a new inferred language. The German/Indonesian wording and number forms are grounded in the [localized timer examples](https://support.google.com/chromecast/answer/7207759?hl=de), [Indonesian localized examples](https://support.google.com/chromecast/answer/7207759?hl=id), [Goethe A1 vocabulary](https://www.goethe.de/pro/relaunch/prf/nl/A1_SD1_Wortliste_02.pdf#page=6), and [Indonesian Ministry BIPA materials](https://bipa.kemdikbud.go.id/filebelajar/863bipa1_umum_preview.pdf#page=15), not claims of external assistant feature or speech-model parity. Japanese spelling and phrasing follow the [Japan Foundation Marugoto list](https://marugoto.jpf.go.jp/assets/docs/download/elementary1_c/MarugotoElementary1CompetencesKanjiList.pdf) and [Apple Japanese examples](https://support.apple.com/ja-jp/guide/watch/apd60099a41a/27/watchos/27). Arabic duration grammar is based on [UC Davis number agreement](https://arabicwithoutwalls.ucdavis.edu/chapter7/grammar_note74.html), [minute expressions](https://arabicwithoutwalls.ucdavis.edu/chapter9/grammar_note9.html), and [Saudi SFDA duration usage](https://www.sfda.gov.sa/sites/default/files/2026-04/SFCT-A.pdf#page=90), and [Apple Arabic timer phrasing](https://support.apple.com/ar-eg/guide/iphone/iph8241d6b2a/ios). Seconds, negative values, larger spoken numbers, compound or negated requests, and spelled-out numbers in other languages remain unsupported locally; existing numeric timer grammar is unchanged.

Two Indian-script timer extensions use numbers written as digits, including native Bengali and Devanagari decimal digits: Bengali ৫ মিনিটের জন্য একটি টাইমার সেট করো and Marathi ५ मिनिटांसाठी टायमर सेट करा or ५ मिनिटांचा टायमर सेट करा. For one minute use Marathi १ मिनिटाचा टायमर सेट करा. Supported minute durations are 1–180 only; no additional/compound, negative, seconds, unsupported singular/plural, or spelled-number variants. These exact duration forms follow the [Bengali localized timer prompt](https://support.google.com/gemini/answer/15235441?hl=bn), [Bengali native learning guide](https://www.smc.global/wp-content/uploads/documents/LCC_FacilitatorsGuide_Bangla_FINAL.pdf#page=68), [Marathi localized timer examples](https://support.google.com/assistant/answer/9157337?hl=mr) and [Marathi singular duration usage](https://support.google.com/youtube/answer/13202713?hl=mr). They do not imply broader grammar or speech recognition support.

Speech input is device-dependent. Android's on-device recognition service must be available; the OS/service and installed language models determine its actual recognition capability. On supported recent Android versions Phonei requests automatic language detection/switching in Auto mode, but the recognizer can ignore these settings or lack the requested model. The text shown after speaking is a transcript to check before sending, not an automatic command execution. Pin a supported voice locale if Auto is unreliable, or type the command. Text-to-speech requires an installed offline voice. A UI pack does not install a speech model.

For device QA, record device and Android API, requested locale/model installation state, microphone grant, user-confirmed transcript, expected/actual intent and review screen. Check API 30 (typing fallback), API 31–32 (on-device service where present), API 33 (language support query capability), API 34+ (language switch where implemented); missing language models, offline mode, mixed Hinglish, recognizer error/no-match, and permission denial. Do not treat synthetic parser fixtures as microphone measurements.

Official references: [SpeechRecognizer](https://developer.android.com/reference/android/speech/SpeechRecognizer), [RecognitionSupport](https://developer.android.com/reference/android/speech/RecognitionSupport), [RecognizerIntent](https://developer.android.com/reference/android/speech/RecognizerIntent), [RecognitionListener](https://developer.android.com/reference/android/speech/RecognitionListener), [Voice](https://developer.android.com/reference/android/speech/tts/Voice).

Search and map commands parse locally, but the resulting reviewed handoff may use a browser, another app, or the network. A supported fixed phrase can accept Unicode spaces, local decimal digits and normal sentence terminators, such as the Japanese full stop. Search/map payloads keep the entered wording, accents, case and internal spacing. Exact supported phrases are listed in the [command tests](../CommandTest.java) and [locale module](../src/com/phonei/app/GlobalCommands.java). A translated UI pack is separate from command coverage, and an unsupported or negated phrase does not match a fixed local command.

Enter one action at a time. Explicitly separated search/map and other recognizable commands (for example, `Search cafés; open camera`) are rejected as an ambiguous local request rather than searching for or executing only part of it. Normal query punctuation and words are retained when they do not form multiple complete recognized commands. SMS text and URL arguments retain their own literal payloads.

## Auto language and privacy

- A recognized phrase can establish the language of that request. A shared phrase such as “temporizador de 5 minutos” means the same timer action in Spanish or Portuguese. It does not establish a new language preference on its own. A matching language preference can guide language/voice selection without changing the action.
- Auto uses local script and vocabulary clues. Fixed Indian-script calculator, camera and settings phrases carry their explicit local language evidence. Shared-script single-word commands such as Devanagari हवामान, Bengali-Assamese-script আবহাওয়া or বাতিল, and Arabic-script موسم keep Auto rather than guessing from script; they still parse to the existing weather or cancel action. A supplied language preference remains available and is not replaced by this local lexicon evidence. Single-cue Hinglish inference applies only to existing supported reusable controls/timers; search, map, URL, messages, unrecognized/ambiguous requests and external drafts cannot gain action authority from it. For example, Japanese kana can provide evidence; Han characters alone cannot distinguish Japanese from other languages. Tied supported scripts do not force a language label. A supported regional tag, such as es-419, maps to the language Phonei supports rather than guaranteeing that exact regional voice.
- Local preference learning records bounded language and shortcut labels, not transcripts or raw message text in the preference profile. At most twelve accepted labels contribute to a learned preference. Three consecutive accepted observations of a different label withdraw a stale learned winner, but the alternative is not promoted until it meets the usual confidence threshold. Mixed usage or ambiguous Auto labels do not count as a correction; explicit language settings still take precedence and reset/disable clears learned labels. Shared/research drafts are excluded from language learning; cloud analysis and app handoffs follow their existing review rules. Chat history is a separate setting. In **Memory & learning**, use **Reset learned preferences** to clear the learned labels, or turn off **Adaptive preferences** to stop collecting them.
- A language preference, installed UI pack or recognized command does not grant permission to execute an action or send data to a cloud provider.

Choose one visible phrase for a taught alias, such as "Noida office", "morning and evening", "कमरा मोड", or "وضع المكتب". Explicitly negated requests, clause-separated commands, invisible formatting, compatibility-form lookalikes, and mixed Latin/Greek/Cyrillic letters within a single token cannot be taught as alias names. Common native-script letters and contextual native joiners remain supported. Fuzzy suggestions are deliberately suppressed for negated or compound-looking requests; a valid exact taught phrase still gets its ordinary action/routine review. No fuzzy match executes an action. Shared or research text cannot resolve a taught alias. These checks are a limited identifier safety policy, not comprehensive Unicode confusable detection.

The local cloud privacy check inspects a separate compatibility-normalized representation of input to improve detection of common credential labels, API/session/auth tokens, and some formatted numeric identifiers. It does not replace the original submitted text. It rejects explicit bidi override/embedding controls, unbalanced isolates, and unsafe control characters before action/cloud handoff, without rejecting ordinary Arabic/Hebrew/Indic letters, native joiners, or directional isolates balanced within each paragraph. Visually similar command text does not become executable through compatibility folding. This filter is only a heuristic; remove sensitive information yourself and review the actual payload to send. It cannot identify every private value, encoding, or Unicode confusable.

## Verification and limits

Run the source checks from the repository root with:

    bash check.sh

The fixtures cover Unicode spaces and digits, payload preservation, negation, compound actions, locale tag validation, cross-language ambiguity and preference isolation. These fixtures do not verify Android's speech recognition availability, wake accuracy, accessibility, OEM-specific handoffs or real UI-pack translation quality. Use the [test matrix](TEST-MATRIX.md) to verify those on target devices.

Platform references: [Android Character.UnicodeScript](https://developer.android.com/reference/java/lang/Character.UnicodeScript), [Android Locale.Builder](https://developer.android.com/reference/java/util/Locale.Builder), and [Unicode Script Property](https://www.unicode.org/reports/tr24/).
