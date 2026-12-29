# Hey Phonei custom keyword spotting training

**Status: research only; do not package or enable any of the three models.** All three actual trained artifacts failed held-out synthetic and streaming quality gates. Portable Java runtime is separate and must reject any model that has `synthetic_gate_passed:false`. No real-person recording, custom voice clone, copyrighted music, hosted model API, paid credit, user data or live deployment was used.

## First reproducible local baseline

`train.py` generates speech locally using the open CMU Flite voices `kal16`, `rms`, `slt`, and `awb`. The individual voice model source licenses are commercial-compatible, permissive CMU terms. See [third-party notices](THIRD_PARTY_NOTICES.md). The synthesizer and voices are not bundled in Phonei. Only the short generated parity fixture and newly trained project model are provided. No prerecorded speaker data was fetched.

The trainer includes 12 wake spelling/phonetic renderings of "Hey Phonei", "Hey Phonai", "Hey Phonau"; bare variants, near phrases ("Hey phone", "Hey pony", "Hey funny", etc.) and many everyday negatives. Synthetic DSP varies speed and pitch, gain, endpoint placement, reverb, procedural white/filtered noise, hum and impulses. Separate ambiguity probes cover acoustically indistinguishable "Hey phony"/"Hey foe knee" rather than encouraging contradictory labels. A keyword detector alone cannot distinguish speaker intent for acoustically identical phrases; never treat activation as authority for sensitive actions.

The model uses a 16 kHz mono 1.5-second PCM window; unnormalized 512-point FFT power after symmetric 25 ms Hann windows and 10 ms hop; 40 Hz-linear triangular mel filters with equally spaced HTK-mel edges from 125 to 7500 Hz; log floor 1e-10; 148 frames; pool 4 frames x 2 bands to 740 time-major inputs. Train-only mean and standard deviation (minimum 0.1), clamp [-8,8], dense 740→64→32→3 with ReLU hidden activations. Layers store symmetric int8 weights in row-major [input,output], per-layer scale and float32 bias. The three output classes are wake, unknown, silence. The model's threshold was calibrated using quantized validation scores only. Two consecutive predictions are required; Android service cooldown is separate.

### Run locally or in a regular free Colab CPU notebook

Install Python 3.12, ffmpeg with Flite filter (Debian/Ubuntu: `apt-get install ffmpeg`), NumPy 2.3.5, SciPy 1.17.0 and scikit-learn 1.8.0. Inspect installed voices with `ffmpeg -hide_banner -h filter=flite`. Do not use a paid inference API or sign up for anything. Baseline was actually trained locally; Colab sign-in/GPU was not verified. User prefers local execution now. The included optional [Colab notebook](Phonei_Wake_Training.ipynb) runs the same public repo script on ordinary CPU, without external inference or a Drive mount.

```sh
cd training/wake
OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 MKL_NUM_THREADS=1 python train.py \
  --out run-v1 --train-per-class 2000 --val-per-class 300 \
  --test-per-class 500 --epochs 25
OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 python evaluate_stream.py \
  --model run-v1/hey-phonei-v1.json --tts-cache run-v1/tts_cache \
  --out run-v1/stream-evaluation.json --seconds 600 --positive-events 150
```

Training is reproducible with fixed data/model seeds; FFmpeg/Flite versions may produce different waveforms, and numerical versions may produce different weights. Record the actual hash and evaluation from each run. No raw cached voices or large augmented data files are checked in. The model and parity fixture use JSON and base64, not executable serialization.

### Actual measured first run (CPU)

| Synthetic subset | Samples |
|---|---:|
| Distinct synthesized voice/text base waveforms | 384 |
| Training (3 voices) | 8,000: 2,000 wake, 4,000 unknown, 2,000 silence |
| Validation (same voice families, independent seed) | 1,200 |
| Held-out test (entirely unseen `awb` voice, independent seed) | 2,000: 500 wake, 1,000 unknown, 500 silence |

25 training epochs; selection used validation false accept ≤1% per negative clip, no held-out threshold fitting. Baseline result: **false reject 478 / 500 = 95.6%; false accept 10 / 1,500 = 0.67%; argmax accuracy 75.85%**. The model therefore fails the provisional synthetic clip gate (FRR ≤10%, FAR ≤1%). Clip-window false accept is not false accepts per real-world hour.

