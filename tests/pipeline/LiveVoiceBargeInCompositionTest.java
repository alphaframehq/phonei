package com.phonei.app;

import java.util.*;

/** Independent synthetic composition of the actual v3 text queue, projection,
 * segmenter, TTS adapter, STT capture generation and draft. No Android microphone,
 * speech engine, personal text, or network. Native Activity wiring audited separately. */
public final class LiveVoiceBargeInCompositionTest {
    private static int checks;
    private static void check(boolean v,String what){checks++;if(!v)throw new AssertionError(what);}
    private static UUID id(int n){return new UUID(11,n);}
    private static final class Owner implements ConversationReplyUi.Owner,StreamingTtsAdapter.Owner {
        final ArrayDeque<Runnable> jobs=new ArrayDeque<>();final List<Runnable> timers=new ArrayList<>();
        public boolean isOwnerThread(){return true;}public long nowMs(){return 0;}
        public void post(Runnable r){jobs.addLast(r);}public void postDelayed(Runnable r,long delay){timers.add(r);}
        public void remove(Runnable r){timers.removeIf(t->t==r);}
        void drain(){int n=0;while(!jobs.isEmpty()){if(++n>100)throw new AssertionError("unbounded owner posts");jobs.removeFirst().run();}}
    }
    private static final class Engine implements StreamingTtsAdapter.Engine {
        final StreamingTtsAdapter.Listener callback;final List<String> ids=new ArrayList<>(),spoken=new ArrayList<>();
        int stops,shutdowns;boolean stopOk=true,shutdownOk=true;
        Engine(StreamingTtsAdapter.Listener callback){this.callback=callback;}
        public boolean speak(String id,String text){ids.add(id);spoken.add(text);return true;}
        public boolean stop(){stops++;return stopOk;}
        public boolean shutdown(){shutdowns++;return shutdownOk;}
    }
    private static final class Source implements ConversationReplyUi.Source {
        ConversationChunkQueue q;ConversationChunkQueue.Ticket t;Runnable signal;int starts,stops;
        public void start(ConversationChunkQueue q,ConversationChunkQueue.Ticket t,Runnable signal){this.q=q;this.t=t;this.signal=signal;starts++;}
        public void capacityAvailable(){}public void cancel(){stops++;}
        ConversationChunkQueue.Result delta(long ordinal,String value){ConversationChunkQueue.Result r=q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,ordinal,value);if(r==ConversationChunkQueue.Result.ACCEPTED)signal.run();return r;}
        ConversationChunkQueue.Result complete(long ordinal){ConversationChunkQueue.Result r=q.complete(t,ConversationChunkQueue.Stream.OUTPUT_TEXT,ordinal);if(r==ConversationChunkQueue.Result.ACCEPTED)signal.run();return r;}
    }
    private static final class Fixture implements AutoCloseable {
        final Owner owner=new Owner();final ConversationChunkQueue q=new ConversationChunkQueue(ConversationChunkQueue.Limits.foreground());
        final ConversationReplyUi replies=new ConversationReplyUi(owner,q);final List<Engine> engines=new ArrayList<>();
        final List<StreamingTtsAdapter.Status> statuses=new ArrayList<>();final SpeechSession capture=new SpeechSession();final LiveSpeechDraft draft=new LiveSpeechDraft();
        boolean visible=true,permission=true,stopUnconfirmed=false,micActive=false,consent=true;int commits,cancels,errors;
        String preview="",finalText="";ConversationChunkQueue.Ticket stream;Source source;
        final StreamingTtsAdapter<ConversationChunkQueue.Ticket> adapter=new StreamingTtsAdapter<>(owner,(locale,listener)->{
            Engine engine=new Engine(listener);engines.add(engine);return engine;
        },status->{statuses.add(status);if(status==StreamingTtsAdapter.Status.STOP_UNCONFIRMED)stopUnconfirmed=true;});
        final LiveReplySpeech<ConversationChunkQueue.Ticket> speech=new LiveReplySpeech<>(new LiveReplySpeech.Playback<ConversationChunkQueue.Ticket>(){
            public TtsPlaybackCoordinator.Start start(ConversationChunkQueue.Ticket t,long g,TtsPlaybackCoordinator.Source s,boolean authorized,Locale l){return adapter.start(t,g,s,authorized,l);}
            public TtsPlaybackCoordinator.Offer offer(ConversationChunkQueue.Ticket t,long ordinal,String text){return adapter.offer(t,ordinal,text);}
            public boolean finishInput(ConversationChunkQueue.Ticket t){return adapter.finishInput(t);}
            public boolean stop(ConversationChunkQueue.Ticket t,TtsPlaybackCoordinator.Reason r){return adapter.stop(t,r);}
        });
        boolean allowSpeech(){return consent&&visible&&!micActive&&capture.idle();}
        void begin(int request){
            source=new Source();ConversationChunkQueue.Admission admitted=replies.begin(id(1),id(request),source,new ConversationReplyUi.Sink(){
                public boolean current(ConversationChunkQueue.Ticket t){return visible;}
                public void provisional(ConversationChunkQueue.Ticket t,String text){preview=text;if(engines.isEmpty())speech.begin(t,t.generation,Locale.ENGLISH,Fixture.this::allowSpeech);speech.preview(t,text);}
                public void clear(ConversationChunkQueue.Ticket t){preview="";}
                public void complete(ConversationChunkQueue.Ticket t,String text){commits++;finalText=text;speech.complete(t,text);}
                public void failure(ConversationChunkQueue.Ticket t,ConversationChunkQueue.Failure reason){errors++;speech.failed(t);}
                public void cancelled(ConversationChunkQueue.Ticket t){cancels++;speech.cancelled(t);}
            });
            check(admitted.status==ConversationChunkQueue.AdmissionStatus.STARTED,"stream admitted");stream=admitted.ticket;
        }
        Engine firstSentence(){
            check(source.delta(0,"First sentence. N")==ConversationChunkQueue.Result.ACCEPTED,"actual queue delta accepted");owner.drain();
            check(preview.equals("First sentence. N")&&commits==0&&engines.size()==1,"partial visible, not committed, one TTS initialization");
            Engine e=engines.get(0);check(e.spoken.isEmpty(),"engine not spoken before init");
            e.callback.initialized(StreamingTtsAdapter.Init.READY);owner.drain();
            check(e.spoken.size()==1&&e.spoken.get(0).equals("First sentence. "),"only first sentence spoken, pending partial not spoken");
            return e;
        }
        long barge(){
            // Exact v3 owner ordering: cancel cloud/reply generation, stop reading,
            // reject capture unless TTS stop was confirmed, then explicit STT begin.
            if(stream!=null){replies.cancel(stream);stream=null;}
            speech.interrupt();
            if(stopUnconfirmed||!SpeechSession.ready(visible,permission,true,true,false))return -1;
            micActive=true;long token=capture.begin();check(draft.begin(token),"fresh STT draft generation");return token;
        }
        String finalVoice(long token,String recognized,String typed){
            if(!capture.current(token)||!visible||!permission||stopUnconfirmed)return null;
            String finalDraft=draft.finish(token,recognized,typed);capture.invalidate();draft.stop();micActive=false;return finalDraft;
        }
        @Override public void close(){replies.close();speech.interrupt();adapter.close();owner.drain();q.close();}
    }
    private static void successfulBarge(){
        try(Fixture f=new Fixture()){
            f.begin(101);Engine e=f.firstSentence();
            ConversationChunkQueue.Ticket old=f.stream;Source source=f.source;String oldAudio=e.ids.get(0);
            check(source.delta(1,"ext sentence.")==ConversationChunkQueue.Result.ACCEPTED,"another output queued before owner drain");
            long capture=f.barge();check(capture>0&&f.micActive&&f.capture.current(capture),"confirmed engine stop allows explicit capture");
            check(source.stops==1&&f.cancels==1&&f.commits==0&&f.preview.isEmpty()&&!f.q.current(old),"barge clears provisional and invalidates old network ticket");
            check(e.stops==1&&e.shutdowns==1&&!f.stopUnconfirmed,"real TTS adapter stopped and discarded engine before mic");
            e.callback.done(oldAudio);e.callback.started(oldAudio);ownerDrain(f);
            check(e.spoken.size()==1&&f.commits==0&&f.preview.isEmpty(),"queued text and stale engine callbacks cannot resume speech after barge");
            check(source.delta(2,"late")==ConversationChunkQueue.Result.STALE&&source.complete(3)==ConversationChunkQueue.Result.STALE,"late old producer data/terminal dropped");
            String typed="user draft";
            check(f.draft.partial(capture,"नम")&&f.draft.preview().equals("नम")&&typed.equals("user draft"),"first partial stays outside editable draft");
            check(f.draft.partial(capture,"नमस्ते 😀")&&f.draft.preview().equals("नमस्ते 😀"),"replacement multilingual partial");
            check(!f.draft.partial(capture,"नमस्ते 😀")&&!f.draft.partial(capture,"\ud800"),"duplicate and invalid partial ignored");
            check(f.speech.begin(old,old.generation,Locale.ENGLISH,f::allowSpeech)==false&&f.engines.size()==1,"active mic rejects speech reinitialization");
            typed="user edited draft ";String finalized=f.finalVoice(capture,"final 😀",typed);
            check("user edited draft final 😀".equals(finalized)&&f.draft.preview().isEmpty()&&!f.micActive,"true final appends once to latest editable typed draft");
            check(f.finalVoice(capture,"late final",finalized)==null&&f.source.starts==1&&f.commits==0,"duplicate final ignored; no auto request or transcript commit");
            f.begin(102);check(f.q.current(f.stream),"new explicit conversation request admitted after capture stops");
        }
    }
    private static void ownerDrain(Fixture f){f.owner.drain();}
    private static void unconfirmedStop(){
        try(Fixture f=new Fixture()){
            f.begin(201);Engine engine=f.firstSentence();engine.stopOk=false;engine.shutdownOk=false;String id=engine.ids.get(0);
            long capture=f.barge();check(capture<0&&!f.micActive&&f.capture.idle()&&f.stopUnconfirmed,"unconfirmed engine stop blocks microphone");
            check(f.adapter.status()==StreamingTtsAdapter.Status.STOP_UNCONFIRMED&&engine.stops==1&&engine.shutdowns==1,"actual adapter reports unconfirmed stop synchronously");
            engine.callback.done(id);engine.callback.error(id);f.owner.drain();
            check(f.adapter.status()==StreamingTtsAdapter.Status.STOP_UNCONFIRMED&&engine.spoken.size()==1,"stale engine completion cannot acknowledge unconfirmed stop");
            ConversationChunkQueue.Ticket fresh=f.q.begin(LiveVoiceBargeInCompositionTest.id(1),LiveVoiceBargeInCompositionTest.id(202)).ticket;
            check(fresh!=null&&!f.speech.begin(fresh,fresh.generation,Locale.ENGLISH,f::allowSpeech)&&f.engines.size()==1,"unconfirmed stop barrier also blocks new streaming TTS engine");
        }
    }
    private static void draftEdges(){
        LiveSpeechDraft draft=new LiveSpeechDraft();SpeechSession speech=new SpeechSession();long old=speech.begin();draft.begin(old);
        check(draft.partial(old,"valid")&&!draft.partial(old,"bad\u0000")&&draft.preview().equals("valid"),"NUL partial rejected without changing visible hypothesis");
        check(draft.partial(old," ")&&draft.preview().isEmpty(),"empty replacement retracts hypothesis");
        speech.invalidate();draft.stop();long next=speech.begin();draft.begin(next);
        check(!speech.current(old)&&!draft.partial(old,"old")&&draft.finish(old,"late","")==null,"old callback cannot mutate new generation");
        check(draft.finish(next,"😀",repeat("x",1997)+" ").length()==2000,"exact UTF16 draft boundary preserves whole astral scalar");
        long large=speech.begin();draft.begin(large);check(draft.finish(large,"😀",repeat("x",1998))==null,"no truncation or split surrogate beyond bound");
        long denied=speech.begin();draft.begin(denied);draft.partial(denied,"provisional");speech.invalidate();draft.stop();
        check(draft.preview().isEmpty()&&draft.finish(denied,"final","")==null,"permission/navigation cancellation suppresses late final");
        long wake=speech.begin();check(speech.reserveFollowup(wake)>wake&&!speech.current(wake),"wake result consumes old recognizer generation before one-shot followup");
    }
    private static String repeat(String s,int n){StringBuilder b=new StringBuilder();for(int i=0;i<n;i++)b.append(s);return b.toString();}
    private static boolean whitespaceGap(){
        LiveSpeechDraft draft=new LiveSpeechDraft();draft.begin(1);String invisible=draft.finish(1,"\u00a0\u2003","");
        return invisible!=null&&!invisible.isEmpty();
    }
    public static void main(String[] args){
        successfulBarge();unconfirmedStop();draftEdges();
        System.out.println(checks+" independent actual pure STT/partial/final/TTS barge-in composition checks passed (synthetic only)");
        System.out.println("Unicode whitespace-only final accepted invisibly: "+whitespaceGap()+" (observed UX edge, no automatic send)");
    }
}
