# Portable synthetic keyword model runtime v1

This independent runtime implements the exact training contract `phonei-kws-mlp-v1`: mono PCM16 16kHz, 24000 samples, scale /32768, symmetric Hann400, 160 sample hop, FFT512 unnormalized squared magnitude, 40 HTK-mel filters with 42 equally spaced mel edges125–7500Hz converted to Hz, triangular Hz interpolation, log floor1e-10. 148 log-mel frames (last offset23520, trailing80 not used), average pool each 4-frame×2-band block to 740 row-major features. Runtime streaming uses only 400-sample rolling PCM + 148×40 feature ring, reuses FFT workspace, 100ms update, zeros transient buffers when closed. MLP 740→64→32→3, symmetric int8 weights in input-major order, per-layer scale and float bias, train-only feature means/std (std≥0.1), clip [-8,8], ReLU both hidden layers, stable softmax [wake,unknown,silence], calibrated threshold and 2–5 consecutive windows. No native runtime dependency or executable download.

The strict JSON loader enforces exact schema, static layer/feature shapes, bounded file size, finite parameters, non-default activation, expected SHA256 from trusted reviewed packaging, and synthetic quality gate when requested. Unknown or malformed/unsigned/unpinned data cannot be used. This commit contains no trained weights and no app wake integration. It is not a claim of trained accuracy; the training worker supplies the actual synthetic artifact, exact digest, license, held-out synthetic metrics and independent Python PCM/features/logit golden fixture. Match parity on actual artifact before enabling opt-in preview, and leave the personalized template fallback available. No model data may change the app permission or action safety path. Future signed model-only updates use separate verified manifest and rollback gate, not arbitrary model JSON/network code.

Run deterministic pure runtime checks:
```sh
tmp=$(mktemp -d)
javac -source 8 -target 8 -d "$tmp" src/com/phonei/app/{KeywordFrontend,KeywordModel}.java tests/wake/KeywordRuntimeTest.java
java -cp "$tmp" com.phonei.app.KeywordRuntimeTest
rm -rf "$tmp"
```
Tests exact silence floor, rolling/irregular-chunk parity with stateless frontend, simple independently calculated input-major logits/probabilities, clipping, threshold smoothing, rejected nonfinite values/int8 bounds. Actual trained cross-language fixture and measured noise/physical wake remain later acceptance gates.