Independent synthetic continuous negative stream (600 seconds of near/ordinary speech and speech-on-speech TV-like mixes/noise at 100 ms inference stride): 5,986 predictions, 51 raw two-window false triggers (306 per simulated hour), 16 events with 30-second service cooldown (96 per simulated hour). Separate 150 simulated positive events: 21 detected (14% recall). These numbers are deliberately unfiltered, the stream does not validate human speech or device behavior, and service cooldown is not a substitute for detector quality. **This is a failed training baseline, not a user-ready wake model.**

Evidence (training research only, not app assets):
- [Model](artifacts/flite-baseline/hey-phonei-v1.json), 96,143 bytes, SHA256 `7d12e4175258b1d660ab0d12c99d0e1a701b1fe8c5e7b8f8cfbc4b8a2c8a2b9e`.
- [Evaluation](artifacts/flite-baseline/evaluation.json), actual per-class confusion, calibration, counts, false-accept phrases, ambiguity probe and software versions.
- [Stream evaluation](artifacts/flite-baseline/stream-evaluation.json), actual raw and cooldown event counts.
- [Golden fixture](artifacts/flite-baseline/golden.json), synthetic PCM16LE, 740 pooled float32LE features, quantized logits and softmax output for Java parity.

Future work: improve temporal shift invariance using a compact temporal CNN and more diverse, separately licensed neural preset synthetic voices, keep independent voice/phrase seeds, include speech-on-speech and adversarial phrase neighbors, calibrate without changing held-out thresholds, and report per-engine/voice outcomes. A synthetic pass would still not mean 99% real-world accuracy. Required future gates include representative opt-in real-device recordings, background hours and multiple languages/accents, battery and latency verification, mic/VIS permission policy, consent, and playback/TV-like false-activation testing. Default-off always until explicitly enabled and device validation.

## Second actual run: mixed synthetic neural voices + temporal CNN

The next run used local CPU Kokoro v1.0 ONNX preset speech synthesis in addition to the four Flite source voices. Stock neural synthesis is more natural-sounding than the first statistical/diphone baseline, but no subjective naturalness, human or production accuracy claim is made. Exactly 108 distinct Kokoro voice/phrase waveforms were generated and SHA256-indexed in the [neural synthesis manifest](artifacts/mixed-temporal/neural-synthesis-manifest.json). The training corpus for this run used three Flite plus three Kokoro preset voices, separate BF Emma neural validation and untouched neural AF Sarah and HM Psi test voices. The Flite AWB voice is an additional diagnostic carried from the first failed benchmark, not a pristine new engine. No custom voice clone, hosted inference, credentials, user data or raw third-party speech corpus was used. Voice IDs are documented preset styles, not permission to imitate a real person. See [license and telemetry provenance](THIRD_PARTY_NOTICES.md).

The v2 temporal model uses the **same portable frontend** as v1, per-mel-band train-only normalization broadcast across time, three stride-1 Conv1D blocks over 37 pooled frames with dilation 1/2/4, kernel5, symmetric padding 2/4/8 and 20→24→32→48 channels. Mean/max concatenate 96 features, then a final dense 3-class layer. The export is symmetric int8 [kernel,input,output] weights, per-layer scale, float bias; no ONNX/PyTorch runtime or TTS shipped in Android. Training mixes separately synthesized speech as TV-like interference and oversamples bare/near negatives. Model is train/validation calibrated, not retuned to held-out results.

### Reproduce only locally with telemetry disabled

Install the pinned dependencies into a disposable local environment, not the app. Use official released model artifacts and verify exact sizes/SHA before the local run. The official ONNX runtime telemetry default was discovered during an optional extra speech probe, and that probe was stopped before use. The original 108 synthetic waveforms were generated with a local CPU inference library before the telemetry issue was identified; we cannot assert that run generated no technical telemetry. No user data, real recordings, or provider inference were used. Future neural synthesis requires the documented **`ORT_DISABLE_TELEMETRY=1` set before ONNX Runtime initializes**, as well as no outbound network access. The code explicitly sets it before import and invokes the opt-out API. Independent network syscall tracing was denied by the environment (ptrace), so no optional novel neural probe was retried or used. The training and evaluation commands read existing local waveform caches and do not execute ONNX.

