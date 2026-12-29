package com.phonei.app;
import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Small deterministic vector marks, independent of OEM Unicode/font coverage. */
final class UiGlyph extends View {
    private final String mark;private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    UiGlyph(Context context,String mark,int color){
        super(context);this.mark=mark;p.setColor(color);p.setStrokeWidth(1.65f);p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    private void line(Canvas c,float a,float b,float x,float y){c.drawLine(a,b,x,y,p);}
    private void path(Canvas c,float...xy){Path s=new Path();s.moveTo(xy[0],xy[1]);for(int i=2;i<xy.length;i+=2)s.lineTo(xy[i],xy[i+1]);c.drawPath(s,p);}
    @Override protected void onDraw(Canvas c){
        float side=Math.min(getWidth(),getHeight())*.53f;float scale=side/24f;
        c.save();c.translate((getWidth()-side)/2,(getHeight()-side)/2);c.scale(scale,scale);
        switch(mark){
            case "⌕":c.drawCircle(10,10,6,p);line(c,14.6f,14.6f,20,20);break;
            case "⌖":c.drawCircle(12,12,7,p);c.drawCircle(12,12,2,p);line(c,12,2,12,5);line(c,12,19,12,22);line(c,2,12,5,12);line(c,19,12,22,12);break;
            case "文":path(c,4,19,10,5,16,19);line(c,7,14,13,14);line(c,17,8,21,8);line(c,19,6,19,10);break;
            case "⌘":c.drawRoundRect(6,2,18,22,3,3,p);line(c,10,18,14,18);break;
            case "wifi":c.drawArc(2,4,22,22,225,90,false,p);c.drawArc(5,9,19,22,225,90,false,p);c.drawArc(8,14,16,22,225,90,false,p);c.drawCircle(12,20,1,p);break;
            case "bluetooth":path(c,7,6,17,16,12,21,12,3,17,8,7,18);break;
            case "◷":case "◴":c.drawCircle(12,12,9,p);line(c,12,6,12,12);line(c,12,12,17,12);break;
            case "☼":c.drawCircle(12,12,4,p);for(int k=0;k<8;k++){double a=k*Math.PI/4;line(c,12+(float)Math.cos(a)*7,12+(float)Math.sin(a)*7,12+(float)Math.cos(a)*10,12+(float)Math.sin(a)*10);}break;
            case "♪":path(c,4,10,8,10,13,6,13,18,8,14,4,14,4,10);c.drawArc(12,6,20,18,-60,120,false,p);break;
            case "▰":c.drawRoundRect(3,7,19,17,2,2,p);line(c,21,10,21,14);line(c,6,10,13,10);line(c,6,13,13,13);break;
            case "⌑":c.drawRoundRect(3,5,21,19,2,2,p);line(c,3,11,21,11);c.drawCircle(17,8,0.8f,p);c.drawCircle(17,15,0.8f,p);break;
            case "▦":c.drawRoundRect(5,3,19,21,2,2,p);line(c,8,9,16,9);line(c,8,13,16,13);line(c,12,12,12,18);line(c,8,17,16,17);break;
            case "◎":path(c,3,7,8,7,10,4,14,4,16,7,21,7,21,19,3,19,3,7);c.drawCircle(12,13,4,p);break;
            case "☁":c.drawArc(3,9,14,19,80,205,false,p);c.drawArc(8,4,19,17,185,176,false,p);c.drawArc(15,10,22,19,270,180,false,p);line(c,8,19,19,19);break;
            case "✓":path(c,12,3,21,7,19,17,12,21,5,17,3,7,12,3);path(c,8,12,11,15,16,9);break;
            case "↻":c.drawArc(4,4,20,20,40,290,false,p);path(c,18,4,20,9,15,9);break;
            case "↗":path(c,8,5,19,5,19,16);line(c,19,5,6,18);break;
            case "◉":c.drawRoundRect(9,3,15,15,3,3,p);c.drawArc(5,8,19,20,0,180,false,p);line(c,12,20,12,22);break;
            case "◇":path(c,12,3,21,12,12,21,3,12,12,3);break;
            default:line(c,12,3,12,21);line(c,3,12,21,12);line(c,6,6,18,18);line(c,6,18,18,6);
        }
        c.restore();
    }
}
