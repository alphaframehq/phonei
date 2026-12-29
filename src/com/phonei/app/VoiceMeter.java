package com.phonei.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Transient visual feedback from the Android recognizer's RMS callbacks.
 * Not raw audio, not persisted, not a calibrated decibel meter. No background animation.
 */
final class VoiceMeter extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private float level;
    private long lastDraw;
    VoiceMeter(Context context,int color){
        super(context);paint.setColor(color);paint.setStrokeCap(Paint.Cap.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void level(float rms){
        if(!Float.isFinite(rms))return;
        long now=android.os.SystemClock.uptimeMillis();if(now-lastDraw<48)return;
        lastDraw=now;float next=Math.max(0,Math.min(1,(rms+2)/12));
        level=level*.55f+next*.45f;setVisibility(VISIBLE);invalidate();
    }
    void hide(){level=0;setVisibility(GONE);}
    @Override protected void onDraw(Canvas canvas){
        float spacing=Math.min(getWidth()/12f,getHeight()*.22f);
        paint.setStrokeWidth(Math.max(2,spacing*.46f));
        float[] shape={.32f,.62f,.84f,.5f,1f,.74f,.42f,.58f,.28f};
        float centerX=getWidth()/2f,centerY=getHeight()/2f;
        for(int i=0;i<shape.length;i++){
            float h=getHeight()*(.08f+level*shape[i]*.72f);
            float x=centerX+(i-4)*spacing;
            canvas.drawLine(x,centerY-h/2,x,centerY+h/2,paint);
        }
    }
}
