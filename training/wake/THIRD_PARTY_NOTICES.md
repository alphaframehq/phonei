# Synthetic wake-training provenance and licenses

The first run used stock CMU Flite synthesized speech, not a person-specific voice clone, not original human recordings, and not an externally hosted TTS service. The installed engine is [CMU Flite](https://github.com/festvox/flite) with [collection license](https://github.com/festvox/flite/blob/master/COPYING) permitting commercial use subject to notice/disclaimer/no-endorsement conditions. Each source model was reviewed individually: [kal16](https://github.com/festvox/flite/blob/master/lang/cmu_us_kal16/cmu_us_kal16.c), [rms](https://github.com/festvox/flite/blob/master/lang/cmu_us_rms/cmu_us_rms.c), [slt](https://github.com/festvox/flite/blob/master/lang/cmu_us_slt/cmu_us_slt.c), [awb](https://github.com/festvox/flite/blob/master/lang/cmu_us_awb/cmu_us_awb.c). Their notices state permissive use/distribution including sale; the three statistical voices identify CMU 1999–2007 and kal16 CMU 1999–2000. The CMU Arctic synthesis corpus research report, Appendix A, describes BSD-style terms and speaker releases for commercial and noncommercial use. No raw corpus recordings or voice model binaries are redistributed here. No separate output restriction was identified in the reviewed Flite voice/kernel licenses. The generated waveforms were modified by synthetic DSP and used for classification; no speech voice is deployed in Phonei. This is license provenance, not a warranty or legal review of downstream use.

The newly trained Phonei KWS weights are project-generated data, not third-party pretrained keyword weights; this notice does not change the owning project's licensing or grant third-party rights. No endorsement by CMU is implied. Runtime inference does not link to FFmpeg or Flite. The standard third-party notice below preserves the installed Flite license (including copyright and disclaimer). Original source voice-specific copyright dates are given above.

```
All other files are under following license:
===========================================

Authors:	Language Technologies Institute
			Alan W Black <awb@cs.cmu.edu>
			David Huggins-Daines <dhd@cepstral.com>
			and others (see ACKNOWLEDGEMENTS for details)

Copyright: Copyright (c) 1999-2001 by:
			Language Technologies Institute
			Carnegie Mellon University
			All Rights Reserved.

License:
	Permission is hereby granted, free of charge, to use and distribute
 this software and its documentation without restriction, including
 without limitation the rights to use, copy, modify, merge, publish,
 distribute, sublicense, and/or sell copies of this work, and to
 permit persons to whom this work is furnished to do so, subject to
 the following conditions:
  1. The code must retain the above copyright notice, this list of
     conditions and the following disclaimer.
  2. Any modifications must be clearly marked as such.
  3. Original authors' names are not deleted.
  4. The authors' names are not used to endorse or promote products
     derived from this software without specific prior written
     permission.

 CARNEGIE MELLON UNIVERSITY AND THE CONTRIBUTORS TO THIS WORK
 DISCLAIM ALL WARRANTIES WITH REGARD TO THIS SOFTWARE, INCLUDING
 ALL IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS, IN NO EVENT
 SHALL CARNEGIE MELLON UNIVERSITY NOR THE CONTRIBUTORS BE LIABLE
 FOR ANY SPECIAL, INDIRECT OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
 WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN
 AN ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION,
 ARISING OUT OF OR IN CONNECTION WITH THE USE OR PERFORMANCE OF
 THIS SOFTWARE.
```

## Kokoro v1.0 local neural synthesis used in v2

The publisher's [Kokoro-82M model card](https://huggingface.co/hexgrad/Kokoro-82M) identifies the v1.0 model as Apache-2.0 weights intended for commercial and personal deployments; it describes its training sources as permissive/public-domain/synthetic data and reports no custom voice clones in its synthetic training sources. [VOICES.md](https://huggingface.co/hexgrad/Kokoro-82M/blob/main/VOICES.md) identifies American English, British English, and Hindi preset style IDs, and publishes individual original voice hash prefixes. Used stock presets only: af_heart (0ab5709b), am_michael (9a443b79), bf_emma (d0a423de), hm_omega (b55f02a8), af_sarah (49bd364e), hm_psi (2f0f055c). Their repacked ONNX style array SHA256s are in our actual synthesis manifest. No person-specific recording, reference audio, voice cloning or claim of speaker identity was supplied. English phrases were rendered with explicit IPA for wake/bare forms; the Hindi identifiers are style presets, not validation of all Indian/Hindi accents.

The [Kokoro-ONNX project](https://pypi.org/project/kokoro-onnx/0.4.9/) identifies wrapper MIT, Kokoro model and voices Apache 2.0, and phonemizer/eSpeak-ng dependencies GPL3. The [official release v1.0](https://github.com/thewh1teagle/kokoro-onnx/releases/tag/model-files-v1.0) provided quantized conversion and repacked 54-voice style file. Source weights/voice licenses do not state a separate output restriction in reviewed model and project cards; the model publisher explicitly welcomes commercial use. We do not give a broader warranty for output rights. No original TTS weights, speech corpus, wrapper, ORT, or GPL dependencies are redistributed or linked into the Phonei Android inference runtime. Only classifier weights, one short synthetic parity example and nonpersonal synthesis manifest are provided.

Preserve source model's CC BY notices: model card attributes Koniwa project CC BY 3.0 and University of Edinburgh SIWIS CC BY 4.0; specific attributions and links are retained in [publisher model card](https://huggingface.co/hexgrad/Kokoro-82M#creative-commons-attribution). The project uses these model weights only for synthetic speech classifier training; no source audio files fetched. No endorsement is implied. Source model license: [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).

The [ONNX Runtime privacy documentation](https://github.com/microsoft/onnxruntime/blob/main/docs/Privacy.md#disabling-telemetry) reports official-build technical telemetry defaults and pre-initialization opt-out `ORT_DISABLE_TELEMETRY=1`. During an optional extra local probe, a safety reviewer flagged an incidental outbound Microsoft technical telemetry connection; that optional probe was stopped. The existing synthetic waveform cache came from a prior local library execution, so no claim of zero telemetry is made. No user data/recordings/credentials or cloud provider inference were submitted. New synthesis requires the official environment opt-out before runtime initialization and the disable API; independent socket trace verification was blocked by environment ptrace permissions, so optional new neural probes were not used. The frozen training and evaluator execute locally with NumPy/PyTorch and cached synthetic waveforms, not ONNX runtime.

Artifact SHA256s and exact source URLs are documented in [README](README.md). Phonei controls the project-generated classifier; upstream license attribution applies to the source material/tooling provenance only. Commercial permission for one TTS model does not automatically validate another voice; check each model's upstream dataset license before generation.