Official [Kokoro ONNX v1.0 release](https://github.com/thewh1teagle/kokoro-onnx/releases/tag/model-files-v1.0) assets (download locally, no hosted inference):
- `kokoro-v1.0.int8.onnx` 92,361,271 bytes, SHA256 `6e742170d309016e5891a994e1ce1559c702a2ccd0075e67ef7157974f6406cb`
- `voices-v1.0.bin` 28,214,398 bytes, SHA256 `bca610b8308e8d99f32e6fe4197e7ec01679264efed0cac9140fe9c29f1fbf7d`
- Publisher release metadata did not expose an asset digest; the above are SHA256 of actual official downloaded bytes checked against published byte sizes. Source model card separately publishes the original unconverted model hash. The ONNX conversion and repacked style arrays have their own checkable hashes.

```sh
cd training/wake
# In an isolated environment that permits local-only speech synthesis:
# pip install -r requirements-kokoro.txt
ORT_DISABLE_TELEMETRY=1 ONNX_PROVIDER=CPUExecutionProvider \
  python synthesize_neural.py --model /local/kokoro-v1.0.int8.onnx \
  --voices /local/voices-v1.0.bin --out neural-cache --workers 2 --threads 2
# Training needs official PyTorch CPU 2.8.0+cpu, NumPy/SciPy/sklearn above:
# pip install --index-url https://download.pytorch.org/whl/cpu torch==2.8.0+cpu
OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=4 python train_temporal.py \
  --flite-cache run-v1/tts_cache --neural-cache neural-cache --out run-v2 \
  --train-per-class 1800 --val-per-class 300 --test-per-class 450 --epochs 30 --threads 4
OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=3 python evaluate_temporal_stream.py \
  --model run-v2/hey-phonei-v2.json --flite-cache run-v1/tts_cache \
  --neural-cache neural-cache --out run-v2/stream-evaluation.json --seconds 600 --positive-events 180
```

### Actual frozen v2 measurements

- 7,200 trained clips, 1,200 entirely distinct neural validation voice clips, and 1,800 test clips (450 wake, 900 unknown, 450 noise/silence), from 384 statistical and 108 neural cached base waveforms. Neural test voices were entirely excluded from training and calibration.
- Quantized model selected epoch 11 using validation-only threshold **0.719292581**. BF Emma validation FRR 9.67% and FAR 0.89%, not a test result.
- Held-out mixed voice clips: **FRR 38.0% (171/450), FAR 4.15% (56/1,350), argmax accuracy 87.0%**; gate failed.
- Neural held-out speech only: 64/300 rejected (21.33% FRR), 49/600 false accepts (8.17% FAR). AWB statistical voice: 107/150 rejected (71.33% FRR), 7/300 false accepts (2.33% FAR); silence 0/450 false accepts.
- Leading false accepts: "Hey phone call" (17), "Hey pony" (12), "Please open settings" (7), "Hey phone" (5). "Hey phony" ambiguous exact/homophonic probe separately reported and **not** silently labeled an intention negative.
- Independent continuous synthetic 600 seconds: 5,986 windows, **115 raw false detect events = 690/simulated hour**; 15 after 30-second cooldown = 90/simulated hour. Separately 121/180 positive simulated events detected (67.22% event recall); by voice AF Sarah 55/60, HM Psi 42/60, AWB 24/60. Cooldown does not fix bad detector performance. This is not a 99%-accurate model or an always-on release candidate.

Evidence:
- [V2 model](artifacts/mixed-temporal/hey-phonei-v2.json), 49,576 bytes, SHA256 `53393064617fc85e3db30c3f6bd4e8e42a6b769239952d328698173b20bd410a`.
- [Full measured evaluation](artifacts/mixed-temporal/evaluation.json), [stream measurements](artifacts/mixed-temporal/stream-evaluation.json), [Java parity fixture](artifacts/mixed-temporal/golden.json), [neural synthesis provenance](artifacts/mixed-temporal/neural-synthesis-manifest.json).
- Model `synthetic_gate_passed:false`, `default_enabled:false`. Never package/activate this artifact as an available always-on detector. Keep both consumed held-out benchmarks separate from subsequent train/validation tuning; a further candidate needs completely fresh test voices and phrases before any new acceptance claim.

## Third and final bounded synthetic round: fresh Piper speaker split

To address the failure on unseen voices rather than tune the consumed v2 test, a separate verified local neural [Piper LibriTTS-high model](https://huggingface.co/rhasspy/piper-voices/blob/v1.0.0/en/en_US/libritts/high/MODEL_CARD) was selected. It was trained from scratch on CC BY 4.0 LibriTTS, unlike research-only Lessac-derived candidates (excluded). The official Piper v1.2.0 Linux runtime bundles ONNX Runtime 1.14.1; its [version-matched privacy document](https://github.com/microsoft/onnxruntime/blob/v1.14.1/docs/Privacy.md) states telemetry was implemented only for Windows builds. Local ELF dependency inspection confirmed version and no newer 1DS/network telemetry provider; opt-out variable also set. A local smoke generated two PCM WAVs. No retry of the blocked optional Kokoro neural probe, no hosted inference, no user data, no paid compute and no app deployment. See [third-party license, source and hash provenance](THIRD_PARTY_NOTICES.md).

The model offers 904 stock preset speaker IDs; the experiment presealed a deterministic seed171017 split of 16 Piper training IDs, 4 validation IDs and 6 completely fresh test IDs before synthesizing examples. The bounded reduced prompt plan produced **294 verified selected local neural waveform files**, with three canonical wake pronunciations per preset, "Hey phone"/"Hey pony"/"Hey phone call" for every training/validation speaker, rotated bare and near neighbors, and additional unseen phrase probes reserved for test speakers. Local generation duration 653.78 seconds for the reduced resumed run. Earlier extra unused waveform files are not training evidence. The actual [split](artifacts/piper-refinement/split.json), [sealed train/validation-only manifest](artifacts/piper-refinement/train-validation-manifest.json) and [final synthesis manifest](artifacts/piper-refinement/piper-synthesis-manifest.json) are included with per-waveform hashes; large WAVs and voice model checkpoint remain excluded.

Combined with only the prior training/validation voice groups, v3 used 22 training voices and 5 distinct validation voices; **all consumed v2 test voices AWB, AF Sarah and HM Psi were excluded and their waveform cache entries were not opened** by the new trainer. The fresh evaluation uses the 6 presealed Piper test presets only; train/validation WAVs were sealed first and the final test manifest opened only after selected epoch and threshold froze. The initial startup caught and corrected an isolated cached-key bug before any training. No split or threshold was changed in response to any fresh test result.

V3 retains the same small dilated temporal CNN portable runtime schema. Improvements: more distinct neural presets, train-only intelligible clean anchors + time/level/spectrum/noise perturbation; rotating hard-negative families and TV-like synthetic speech mixtures; auxiliary six-family training head discarded completely from portable inference. Threshold calibration on distinct validation speakers required **zero raw two-window false detection events during a 300-second synthetic validation stream** and clip FAR≤0.5%, while minimizing false reject. No runtime cooldown used in calibration. New fresh gate predeclared FRR≤10%, FAR≤0.1%, zero raw false events per 600 seconds, positive event recall≥90%, and even a pass would not authorize production/default-on. 99%-target status separately evaluates ≥99% positive event recall, ≤1% clip FRR/FAR and zero raw synthetic-stream events.

### Local reproducibility (no additional TTS inference after cache preparation)

Acquire exact official assets, verify them against the hashes in [notices](THIRD_PARTY_NOTICES.md), and keep the binary sandboxed to local synthesis. Do not install the archived Piper runtime into the user app. The following commands assume the generated baseline/Kokoro caches from the above reproducibility steps; past v2 test waveforms are not read in v3. The optional seal script lets two-thread training start once independent train/validation files are complete while the test synthesis is still finishing. A full-cache run without this flag uses the same split and does not select on the held-out test.

```sh
cd training/wake
ORT_DISABLE_TELEMETRY=1 OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=2 \
  python synthesize_piper.py --model /local/libritts.onnx \
  --config /local/libritts.onnx.json --runtime /local/piper --out piper-cache
# Optional independent train/val-only seal (reads no test waveforms):
python seal_piper_train_validation.py --cache piper-cache --timeout 1200
OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=2 MKL_NUM_THREADS=2 \
  python train_piper_refinement.py --flite-cache run-v1/tts_cache \
  --neural-cache neural-cache --piper-cache piper-cache --out run-v3 \
  --epochs 25 --threads 2 --train-validation-manifest
```

### Final measured result

| Split | Actual count and metrics |
|---|---|
| Training | 9,600 augmented clips: 2,400 wake, 6,000 unknown, 1,200 silence; 22 preset voices |
| Validation | 1,600 clips; 5 distinct voices; selected epoch14, threshold 0.679705024; FRR 17% (68/400), FAR 0.33% (4/1,200), **0** raw false events over 300 simulated seconds |
| Fresh test | 2,400 clips: 600 wake, 1,500 speech negatives, 300 silence; 6 previously unused Piper presets |
| Fresh clip result | **FRR 27.17% (163/600), FAR 11.06% (199/1,800)**; 84.0% argmax accuracy (not keyword recall or production accuracy) |
| Fresh streaming negatives | 600 simulated seconds, 5,986 windows, **96 raw false detects = 576/simulated hour**; 15 after 30-second cooldown = 90/simulated hour |
| Fresh positive events | 126/180 detected = **70% recall**, independently reset synthetic events |
| Outcome | **FAILED always-on safety gate; 99% target not met.** `synthetic_gate_passed:false`, `default_enabled:false`. |

The biggest false accepts were the independently reserved acoustically similar novel phrases **"Hey phone on" (106)** and **"Hey phone please" (58)**; this exposes significant near-phrase generalization failure despite zero false triggers on calibration stream. "Hey phony" exact/homophonic probes were measured separately; 56/240 synthetic probe samples triggered. Social intention and quoted/television playback of an acoustically identical wake phrase are not solvable by a text label or an always-on KWS alone. The previous v1/v2 results remain available and neither model was retroactively recalibrated against its test corpus.

- [V3 model](artifacts/piper-refinement/hey-phonei-v3.json), **49,583 bytes**, SHA256 `66bbc82dc799b54bcdddcb5b4dde6709627bb3a574c2b710a8ad651286c69bac`; schema `phonei-kws-temporal-v2` (same decoder/runtime format, new research weights).
- [Measured evaluation](artifacts/piper-refinement/evaluation.json), [raw/30s-cooldown stream measurements](artifacts/piper-refinement/stream-evaluation.json), [synthetic Java parity fixture](artifacts/piper-refinement/golden.json).
- Actual PyTorch training/evaluation duration 282.22 s; CPU only, no GPU or Colab runtime used.

**Stop condition:** The third bounded synthetic attempt improved event recall from 14% (v1) to 67.2% (v2) to 70% (v3), but independent false-trigger rates remain far too high; test sets must not be mined for another threshold or random seed. A better next research direction is substantially different, appropriately licensed and representative acoustic training and more independently collected validation (with user's explicit opt-in/consent for any human/device speech), or a user-chosen longer phrase/personalized confirmation strategy. No automatic personalization or longer phrase is introduced. Keep the custom classifier unshipped/disabled until genuinely independent evidence and physical microphone/device safety tests pass. The existing app's safe wake/manual workflow remains separate from this failed research engine.

## Independent frozen personal-verifier feasibility (research gate also failed)

Following the three bounded scratch models, a genuinely different frozen DistilHuBERT query-by-example approach was evaluated with 133 new synthetic waveforms, three calibration preset identities and four fresh test preset identities; no new classifier fitting and no prior Piper classifier speaker ID reuse. The selected full (~94MB FP32) encoder + VAD + content/speaker-statistics verifier had **75% fresh clip FRR (20/80 recognized), 0/216 isolated false accepts, 4 raw false detections/600 simulated seconds (24/h), 30% fresh positive event recall**, and 48/48 simulated enrollment replay samples accepted. It failed independent safety/recall and mobile footprint gates. No checkpoint, synthetic waveform or app activation added. See [full verifier study, exact sources, license, proof and measurements](verifier/README.md). Both scratch and frozen paths require materially different authorized validation, not threshold weakening or another random-seed retry.
