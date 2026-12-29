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

## Temporal v2 and actual v1 evidence

The agreed v2 uses the same pooled 37×20 features; per-mel train-only normalization can be broadcast across time. Three fixed stride1, kernel5 convolutions with SAME zero padding and dilation **1, 2, 4** (padding 2, 4, 8) retain all 37 frames, channels 20→24→32→48, ReLU. Int8 kernel/input/output row-major, finite layer bias/scale. Concatenate global mean[48] and max[48] → dense96×3, softmax. The loader rejects any different kernel/stride/padding/dilation/layer/pooling contract. `TemporalKeywordTest` checks temporal shift, dilation, mean/max, quantization and threshold gate. No trained v2 claim until actual artifact independently passes.

Reproducible cross-language check for actual reader-provided model and golden JSON (research-only if its gate failed):
```sh
python3 tests/wake/verify_trained_parity.py path/to/model.json path/to/golden.json
```

Actual v1 [synthetic Flite training evidence](https://github.com/alphaframehq/phonei/tree/ed2cc2e0579d77855e0e046bb178336578620897/training/wake/artifacts/flite-baseline), 96,143-byte MLP artifact SHA256 `7d12e4175258b1d660ab0d12c99d0e1a701b1fe8c5e7b8f8cfbc4b8a2c8a2b9e`, threshold .913147211: Java/Python golden pooled maxAbs 8.5831e-6, logits 2.8610e-6, probabilities 3.2596e-9. **Quality failed**, held-out 500 wake + 1500 negative clips FRR 95.6%, FAR 0.67%. Not packaged or active. Numeric parity is not classifier accuracy; v1 research only. Reader v2 neural synthetic training remains separate, no lowering gate, no activation merely because parity passes.

Commercial pretrained feasibility audit: [ESPHome official model repo pinned 40ff33f](https://github.com/esphome/micro-wake-word-models/tree/40ff33f57f8fc6ad71a75ef085abbf742495b225) explicitly Apache 2.0 covers trained weights/manifests, [LICENSE](https://github.com/esphome/micro-wake-word-models/blob/40ff33f57f8fc6ad71a75ef085abbf742495b225/LICENSE) SHA256 c71d239df91726fc519c6eb72d318ec65820627232b2f796219e87dcf35d0ab4 and [NOTICE](https://github.com/esphome/micro-wake-word-models/blob/40ff33f57f8fc6ad71a75ef085abbf742495b225/NOTICE) bf6c416d88749af557faecbaf874861c6a808c5d45f4c28a2e25f9f613ce91ad verified. Distinct phrase "Okay Computer" experimental v2 manifest hash d80f47445bc2935c6e1869022b09ac68b6afce0a111bc1abd23fe589d9a5e280; model 62112 bytes SHA256 eb8db0875910d43c908c19b7c76c83198f9c2e9baa7ac05eceea32b98b3595b8; upstream says minimally trained/tested, unsupported. "Hey Mycroft" v2 57248 bytes hash c2a9b6ed51182db72e014781d5a4ece1929dc232a40b5b4be384f0295f0e1571, different trademark-specific phrase. They require streaming TFLite microfrontend/runtime and state, not Phonei's portable logmel/MLP/CNN. No external model was bundled or represented as Hey Phonei; native runtime/frontend/parity and license+NOTICE packaging would be separate optional later work. The openWakeWord pretrained NC weights are not a commercial-default alternative.
