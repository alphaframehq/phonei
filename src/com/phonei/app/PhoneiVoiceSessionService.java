package com.phonei.app;

import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;

/** Only Android system can bind; all UI/capture is scoped to the OS-managed session. */
public final class PhoneiVoiceSessionService extends VoiceInteractionSessionService {
    @Override public VoiceInteractionSession onNewSession(Bundle args){return new PhoneiVoiceSession(this);}
}
