package com.phonei.app;

import java.util.*;

/**
 * In-memory content-free aggregate processing metrics. No text/audio/URL,
 * credential, request/user identity, event log, transport or persistence API.
 * Operations are caller-owned opaque timing handles; no per-operation map.
 */
final class ProcessingDiagnostics {
    enum Stage { QUEUE, STREAM, RENDER, TTS }
    enum Outcome { COMPLETE, CANCELLED, ERROR, TIMEOUT, LIMIT, OVERFLOW, OVERLOADED,
        INCOMPLETE, REFUSAL, INVALID, UNAVAILABLE, RATE_LIMIT, STALE, DENIED, SOURCE_FAILED }
    /** Observations are separate from terminal outcomes; not mutually exclusive. */
    enum Signal { BACKPRESSURE, OVERFLOW, TIMEOUT, OVERLOAD, STALE_CALLBACK, INVALID_EVENT, RETRY_SUPPRESSED }
    enum LatencyBucket {
        LE_10_MS(10), LE_50_MS(50), LE_100_MS(100), LE_250_MS(250), LE_500_MS(500),
        LE_1_S(1000), LE_2_5_S(2500), LE_5_S(5000), LE_10_S(10000), LE_30_S(30000), GT_30_S(Long.MAX_VALUE);
        final long upperMs;
        LatencyBucket(long upperMs){this.upperMs=upperMs;}
    }
    /** No externally readable identifier or timestamp; never retained by helper. */
    static final class Operation {
        private final ProcessingDiagnostics owner;
        private final Object epoch;
        private final Stage stage;
        private final long startedAt;
        private long lastTime;
        private boolean first,closed;
        private Operation(ProcessingDiagnostics owner,Object epoch,Stage stage,long now){
            this.owner=owner;this.epoch=epoch;this.stage=stage;
            startedAt=now;lastTime=now>=0?now:-1;
        }
    }
    static final class LatencySnapshot {
        final long samples,totalMs,minMs,maxMs;
        /** True if exact cumulative duration exceeded the bounded long total. */
        final boolean totalSaturated;
        /** Exclusive bucket counts; fixed enum labels, no raw samples. */
        final Map<LatencyBucket,Long> buckets;
        private LatencySnapshot(Latency value){
            samples=value.samples;totalMs=value.total;minMs=samples==0?0:value.min;
            maxMs=value.max;totalSaturated=value.saturated;
            buckets=fixedMap(LatencyBucket.class,LatencyBucket.values(),value.buckets);
        }
    }
    static final class StageSnapshot {
        final long started,active,activeHighWater,chunks,firstChunks,terminals;
        final long occupancySamples,pendingItems,pendingBytes,pendingItemsHighWater,pendingBytesHighWater;
        final long invalidClock,invalidMeasurement;
        final Map<Outcome,Long> outcomes;
        final Map<Signal,Long> signals;
        final LatencySnapshot firstChunkLatency,terminalLatency;
        private StageSnapshot(StageStats value){
            started=value.started;active=value.active;activeHighWater=value.activeHighWater;
            chunks=value.chunks;firstChunks=value.firstChunks;terminals=value.terminals;
            occupancySamples=value.occupancySamples;pendingItems=value.pendingItems;pendingBytes=value.pendingBytes;
            pendingItemsHighWater=value.pendingItemsHighWater;pendingBytesHighWater=value.pendingBytesHighWater;
            invalidClock=value.invalidClock;invalidMeasurement=value.invalidMeasurement;
            outcomes=fixedMap(Outcome.class,Outcome.values(),value.outcomes);
            signals=fixedMap(Signal.class,Signal.values(),value.signals);
            firstChunkLatency=new LatencySnapshot(value.firstLatency);
            terminalLatency=new LatencySnapshot(value.terminalLatency);
        }
    }
    static final class Snapshot {
        /** Only fixed stages and immutable aggregate values; no absolute times or identities. */
        final Map<Stage,StageSnapshot> stages;
        private Snapshot(StageStats[] stats){
            EnumMap<Stage,StageSnapshot> copy=new EnumMap<>(Stage.class);
            for(Stage stage:Stage.values())copy.put(stage,new StageSnapshot(stats[stage.ordinal()]));
            stages=Collections.unmodifiableMap(copy);
        }
        StageSnapshot stage(Stage stage){return stages.get(stage);}
    }
    private static final class Latency {
        long samples,total,min=Long.MAX_VALUE,max;
        boolean saturated;
        final long[] buckets=new long[LatencyBucket.values().length];
        void add(long duration){
            samples=increment(samples);
            if(duration>Long.MAX_VALUE-total)saturated=true;
            total=saturatingAdd(total,duration);min=Math.min(min,duration);max=Math.max(max,duration);
            for(LatencyBucket bucket:LatencyBucket.values())if(duration<=bucket.upperMs){
                int index=bucket.ordinal();buckets[index]=increment(buckets[index]);break;
            }
        }
    }
    private static final class StageStats {
        long started,active,activeHighWater,chunks,firstChunks,terminals;
        long occupancySamples,pendingItems,pendingBytes,pendingItemsHighWater,pendingBytesHighWater;
        long invalidClock,invalidMeasurement;
        final long[] outcomes=new long[Outcome.values().length],signals=new long[Signal.values().length];
        final Latency firstLatency=new Latency(),terminalLatency=new Latency();
    }
    private Object epoch=new Object();
    private StageStats[] stats=fresh();
    private static StageStats[] fresh(){
        StageStats[] result=new StageStats[Stage.values().length];
        for(int i=0;i<result.length;i++)result[i]=new StageStats();
        return result;
    }
    /** Count admission/start even with an invalid clock, but do not make up latency. */
    synchronized Operation begin(Stage stage,long nowMs){
        if(stage==null)return null;
        StageStats value=stats[stage.ordinal()];
        value.started=increment(value.started);value.active=increment(value.active);
        value.activeHighWater=Math.max(value.activeHighWater,value.active);
        if(nowMs<0)value.invalidClock=increment(value.invalidClock);
        return new Operation(this,epoch,stage,nowMs);
    }
    /** Call only for an actual validated/accepted chunk. The first is counted once. */
    synchronized boolean chunk(Operation operation,long nowMs){
        StageStats value=current(operation);if(value==null)return false;
        boolean timed=validTime(operation,value,nowMs);
        value.chunks=increment(value.chunks);
        if(!operation.first){
            operation.first=true;value.firstChunks=increment(value.firstChunks);
            if(timed)value.firstLatency.add(nowMs-operation.startedAt);
        }
        return true;
    }
    /** Accept at most one terminal outcome even if the clock rolled back. */
    synchronized boolean terminal(Operation operation,Outcome outcome,long nowMs){
        StageStats value=current(operation);
        if(value==null||outcome==null)return false;
        boolean timed=validTime(operation,value,nowMs);
        operation.closed=true;value.terminals=increment(value.terminals);
        if(value.active>0)value.active--;
        int index=outcome.ordinal();value.outcomes[index]=increment(value.outcomes[index]);
        if(timed)value.terminalLatency.add(nowMs-operation.startedAt);
        return true;
    }
    synchronized boolean signal(Operation operation,Signal signal){
        StageStats value=current(operation);
        return value!=null&&record(value,signal,1);
    }
    /** Stage-only observation, e.g. a refused admission when no operation exists.
     * Bulk increments support bounded counter accrual without an event list.
     */
    synchronized boolean signal(Stage stage,Signal signal,long occurrences){
        return stage!=null&&record(stats[stage.ordinal()],signal,occurrences);
    }
    private static boolean record(StageStats value,Signal signal,long count){
        if(signal==null||count<0){value.invalidMeasurement=increment(value.invalidMeasurement);return false;}
        int index=signal.ordinal();value.signals[index]=saturatingAdd(value.signals[index],count);return true;
    }
    /** Last observed aggregate occupancy and high-water marks, not per-request sizes. */
    synchronized boolean occupancy(Stage stage,long pendingItems,long pendingBytes){
        if(stage==null)return false;
        StageStats value=stats[stage.ordinal()];
        if(pendingItems<0||pendingBytes<0){value.invalidMeasurement=increment(value.invalidMeasurement);return false;}
        value.occupancySamples=increment(value.occupancySamples);
        value.pendingItems=pendingItems;value.pendingBytes=pendingBytes;
        value.pendingItemsHighWater=Math.max(value.pendingItemsHighWater,pendingItems);
        value.pendingBytesHighWater=Math.max(value.pendingBytesHighWater,pendingBytes);
        return true;
    }
    synchronized Snapshot snapshot(){return new Snapshot(stats);}
    /** Explicit owner action, not auto-export: pre-reset handles become stale. */
    synchronized void reset(){stats=fresh();epoch=new Object();}
    private StageStats current(Operation operation){
        return operation==null||operation.owner!=this||operation.epoch!=epoch||operation.closed
            ?null:stats[operation.stage.ordinal()];
    }
    private static boolean validTime(Operation operation,StageStats value,long now){
        if(now<0||now<operation.lastTime){
            value.invalidClock=increment(value.invalidClock);return false;
        }
        operation.lastTime=now;
        // A valid later reading cannot repair a missing/invalid start sample.
        return operation.startedAt>=0;
    }
    static long saturatingAdd(long left,long right){
        if(left<0||right<0)throw new IllegalArgumentException("negative metric");
        return right>Long.MAX_VALUE-left?Long.MAX_VALUE:left+right;
    }
    private static long increment(long value){return saturatingAdd(value,1);}
    private static <E extends Enum<E>> Map<E,Long> fixedMap(Class<E> type,E[] values,long[] counts){
        EnumMap<E,Long> copy=new EnumMap<>(type);
        for(E key:values)copy.put(key,counts[key.ordinal()]);
        return Collections.unmodifiableMap(copy);
    }
}
