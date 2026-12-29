package com.phonei.app;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Static native equivalent of Phonei's original 120x120 orb concept, no image/network/animation. */
final class GlowOrb extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ring=new RectF();
    private RadialGradient body;
    private float cx,cy,r;
    GlowOrb(Context context){super(context);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        cx=w/2f;cy=h/2f;r=Math.min(w,h)*58f/120f;
        if(r<=0)return;
        body=new RadialGradient(cx,cy,r,new int[]{0xffb5e5ff,0xff748af9,0xff4236a1,0xff101114},
            new float[]{0f,.45f,.8f,1f},Shader.TileMode.CLAMP);
        float x=r*39f/58f,y=r*22f/58f;
        ring.set(cx-x,cy-y,cx+x,cy+y);
    }
    @Override protected void onDraw(Canvas c){
        if(r<=0)return;
        paint.setStyle(Paint.Style.FILL);paint.setShader(body);c.drawCircle(cx,cy,r,paint);
        paint.setShader(null);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1f,r*1.2f/58f));
        paint.setColor(0xffc8d9ff);c.save();c.rotate(-35,cx,cy);c.drawOval(ring,paint);c.restore();
        paint.setColor(0xff9c9aff);c.save();c.rotate(35,cx,cy);c.drawOval(ring,paint);c.restore();
        paint.setStyle(Paint.Style.FILL);
    }
}
