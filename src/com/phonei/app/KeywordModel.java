package com.phonei.app;

import java.util.Arrays;

/** Fixed v1 architecture; no downloaded operators, code, dynamic shapes or reflection. */
final class KeywordModel {
    static final String SCHEMA="phonei-kws-mlp-v1";
    static final int[] DIMS={740,64,32,3};
    static final int WAKE=0,UNKNOWN=1,SILENCE=2;
    static final class Layer{
        final int in,out;
        final byte[] weights;
        final float scale;
        final float[] bias;
        Layer(int in,int out,byte[] weights,float scale,float[] bias){
            if(in<=0||out<=0||weights==null||weights.length!=in*out||bias==null||bias.length!=out
                ||!Float.isFinite(scale)||scale<=0||scale>100)throw new IllegalArgumentException("Invalid quantized layer");
            for(byte n:weights)if(n==-128)throw new IllegalArgumentException("Symmetric int8 requires -127..127");
            for(float n:bias)if(!Float.isFinite(n)||Math.abs(n)>10000)throw new IllegalArgumentException("Invalid bias");
            this.in=in;this.out=out;this.weights=weights.clone();this.scale=scale;this.bias=bias.clone();
        }
        float[] apply(float[] x,boolean relu){
            if(x.length!=in)throw new IllegalArgumentException("Layer shape mismatch");
            float[] y=new float[out];
            for(int j=0;j<out;j++){
                double sum=0;for(int i=0;i<in;i++)sum+=x[i]*weights[i*out+j];
                double z=sum*scale+bias[j];if(!Double.isFinite(z)||Math.abs(z)>1e7)throw new IllegalArgumentException("Invalid activation");
                y[j]=(float)(relu?Math.max(0,z):z);
            }
            return y;
        }
    }
    final float threshold;
    final int consecutive;
    private final float[] mean,std;
    private final Layer[] layers;
    KeywordModel(float[] mean,float[] std,Layer[] layers,float threshold,int consecutive){
        if(mean==null||std==null||mean.length!=DIMS[0]||std.length!=DIMS[0]||layers==null||layers.length!=3
            ||!Float.isFinite(threshold)||threshold<.5f||threshold>=1f||consecutive<2||consecutive>5)
            throw new IllegalArgumentException("Invalid model contract");
        for(int i=0;i<mean.length;i++)if(!Float.isFinite(mean[i])||Math.abs(mean[i])>1000||!Float.isFinite(std[i])||std[i]<.09999f||std[i]>1000)
            throw new IllegalArgumentException("Invalid feature normalization");
        for(int i=0;i<layers.length;i++)if(layers[i]==null||layers[i].in!=DIMS[i]||layers[i].out!=DIMS[i+1])
            throw new IllegalArgumentException("Invalid layer dimensions");
        this.mean=mean.clone();this.std=std.clone();this.layers=layers.clone();this.threshold=threshold;this.consecutive=consecutive;
    }
    float[] logits(float[] pooled){
        if(pooled==null||pooled.length!=DIMS[0])throw new IllegalArgumentException("Expected 740 pooled features");
        float[] x=new float[pooled.length];
        try{
            for(int i=0;i<x.length;i++){
                if(!Float.isFinite(pooled[i]))throw new IllegalArgumentException("Invalid input feature");
                x[i]=Math.max(-8,Math.min(8,(pooled[i]-mean[i])/std[i]));
            }
            for(int i=0;i<layers.length;i++){float[] next=layers[i].apply(x,i<layers.length-1);Arrays.fill(x,0);x=next;}
            return x.clone();
        }finally{Arrays.fill(x,0);}
    }
    float[] probabilities(float[] pooled){
        float[] x=logits(pooled);
        try{
            double max=Math.max(x[0],Math.max(x[1],x[2])),total=0;
            for(int i=0;i<x.length;i++){x[i]=(float)Math.exp(x[i]-max);total+=x[i];}
            float[] result=new float[3];for(int i=0;i<3;i++)result[i]=(float)(x[i]/total);
            return result;
        }finally{Arrays.fill(x,0);}
    }
    static final class MatchGate{
        private final KeywordModel model;
        private int count;
        MatchGate(KeywordModel model){this.model=model;}
        boolean accept(float[] pooled){
            float[] p=model.probabilities(pooled);
            try{
                if(p[WAKE]>=model.threshold&&p[WAKE]>p[UNKNOWN]&&p[WAKE]>p[SILENCE]){
                    if(++count>=model.consecutive){count=0;return true;}
                }else count=0;
                return false;
            }finally{Arrays.fill(p,0);}
        }
        void reset(){count=0;}
    }
}
