package com.phonei.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class LiveReplySpeechTest {
    static int checks;
    static void check(boolean v,String label){checks++;if(!v)throw new AssertionError(label);}
    static final class Audio implements LiveReplySpeech.Playback<Object>{
        Object current;
        final List<String> spoken=new ArrayList<>();
        final List<Long> ordinals=new ArrayList<>();
        boolean consent,overload;
        int starts,finishes,stops;
        TtsPlaybackCoordinator.Reason reason;
        public TtsPlaybackCoordinator.Start start(Object t,long g,TtsPlaybackCoordinator.Source s,boolean consent,Locale loc){
            starts++;this.consent=consent;current=t;return TtsPlaybackCoordinator.Start.STARTED;
        }
        public TtsPlaybackCoordinator.Offer offer(Object t,long seq,String s){
            if(t!=current)return TtsPlaybackCoordinator.Offer.STALE;
            if(overload)return TtsPlaybackCoordinator.Offer.OVERLOADED;
            spoken.add(s);ordinals.add(seq);return TtsPlaybackCoordinator.Offer.ACCEPTED;
        }
        public boolean finishInput(Object t){if(t!=current)return false;finishes++;return true;}
        public boolean stop(Object t,TtsPlaybackCoordinator.Reason why){
            if(t!=current)return false;reason=why;current=null;stops++;return true;
        }
    }
    public static void main(String[] ignored){
        Object first=new Object(),next=new Object(),third=new Object();
        Audio audio=new Audio();
        LiveReplySpeech<Object> lane=new LiveReplySpeech<>(audio);
        check(!lane.begin(first,1,Locale.ENGLISH,()->false)&&audio.starts==0,"explicit playback opt-in/mic guard");
        boolean[] allowed={true};
        check(lane.begin(first,1,Locale.ENGLISH,()->allowed[0])&&audio.consent,"reviewed local TTS admitted");
        check(lane.preview(first,"First sen")&&audio.spoken.isEmpty(),"incomplete sentence not spoken");
        check(lane.preview(first,"First sentence. N")&&audio.spoken.size()==1,"sentence spoken before final");
        check(lane.preview(first,"First sentence. N")&&audio.spoken.size()==1,"repaint no repeated audio");
        check(lane.preview(first,"First sentence. Next")&&audio.spoken.size()==1,"next still incomplete");
        check(lane.complete(first,"First sentence. Next!"),"only verified terminal seals input");
        check(String.join("",audio.spoken).equals("First sentence. Next!")&&audio.ordinals.equals(List.of(0L,1L)),"same caption text spoken ordered");
        check(audio.finishes==1&&!lane.complete(first,"First sentence. Next!"),"no duplicate completion");
        lane.interrupt();
        check(audio.stops==1&&audio.reason==TtsPlaybackCoordinator.Reason.INTERRUPTED,"barge-in interrupts existing speaker");
        check(lane.begin(next,2,Locale.ENGLISH,()->allowed[0]),"fresh playback");
        lane.cancelled(first); check(audio.stops==1,"old cancelled callback does not stop new stream");
        allowed[0]=false;
        check(!lane.preview(next,"Echo should not feed speech. N")&&audio.stops==2,"capture/lock blocks fresh outgoing speech");
        allowed[0]=true;
        check(lane.begin(third,3,Locale.ENGLISH,()->true),"new generation after capture stops");
        audio.overload=true;
        check(!lane.preview(third,"A complete sentence. B")&&audio.stops==3,"slow TTS fails independently");
        check(audio.finishes==1,"overload never recognized as successful TTS");
        Object last=new Object();audio.overload=false;
        check(lane.begin(last,4,Locale.ENGLISH,()->true),"new attempt supported");
        check(lane.preview(last,"A provisional text")&&!lane.preview(last,"Rewritten caption"),"stale prefix fails closed");
        check(audio.stops==4&&audio.reason==TtsPlaybackCoordinator.Reason.SOURCE_ERROR,"raw rewrites never spoken");
        System.out.println("LiveReplySpeech: "+checks+" checks passed");
    }
}

