package com.phonei.app;

import android.content.Context;
import android.os.Bundle;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ScrollView;

/** Actual native ScrollView: keep the newest appended/restored turn at the bottom
 * after later IME/content layout passes, without fullScroll's focus changes.
 * Explicit user browsing immediately stops the tail-follow policy. */
final class ChatTranscriptScroll extends ScrollView {
    private final TranscriptTailPolicy tail=new TranscriptTailPolicy();
    private final int slop;
    private float downY;
    private boolean touchPending;
    private boolean posted;
    ChatTranscriptScroll(Context context){super(context);slop=ViewConfiguration.get(context).getScaledTouchSlop();}
    void followLatest(){
        tail.appendedOrRestored();
        if(posted)return;
        posted=true;post(()->{posted=false;if(isAttachedToWindow())settleTail();});
    }
    boolean wantsUpdates(){return tail.wantsUpdates(!canScrollVertically(1));}
    boolean wantsAppend(boolean explicitTurn,boolean empty){return tail.wantsAppend(explicitTurn,empty,!canScrollVertically(1));}
    private void settleTail(){
        if(!tail.following()||getChildCount()!=1||getHeight()<=0)return;
        int bottom=TranscriptTailPolicy.bottomOffset(getChildAt(0).getHeight(),getHeight(),getPaddingTop(),getPaddingBottom());
        if(getScrollY()!=bottom)scrollTo(0,bottom);
    }
    @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
        super.onLayout(changed,l,t,r,b);settleTail();
    }
    private void trackTouch(MotionEvent e){
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:downY=e.getY();touchPending=true;break;
            case MotionEvent.ACTION_MOVE:
                if(touchPending&&Math.abs(e.getY()-downY)>slop){tail.userBrowse();touchPending=false;}
                break;
            case MotionEvent.ACTION_POINTER_DOWN:tail.userBrowse();touchPending=false;break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:touchPending=false;break;
            default:break;
        }
    }
    @Override public boolean onInterceptTouchEvent(MotionEvent e){trackTouch(e);return super.onInterceptTouchEvent(e);}
    @Override public boolean onTouchEvent(MotionEvent e){trackTouch(e);return super.onTouchEvent(e);}
    @Override public boolean onGenericMotionEvent(MotionEvent event){
        if(event.getActionMasked()==MotionEvent.ACTION_SCROLL)tail.userBrowse();
        return super.onGenericMotionEvent(event);
    }
    @Override public boolean executeKeyEvent(KeyEvent event){
        if(event.getAction()==KeyEvent.ACTION_DOWN)switch(event.getKeyCode()){
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_MOVE_HOME:tail.userBrowse();break;
            case KeyEvent.KEYCODE_SPACE:if(event.isShiftPressed())tail.userBrowse();break;
            default:break;
        }
        return super.executeKeyEvent(event);
    }
    @Override public boolean performAccessibilityAction(int action,Bundle arguments){
        if(action==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD||
                action==AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.getId())tail.userBrowse();
        return super.performAccessibilityAction(action,arguments);
    }
}
