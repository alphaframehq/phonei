package com.phonei.app;

import java.util.*;

/** Compose the real pure queue, segmenter and player with synthetic deltas only. */
public final class TtsPlaybackQueueCompositionTest {
    static int count;
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);count++;}
    static ConversationChunkQueue.Ticket ticket(ConversationChunkQueue q,long n){
        ConversationChunkQueue.Admission a=q.begin(new UUID(1,n),new UUID(2,n));
        check(a.status==ConversationChunkQueue.AdmissionStatus.STARTED,"queue ticket admitted");return a.ticket;
    }
    static void begin(TtsPlaybackCoordinator<ConversationChunkQueue.Ticket> p,ConversationChunkQueue.Ticket t){
        check(p.start(t,t.generation,TtsPlaybackCoordinator.Source.REVIEWED_ASSISTANT_TEXT,true,0)
            ==TtsPlaybackCoordinator.Start.STARTED,"speech explicitly authorized");
    }
    static void mainComplete(){
        ConversationChunkQueue q=new ConversationChunkQueue();
        ConversationChunkQueue.Ticket t=ticket(q,1);
        TtsPlaybackCoordinator<ConversationChunkQueue.Ticket> p=new TtsPlaybackCoordinator<>();begin(p,t);
        StreamingTextSegmenter s=new StreamingTextSegmenter();
        String[] actual={"नमस्ते।"," आगे।"," Next"};
        for(int i=0;i<actual.length;i++)check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,i,actual[i])
            ==ConversationChunkQueue.Result.ACCEPTED,"real delta accepted");
        check(q.complete(t,ConversationChunkQueue.Stream.OUTPUT_TEXT,actual.length)==ConversationChunkQueue.Result.ACCEPTED,"actual completion");
        StringBuilder visible=new StringBuilder(),spoken=new StringBuilder();long ordinal=0;
        for(ConversationChunkQueue.Event e:q.drainFair(16,4096)){
            check(q.mayDeliver(e),"generation deliver gate");
            if(e.kind==ConversationChunkQueue.Kind.OUTPUT_TEXT){
                visible.append(e.text);
                for(String batch:s.push(e.text))check(p.offer(t,ordinal++,batch)==TtsPlaybackCoordinator.Offer.ACCEPTED,"segment offered");
            }else{
                check(e.kind==ConversationChunkQueue.Kind.COMPLETE,"only successful terminal flushes");
                for(String batch:s.finish())check(p.offer(t,ordinal++,batch)==TtsPlaybackCoordinator.Offer.ACCEPTED,"successful tail");
                check(p.finishInput(t)&&q.acknowledgeTerminal(t,e.sequence),"upstream sealed independently");
            }
        }
        check(!q.current(t)&&p.state()==TtsPlaybackCoordinator.State.DRAINING,"validated pending speech can drain after text terminal ack");
        long now=1;TtsPlaybackCoordinator.Utterance<ConversationChunkQueue.Ticket> next;
        while((next=p.poll(t,now))!=null){
            check(p.claimSpeak(next,now),"one-time dispatch");
            check(p.onStart(next.id,++now)==TtsPlaybackCoordinator.Callback.ACCEPTED,"synthetic onStart");
            spoken.append(next.text);
            check(p.onDone(next.id,++now)==TtsPlaybackCoordinator.Callback.ACCEPTED,"synthetic onDone");
        }
        check(p.state()==TtsPlaybackCoordinator.State.COMPLETE&&p.outstandingCount()==0,"all approved segments drained");
        check(visible.toString().equals(String.join("",actual))&&spoken.toString().equals(visible.toString()),"exact real text and ordered speech");
        q.close();p.close();
    }
    static void cancelBeforeTail(){
        ConversationChunkQueue q=new ConversationChunkQueue();ConversationChunkQueue.Ticket t=ticket(q,2);
        TtsPlaybackCoordinator<ConversationChunkQueue.Ticket> p=new TtsPlaybackCoordinator<>();begin(p,t);
        StreamingTextSegmenter s=new StreamingTextSegmenter();
        q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,0,"First. Partial");
        ConversationChunkQueue.Event e=q.drainFair(4,4096).get(0);
        check(q.mayDeliver(e),"live first text");
        List<String> batch=s.push(e.text);
        check(batch.size()==1&&p.offer(t,0,batch.get(0))==TtsPlaybackCoordinator.Offer.ACCEPTED,"only full sentence");
        TtsPlaybackCoordinator.Utterance<ConversationChunkQueue.Ticket> item=p.poll(t,1);
        check(p.claimSpeak(item,1),"claim initial speech");
        check(q.cancel(t)==ConversationChunkQueue.Result.ACCEPTED&&!q.mayDeliver(e),"cancel invalidates drained old text");
        s.cancel();check(s.finish().isEmpty()&&p.stop(t,TtsPlaybackCoordinator.Reason.SOURCE_CANCELLED),"cancel never flushes tail");
        check(p.pendingStop()!=null&&p.onDone(item.id,2)==TtsPlaybackCoordinator.Callback.STALE,"cancelled speech callback cannot resume");
        check(p.acknowledgeStop(p.pendingStop())&&p.outstandingCount()==0,"synthetic stop acknowledged");
        q.close();p.close();
    }
    static void overloadDoesNotBlockText(){
        ConversationChunkQueue q=new ConversationChunkQueue();ConversationChunkQueue.Ticket t=ticket(q,3);
        TtsPlaybackCoordinator<ConversationChunkQueue.Ticket> p=new TtsPlaybackCoordinator<>(
            new TtsPlaybackCoordinator.Limits(1,768,256,16,4096,5000,30000));begin(p,t);
        StreamingTextSegmenter s=new StreamingTextSegmenter();
        String[] actual={"One. ","Two. ","Three. ","Four."};for(int i=0;i<actual.length;i++)
            check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,i,actual[i])==ConversationChunkQueue.Result.ACCEPTED,"text accepted independently");
        check(q.complete(t,ConversationChunkQueue.Stream.OUTPUT_TEXT,actual.length)==ConversationChunkQueue.Result.ACCEPTED,"text terminal accepted independently");
        StringBuilder visible=new StringBuilder();long ordinal=0;boolean overload=false;
        for(ConversationChunkQueue.Event e:q.drainFair(16,4096)){
            check(q.mayDeliver(e),"rendering current");
            if(e.kind==ConversationChunkQueue.Kind.OUTPUT_TEXT){
                visible.append(e.text);
                if(!overload)for(String segment:s.push(e.text)){
                    TtsPlaybackCoordinator.Offer result=p.offer(t,ordinal++,segment);
                    if(result==TtsPlaybackCoordinator.Offer.OVERLOADED){overload=true;s.cancel();break;}
                    check(result==TtsPlaybackCoordinator.Offer.ACCEPTED,"speech segment accepted before overload");
                }
            }else{
                check(e.kind==ConversationChunkQueue.Kind.COMPLETE&&q.acknowledgeTerminal(t,e.sequence),"text complete despite speech overload");
            }
        }
        check(overload&&p.reason()==TtsPlaybackCoordinator.Reason.OVERLOADED&&p.outstandingCount()==0,"speech stopped, no hidden retry");
        check(visible.toString().equals(String.join("",actual)),"full exact text not stalled or truncated");
        q.close();p.close();
    }
    public static void main(String[] args){
        mainComplete();cancelBeforeTail();overloadDoesNotBlockText();
        System.out.println(count+" real pure queue/segmenter/playback composition checks passed");
    }
}
