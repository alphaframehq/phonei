# Hey Phonei custom keyword spotting training

**Status: research only; do not package or enable the baseline model.** The first actual trained artifact failed its held-out synthetic gate. Portable Java runtime is separate and must reject any model that has `synthetic_gate_passed:false`. No real-person recording, custom voice clone, copyrighted music, hosted model API, paid credit, user data or live deployment was used.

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
