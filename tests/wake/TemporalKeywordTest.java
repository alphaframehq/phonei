package com.phonei.app;
import java.util.Arrays;

public final class TemporalKeywordTest{
    static int count;
    static void ck(boolean yes,String why){if(!yes)throw new AssertionError(why);count++;}
    static void near(double a,double b,double tolerance,String why){ck(Math.abs(a-b)<tolerance,why+": "+a+" vs "+b);}
    static TemporalKeywordModel.Conv conv(int in,int out,int dilation,int kernelIndex){
        byte[] w=new byte[5*in*out];w[kernelIndex*in*out]=127;
        return new TemporalKeywordModel.Conv(in,out,dilation,w,1f/127,new float[out]);
    }
    static TemporalKeywordModel model(){
        float[] mean=new float[740],std=new float[740];Arrays.fill(std,1);
        TemporalKeywordModel.Conv[] conv={conv(20,24,1,2),conv(24,32,2,2),conv(32,48,4,2)};
        byte[] output=new byte[96*3];output[0]=127;output[48*3]=127;
        return new TemporalKeywordModel(mean,std,conv,new KeywordModel.Layer(96,3,output,1f/127,new float[3]),.75f,2);
    }
    public static void main(String[] args){
        float[] x=new float[740];x[0]=2;x[40]=4;
        TemporalKeywordModel m=model();float[] logits=m.logits(x);
        near(logits[0],4+6.0/37,1e-5,"mean+max pooling");
        near(logits[1],0,1e-6,"unknown");near(logits[2],0,1e-6,"silence");
        float[] p=m.probabilities(x);near(p[0]+p[1]+p[2],1,1e-6,"softmax normalized");
        ck(p[0]>.95,"expected wake fixture");
        Arrays.fill(x,0);x[2*20]=2;x[8*20]=4;
        near(m.logits(x)[0],logits[0],1e-5,"temporal shift invariant center path");
        TemporalKeywordModel.Conv dilated=conv(1,1,2,0);
        float[] z=dilated.apply(new float[]{1,2,3,4,5},5);near(z[3],0,1e-6,"dilated zero pad");near(z[4],1,1e-6,"dilated kernel position");
        TemporalKeywordModel.Conv edge=conv(1,1,1,0);
        float[] y=edge.apply(new float[]{1,2,3},3);
        near(y[0],0,1e-6,"SAME left pad zero");near(y[1],0,1e-6,"SAME left pad second");near(y[2],1,1e-6,"SAME kernel index");
        TemporalKeywordModel.MatchGate gate=new TemporalKeywordModel.MatchGate(m);
        ck(!gate.accept(x)&&gate.accept(x),"two consecutive score windows");
        ck(!gate.accept(x),"reset after trigger");Arrays.fill(x,0);ck(!gate.accept(x),"negative resets");
        boolean bad=false;try{new TemporalKeywordModel.Conv(1,1,3,new byte[5],1,new float[1]);}catch(IllegalArgumentException e){bad=true;}ck(bad,"reject unknown dilation");
        x[0]=Float.NaN;bad=false;try{m.probabilities(x);}catch(IllegalArgumentException e){bad=true;}ck(bad,"reject nonfinite input");
        System.out.println(count+" temporal keyword runtime checks passed");
    }
}
