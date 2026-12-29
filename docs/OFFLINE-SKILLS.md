# Phonei built-in offline skills v1

Open **Settings → Intelligence router → Intelligence mode → Offline**. The **Offline skills** row identifies the built-in version and what it supports. No model download, network call, telemetry, or large local LLM is needed for these skills.

Supported exact local commands and learned routines retain their existing priority and review. If a direct, non-shared request is otherwise unknown in Offline mode, Phonei can use these bounded skills:

- **Arithmetic:** type calculate 2+3*4, compute (2 + 3)*4, or 1/3. Multiplication/division and parentheses are supported, with bounded digits, depth, operations, and result size. Repeating or rounded results are marked approximate. Division by zero is reported.
- **Fixed conversions:** type convert 5 km to m, 2.5 kg to g, 90 min in h, or 98.6 f to c. Supported units are km/m/cm/mm, kg/g, h/min/s, and Celsius/Fahrenheit. Incompatible units are rejected. This is fixed mathematics, not a lookup of current information.
- **Tentative local suggestions:** type how can I change the brightness, wifi kaise change kare, or बैटरी सेटिंग्स कहाँ हैं. A small source-reviewed weighted intent table can suggest a supported device screen. It only proposes parameter-free local settings or calculator actions. Review the suggestion, then explicitly allow the action once. Existing saved direct approvals are not reused for these suggestions.

Type what works offline for a brief capabilities answer. Open-ended chat, unknown facts, web research, general-language local model inference, and unsupported requests remain unsupported without configured cloud AI. The weighted table is not a chat model or trained general-purpose AI; it uses bounded feature weights and conservative confidence/ambiguity rejection. Exact commands and learned routines keep their normal priority.

Phonei does not pass shared or potentially sensitive text into these local suggestions, and rejects multiple/negative/ambiguous action phrases rather than guessing. No skill result grants a permission or runs a routine. No raw requests or feedback are uploaded. This version is built into the app, not a remotely replaceable or executable pack.

## Source and runtime checks

The offline skill fixtures run in the normal source/packaging checks, covering arithmetic precedence, division by zero, conversion, approximate output, malformed/oversized expressions, limited language cues, direct command precedence, shared/privacy rejection, ambiguous and unsupported requests. The installed emulator test switches to Offline, checks arithmetic/conversion in the composer, checks the tentative local suggestion's fresh approval, verifies unsupported and shared content stays non-executable, then restores Cloud mode. No actual device action is approved during this test.

Source-only model/skill updates in a future release must retain this explicit allowlist and review boundary. No downloadable or signed update mechanism is wired in v1.
