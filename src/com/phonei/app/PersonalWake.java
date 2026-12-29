package com.phonei.app;
import android.media.*;
import android.os.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/** User-started, bounded foreground recording. No raw audio leaves the recorder. */
final class PersonalWake implements AutoCloseable {
    interface Reply{void done(float[] features,boolean heard);}
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile int generation;
    private volatile AudioRecord active;
    private volatile Future<?> job;
    void start(float[][] templates,Reply callback){
        cancel();final int id=++generation;final boolean enrollment=templates==null;
        job=worker.submit(()->{
            AudioRecord record=null;float[] found=null;boolean heard=false;
            short[] chunk=new short[WakeFeatures.FRAME];
            try(WakeFeatures.Stream stream=new WakeFeatures.Stream()){
                int min=AudioRecord.getMinBufferSize(WakeFeatures.RATE,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
                if(min<=0||id!=generation)throw new IllegalStateException();
                record=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,WakeFeatures.RATE,AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,Math.max(min,WakeFeatures.FRAME*8));
                active=record;if(id!=generation||record.getState()!=AudioRecord.STATE_INITIALIZED)throw new IllegalStateException();
                record.startRecording();
                if(record.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IllegalStateException();
                long until=SystemClock.elapsedRealtime()+(enrollment?8000:60000);
                while(id==generation&&!Thread.currentThread().isInterrupted()&&SystemClock.elapsedRealtime()<until){
                    int count=record.read(chunk,0,chunk.length);
                    if(count<0)break;
                    if(count==0){SystemClock.sleep(10);continue;}
                    if(id!=generation||SystemClock.elapsedRealtime()>=until)break;
                    float[] candidate=stream.accept(chunk,count);
                    if(candidate!=null&&(enrollment||WakeFeatures.matches(candidate,templates))){
                        found=candidate;heard=true;break;
                    }
                }
            }catch(RuntimeException ignored){}finally{
                Arrays.fill(chunk,(short)0);
                if(record!=null){
                    try{record.stop();}catch(RuntimeException ignored){}
                    try{record.release();}catch(RuntimeException ignored){}
                }
                if(active==record)active=null;
            }
            final float[] features=found;final boolean ok=heard;
            main.post(()->{if(id==generation)callback.done(features,ok);});
        });
    }
    static float[][] load(LocalStore store){
        try{
            JSONArray outer=new JSONArray(store.str("wakeTemplates","[]"));if(outer.length()!=3)return new float[0][];
            float[][] result=new float[3][];
            for(int i=0;i<3;i++){
                JSONArray row=outer.getJSONArray(i);if(row.length()!=WakeFeatures.STEPS*WakeFeatures.BANDS+1)return new float[0][];
                result[i]=new float[row.length()];for(int j=0;j<row.length();j++)result[i][j]=(float)row.getDouble(j);
            }
            return result;
        }catch(JSONException e){return new float[0][];}
    }
    static boolean save(LocalStore store,List<float[]> samples){
        if(samples.size()!=3)return false;
        // Reject wildly inconsistent recordings instead of broadening the detector threshold.
        if(WakeFeatures.distance(samples.get(0),samples.get(1))>.48||WakeFeatures.distance(samples.get(1),samples.get(2))>.48
            ||WakeFeatures.distance(samples.get(0),samples.get(2))>.48)return false;
        try{
            JSONArray outer=new JSONArray();for(float[] sample:samples){JSONArray a=new JSONArray();for(float n:sample)a.put((double)n);outer.put(a);}
            store.set("wakeTemplates",outer.toString());return true;
        }catch(JSONException e){return false;}
    }
    boolean busy(){Future<?> current=job;return active!=null||(current!=null&&!current.isDone());}
    void cancel(){
        generation++;AudioRecord r=active;
        if(r!=null)try{r.stop();}catch(RuntimeException ignored){}
        if(job!=null)job.cancel(true);
    }
    public void close(){cancel();worker.shutdownNow();}
}
