package com.phonei.app;

import java.util.Arrays;

/** phonei-kws-mlp-v1: deterministic 16k PCM -> 740 pooled log-mel features. */
final class KeywordFrontend {
    static final int RATE=16000,WINDOW=400,HOP=160,FFT=512,FRAMES=148,MELS=40,SAMPLES=24000,FEATURES=740;
    private static final int BINS=FFT/2+1,FRAME_POOL=4,MEL_POOL=2;
    private static final double[] HANN=new double[WINDOW],COS=new double[FFT/2],SIN=new double[FFT/2];
    private static final double[][] FILTERS=new double[MELS][BINS];
    static{
        for(int i=0;i<WINDOW;i++)HANN[i]=.5-.5*Math.cos(2*Math.PI*i/(WINDOW-1));
        for(int i=0;i<FFT/2;i++){COS[i]=Math.cos(-2*Math.PI*i/FFT);SIN[i]=Math.sin(-2*Math.PI*i/FFT);}
        double low=mel(125),high=mel(7500);double[] hz=new double[MELS+2];
        for(int i=0;i<hz.length;i++)hz[i]=700*(Math.pow(10,(low+(high-low)*i/(hz.length-1))/2595)-1);
        for(int m=0;m<MELS;m++)for(int k=0;k<BINS;k++){
            double f=k*(double)RATE/FFT;
            FILTERS[m][k]=Math.max(0,Math.min((f-hz[m])/(hz[m+1]-hz[m]),(hz[m+2]-f)/(hz[m+2]-hz[m+1])));
        }
    }
    private static double mel(double f){return 2595*Math.log10(1+f/700);}
    private static final class Workspace implements AutoCloseable{
        final double[] real=new double[FFT],imag=new double[FFT],power=new double[BINS];
        void frame(short[] pcm,int offset,boolean ring,float[] dest){
            Arrays.fill(real,0);Arrays.fill(imag,0);
            for(int i=0;i<WINDOW;i++)real[i]=(pcm[ring?(offset+i)%WINDOW:offset+i]/32768.0)*HANN[i];
            // Deterministic in-place radix-2 FFT, no normalization.
            for(int i=1,j=0;i<FFT;i++){
                int bit=FFT>>1;
                while((j&bit)!=0){j^=bit;bit>>=1;}j^=bit;
                if(i<j){double x=real[i];real[i]=real[j];real[j]=x;}
            }
            for(int len=2;len<=FFT;len<<=1){
                int half=len/2,step=FFT/len;
                for(int start=0;start<FFT;start+=len)for(int j=0;j<half;j++){
                    int a=start+j,b=a+half,k=j*step;
                    double re=real[b]*COS[k]-imag[b]*SIN[k],im=real[b]*SIN[k]+imag[b]*COS[k];
                    real[b]=real[a]-re;imag[b]=imag[a]-im;real[a]+=re;imag[a]+=im;
                }
            }
            for(int k=0;k<BINS;k++)power[k]=real[k]*real[k]+imag[k]*imag[k];
            for(int m=0;m<MELS;m++){
                double sum=0;for(int k=0;k<BINS;k++)sum+=power[k]*FILTERS[m][k];
                dest[m]=(float)Math.log(Math.max(1e-10,sum));
            }
        }
        @Override public void close(){Arrays.fill(real,0);Arrays.fill(imag,0);Arrays.fill(power,0);}
    }
    private static float[] pool(float[][] frames,int oldest){
        float[] out=new float[FEATURES];int n=0;
        for(int t=0;t<FRAMES;t+=FRAME_POOL)for(int m=0;m<MELS;m+=MEL_POOL){
            double sum=0;for(int ti=0;ti<FRAME_POOL;ti++)for(int mi=0;mi<MEL_POOL;mi++)
                sum+=frames[(oldest+t+ti)%FRAMES][m+mi];
            out[n++]=(float)(sum/(FRAME_POOL*MEL_POOL));
        }
        return out;
    }
    static float[] features(short[] pcm){
        if(pcm==null||pcm.length!=SAMPLES)throw new IllegalArgumentException("Expected fixed 24000 PCM16 samples");
        float[][] frames=new float[FRAMES][MELS];
        try(Workspace work=new Workspace()){
            for(int i=0;i<FRAMES;i++)work.frame(pcm,i*HOP,false,frames[i]);
            return pool(frames,0);
        }finally{for(float[] row:frames)Arrays.fill(row,0);}
    }
    /** Reuse FFT, rolling audio and feature buffers; evaluate only once per 100ms after initial context. */
    static final class Stream implements AutoCloseable{
        private final short[] pcm=new short[WINDOW];
        private final float[][] frames=new float[FRAMES][MELS];
        private final Workspace work=new Workspace();
        private int cursor,until=WINDOW,head,filled,since;
        private boolean closed;
        float[] accept(short[] chunk,int count){
            if(closed||chunk==null||count<0||count>320||count>chunk.length)throw new IllegalArgumentException("Invalid PCM chunk");
            float[] out=null;
            for(int i=0;i<count;i++){
                pcm[cursor]=chunk[i];cursor=(cursor+1)%WINDOW;
                if(--until>0)continue;
                until=HOP;
                work.frame(pcm,cursor,true,frames[head]);head=(head+1)%FRAMES;
                if(filled<FRAMES){
                    if(++filled==FRAMES){out=pool(frames,head);since=0;}
                }else if(++since==10){out=pool(frames,head);since=0;}
            }
            return out;
        }
        @Override public void close(){
            closed=true;Arrays.fill(pcm,(short)0);for(float[] row:frames)Arrays.fill(row,0);work.close();
            cursor=head=filled=since=0;until=WINDOW;
        }
    }
    private KeywordFrontend(){}
}
