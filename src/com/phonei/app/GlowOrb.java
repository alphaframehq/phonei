package com.phonei.app;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Static original Phonei mark; no network image or continuous rendering loop. */
final class GlowOrb extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private RadialGradient halo,body,shine;
    private float cx,cy,r;
    GlowOrb(Context context){super(context);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        cx=w/2f;cy=h/2f;r=Math.min(w,h)*.30f;
        if(r<=0)return;
        halo=new RadialGradient(cx,cy,r*1.65f,new int[]{0x887b70ff,0x447275ff,0x007275ff},new float[]{0f,.64f,1f},Shader.TileMode.CLAMP);
        body=new RadialGradient(cx-r*.38f,cy-r*.46f,r*1.65f,
            new int[]{0xfff0efff,0xff8bb8ff,0xff6269ec,0xff6433b0,0xff14183b},new float[]{0f,.26f,.56f,.81f,1f},Shader.TileMode.CLAMP);
        shine=new RadialGradient(cx-r*.35f,cy-r*.45f,r*.9f,new int[]{0x96ffffff,0x00ffffff},null,Shader.TileMode.CLAMP);
    }
    @Override protected void onDraw(Canvas c){
        if(r<=0)return;
        paint.setShader(halo);c.drawCircle(cx,cy,r*1.65f,paint);
        paint.setShader(body);c.drawCircle(cx,cy,r,paint);
        paint.setShader(shine);c.drawCircle(cx,cy,r,paint);
        paint.setShader(null);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1,r*.018f));
        paint.setColor(0x80dce5ff);c.drawCircle(cx,cy,r,paint);paint.setStyle(Paint.Style.FILL);
    }
}
