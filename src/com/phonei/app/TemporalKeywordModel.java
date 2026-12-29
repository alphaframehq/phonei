package com.phonei.app;

import java.util.Arrays;

/** Fixed temporal KWS v2. Int8 weights with float activations; no model-defined operators. */
final class TemporalKeywordModel {
    static final String SCHEMA="phonei-kws-temporal-v2";
    static final int FRAMES=37,CHANNELS=20,FEATURES=740;
    static final int[] WIDTHS={20,24,32,48};
    static final int KERNEL=5,CLASSES=3;
    static final class Conv {
        final int in,out,dilation;
        final byte[] weights;
        final float scale;
        final float[] bias;
        Conv(int in,int out,int dilation,byte[] weights,float scale,float[] bias){
            if(in<1||out<1||(dilation!=1&&dilation!=2&&dilation!=4)||weights==null||weights.length!=KERNEL*in*out
                ||!Float.isFinite(scale)||scale<=0||scale>100||bias==null||bias.length!=out)
                throw new IllegalArgumentException("Invalid fixed temporal convolution");
            for(byte n:weights)if(n==-128)throw new IllegalArgumentException("Symmetric int8 range");
            for(float n:bias)if(!Float.isFinite(n)||Math.abs(n)>10000)throw new IllegalArgumentException("Invalid temporal bias");
            this.in=in;this.out=out;this.dilation=dilation;this.weights=weights.clone();this.scale=scale;this.bias=bias.clone();
        }
        int outFrames(int frames){return frames;}
        float[] apply(float[] x,int frames){
            if(frames<1||x.length!=frames*in)throw new IllegalArgumentException("Temporal input dimensions");
            int steps=frames,pad=(KERNEL-1)*dilation/2;
            float[] y=new float[steps*out];
            for(int t=0;t<steps;t++)for(int c=0;c<out;c++){
                double sum=0;
                for(int k=0;k<KERNEL;k++){
                    int pos=t+k*dilation-pad;if(pos<0||pos>=frames)continue;
                    int at=pos*in,weight=k*in*out+c;
                    for(int i=0;i<in;i++)sum+=x[at+i]*weights[weight+i*out];
                }
                double z=sum*scale+bias[c];if(!Double.isFinite(z)||Math.abs(z)>1e7)throw new IllegalArgumentException("Invalid temporal activation");
                y[t*out+c]=(float)Math.max(0,z);
            }
            return y;
        }
    }
    final float threshold;final int consecutive;
    private final float[] mean,std;
    private final Conv[] conv;
    private final KeywordModel.Layer output;
    TemporalKeywordModel(float[] mean,float[] std,Conv[] conv,KeywordModel.Layer output,float threshold,int consecutive){
        if(mean==null||std==null||mean.length!=FEATURES||std.length!=FEATURES||conv==null||conv.length!=3
            ||output==null||output.in!=96||output.out!=3||!Float.isFinite(threshold)||threshold<.5f||threshold>=1f
            ||consecutive<2||consecutive>5)throw new IllegalArgumentException("Invalid temporal model contract");
        for(int i=0;i<FEATURES;i++)if(!Float.isFinite(mean[i])||Math.abs(mean[i])>1000||!Float.isFinite(std[i])||std[i]<.09999f||std[i]>1000)
            throw new IllegalArgumentException("Invalid temporal normalization");
        for(int i=0;i<3;i++)if(conv[i]==null||conv[i].in!=WIDTHS[i]||conv[i].out!=WIDTHS[i+1]
            ||conv[i].dilation!=(1<<i))throw new IllegalArgumentException("Invalid temporal layer dimensions");
        this.mean=mean.clone();this.std=std.clone();this.conv=conv.clone();this.output=output;
        this.threshold=threshold;this.consecutive=consecutive;
    }
    float[] logits(float[] pooled){
        if(pooled==null||pooled.length!=FEATURES)throw new IllegalArgumentException("Expected fixed pooled frontend");
        float[] x=new float[FEATURES],summary=new float[96];
        try{
            for(int i=0;i<x.length;i++){
                if(!Float.isFinite(pooled[i]))throw new IllegalArgumentException("Invalid feature");
                x[i]=Math.max(-8,Math.min(8,(pooled[i]-mean[i])/std[i]));
            }
            int frames=FRAMES;
            for(Conv layer:conv){float[] next=layer.apply(x,frames);Arrays.fill(x,0);x=next;frames=layer.outFrames(frames);}
            for(int c=0;c<48;c++){
                double sum=0;float max=Float.NEGATIVE_INFINITY;
                for(int t=0;t<frames;t++){float v=x[t*48+c];sum+=v;max=Math.max(v,max);}
                summary[c]=(float)(sum/frames);summary[48+c]=max;
            }
            return output.apply(summary,false);
        }finally{Arrays.fill(x,0);Arrays.fill(summary,0);}
    }
    float[] probabilities(float[] pooled){
        float[] x=logits(pooled);
        try{
            double max=Math.max(x[0],Math.max(x[1],x[2])),total=0;
            for(int i=0;i<3;i++){x[i]=(float)Math.exp(x[i]-max);total+=x[i];}
            return new float[]{(float)(x[0]/total),(float)(x[1]/total),(float)(x[2]/total)};
        }finally{Arrays.fill(x,0);}
    }
    static final class MatchGate{
        private final TemporalKeywordModel model;private int count;
        MatchGate(TemporalKeywordModel model){this.model=model;}
        boolean accept(float[] pooled){
            float[] p=model.probabilities(pooled);
            try{
                if(p[0]>=model.threshold&&p[0]>p[1]&&p[0]>p[2]){
                    if(++count>=model.consecutive){count=0;return true;}
                }else count=0;
                return false;
            }finally{Arrays.fill(p,0);}
        }
        void reset(){count=0;}
    }
}
