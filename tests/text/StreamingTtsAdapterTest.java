package com.phonei.app;

import java.util.*;

/** Synthetic injected owner and engine; never creates Android TTS or plays audio. */
public final class StreamingTtsAdapterTest {
    private static int n;
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);n++;}
    static final class FakeOwner implements StreamingTtsAdapter.Owner {
        static final class Task{final Runnable work;final long at;Task(Runnable work,long at){this.work=work;this.at=at;}}
        long now;boolean correctThread=true;
        final ArrayDeque<Runnable> events=new ArrayDeque<>();
        final List<Task> timers=new ArrayList<>();
        public boolean isOwnerThread(){return correctThread;}
        public long nowMs(){return now;}
        public void post(Runnable action){events.addLast(action);}
        public void postDelayed(Runnable action,long delay){timers.add(new Task(action,now+delay));}
        public void remove(Runnable action){timers.removeIf(x->x.work==action);}
        void drain(){while(!events.isEmpty())events.removeFirst().run();}
        void advance(long next){
            if(next<now)throw new AssertionError("test time backwards");
            while(true){
                Task task=null;
                for(Task t:timers)if(t.at<=next&&(task==null||t.at<task.at))task=t;
                if(task==null)break;
                timers.remove(task);now=task.at;task.work.run();drain();
            }
            now=next;drain();
        }
    }
    static final class FakeEngine implements StreamingTtsAdapter.Engine {
        final StreamingTtsAdapter.Listener callback;
        final List<String> ids=new ArrayList<>(),text=new ArrayList<>();
        int stopped,shutdown;
        boolean accept=true,stopOk=true,shutdownOk=true,throwSpeak;
        FakeEngine(StreamingTtsAdapter.Listener callback){this.callback=callback;}
        public boolean speak(String id,String value){
            ids.add(id);text.add(value);if(throwSpeak)throw new IllegalStateException("synthetic engine");return accept;
        }
        public boolean stop(){stopped++;return stopOk;}
        public boolean shutdown(){shutdown++;return shutdownOk;}
        void init(StreamingTtsAdapter.Init init){callback.initialized(init);}
        void start(int i){callback.started(ids.get(i));}
        void done(int i){callback.done(ids.get(i));}
        void error(int i){callback.error(ids.get(i));}
    }
    static final class Fixture {
        final FakeOwner owner=new FakeOwner();
        final List<FakeEngine> engines=new ArrayList<>();
        final List<StreamingTtsAdapter.Status> statuses=new ArrayList<>();
        boolean factoryThrows;
        final StreamingTtsAdapter<Object> adapter;
        Fixture(){
            TtsPlaybackCoordinator<Object> p=new TtsPlaybackCoordinator<>(new TtsPlaybackCoordinator.Limits(2,48,16,6,96,5,30));
            adapter=new StreamingTtsAdapter<>(owner,(locale,callbacks)->{
                if(factoryThrows)throw new IllegalStateException("synthetic init");
                FakeEngine e=new FakeEngine(callbacks);engines.add(e);return e;
            },statuses::add,p,10,1);
        }
        FakeEngine engine(){return engines.get(engines.size()-1);}
        FakeEngine begin(Object ticket,long gen){
            check(adapter.start(ticket,gen,TtsPlaybackCoordinator.Source.REVIEWED_ASSISTANT_TEXT,true,Locale.forLanguageTag("hi-IN"))
                ==TtsPlaybackCoordinator.Start.STARTED,"explicit authorized generation");
            return engine();
        }
        void ready(FakeEngine e){e.init(StreamingTtsAdapter.Init.READY);owner.drain();}
        void offer(Object ticket,long ordinal,String text){
            check(adapter.offer(ticket,ordinal,text)==TtsPlaybackCoordinator.Offer.ACCEPTED,"actual segment accepted");
        }
    }
    private static long phase(StreamingTtsAdapter<?> a,String field){
        try{java.lang.reflect.Field f=a.getClass().getDeclaredField(field);f.setAccessible(true);return f.getLong(a);}
        catch(ReflectiveOperationException e){throw new AssertionError("diagnostic phase absent",e);}
    }
    private static void diagnosticPhases(){
        Fixture f=new Fixture();Object first=new Object(),second=new Object();FakeEngine e=f.begin(first,1);
        check(phase(f.adapter,"initReadyMs")==-1&&phase(f.adapter,"firstStartMs")==-1,"no invented initialization or start");
        f.owner.advance(2);f.ready(e);f.offer(first,0,"test");
        check(phase(f.adapter,"initReadyMs")==2&&phase(f.adapter,"firstDispatchMs")==2&&phase(f.adapter,"firstStartMs")==-1,"dispatch not accepted start");
        f.owner.advance(3);e.start(0);f.owner.drain();
        f.owner.advance(4);e.start(0);f.owner.drain();
        check(phase(f.adapter,"firstStartMs")==3,"actual first accepted start only, duplicate cannot overwrite");
        f.owner.advance(5);e.callback.error(e.ids.get(0),StreamingTtsAdapter.Diagnostic.CALLBACK_OUTPUT);f.owner.drain();
        check(phase(f.adapter,"failureMs")==5&&f.adapter.diagnostic()==StreamingTtsAdapter.Diagnostic.CALLBACK_OUTPUT,"classified failure uses monotonic callback receipt");
        f.begin(second,2);
        check(phase(f.adapter,"initReadyMs")==-1&&phase(f.adapter,"firstDispatchMs")==-1&&phase(f.adapter,"firstStartMs")==-1&&
            phase(f.adapter,"failureMs")==-1&&f.adapter.diagnostic()==StreamingTtsAdapter.Diagnostic.NONE,"fresh generation resets content-free evidence");
        e.callback.error(e.ids.get(0),StreamingTtsAdapter.Diagnostic.CALLBACK_SERVICE);f.owner.drain();
        check(phase(f.adapter,"failureMs")==-1&&f.adapter.diagnostic()==StreamingTtsAdapter.Diagnostic.NONE,"old callbacks cannot record failure in fresh generation");
        f.adapter.close();
    }
    private static void ownedEngineQueueOrdering(){
        try{
            String bridge=new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                "src/com/phonei/app/AndroidStreamingTtsEngine.java")),java.nio.charset.StandardCharsets.UTF_8);
            check(bridge.contains("tts.speak(text,TextToSpeech.QUEUE_ADD,null,utteranceId)")&&
                !bridge.contains("tts.speak(text,TextToSpeech.QUEUE_FLUSH"),"preserve Android queued setVoice load before actual utterance");
            check(bridge.contains("tts.stop()==TextToSpeech.SUCCESS")&&bridge.contains("old.shutdown()"),
                "app-owned engine still explicitly stops and shuts down");
        }catch(java.io.IOException absent){throw new AssertionError("Android streaming bridge absent",absent);}
        // Pending actual start is still one in-flight. QUEUE_ADD must not mean
        // dispatching the next text piece or allowing it past an explicit Stop.
        Object oldTicket=new Object(),freshTicket=new Object();Fixture f=new Fixture();
        FakeEngine old=f.begin(oldTicket,1);f.ready(old);f.offer(oldTicket,0,"first");f.offer(oldTicket,1,"second");
        check(old.ids.size()==1,"pending start never dispatches successor");
        check(f.adapter.stop(oldTicket,TtsPlaybackCoordinator.Reason.USER_STOP)&&old.stopped==1&&old.shutdown==1,
            "Stop before actual start clears engine and queued successor");
        FakeEngine fresh=f.begin(freshTicket,2);f.ready(fresh);f.offer(freshTicket,0,"new");
        old.start(0);old.done(0);f.owner.drain();
        check(old.ids.size()==1&&fresh.ids.size()==1&&f.adapter.status()==StreamingTtsAdapter.Status.SPEAKING,
            "late retired callbacks cannot replay or advance the new engine");
        fresh.start(0);f.owner.drain();check(f.adapter.finishInput(freshTicket),"fresh terminal seals exact source");
        fresh.done(0);f.owner.drain();
        check(f.adapter.status()==StreamingTtsAdapter.Status.COMPLETE&&fresh.ids.size()==1&&fresh.shutdown==1,
            "fresh engine completes only its own actual callbacks");
        f.adapter.close();
    }
    public static void main(String[] args){
        ownedEngineQueueOrdering();
        diagnosticPhases();
        Object a=new Object(),b=new Object(),c=new Object();
        Fixture f=new Fixture();
        check(f.adapter.start(a,1,TtsPlaybackCoordinator.Source.STT_DRAFT,true,Locale.ENGLISH)==TtsPlaybackCoordinator.Start.DENIED
            &&f.engines.isEmpty(),"raw STT cannot initialize engine");
        check(f.adapter.start(b,2,TtsPlaybackCoordinator.Source.REVIEWED_ASSISTANT_TEXT,false,Locale.ENGLISH)==TtsPlaybackCoordinator.Start.DENIED
            &&f.engines.isEmpty(),"no explicit consent no engine");
        check(f.adapter.start(c,3,TtsPlaybackCoordinator.Source.REVIEWED_ASSISTANT_TEXT,true,Locale.ROOT)==TtsPlaybackCoordinator.Start.INVALID
            &&f.adapter.status()==StreamingTtsAdapter.Status.INVALID_LOCALE&&f.engines.isEmpty(),"invalid locale no engine");
        FakeEngine e=f.begin(c,3);
        f.offer(c,0,"नमस्ते। ");f.offer(c,1,"Next.");
        check(e.ids.isEmpty()&&f.adapter.status()==StreamingTtsAdapter.Status.INITIALIZING,"text buffered bounded during init");
        e.init(StreamingTtsAdapter.Init.READY);
        check(e.ids.isEmpty(),"callback posts to owner, no inline speak");
        f.owner.drain();
        check(e.ids.size()==1&&e.text.get(0).equals("नमस्ते। ")&&f.adapter.status()==StreamingTtsAdapter.Status.SPEAKING,"first exact sentence");
        e.callback.done("unknown");f.owner.drain();check(e.ids.size()==1,"stale callback no next");
        e.start(0);e.start(0);f.owner.drain();check(e.ids.size()==1,"start duplicate no next");
        e.done(0);f.owner.drain();
        check(e.ids.size()==2&&e.text.get(1).equals("Next.")&&!e.ids.get(0).equals(e.ids.get(1)),"actual done next claim");
        e.done(0);f.owner.drain();check(e.ids.size()==2,"old done cannot advance");
        check(f.adapter.finishInput(c),"true done seals");
        e.done(1);f.owner.drain();
        check(f.adapter.status()==StreamingTtsAdapter.Status.COMPLETE&&e.shutdown==1&&e.stopped==0&&f.owner.timers.isEmpty(),"normal completion discards engine");
        FakeEngine next=f.begin(a,4);f.ready(next);f.offer(a,0,"new");
        e.done(1);f.owner.drain();
        check(next.ids.size()==1&&f.adapter.status()==StreamingTtsAdapter.Status.SPEAKING,"old engine callback ignored");
        check(f.adapter.stop(a,TtsPlaybackCoordinator.Reason.USER_STOP)&&next.stopped==1&&next.shutdown==1,"current stop releases barrier");
        next.done(0);f.owner.drain();
        check(f.adapter.status()==StreamingTtsAdapter.Status.STOPPED&&f.owner.timers.isEmpty(),"late stopped callback ignored");

        f=new Fixture();e=f.begin(a,1);f.offer(a,0,"pending");
        check(f.adapter.stop(a,TtsPlaybackCoordinator.Reason.SOURCE_CANCELLED)&&e.ids.isEmpty()&&e.shutdown==1,"cancel init discards queued speech");
        e.init(StreamingTtsAdapter.Init.READY);f.owner.drain();
        check(e.ids.isEmpty()&&f.adapter.status()==StreamingTtsAdapter.Status.STOPPED,"late init no speech");
        next=f.begin(b,2);f.ready(next);f.offer(b,0,"new");e.callback.error("old");f.owner.drain();
        check(next.ids.size()==1,"stale engine error rejected");
        next.stopOk=false;
        check(f.adapter.stop(b,TtsPlaybackCoordinator.Reason.INTERRUPTED)&&next.stopped==1&&next.shutdown==1,"failed stop uses engine discard");
        check(f.begin(c,3)!=next,"discard barrier allows new explicit generation");

        f=new Fixture();e=f.begin(a,1);f.ready(e);f.offer(a,0,"active");e.stopOk=false;e.shutdownOk=false;
        check(f.adapter.stop(a,TtsPlaybackCoordinator.Reason.USER_STOP)&&f.adapter.status()==StreamingTtsAdapter.Status.STOP_UNCONFIRMED,"cannot pretend engine stopped");
        check(f.adapter.start(b,2,TtsPlaybackCoordinator.Source.REVIEWED_ASSISTANT_TEXT,true,Locale.ENGLISH)==TtsPlaybackCoordinator.Start.STOP_PENDING
            &&f.engines.size()==1,"unconfirmed barrier blocks new engine");
        check(f.adapter.start(b,2,TtsPlaybackCoordinator.Source.REVIEWED_ASSISTANT_TEXT,true,Locale.ROOT)==TtsPlaybackCoordinator.Start.INVALID
            &&f.adapter.status()==StreamingTtsAdapter.Status.STOP_UNCONFIRMED,"invalid new locale cannot hide unconfirmed stop");
        f.adapter.close();check(f.adapter.start(b,2,TtsPlaybackCoordinator.Source.REVIEWED_ASSISTANT_TEXT,true,Locale.ENGLISH)==TtsPlaybackCoordinator.Start.CLOSED,"closed refuses new generation");

        f=new Fixture();e=f.begin(a,1);f.offer(a,0,"late");
        f.owner.advance(9);check(e.ids.isEmpty()&&f.adapter.status()==StreamingTtsAdapter.Status.INITIALIZING,"init within bound");
        f.owner.advance(10);check(f.adapter.status()==StreamingTtsAdapter.Status.INIT_TIMEOUT&&e.shutdown==1&&f.owner.timers.isEmpty(),"init timeout without speech");
        e.init(StreamingTtsAdapter.Init.READY);f.owner.drain();check(e.ids.isEmpty(),"late timed-out init ignored");
        check(f.adapter.diagnostic()==StreamingTtsAdapter.Diagnostic.INIT_DEADLINE,"init deadline evidence persists after discard");
        f=new Fixture();e=f.begin(a,1);f.offer(a,0,"no voice");e.init(StreamingTtsAdapter.Init.NO_OFFLINE_VOICE);f.owner.drain();
        check(f.adapter.status()==StreamingTtsAdapter.Status.NO_OFFLINE_VOICE&&e.ids.isEmpty()&&e.shutdown==1,"no offline voice, no fallback");
        check(f.adapter.offer(a,1,"continued text")==TtsPlaybackCoordinator.Offer.SEALED
            &&f.adapter.status()==StreamingTtsAdapter.Status.NO_OFFLINE_VOICE,"late text cannot overwrite honest no-offline-voice status");
        f=new Fixture();f.factoryThrows=true;
        check(f.adapter.start(a,1,TtsPlaybackCoordinator.Source.REVIEWED_ASSISTANT_TEXT,true,Locale.ENGLISH)==TtsPlaybackCoordinator.Start.STARTED
            &&f.adapter.status()==StreamingTtsAdapter.Status.INIT_FAILED&&f.engines.isEmpty(),"factory failure explicit");

        f=new Fixture();e=f.begin(a,1);f.ready(e);e.accept=false;f.offer(a,0,"reject");
        check(f.adapter.status()==StreamingTtsAdapter.Status.ENGINE_ERROR&&e.ids.size()==1&&e.stopped==1&&e.shutdown==1,"speak rejection stops without retry");
        check(f.adapter.diagnostic()==StreamingTtsAdapter.Diagnostic.SPEAK_REJECTED,"rejected speak distinct from callback error");
        f=new Fixture();e=f.begin(a,1);f.ready(e);e.throwSpeak=true;f.offer(a,0,"throw");
        check(f.adapter.status()==StreamingTtsAdapter.Status.ENGINE_ERROR&&e.ids.size()==1&&e.shutdown==1,"speak exception fails safely");
        f=new Fixture();e=f.begin(a,1);f.ready(e);f.offer(a,0,"first");
        f.owner.advance(4);check(e.stopped==0,"startup under deadline");
        f.owner.advance(5);check(f.adapter.status()==StreamingTtsAdapter.Status.START_TIMEOUT&&e.stopped==1&&e.shutdown==1,"start timeout with stop");
        e.start(0);e.done(0);f.owner.drain();check(e.ids.size()==1,"late speech callbacks no replay");
        check(f.adapter.diagnostic()==StreamingTtsAdapter.Diagnostic.START_DEADLINE,"stale callback cannot replace start deadline");
        f=new Fixture();e=f.begin(a,1);f.ready(e);f.offer(a,0,"long");f.owner.advance(2);e.start(0);f.owner.drain();
        f.owner.advance(15);e.start(0);f.owner.drain();f.owner.advance(31);check(e.stopped==0,"playback before original start timeout");
        f.owner.advance(32);check(f.adapter.status()==StreamingTtsAdapter.Status.PLAYBACK_TIMEOUT&&e.stopped==1&&e.shutdown==1,"duplicate start never extends playback");
        f=new Fixture();e=f.begin(a,1);f.ready(e);f.offer(a,0,"one");e.error(0);f.owner.drain();
        check(f.adapter.status()==StreamingTtsAdapter.Status.ENGINE_ERROR&&e.stopped==1&&e.shutdown==1,"exact engine error handled");
        check(f.adapter.diagnostic()==StreamingTtsAdapter.Diagnostic.CALLBACK_GENERIC,"legacy callback category is generic");
        next=f.begin(b,2);f.ready(next);f.offer(b,0,"two");
        e.callback.error(e.ids.get(0),StreamingTtsAdapter.Diagnostic.CALLBACK_OUTPUT);f.owner.drain();
        check(f.adapter.diagnostic()==StreamingTtsAdapter.Diagnostic.NONE,"stale categorised error cannot contaminate fresh generation");
        next.callback.error(next.ids.get(0),StreamingTtsAdapter.Diagnostic.CALLBACK_NOT_INSTALLED);f.owner.drain();
        check(f.adapter.status()==StreamingTtsAdapter.Status.ENGINE_ERROR&&f.adapter.diagnostic()==StreamingTtsAdapter.Diagnostic.CALLBACK_NOT_INSTALLED,
            "actual exact callback category preserved without fallback");
        next.callback.error(next.ids.get(0),StreamingTtsAdapter.Diagnostic.CALLBACK_NETWORK);f.owner.drain();
        check(f.adapter.diagnostic()==StreamingTtsAdapter.Diagnostic.CALLBACK_NOT_INSTALLED,"late error cannot rewrite failure evidence");
        f=new Fixture();e=f.begin(a,1);f.offer(a,0,"one");f.offer(a,1,"two");
        check(f.adapter.offer(a,2,"three")==TtsPlaybackCoordinator.Offer.OVERLOADED&&f.adapter.status()==StreamingTtsAdapter.Status.SPEECH_OVERLOADED
            &&e.ids.isEmpty()&&e.shutdown==1,"slow init overload only speech stops");
        f=new Fixture();e=f.begin(a,1);f.ready(e);f.offer(a,0,"one");f.offer(a,1,"two");
        check(f.adapter.offer(a,2,"three")==TtsPlaybackCoordinator.Offer.OVERLOADED&&e.ids.size()==1&&e.stopped==1&&e.shutdown==1,"slow playback overload clears queued and engine");
        check(f.adapter.offer(a,3,"text continued")==TtsPlaybackCoordinator.Offer.SEALED,"late speech cannot revive, caller text independent");

        f=new Fixture();e=f.begin(a,1);check(f.adapter.finishInput(a)&&f.adapter.status()==StreamingTtsAdapter.Status.COMPLETE&&e.ids.isEmpty()&&e.shutdown==1,"empty true terminal releases init");
        f=new Fixture();e=f.begin(a,1);f.ready(e);f.offer(a,0,"one");e.done(0);f.owner.drain();
        check(f.adapter.status()==StreamingTtsAdapter.Status.READY&&e.ids.size()==1,"ready between actual segments, no fake repeated speech");
        f.owner.advance(2);f.offer(a,1,"two");check(e.ids.size()==2,"new actual segment starts when ready");
        f.adapter.close();check(e.stopped==1&&e.shutdown==1&&f.adapter.status()==StreamingTtsAdapter.Status.CLOSED,"lifecycle closes active engine");
        f.owner.correctThread=false;boolean wrongThread=false;
        try{f.adapter.status();}catch(IllegalStateException denied){wrongThread=true;}
        check(wrongThread,"wrong owner thread refused");

        // A UI status listener may stop before the engine factory has run.
        FakeOwner owner=new FakeOwner();final int[] opens={0};
        @SuppressWarnings("unchecked") StreamingTtsAdapter<Object>[] holder=(StreamingTtsAdapter<Object>[])new StreamingTtsAdapter<?>[1];
        holder[0]=new StreamingTtsAdapter<>(owner,(locale,cb)->{opens[0]++;return new FakeEngine(cb);},
            value->{if(value==StreamingTtsAdapter.Status.INITIALIZING)holder[0].stop(a,TtsPlaybackCoordinator.Reason.USER_STOP);});
        check(holder[0].start(a,1,TtsPlaybackCoordinator.Source.REVIEWED_ASSISTANT_TEXT,true,Locale.ENGLISH)==TtsPlaybackCoordinator.Start.STARTED
            &&opens[0]==0&&holder[0].status()==StreamingTtsAdapter.Status.STOPPED,"reentrant lifecycle stop before engine init");
        Locale hi=Locale.forLanguageTag("hi-IN"),ar=Locale.forLanguageTag("ar-SA"),sr=Locale.forLanguageTag("sr-Latn-RS");
        check(OfflineTtsVoicePolicy.eligible(hi,hi,false,true),"exact installed offline voice");
        check(!OfflineTtsVoicePolicy.eligible(hi,hi,true,true),"network-required voice excluded");
        check(!OfflineTtsVoicePolicy.eligible(hi,hi,false,false),"uninstalled/unknown voice excluded");
        check(!OfflineTtsVoicePolicy.eligible(hi,ar,false,true),"different language excluded");
        check(!OfflineTtsVoicePolicy.eligible(sr,Locale.forLanguageTag("sr-Cyrl-RS"),false,true),"explicit script mismatch excluded");
        check(OfflineTtsVoicePolicy.eligible(hi,Locale.forLanguageTag("hi"),false,true),"same-language local voice allowed");
        check(OfflineTtsVoicePolicy.score(hi,hi)>OfflineTtsVoicePolicy.score(hi,Locale.forLanguageTag("hi")),"exact locale ranked first");
        System.out.println(n+" injectable streaming TTS adapter / offline voice checks passed");
    }
}
