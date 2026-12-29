package com.phonei.app;
import java.util.Arrays;

public final class KeywordRuntimeTest{
    static int count;
    static void ck(boolean yes,String why){if(!yes)throw new AssertionError(why);count++;}
    static void near(float[] a,float[] b,double e,String why){
        ck(a.length==b.length,why+" shape");
        double max=0;for(int i=0;i<a.length;i++)max=Math.max(max,Math.abs(a[i]-b[i]));ck(max<e,why+" max error "+max);
    }
    private static short[] fixture(){
        short[] s=new short[25600];
        for(int i=0;i<s.length;i++)s[i]=(short)Math.round(1400*Math.sin(2*Math.PI*440*i/16000)+
            (i>3000&&i<13000?900*Math.sin(2*Math.PI*710*i/16000):0));
        return s;
    }
    static KeywordModel model(){
        float[] mean=new float[740],std=new float[740];Arrays.fill(std,1);
        int[] dims={740,64,32,3};KeywordModel.Layer[] layers=new KeywordModel.Layer[3];
        for(int i=0;i<3;i++){byte[] w=new byte[dims[i]*dims[i+1]];w[0]=127;
            layers[i]=new KeywordModel.Layer(dims[i],dims[i+1],w,1f/127,new float[dims[i+1]]);}
        return new KeywordModel(mean,std,layers,.7f,2);
    }
    public static void main(String[] args){
        float[] silence=KeywordFrontend.features(new short[24000]);
        ck(silence.length==740,"pooled dimensions");
        float[] expected=new float[740];Arrays.fill(expected,(float)Math.log(1e-10));near(silence,expected,1e-5,"zero floor");
        short[] signal=fixture();
        float[] direct=KeywordFrontend.features(Arrays.copyOf(signal,24000));
        float[] next=KeywordFrontend.features(Arrays.copyOfRange(signal,1600,25600));
        float[] one=null,two=null;int calls=0,offset=0;
        try(KeywordFrontend.Stream stream=new KeywordFrontend.Stream()){
            int[] pattern={37,320,1,125,319,72};
            while(offset<signal.length){
                int n=Math.min(pattern[calls++%pattern.length],signal.length-offset);
                float[] out=stream.accept(Arrays.copyOfRange(signal,offset,offset+n),n);offset+=n;
                if(out!=null){if(one==null)one=out;else if(two==null)two=out;else throw new AssertionError("Unexpected cadence");}
            }
        }
        ck(one!=null&&two!=null,"initial plus 100ms rolling update");
        near(one,direct,1e-6,"irregular chunk parity");near(two,next,1e-6,"rolling shifted context");
        ck(!Arrays.equals(direct,silence),"nontrivial audio features");
        float[] x=new float[740];x[0]=2;KeywordModel m=model();
        near(m.logits(x),new float[]{2,0,0},1e-5,"input-major int8 dense");
        float p=(float)(Math.exp(2)/(Math.exp(2)+2));near(m.probabilities(x),new float[]{p,(1-p)/2,(1-p)/2},1e-5,"stable softmax");
        x[0]=20;near(m.logits(x),new float[]{8,0,0},1e-5,"normalization clamp");
        KeywordModel.MatchGate gate=new KeywordModel.MatchGate(m);x[0]=2;
        ck(!gate.accept(x)&&gate.accept(x),"two consecutive windows");
        ck(!gate.accept(x),"reset after match");
        x[0]=0;ck(!gate.accept(x),"negative resets threshold");
        x[0]=2;ck(!gate.accept(x)&&gate.accept(x),"retrigger only consecutive");gate.reset();
        x[0]=Float.NaN;boolean bad=false;try{m.probabilities(x);}catch(IllegalArgumentException rejected){bad=true;}ck(bad,"nonfinite rejected");
        bad=false;try{new KeywordModel.Layer(1,1,new byte[]{-128},1,new float[]{0});}catch(IllegalArgumentException rejected){bad=true;}ck(bad,"symmetric quant bounds");
        bad=false;try{new KeywordModel.Layer(1,1,new byte[]{1},Float.POSITIVE_INFINITY,new float[]{0});}catch(IllegalArgumentException rejected){bad=true;}ck(bad,"nonfinite weight scale");
        System.out.println(count+" portable keyword frontend/inference checks passed");
    }
}
