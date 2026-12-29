package com.phonei.app;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

/** Synthetic aggregate timings and fixed enum outcomes only. */
public final class ProcessingDiagnosticsTest {
    private static int count;
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);count++;}
    private static long signal(ProcessingDiagnostics.StageSnapshot s,ProcessingDiagnostics.Signal key){return s.signals.get(key);}
    private static long outcome(ProcessingDiagnostics.StageSnapshot s,ProcessingDiagnostics.Outcome key){return s.outcomes.get(key);}
    private static void immutable(Runnable attempt,String why){
        try{attempt.run();throw new AssertionError(why);}catch(UnsupportedOperationException expected){count++;}
    }
    private static ProcessingDiagnostics.Operation begin(ProcessingDiagnostics m,ProcessingDiagnostics.Stage stage,long now){return m.begin(stage,now);}
    private static void basic(){
        ProcessingDiagnostics m=new ProcessingDiagnostics(),foreign=new ProcessingDiagnostics();
        ProcessingDiagnostics.Stage q=ProcessingDiagnostics.Stage.QUEUE,s=ProcessingDiagnostics.Stage.STREAM;
        ProcessingDiagnostics.Operation a=begin(m,s,100),b=begin(m,s,200);
        check(m.snapshot().stage(s).active==2&&m.snapshot().stage(s).activeHighWater==2,"active gauge");
        check(m.chunk(a,150)&&m.chunk(a,175),"genuine accepted chunks");
        check(m.signal(a,ProcessingDiagnostics.Signal.BACKPRESSURE)&&m.signal(s,ProcessingDiagnostics.Signal.BACKPRESSURE,2),"aggregate backpressure");
        check(m.signal(a,ProcessingDiagnostics.Signal.OVERFLOW),"overflow observation");
        check(m.terminal(a,ProcessingDiagnostics.Outcome.COMPLETE,300),"complete accepted");
        check(!m.terminal(a,ProcessingDiagnostics.Outcome.ERROR,301)&&!m.chunk(a,301)&&!m.signal(a,ProcessingDiagnostics.Signal.TIMEOUT),"closed cannot count twice");
        check(!foreign.chunk(b,210)&&!foreign.terminal(b,ProcessingDiagnostics.Outcome.CANCELLED,210),"foreign owner invalid");
        check(m.terminal(b,ProcessingDiagnostics.Outcome.CANCELLED,250),"cancel outcome");
        check(m.occupancy(q,3,120)&&m.occupancy(q,2,200)&&m.occupancy(q,0,0),"aggregate occupancy");
        ProcessingDiagnostics.Snapshot snapshot=m.snapshot();
        ProcessingDiagnostics.StageSnapshot value=snapshot.stage(s),queue=snapshot.stage(q);
        check(value.started==2&&value.active==0&&value.terminals==2&&value.chunks==2&&value.firstChunks==1,"exact counters");
        check(outcome(value,ProcessingDiagnostics.Outcome.COMPLETE)==1&&outcome(value,ProcessingDiagnostics.Outcome.CANCELLED)==1,"fixed terminal categories");
        check(signal(value,ProcessingDiagnostics.Signal.BACKPRESSURE)==3&&signal(value,ProcessingDiagnostics.Signal.OVERFLOW)==1,"exact observed counts");
        check(value.firstChunkLatency.samples==1&&value.firstChunkLatency.totalMs==50&&value.firstChunkLatency.minMs==50&&value.firstChunkLatency.maxMs==50,"first chunk once");
        check(value.terminalLatency.samples==2&&value.terminalLatency.totalMs==250&&value.terminalLatency.minMs==50&&value.terminalLatency.maxMs==200,"terminal latencies");
        check(value.firstChunkLatency.buckets.get(ProcessingDiagnostics.LatencyBucket.LE_50_MS)==1,"exclusive first latency bucket");
        check(value.terminalLatency.buckets.get(ProcessingDiagnostics.LatencyBucket.LE_50_MS)==1
            &&value.terminalLatency.buckets.get(ProcessingDiagnostics.LatencyBucket.LE_250_MS)==1,"exclusive terminal histogram");
        check(queue.occupancySamples==3&&queue.pendingItems==0&&queue.pendingBytes==0&&queue.pendingItemsHighWater==3&&queue.pendingBytesHighWater==200,"independent last observed/high-water");
        check(snapshot.stages.size()==ProcessingDiagnostics.Stage.values().length&&value.outcomes.size()==ProcessingDiagnostics.Outcome.values().length
            &&value.signals.size()==ProcessingDiagnostics.Signal.values().length,"fixed cardinality including zeros");
        immutable(()->snapshot.stages.clear(),"snapshot stage map immutable");
        immutable(()->value.outcomes.clear(),"outcome map immutable");
        immutable(()->value.signals.clear(),"signal map immutable");
        immutable(()->value.terminalLatency.buckets.clear(),"latency buckets immutable");
        ProcessingDiagnostics.Operation old=begin(m,q,5);m.reset();
        check(!m.chunk(old,6)&&!m.terminal(old,ProcessingDiagnostics.Outcome.COMPLETE,7),"reset invalidates prior operation");
        check(m.snapshot().stage(s).started==0&&m.snapshot().stage(q).pendingBytesHighWater==0,"explicit reset clears aggregates");
        check(value.started==2&&queue.pendingBytesHighWater==200,"old snapshot never mutated");
        check(m.begin(null,0)==null&&!m.occupancy(null,0,0)&&!m.signal(null,ProcessingDiagnostics.Signal.BACKPRESSURE,1),"invalid stage no allocation");
    }
    private static void clocksAndSaturation(){
        ProcessingDiagnostics m=new ProcessingDiagnostics();
        ProcessingDiagnostics.Stage t=ProcessingDiagnostics.Stage.TTS;
        ProcessingDiagnostics.Operation a=begin(m,t,10);
        check(m.chunk(a,15)&&m.chunk(a,14),"invalid clock does not lose actual chunk count");
        check(m.terminal(a,ProcessingDiagnostics.Outcome.TIMEOUT,12),"rollback terminal still counted");
        ProcessingDiagnostics.StageSnapshot s=m.snapshot().stage(t);
        check(s.chunks==2&&s.firstChunkLatency.samples==1&&s.terminalLatency.samples==0&&s.invalidClock==2,"invalid timestamps omitted, outcome retained");
        check(outcome(s,ProcessingDiagnostics.Outcome.TIMEOUT)==1,"timeout count");
        a=begin(m,t,-1);check(m.chunk(a,0)&&m.terminal(a,ProcessingDiagnostics.Outcome.INVALID,1),"missing start no invented elapsed");
        s=m.snapshot().stage(t);
        check(s.firstChunks==2&&s.firstChunkLatency.samples==1&&s.terminalLatency.samples==0&&s.invalidClock==3,"negative start measured only as invalid");
        a=begin(m,t,50);check(m.chunk(a,49)&&m.chunk(a,55)&&m.terminal(a,ProcessingDiagnostics.Outcome.COMPLETE,55),"first invalid cannot be retroactively timed");
        s=m.snapshot().stage(t);
        check(s.firstChunks==3&&s.firstChunkLatency.samples==1&&s.terminalLatency.samples==1&&s.terminalLatency.totalMs==5,"clock sample semantics");
        check(!m.occupancy(t,-1,2)&&!m.signal(t,ProcessingDiagnostics.Signal.BACKPRESSURE,-4),"reject negative measurements");
        check(m.snapshot().stage(t).invalidMeasurement==2,"invalid measurements counted");
        check(ProcessingDiagnostics.saturatingAdd(Long.MAX_VALUE-1,4)==Long.MAX_VALUE
            &&ProcessingDiagnostics.saturatingAdd(0,4)==4,"bounded addition");
        boolean negativeRejected=false;
        try{ProcessingDiagnostics.saturatingAdd(-1,2);}catch(IllegalArgumentException invalid){negativeRejected=true;}
        check(negativeRejected,"negative saturating arithmetic rejected");
        m.reset();
        check(m.signal(t,ProcessingDiagnostics.Signal.BACKPRESSURE,Long.MAX_VALUE-1)
            &&m.signal(t,ProcessingDiagnostics.Signal.BACKPRESSURE,20),"bulk count saturation");
        s=m.snapshot().stage(t);
        check(signal(s,ProcessingDiagnostics.Signal.BACKPRESSURE)==Long.MAX_VALUE,"counter cannot wrap");
        a=begin(m,t,0);m.chunk(a,Long.MAX_VALUE-1);m.terminal(a,ProcessingDiagnostics.Outcome.OVERFLOW,Long.MAX_VALUE-1);
        a=begin(m,t,0);m.chunk(a,20);m.terminal(a,ProcessingDiagnostics.Outcome.OVERLOADED,30);
        s=m.snapshot().stage(t);
        check(s.firstChunkLatency.totalMs==Long.MAX_VALUE&&s.firstChunkLatency.totalSaturated,"first duration sum saturated");
        check(s.terminalLatency.totalMs==Long.MAX_VALUE&&s.terminalLatency.totalSaturated
            &&s.terminalLatency.samples==2&&s.terminalLatency.maxMs==Long.MAX_VALUE-1,"terminal saturation no wrap");
        check(s.firstChunkLatency.buckets.get(ProcessingDiagnostics.LatencyBucket.GT_30_S)==1,"huge timing bounded bucket");
        check(outcome(s,ProcessingDiagnostics.Outcome.OVERFLOW)==1&&outcome(s,ProcessingDiagnostics.Outcome.OVERLOADED)==1,"distinct terminal outcomes");
    }
    private static void concurrency()throws Exception{
        ProcessingDiagnostics m=new ProcessingDiagnostics();
        ProcessingDiagnostics.Stage stage=ProcessingDiagnostics.Stage.RENDER;
        int workers=6,loops=400;
        ExecutorService pool=Executors.newFixedThreadPool(workers);
        try{
            CountDownLatch allStarted=new CountDownLatch(workers),go=new CountDownLatch(1);
            List<Future<?>> tasks=new ArrayList<>();
            for(int w=0;w<workers;w++)tasks.add(pool.submit(()->{
                ProcessingDiagnostics.Operation first=m.begin(stage,0);
                allStarted.countDown();
                try{if(!go.await(5,TimeUnit.SECONDS))throw new AssertionError("barrier");}catch(InterruptedException e){throw new AssertionError(e);}
                if(!m.terminal(first,ProcessingDiagnostics.Outcome.COMPLETE,1))throw new AssertionError("terminal");
                for(int i=0;i<loops;i++){
                    ProcessingDiagnostics.Operation op=m.begin(stage,10);
                    if(!m.chunk(op,11)||!m.signal(op,ProcessingDiagnostics.Signal.BACKPRESSURE)
                        ||!m.terminal(op,ProcessingDiagnostics.Outcome.COMPLETE,12))throw new AssertionError("concurrent operation");
                    m.occupancy(stage,i,i*3L);
                    ProcessingDiagnostics.Snapshot snapshot=m.snapshot();
                    if(snapshot.stage(stage).active<0)throw new AssertionError("active");
                }
            }));
            check(allStarted.await(5,TimeUnit.SECONDS),"all operations opened concurrently");
            check(m.snapshot().stage(stage).active==workers,"simultaneous active exact");go.countDown();
            for(Future<?> future:tasks)future.get(10,TimeUnit.SECONDS);
            ProcessingDiagnostics.StageSnapshot s=m.snapshot().stage(stage);
            check(s.started==workers*(loops+1)&&s.terminals==s.started&&s.active==0&&s.activeHighWater>=workers,"concurrent exact aggregate");
            check(s.chunks==workers*loops&&s.firstChunks==s.chunks&&signal(s,ProcessingDiagnostics.Signal.BACKPRESSURE)==s.chunks,"no lost concurrent increments");
            check(s.pendingItemsHighWater==loops-1&&s.pendingBytesHighWater==(loops-1)*3L,"concurrent high water");
            ProcessingDiagnostics.Operation contested=m.begin(stage,10);
            CountDownLatch gate=new CountDownLatch(1);
            Future<Boolean> one=pool.submit(()->{gate.await();return m.terminal(contested,ProcessingDiagnostics.Outcome.COMPLETE,11);});
            Future<Boolean> two=pool.submit(()->{gate.await();return m.terminal(contested,ProcessingDiagnostics.Outcome.CANCELLED,11);});
            gate.countDown();check(one.get()^two.get(),"concurrent duplicate terminal counted once");
            check(m.snapshot().stage(stage).terminals==s.terminals+1,"one terminal only");
            ProcessingDiagnostics.Operation stale=m.begin(stage,100);m.reset();
            Future<Boolean> late=pool.submit(()->m.chunk(stale,101));
            check(!late.get()&&m.snapshot().stage(stage).started==0,"concurrent stale after reset rejected");
        }finally{pool.shutdownNow();}
    }
    private static void privacyShape(){
        // No API accepts arbitrary labels, raw data, URLs, identifiers or an event map.
        for(Method method:ProcessingDiagnostics.class.getDeclaredMethods()){
            for(Class<?> parameter:method.getParameterTypes()){
                check(parameter!=String.class&&parameter!=UUID.class&&parameter!=java.net.URL.class
                    &&parameter!=byte[].class&&parameter!=char[].class,"no raw data method parameter");
            }
        }
        for(Class<?> snapshot:new Class<?>[]{ProcessingDiagnostics.Snapshot.class,ProcessingDiagnostics.StageSnapshot.class,ProcessingDiagnostics.LatencySnapshot.class}){
            for(Field field:snapshot.getDeclaredFields()){
                Class<?> type=field.getType();
                check(type.isPrimitive()||type==Map.class||type==ProcessingDiagnostics.LatencySnapshot.class,"aggregate-only snapshot field");
            }
        }
        ProcessingDiagnostics m=new ProcessingDiagnostics();
        check(m.snapshot().stage(ProcessingDiagnostics.Stage.STREAM).firstChunkLatency.samples==0
            &&m.snapshot().stage(ProcessingDiagnostics.Stage.STREAM).firstChunkLatency.minMs==0,"empty latency unambiguous");
        check(m.snapshot().stage(ProcessingDiagnostics.Stage.QUEUE).occupancySamples==0,"unsampled occupancy not claimed live zero");
        m.occupancy(ProcessingDiagnostics.Stage.QUEUE,0,0);
        check(m.snapshot().stage(ProcessingDiagnostics.Stage.QUEUE).occupancySamples==1,"measured empty queue distinguished");
    }
    public static void main(String[] args)throws Exception{
        basic();clocksAndSaturation();concurrency();privacyShape();
        System.out.println(count+" content-free processing diagnostics checks passed");
    }
}
