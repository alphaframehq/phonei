package com.phonei.app;

import java.util.Arrays;

/** Lightweight prototype for a personal wake phrase: normalized short-time spectral features.
 * This is not speaker authentication or a general keyword model. */
final class WakeFeatures {
    static final int RATE=16000, FRAME=320, BANDS=10, STEPS=24;
    private static final int[] FREQ={180,300,450,650,900,1200,1550,1950,2450,3150};
    private static final double[] WINDOW=new double[FRAME],COEFF=new double[BANDS];
    static{
        for(int i=0;i<FRAME;i++)WINDOW[i]=.5-.5*Math.cos(2*Math.PI*i/(FRAME-1));
        for(int b=0;b<BANDS;b++)COEFF[b]=2*Math.cos(2*Math.PI*FREQ[b]/RATE);
    }
    static double rms(short[] samples,int offset){
        double e=0;for(int i=offset;i<offset+FRAME;i++){double v=samples[i];e+=v*v;}return Math.sqrt(e/FRAME);
    }
    static float[] encode(short[] samples,int length){
        int frames=length/FRAME;if(frames<18||frames>150)return null;
        double[] energy=new double[frames];double max=0;
        for(int i=0;i<frames;i++){energy[i]=rms(samples,i*FRAME);max=Math.max(max,energy[i]);}
        if(max<230)return null;
        double threshold=Math.max(100,max*.08);
        int start=0,end=frames-1;while(start<frames&&energy[start]<threshold)start++;while(end>=start&&energy[end]<threshold)end--;
        if(end-start<16||end-start>125)return null;
        float[] features=new float[STEPS*BANDS+1];features[0]=(end-start+1)*.02f;
        for(int step=0;step<STEPS;step++){
            int frame=start+Math.round((end-start)*step/(float)(STEPS-1));int off=frame*FRAME;
            double[] bands=new double[BANDS];double mean=0;
            for(int b=0;b<BANDS;b++){
                double x=0,y=0;
                for(int i=0;i<FRAME;i++){double z=samples[off+i]*WINDOW[i]+COEFF[b]*x-y;y=x;x=z;}
                bands[b]=Math.log(1+Math.max(0,x*x+y*y-COEFF[b]*x*y));mean+=bands[b];
            }
            mean/=BANDS;
            double norm=0;for(int b=0;b<BANDS;b++){bands[b]-=mean;norm+=bands[b]*bands[b];}norm=Math.sqrt(Math.max(norm,1));
            for(int b=0;b<BANDS;b++)features[1+step*BANDS+b]=(float)(bands[b]/norm);
        }
        return features;
    }
    static double distance(float[] a,float[] b){
        if(a==null||b==null||a.length!=STEPS*BANDS+1||b.length!=a.length||a[0]<=0||b[0]<=0)return Double.POSITIVE_INFINITY;
        double ratio=Math.max(a[0],b[0])/Math.min(a[0],b[0]);
        if(ratio>1.6)return Double.POSITIVE_INFINITY;
        double sum=0;for(int i=1;i<a.length;i++){double d=a[i]-b[i];if(!Double.isFinite(d))return Double.POSITIVE_INFINITY;sum+=d*d;}
        return sum/STEPS+0.25*Math.abs(Math.log(ratio));
    }
    static boolean matches(float[] input,float[][] samples){
        if(samples.length!=3)return false;
        double first=Double.POSITIVE_INFINITY,second=Double.POSITIVE_INFINITY;
        for(float[] sample:samples){double d=distance(input,sample);if(d<first){second=first;first=d;}else if(d<second)second=d;}
        // Require agreement with at least two recordings, not only the closest.
        return first<.22&&second<.34;
    }
    /** Owns only bounded, ephemeral PCM. The recorder may return fewer samples than requested. */
    static final class Stream implements AutoCloseable {
        private static final int MAX_FRAMES=145, END_GAP=14, MIN_VOICED=12;
        private final short[] frame=new short[FRAME], segment=new short[FRAME*MAX_FRAMES];
        private int filled,used,silent,voiced;
        private boolean dropping;
        private double noise=85;

        // The recorder reads at most one frame at a time; a read may end mid-frame.
        float[] accept(short[] chunk,int count){
            if(chunk==null||count<0||count>FRAME||count>chunk.length)throw new IllegalArgumentException("Invalid PCM count");
            int copied=Math.min(count,FRAME-filled);
            System.arraycopy(chunk,0,frame,filled,copied);
            filled+=copied;
            if(filled<FRAME)return null;
            float[] candidate=consumeFrame();
            filled=count-copied;
            System.arraycopy(chunk,copied,frame,0,filled);
            Arrays.fill(frame,filled,FRAME,(short)0);
            return candidate;
        }

        private float[] consumeFrame(){
            double energy=rms(frame,0);
            boolean speaking=energy>Math.max(180,noise*3);
            int gap=speaking?0:silent+1;
            if(dropping){
                if(gap>=END_GAP){dropping=false;silent=0;}else silent=gap;
                return null;
            }
            if(used==0&&!speaking){noise=Math.min(450,noise*.94+energy*.06);return null;}
            if(used==segment.length){
                clearSegment();
                // Do not treat the tail of a continuous sound as a new wake phrase.
                dropping=gap<END_GAP;
                silent=dropping?gap:0;
                return null;
            }
            System.arraycopy(frame,0,segment,used,FRAME);
            used+=FRAME;
            if(speaking)voiced++;
            silent=gap;
            if(silent<END_GAP)return null;
            float[] candidate=voiced>=MIN_VOICED?encode(segment,used):null;
            clearSegment();
            return candidate;
        }

        private void clearSegment(){
            Arrays.fill(segment,0,used,(short)0);
            used=silent=voiced=0;
        }

        @Override public void close(){
            clearSegment();
            Arrays.fill(frame,(short)0);
            filled=0;
            dropping=false;
            noise=85;
        }
    }
}
