package com.phonei.app;
import java.io.*;

/** Independent actual trained cross-language comparison. Data-only fixture from Python exporter. */
public final class TrainedKeywordParity {
    static float[] floats(DataInputStream in,int n)throws IOException{
        float[] a=new float[n];for(int i=0;i<n;i++)a[i]=in.readFloat();return a;
    }
    static byte[] bytes(DataInputStream in,int n)throws IOException{byte[] b=new byte[n];in.readFully(b);return b;}
    static void near(float[] a,float[] b,double tolerance,String label){
        if(a.length!=b.length)throw new AssertionError("Shape mismatch "+label);
        double max=0,mean=0;
        for(int i=0;i<a.length;i++){double d=Math.abs(a[i]-b[i]);if(!Double.isFinite(d))throw new AssertionError("Invalid "+label);max=Math.max(max,d);mean+=d;}
        System.out.println(label+" maxAbs="+max+" meanAbs="+mean/a.length);
        if(max>tolerance)throw new AssertionError(label+" exceeds "+tolerance);
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=1)throw new IllegalArgumentException("Expected data-only converted fixture file");
        try(DataInputStream in=new DataInputStream(new FileInputStream(args[0]))){
            int version=in.readInt();boolean quality=in.readBoolean();
            float[] mean=floats(in,740),std=floats(in,740);
            KeywordModel m=null;TemporalKeywordModel temporal=null;
            if(version==1){
                int[] dims={740,64,32,3};KeywordModel.Layer[] layers=new KeywordModel.Layer[3];
                for(int i=0;i<3;i++){
                    float scale=in.readFloat();layers[i]=new KeywordModel.Layer(dims[i],dims[i+1],bytes(in,dims[i]*dims[i+1]),scale,floats(in,dims[i+1]));
                }
                m=new KeywordModel(mean,std,layers,in.readFloat(),in.readInt());
            }else if(version==2){
                int[] dims={20,24,32,48};TemporalKeywordModel.Conv[] conv=new TemporalKeywordModel.Conv[3];
                for(int i=0;i<3;i++){
                    float scale=in.readFloat();conv[i]=new TemporalKeywordModel.Conv(dims[i],dims[i+1],1<<i,
                        bytes(in,5*dims[i]*dims[i+1]),scale,floats(in,dims[i+1]));
                }
                float scale=in.readFloat();KeywordModel.Layer output=new KeywordModel.Layer(96,3,bytes(in,96*3),scale,floats(in,3));
                temporal=new TemporalKeywordModel(mean,std,conv,output,in.readFloat(),in.readInt());
            }else throw new IllegalArgumentException("Unknown model fixture version");
            short[] pcm=new short[24000];for(int i=0;i<pcm.length;i++)pcm[i]=in.readShort();
            float[] golden=floats(in,740),logits=floats(in,3),probs=floats(in,3),pooled=KeywordFrontend.features(pcm);
            near(pooled,golden,.002,"Java vs Python pooled");
            near(version==1?m.logits(pooled):temporal.logits(pooled),logits,.005,"Java vs Python logits");
            near(version==1?m.probabilities(pooled):temporal.probabilities(pooled),probs,.001,"Java vs Python probabilities");
            if(in.read()!=-1)throw new AssertionError("Trailing fixture data");
            System.out.println("Trained synthetic fixture parity passes; synthetic quality gate="+quality+"; no activation by test.");
        }
    }
}
