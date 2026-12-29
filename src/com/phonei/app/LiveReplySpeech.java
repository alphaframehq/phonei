package com.phonei.app;

import java.util.Locale;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Streams safe sentence-ready pieces of the exact visible reply to local TTS.
 * A wake or recognizer preview never enters this class. No audio recapture. */
final class LiveReplySpeech<G> {
    interface Playback<G> {
        TtsPlaybackCoordinator.Start start(G ticket,long generation,TtsPlaybackCoordinator.Source source,boolean consent,Locale locale);
        TtsPlaybackCoordinator.Offer offer(G ticket,long ordinal,String text);
        boolean finishInput(G ticket);
        boolean stop(G ticket,TtsPlaybackCoordinator.Reason reason);
    }

    private final Playback<G> player;
    private G active;
    private BooleanSupplier allowed;
    private StreamingTextSegmenter segmenter;
    private String observed="";
    private long ordinal;
    private boolean sealed;

    LiveReplySpeech(Playback<G> player){this.player=Objects.requireNonNull(player);}

    boolean begin(G ticket,long generation,Locale locale,BooleanSupplier consentAndMicIdle){
        if(ticket==null||active==ticket||generation<1||locale==null||consentAndMicIdle==null)return false;
        interrupt();
        if(!consentAndMicIdle.getAsBoolean())return false;
        if(player.start(ticket,generation,TtsPlaybackCoordinator.Source.REVIEWED_ASSISTANT_TEXT,true,locale)
            !=TtsPlaybackCoordinator.Start.STARTED)return false;
        active=ticket;allowed=consentAndMicIdle;segmenter=new StreamingTextSegmenter();
        observed="";ordinal=0;sealed=false;return true;
    }

    boolean preview(G ticket,String visible){
        if(ticket==null||ticket!=active||sealed)return false;
        if(!allowed.getAsBoolean()){stop(ticket,TtsPlaybackCoordinator.Reason.INTERRUPTED);return false;}
        if(visible==null||visible.length()>StreamingTextSegmenter.DEFAULT_TOTAL_CHARS||!visible.startsWith(observed)){
            stop(ticket,TtsPlaybackCoordinator.Reason.SOURCE_ERROR);return false;
        }
        String incoming=visible.substring(observed.length());
        observed=visible;
        if(incoming.isEmpty())return true;
        for(String sentence:segmenter.push(incoming))if(!offer(ticket,sentence))return false;
        if(segmenter.state()!=StreamingTextSegmenter.State.OPEN){
            stop(ticket,TtsPlaybackCoordinator.Reason.SOURCE_ERROR);return false;
        }
        return true;
    }

    /** Only a genuine, verified successful terminal may finish the speech input. */
    boolean complete(G ticket,String visible){
        if(!preview(ticket,visible))return false;
        for(String tail:segmenter.finish())if(!offer(ticket,tail))return false;
        if(segmenter.state()!=StreamingTextSegmenter.State.COMPLETE||!player.finishInput(ticket)){
            stop(ticket,TtsPlaybackCoordinator.Reason.SOURCE_ERROR);return false;
        }
        observed="";segmenter=null;sealed=true;return true;
    }

    void cancelled(G ticket){stop(ticket,TtsPlaybackCoordinator.Reason.SOURCE_CANCELLED);}
    void failed(G ticket){stop(ticket,TtsPlaybackCoordinator.Reason.SOURCE_ERROR);}
    void interrupt(){if(active!=null)stop(active,TtsPlaybackCoordinator.Reason.INTERRUPTED);}
    private boolean offer(G ticket,String segment){
        if(!allowed.getAsBoolean()){stop(ticket,TtsPlaybackCoordinator.Reason.INTERRUPTED);return false;}
        TtsPlaybackCoordinator.Offer result=player.offer(ticket,ordinal++,segment);
        if(result==TtsPlaybackCoordinator.Offer.ACCEPTED||result==TtsPlaybackCoordinator.Offer.SKIPPED_WHITESPACE)
            return true;
        // A slow speech lane may shut down; the text lane must never wait for it.
        stop(ticket,TtsPlaybackCoordinator.Reason.SOURCE_ERROR);return false;
    }
    private void stop(G ticket,TtsPlaybackCoordinator.Reason reason){
        if(ticket==null||ticket!=active)return;
        active=null;allowed=null;observed="";
        if(segmenter!=null){segmenter.cancel();segmenter=null;}
        sealed=true;
        player.stop(ticket,reason);
    }
}

