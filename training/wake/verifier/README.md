# Personal wake verifier with a frozen speech representation — failed research gate

**Research only; no activation, no encoder/checkpoint or synthetic WAV bundled in Phonei.** This is a genuinely different alternative to the three failed global scratch classifiers: a bounded event segmenter followed by query-by-example matching of three local enrollment utterances. It uses a frozen speech encoder, not another trained random-seed classifier. No real user recording, identity information, external voice API, paid compute, or cloud model inference was used.

## Source and commercial-license screening

The model is NTU Speech Processing & Machine Learning Lab's [DistilHuBERT](https://huggingface.co/ntu-spml/distilhubert), source commit [fa87d96265d6b7af66e112faff6ff44df419cec9](https://huggingface.co/ntu-spml/distilhubert/tree/fa87d96265d6b7af66e112faff6ff44df419cec9). Its model card publishes Apache 2.0 weights, intended for speech feature extraction. The [original paper](https://arxiv.org/abs/2110.01900) identifies the default 23.49M-parameter distilled model's training corpus as LibriSpeech 960 hours, distilled from the [Apache-2.0 HuBERT-base-LS960 teacher](https://huggingface.co/facebook/hubert-base-ls960). [LibriSpeech SLR12](https://www.openslr.org/12/) uses CC BY 4.0. A paper also explores alternative corpora; our source is the default published LibriSpeech model, not an unlicensed alternative. The published model artifact and source audio-dataset provenance are checked separately; we downloaded **no raw speech corpus**. Attribute H.-J. Chang, S.-w. Yang and H.-y. Lee, *DistilHuBERT: Speech Representation Learning by Layer-wise Distillation of Hidden-unit BERT*, ICASSP 2022, and original HuBERT and LibriSpeech authors. The license permits commercial use of the released weights subject to its terms, not blanket rights to every derivative data source. [Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

Rejected alternative: the [Google speech embedding paper](https://arxiv.org/abs/2002.01322) describes training on YouTube audio with no established per-corpus commercial rights in this review, even though the released module has a permissive model-weight license. [openWakeWord](https://github.com/dscripka/openWakeWord) declares included pretrained wake models noncommercial and its shared converted feature-file license has ambiguity. Neither Google's model nor openWakeWord binaries were used. No blanket inference from source code license to model/audio rights.

Synthetic utterances were generated with the same previously verified stock [Piper LibriTTS-high model](https://huggingface.co/rhasspy/piper-voices/blob/v1.0.0/en/en_US/libritts/high/MODEL_CARD), MIT model/CC BY 4.0 source corpus, trained from scratch; see [Piper license, hashes, Linux runtime/telemetry provenance](../THIRD_PARTY_NOTICES.md). None of its original human training recordings were downloaded. New synthetic preset IDs were selected without targeting named people or personal voice cloning. **Upstream overlap caveat:** DistilHuBERT and Piper's source corpora derive from LibriSpeech, so underlying real speaker identities may overlap in the encoder's original training. This experiment holds out synthetic identities/utterances from our calibration and all prior Piper scratch-classifier experiments; it does not establish unseen real-human or unrelated upstream-corpus generalization.

### Immutable external artifact pins

Original safetensors weights read locally; no weights committed:
- `model.safetensors`, 93,973,272 bytes, SHA256 `77ad8f985c97750d8d27d6950c917800d80732a141370bf316058bded71a6cbe` (matches official LFS hash).
- `config.json`, 1,302 bytes, SHA256 `0427043d1c4c8d58298d2050420a0c2ce85c8b92ec3865eaecc62c3fc5a97006`.
- `preprocessor_config.json`, 214 bytes, SHA256 `7a8f0fc8ee1272ed28a8b468e183c56a19329a92babd3ca8d4d21ae02ba511cd`.

Use exact pinned [repository files](https://huggingface.co/ntu-spml/distilhubert/tree/fa87d96265d6b7af66e112faff6ff44df419cec9), not mutable main/unverified conversions. The preprocessor specifies 16 kHz and no per-utterance waveform normalization. The evaluator scales PCM16 to float by 32768 and verifies all three local file hashes before loading via Transformers `local_files_only=True`, `trust_remote_code=False`, `use_safetensors=True`. HF/Transformers offline and telemetry opt-outs are set before import. Model acquisition and package installation were ordinary public artifact downloads; inference and synthetic probe generation were local CPU only. No remote API, Colab sign-in, real user data, giant checkpoint, binary voice bundle or raw audio is sent as research evidence.

## Architecture and independent protocol

1. Reproduce the existing 16kHz, 20ms adaptive-energy VAD segment nomination: speaking threshold max(180, adaptive noise×3), 280ms end quiet, bounded candidate up to 2.9 seconds and original feature-duration consistency. Research code transiently retains trimmed candidate PCM only for offline encoding; existing Android implementation returns compact features instead and is **not modified**.
2. Compare actual fixed existing Goertzel template matcher (three 241-float recordings, two-template agreement, no threshold tuning). Actual pure Java reference feature outputs match researcher port on two earlier synthetic-only smoke PCM fixtures, max absolute difference 0 in both; [integrity proof](artifacts/integrity-evidence.json). This checks the feature math, not the Android microphone permission/device/service performance.
3. Freeze DistilHuBERT; obtain either the 4.2M-parameter convolution trunk or full two-transformer-layer hidden sequence. Resample feature sequences to 32 steps, use per-frame unit-normalized centered content features and bounded cosine-cost DTW preserving temporal order. Separate heuristic voice statistic is cosine distance on the normalized convolution feature mean+standard deviation. It is **not** a verified speaker-authentication/liveness model. Compare second-nearest distances across all three enrollment templates, fail closed on inconsistent enrollment or large duration ratio. A development choice may also require the unchanged Goertzel matcher as an initial nomination gate.
4. Preseal 3 development and 4 fresh synthetic test identity IDs, excluding all 26 prior Piper scratch-classifier IDs and earlier smoke IDs. Synthesized 133 new independent stock speech waveforms, seven independently generated enrollment/same-pronunciation positive PCM files per identity with unique PCM SHA256s. Enroll on three recordings of the one selected pronunciation, test on separate source utterances and augmentation seeds. The manifest includes each source waveform hash. Fresh test base WAVs are not opened by the evaluator until branch and thresholds freeze on development clips and a 300 simulated-second development negative stream.
5. Hard negatives include bare name, phone/pony/phone call/phone on/phone please, wrong prefix, conversation and other synthetic preset uttering the exact wake phrase (negative only because this is a personal-mode experiment), procedural noise and overlapping synthetic speech. No copyrighted TV/music or real recordings. Alternative legitimate pronunciations, acoustically indistinguishable "Hey phony", a quoted exact wake, and synthetic playback of the original enrollment WAV are separate diagnostics, not silently labeled intention negatives.
6. Compare full/conv frozen content branches and VAD-only/existing-template nomination on the **development identities only**; choose threshold pair with zero raw development-stream false events and ≤0.5% development isolated clip FAR, maximize recall and prefer smaller branch on tie. Freeze before test. Fresh evaluation uses 600 seconds aggregate synthetic negative streaming (150 seconds per independent test identity) and 120 independent positive event trials. Count raw false events plus separate 30s cooldown; cooldown never hides raw error. Predeclared gate unchanged: all test enrollments valid, fresh clip FRR≤10%, FAR≤0.1%, zero raw false events/600s, fresh event recall≥90%, and separate 99% target. Even passing would not authorize device activation.

Personal enrollment is simulated, with no identity-authentication claim or stored human voice. A real person's three recordings must be obtained only with explicit opt-in on their own device. Wake recognition is not permission to execute a sensitive command.

## Actual measured results

All three development enrollments and all four fresh frozen-verifier enrollments passed this heuristic's consistency check. Development-only selection:

| Alternative | Dev clip FRR | Dev clip FAR | Raw false events/300s |
|---|---:|---:|---:|
| Small frozen conv trunk + VAD | 63.33% | 0/138 | 0 |
| Full DistilHuBERT + VAD (selected) | 38.33% | 0/138 | 0 |
| Either branch + existing-template gate | 100% (no usable enrollment under selected constraint) | 0/138 | 0 |

Chosen frozen content threshold 0.17952965787448608, speaker-statistic threshold 0.08804641808232953. **No test-driven threshold changes.**

Fresh four-identity test:
- **20/80 same-pronunciation positive clips accepted (75% FRR), 0/216 isolated negative clips** (96 hard near-phrase speech, 96 other-preset exact phrase, 24 noise). A finite zero count is not a vanishing real-world false accept probability.
- **4 raw false events in 600 simulated seconds = 24/simulated hour**, 4 after optional 30-second cooldown. The 292 eligible VAD candidate segments were processed with actual frozen embeddings. False events concentrated in two of the four identities.
- **36/120 positive simulated events detected (30% recall)**. Gate and 99% target failed. This is a different personal-mode synthetic benchmark, so do not directly compare the absolute per-hour numbers against the earlier general KWS experiments as though they were the same dataset or task.
- Acoustic/intent diagnostics: 0/32 alternate legitimate pronunciation variants accepted under one-phrase enrollment; 4/16 "Hey phony" homophone probes accepted; 0/16 quoted exact phrase accepted in these small probes (not evidence of intention classification); **48/48 enrollment replay probes accepted**. The verifier is neither biometric authentication nor liveness.
- Existing fixed Goertzel comparator: 3/4 synthetic enrollment inconsistency rejections, 0/80 fresh positive clips and 0/120 fresh positive events, 0 false events. These are synthetic corpus results, not evidence about the existing app on a real enrolled user, and no threshold or runtime change was made.

**Footprint/latency:** full encoder 23,491,968 parameters, 93,967,872 FP32 parameter bytes (~94MB); convolution trunk 4,200,448 parameters, 16,801,792 FP32 bytes (~16.8MB). On two-thread cloud CPU, development synthetic 0.62-second benchmark conv median 66.6ms (p95 186.2ms), full median 134.9ms (p95 149.9ms); full actual candidate median 112.5ms across 1,152 calls. Entire Python process peak RSS 770,136 KiB (~752MiB; includes interpreter, PyTorch, quantization probe and datasets, not device runtime RAM). Three full-feature FP32 template banks with speaker statistics require ~307,200 bytes/person in this prototype. Local dynamic int8 **Linear-only** probe (not used for calibration/test) actual in-memory state dict 50,350,594 bytes, median 170.2ms, mean frame cosine 0.99597 versus FP32 on one development sample. Quantized performance on device and safety gate were not tested. The full model is too heavy for the lightweight always-on app; the smaller conv branch did not meet development recall. Even an eventual quantized conv-only approximation would need separate independent validation, Android numerical parity, CPU/latency/battery profiling and license-preserving packaging.

Actual evaluation duration 190.45s on local CPU after waveform synthesis. **No activation or app/model bundling.** The approach reduces false motion on some synthetic tests but recognition, streaming safety and deployability remain unacceptable.

Evidence links:
- [Measured freeze](artifacts/development-freeze.json), [actual final metrics](artifacts/evaluation.json), [synthetic waveform manifest](artifacts/synthetic-manifest.json), [model/PCM/Java integrity evidence](artifacts/integrity-evidence.json).
- Small Python research sources only. No model weights, human voice, raw synthetic waveform, user template, API credential or APK is present.

## Reproduce without external inference

Use the verified local Piper files described in [Piper notes](../README.md) and exact local DistilHuBERT files above. Use Python 3.12, CPU PyTorch 2.8.0+cpu, SciPy 1.17.0 and [resolved local verifier dependencies](requirements-verifier.txt); install into disposable isolated research environment, never app. Disable external network at runtime when possible. Repository path examples:

```sh
cd training/wake
# In a private local-only environment; no paid/hosted TTS.
ORT_DISABLE_TELEMETRY=1 OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=2 \
  PYTHONPATH=. python verifier/synthesize_verifier.py \
  --model /local/libritts.onnx --config /local/libritts.onnx.json \
  --runtime /local/piper --out verifier/voice-cache
HF_HUB_OFFLINE=1 TRANSFORMERS_OFFLINE=1 HF_HUB_DISABLE_TELEMETRY=1 DO_NOT_TRACK=1 \
  TOKENIZERS_PARALLELISM=false OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=2 \
  PYTHONPATH=. python verifier/evaluate_verifier.py --model /local/distilhubert \
  --cache verifier/voice-cache --out verifier/result-v1 --threads 2
# Optional actual Java feature parity check with independently obtained synthetic PCM WAVs only:
python verifier/check_legacy_parity.py --java-source ../../src/com/phonei/app/WakeFeatures.java \
  /local/synthetic-probe1.wav /local/synthetic-probe2.wav
```

## What would change the result?

Do not fit another random seed or weaken the held-out gate. Here both from-scratch synthetic KWS and a distinct licensed frozen personal verifier failed. Meaningful next work requires user-authorized on-device enrollment, representative independent wake and hard-negative utterances (e.g. three enrollment recordings, at least 20–30 separate positive attempts at different distances/noise, same-speaker near-phrase negative trials plus other consenting speakers, and **hours** of consented/license-safe representative background). Zero false events in ten simulated minutes cannot certify always-on. As a rough Poisson zero-event illustration, even 30 representative zero-event hours only bounds a false-event rate to about 0.1/hour at 95% confidence; real-world correlation may invalidate that simplification. Any speech recording must stay local, be purpose-limited, explicitly approved, revocable, and never be required to use manual app controls.

Alternatively the user can explicitly choose a more distinctive or longer phrase, or a different verification interaction. We cannot silently change "Hey Phonei" or its accepted pronunciation variants. Acoustically identical phrases, recordings and playback can still trigger; separate confirmation is necessary for sensitive actions. There is no evidence supporting a production 99% wake accuracy, biometric identity/liveness, speaker-intent inference, or always-on deployment under this experiment.
