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
