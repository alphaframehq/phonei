package com.phonei.app;

/** Synthetic time/callback/ticket fixtures only, never invokes a speech engine. */
public final class TtsPlaybackCoordinatorTest {
    private static int n;
    private static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);n++;}
    private static TtsPlaybackCoordinator<Object> player(){return new TtsPlaybackCoordinator<>(new TtsPlaybackCoordinator.Limits(2,24,8,4,48,5,30));}
    private static TtsPlaybackCoordinator.Start start(TtsPlaybackCoordinator<Object> p,Object ticket,long generation,long now){
        return p.start(ticket,generation,TtsPlaybackCoordinator.Source.REVIEWED_ASSISTANT_TEXT,true,now);
    }
    private static TtsPlaybackCoordinator.Utterance<Object> dispatch(TtsPlaybackCoordinator<Object> p,Object ticket,long now){
        TtsPlaybackCoordinator.Utterance<Object> item=p.poll(ticket,now);
        check(item!=null&&p.claimSpeak(item,now),"one-time engine dispatch claim");
        return item;
    }
    private static void cleared(TtsPlaybackCoordinator<Object> p){
        check(p.outstandingCount()==0&&p.outstandingBytes()==0,"no retained speech");
    }
    public static void main(String[] args){
        Object a=new Object(),b=new Object(),c=new Object();
        TtsPlaybackCoordinator<Object> p=player();
        check(p.start(a,1,TtsPlaybackCoordinator.Source.STT_DRAFT,true,0)==TtsPlaybackCoordinator.Start.DENIED,"never speaks raw STT");
        check(start(p,a,1,1)==TtsPlaybackCoordinator.Start.STALE,"denied generation cannot replay");
        check(p.start(b,2,TtsPlaybackCoordinator.Source.ACTION_REVIEW,true,1)==TtsPlaybackCoordinator.Start.DENIED,"never speaks action review");
        check(p.start(c,3,TtsPlaybackCoordinator.Source.REVIEWED_ASSISTANT_TEXT,false,2)==TtsPlaybackCoordinator.Start.DENIED,"explicit speech consent required");
        check(start(p,a,4,3)==TtsPlaybackCoordinator.Start.STARTED,"authorized generation");
        check(p.offer(b,0,"foreign")==TtsPlaybackCoordinator.Offer.STALE,"exact ticket only");
        check(p.offer(a,0,"Hello.")==TtsPlaybackCoordinator.Offer.ACCEPTED,"first ordered segment");
        check(p.offer(a,0,"replay")==TtsPlaybackCoordinator.Offer.DUPLICATE,"no duplicate utterance");
        check(p.offer(a,1,"नमस्ते")==TtsPlaybackCoordinator.Offer.ACCEPTED,"native speech segment");
        check(p.outstandingCount()==2&&p.outstandingBytes()==24,"exact UTF8 bytes incl multibyte");
        TtsPlaybackCoordinator.Utterance<Object> first=p.poll(a,4);
        check(first!=null&&first.ordinal==0&&first.text.equals("Hello.")&&p.maySpeak(first),"first utterance exact");
        check(p.onDone(first.id,4)==TtsPlaybackCoordinator.Callback.STALE,"callback before claim cannot advance");
        check(p.claimSpeak(first,4)&&!p.claimSpeak(first,4),"claim exactly once, no repeat speak");
        check(p.poll(a,4)==null,"one in-flight even when polled repeatedly");
        check(start(p,b,5,4)==TtsPlaybackCoordinator.Start.BUSY,"new generation needs explicit interruption");
        check(p.onDone("fabricated",999)==TtsPlaybackCoordinator.Callback.STALE,"stale callback cannot advance clock");
        check(p.onStart(first.id,5)==TtsPlaybackCoordinator.Callback.ACCEPTED,"engine start exact");
        check(p.onStart(first.id,6)==TtsPlaybackCoordinator.Callback.DUPLICATE,"duplicate start not reset timer");
        check(p.onDone(first.id,4)==TtsPlaybackCoordinator.Callback.INVALID_TIME,"backdated callback no advance");
        check(p.onDone(first.id,7)==TtsPlaybackCoordinator.Callback.ACCEPTED,"actual done advances");
        check(!p.maySpeak(first)&&p.onDone(first.id,8)==TtsPlaybackCoordinator.Callback.STALE,"duplicate done cannot replay");
        TtsPlaybackCoordinator.Utterance<Object> second=dispatch(p,a,8);
        check(second!=null&&second.ordinal==1&&second.text.equals("नमस्ते")&&!second.id.equals(first.id),"ordered unique second");
        check(p.finishInput(a)&&p.state()==TtsPlaybackCoordinator.State.DRAINING,"seal only accepting source generation");
        check(p.offer(a,2,"late")==TtsPlaybackCoordinator.Offer.SEALED,"late after successful terminal rejected");
        check(p.onDone(second.id,9)==TtsPlaybackCoordinator.Callback.ACCEPTED&&p.state()==TtsPlaybackCoordinator.State.COMPLETE,"exact done permits completed drain");
        cleared(p);check(p.pendingStop()==null,"normal completion no stop");
        check(start(p,b,5,10)==TtsPlaybackCoordinator.Start.STARTED,"new generation after completion");
        check(p.offer(b,0," \t\n")==TtsPlaybackCoordinator.Offer.SKIPPED_WHITESPACE,"only whitespace skipped with ordinal");
        check(p.offer(b,1,"Next")==TtsPlaybackCoordinator.Offer.ACCEPTED,"whitespace consumes ordinal");
        TtsPlaybackCoordinator.Utterance<Object> next=dispatch(p,b,11);
        check(next!=null&&next.ordinal==1&&!next.id.equals(second.id),"unique across generations");
        check(!p.stop(a,TtsPlaybackCoordinator.Reason.USER_STOP),"stale stop cannot affect new request");
        check(p.stop(b,TtsPlaybackCoordinator.Reason.USER_STOP),"user stop");
        cleared(p);check(!p.maySpeak(next),"inflight invalid immediately");
        TtsPlaybackCoordinator.StopRequest<Object> stop=p.pendingStop();
        check(stop!=null&&stop.ticket==b&&stop.utteranceId.equals(next.id)&&stop.reason==TtsPlaybackCoordinator.Reason.USER_STOP,"exact engine stop signal only metadata");
        check(start(p,c,6,12)==TtsPlaybackCoordinator.Start.STOP_PENDING,"stop barrier blocks new generation");
        check(p.onDone(next.id,12)==TtsPlaybackCoordinator.Callback.STALE,"late cancelled callback ignored");
        check(p.acknowledgeStop(stop)&&!p.acknowledgeStop(stop),"stop barrier acknowledged once");
        check(start(p,c,6,13)==TtsPlaybackCoordinator.Start.STARTED,"new generation only after stop barrier");
        check(!p.acknowledgeStop(stop),"stale stop ack rejected");
        check(p.offer(c,1,"gap")==TtsPlaybackCoordinator.Offer.GAP&&p.reason()==TtsPlaybackCoordinator.Reason.ORDER_GAP,"missing segment stops speech not skip");
        cleared(p);

        p=player();check(start(p,a,1,0)==TtsPlaybackCoordinator.Start.STARTED,"timeout start");
        p.offer(a,0,"one");p.offer(a,1,"two");first=dispatch(p,a,1);
        check(!p.tick(a,5),"startup before limit");
        check(p.tick(a,6)&&p.reason()==TtsPlaybackCoordinator.Reason.START_TIMEOUT,"no onStart times out at deadline");
        cleared(p);stop=p.pendingStop();
        check(stop!=null&&stop.utteranceId.equals(first.id)&&p.onStart(first.id,7)==TtsPlaybackCoordinator.Callback.STALE,"late startup cannot revive");
        p.acknowledgeStop(stop);check(start(p,b,2,8)==TtsPlaybackCoordinator.Start.STARTED,"after timed-out stop");
        p.offer(b,0,"long");first=dispatch(p,b,9);p.onStart(first.id,10);p.onStart(first.id,20);
        check(!p.tick(b,39)&&p.tick(b,40)&&p.reason()==TtsPlaybackCoordinator.Reason.PLAYBACK_TIMEOUT,"playback deadline anchored to first actual start");
        cleared(p);check(p.onDone(first.id,41)==TtsPlaybackCoordinator.Callback.STALE,"late timed-out done ignored");
        p.acknowledgeStop(p.pendingStop());check(start(p,c,3,42)==TtsPlaybackCoordinator.Start.STARTED,"new source");
        p.offer(c,0,"a");first=dispatch(p,c,43);
        check(p.onDone(first.id,48)==TtsPlaybackCoordinator.Callback.TIMED_OUT,"done exactly after startup deadline not advance");
        cleared(p);

        p=player();start(p,a,1,0);p.offer(a,0,"a");p.offer(a,1,"b");first=dispatch(p,a,1);
        check(p.offer(a,2,"c")==TtsPlaybackCoordinator.Offer.OVERLOADED&&p.reason()==TtsPlaybackCoordinator.Reason.OVERLOADED,"count bound includes inflight");
        cleared(p);check(p.pendingStop()!=null&&!p.maySpeak(first),"overload aborts speech and signals engine stop");
        p.acknowledgeStop(p.pendingStop());start(p,b,2,2);p.offer(b,0,"😀😀😀😀");first=dispatch(p,b,3);
        check(p.offer(b,1,"😀😀😀")==TtsPlaybackCoordinator.Offer.OVERLOADED,"byte bound actual UTF8");
        cleared(p);
        p.acknowledgeStop(p.pendingStop());start(p,c,3,4);
        for(int i=0;i<4;i++){
            check(p.offer(c,i,"one")==TtsPlaybackCoordinator.Offer.ACCEPTED,"bounded cumulative segment");
            first=dispatch(p,c,5+2*i);p.onDone(first.id,6+2*i);
        }
        check(p.offer(c,4,"extra")==TtsPlaybackCoordinator.Offer.LIMIT&&p.reason()==TtsPlaybackCoordinator.Reason.LIMIT,"cumulative count despite drained queue");
        cleared(p);
        TtsPlaybackCoordinator.Limits bytes=new TtsPlaybackCoordinator.Limits(2,24,8,10,25,5,30);
        p=new TtsPlaybackCoordinator<>(bytes);start(p,a,1,0);
        p.offer(a,0,"12345678");first=dispatch(p,a,1);p.onDone(first.id,2);
        p.offer(a,1,"😀😀😀😀");first=dispatch(p,a,3);p.onDone(first.id,4);
        check(p.offer(a,2,"xx")==TtsPlaybackCoordinator.Offer.LIMIT,"cumulative UTF8 byte cap");
        for(String bad:new String[]{null,"","\ud800","\udc00","x\ud800y"}){
            p=player();start(p,a,1,0);
            check(p.offer(a,0,bad)==TtsPlaybackCoordinator.Offer.INVALID&&p.reason()==TtsPlaybackCoordinator.Reason.INVALID_SEGMENT,"malformed segment fails closed");cleared(p);
        }
        p=player();start(p,a,1,0);check(p.offer(a,0,"123456789")==TtsPlaybackCoordinator.Offer.LIMIT,"utterance cap");
        p=player();start(p,a,1,0);p.offer(a,0,"a");p.offer(a,1,"b");first=dispatch(p,a,1);
        check(p.onError(first.id,2)==TtsPlaybackCoordinator.Callback.ACCEPTED&&p.reason()==TtsPlaybackCoordinator.Reason.ENGINE_ERROR,"engine error clears without retry");
        cleared(p);check(p.pendingStop()!=null,"error stop barrier");
        p.acknowledgeStop(p.pendingStop());start(p,b,2,3);p.offer(b,0,"pending");
        check(p.stop(b,TtsPlaybackCoordinator.Reason.SOURCE_ERROR)&&p.pendingStop()==null,"source failure drops pending before engine starts");
        cleared(p);
        start(p,c,3,4);p.offer(c,0,"x");first=dispatch(p,c,5);p.close();
        check(p.state()==TtsPlaybackCoordinator.State.CLOSED&&p.pendingStop()!=null&&!p.maySpeak(first),"close invalidates playback and requests engine stop");
        check(start(p,a,4,6)==TtsPlaybackCoordinator.Start.CLOSED&&p.onDone(first.id,6)==TtsPlaybackCoordinator.Callback.STALE,"closed cannot revive");cleared(p);
        check(p.acknowledgeStop(p.pendingStop()),"closed adapter can acknowledge stop");

        TtsPlaybackCoordinator<Object> p1=player(),p2=player();start(p1,a,1,0);start(p2,a,1,0);
        p1.offer(a,0,"x");p2.offer(a,0,"x");
        check(!p1.poll(a,1).id.equals(p2.poll(a,1).id),"unique callback namespace across coordinator instances");
        p=player();start(p,a,1,0);check(p.finishInput(a)&&p.state()==TtsPlaybackCoordinator.State.COMPLETE,"empty successful input immediately complete");
        check(!p.finishInput(a),"duplicate source terminal no replay");
        check(start(p,a,2,1)==TtsPlaybackCoordinator.Start.STALE,"same ticket cannot be re-admitted under a different generation");
        p=player();start(p,a,1,0);p.offer(a,0,"x");first=p.poll(a,1);
        check(first!=null&&p.stop(a,TtsPlaybackCoordinator.Reason.INTERRUPTED)&&p.pendingStop()==null,
            "stop before physical dispatch needs no engine barrier");
        check(!p.claimSpeak(first,2)&&p.onStart(first.id,2)==TtsPlaybackCoordinator.Callback.STALE,"stale issued item cannot start");
        p=player();start(p,a,1,0);p.offer(a,0,"x");first=p.poll(a,1);
        check(p.tick(a,6)&&p.reason()==TtsPlaybackCoordinator.Reason.START_TIMEOUT&&p.pendingStop()==null,"undispatched item times out without speaking");
        check(!p.claimSpeak(first,7),"timed-out issued item cannot claim");
        // No observer runs between these two callbacks. The active timestamp is transient;
        // the generation receipt must remain accurate after the engine goes idle.
        p=player();start(p,a,1,0);p.offer(a,0,"One.");first=dispatch(p,a,1);
        check(p.acceptedStarts()==0&&p.acceptedDones()==0,"dispatch is not a callback");
        check(p.onStart("wrong",1)==TtsPlaybackCoordinator.Callback.STALE&&p.acceptedStarts()==0,"wrong ID cannot create evidence");
        p.onStart(first.id,1);p.onStart(first.id,1);p.onDone(first.id,1);p.onDone(first.id,1);
        check(p.state()==TtsPlaybackCoordinator.State.ACCEPTING&&p.outstandingCount()==0
            &&p.acceptedStarts()==1&&p.acceptedDones()==1,"fast callbacks retained once with upstream still open");
        p.finishInput(a);
        check(p.state()==TtsPlaybackCoordinator.State.COMPLETE&&p.acceptedStarts()==1&&p.acceptedDones()==1,"complete retains counts, not content");
        start(p,b,2,2);check(p.acceptedStarts()==0&&p.acceptedDones()==0,"new generation independent");
        p.onStart(first.id,2);p.onDone(first.id,2);
        check(p.acceptedStarts()==0&&p.acceptedDones()==0,"old callbacks cannot contaminate new generation");
        p.offer(b,0,"Two.");second=dispatch(p,b,2);p.onDone(second.id,3);
        check(p.acceptedStarts()==0&&p.acceptedDones()==1,"done without start cannot satisfy start evidence");
        p.stop(b,TtsPlaybackCoordinator.Reason.USER_STOP);p.onStart(second.id,3);p.onDone(second.id,3);
        check(p.acceptedStarts()==0&&p.acceptedDones()==1,"stopped generation cannot accept callbacks");
        System.out.println(n+" bounded downstream TTS playback policy checks passed");
    }
}
