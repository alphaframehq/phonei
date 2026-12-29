package com.phonei.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class WakeStreamTest {
    private static final int FRAME=WakeFeatures.FRAME;
    private static final int[] FULL={FRAME};
    private static final int[] PARTIAL={1,77,0,319,15,110,299,2};
    private static int checks;

    public static void main(String[] args){
        short[] phrase=pattern(50);
        short[] quiet=new short[14*FRAME];
        short[] session=join(new short[8*FRAME],phrase,quiet);
        List<float[]> full=scan(session,FULL), partial=scan(session,PARTIAL);
        check(full.size()==1&&partial.size()==1,"one candidate using either read size");
        check(Arrays.equals(full.get(0),partial.get(0)),"partial reads preserve every feature");
        check(Arrays.equals(partial.get(0),WakeFeatures.encode(phrase,phrase.length)),"leading and trailing silence excluded");
        check(WakeFeatures.matches(partial.get(0),new float[][]{full.get(0),full.get(0),full.get(0)}),
            "existing enrollment templates still match");
        check(scan(new short[200*FRAME],PARTIAL).isEmpty(),"silence never emits a candidate");
        check(scan(join(pattern(7),quiet),PARTIAL).isEmpty(),"short burst is rejected");
        check(scan(join(pattern(151),new short[10*FRAME],phrase,quiet),PARTIAL).isEmpty(),
            "overlong sound is discarded through the next true silence gap");
        List<float[]> recovered=scan(join(pattern(151),quiet,phrase,quiet),PARTIAL);
        check(recovered.size()==1&&Arrays.equals(recovered.get(0),partial.get(0)),"next valid phrase after quiet still works");
        try(WakeFeatures.Stream stream=new WakeFeatures.Stream()){
            stream.accept(phrase,FRAME-1);
            stream.close();
            List<float[]> fresh=feed(stream,join(phrase,quiet),PARTIAL);
            check(fresh.size()==1&&Arrays.equals(fresh.get(0),partial.get(0)),"reset discards partial PCM");
        }
        check(WakeLaunchPolicy.entry(true,true)==WakeLaunchPolicy.Entry.TRAINED,"trained row uses acoustic wake");
        check(WakeLaunchPolicy.entry(true,false)==WakeLaunchPolicy.Entry.SYSTEM_TEST,"untrained row uses one-shot test");
        check(WakeLaunchPolicy.entry(false,true)==WakeLaunchPolicy.Entry.UNAVAILABLE,"no local recognizer, no wake entry");
        check(WakeLaunchPolicy.visible(true,true,true,true),"unlocked interactive foreground Home accepted");
        for(int missing=0;missing<4;missing++){
            boolean[] state={true,true,true,true};
            state[missing]=false;
            check(!WakeLaunchPolicy.visible(state[0],state[1],state[2],state[3]),"blocked capture without foreground gate "+missing);
            check(!WakeLaunchPolicy.transcribe(state[0],state[1],state[2],state[3]),"blocked asynchronous handoff without gate "+missing);
        }
        check(WakeLaunchPolicy.transcribe(true,true,true,true),"matching active candidate may start local transcription");
        System.out.println(checks+" foreground wake stream and launch-policy checks passed");
    }

    private static List<float[]> scan(short[] pcm,int[] sizes){
        try(WakeFeatures.Stream stream=new WakeFeatures.Stream()){return feed(stream,pcm,sizes);}
    }

    private static List<float[]> feed(WakeFeatures.Stream stream,short[] pcm,int[] sizes){
        List<float[]> result=new ArrayList<>();
        short[] chunk=new short[FRAME];
        for(int first=0,i=0;first<pcm.length;i++){
            int count=Math.min(sizes[i%sizes.length],pcm.length-first);
            Arrays.fill(chunk,Short.MAX_VALUE); // The unused tail must never affect detection.
            System.arraycopy(pcm,first,chunk,0,count);
            float[] candidate=stream.accept(chunk,count);
            if(candidate!=null)result.add(candidate);
            first+=count;
        }
        return result;
    }

    private static short[] pattern(int frames){
        short[] out=new short[frames*FRAME];
        for(int i=0;i<out.length;i++){
            int frequency=(i/FRAME)%3==0?450:((i/FRAME)%3==1?900:1550);
            out[i]=(short)Math.round(2500*Math.sin(2*Math.PI*frequency*i/WakeFeatures.RATE));
        }
        return out;
    }

    private static short[] join(short[]... arrays){
        int length=0;
        for(short[] array:arrays)length+=array.length;
        short[] joined=new short[length];
        int offset=0;
        for(short[] array:arrays){System.arraycopy(array,0,joined,offset,array.length);offset+=array.length;}
        return joined;
    }

    private static void check(boolean condition,String message){
        if(!condition)throw new AssertionError(message);
        checks++;
    }
}
