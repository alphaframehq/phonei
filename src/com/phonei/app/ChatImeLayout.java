package com.phonei.app;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;
import android.widget.EditText;

/** Owns only the existing chat viewport. No reparenting, draft copies, or
 * resize callbacks that rebuild the screen. Uses actual screen-space geometry
 * to avoid applying the IME inset twice if the platform already resized us. */
final class ChatImeLayout {
    private final Activity activity;
    private final View shell,root;
    private final int leftPadding,rightPadding,normalTop,normalBottom;
    private View header,status;
    private EditText editor;
    private int normalLines;
    private WindowInsets latest;
    private boolean posted,compact,analysisOnly;
    ChatImeLayout(Activity activity,View shell,View root){
        this.activity=activity;this.shell=shell;this.root=root;
        leftPadding=root.getPaddingLeft();rightPadding=root.getPaddingRight();
        normalTop=root.getPaddingTop();normalBottom=root.getPaddingBottom();
        shell.setOnApplyWindowInsetsListener((view,insets)->{
            latest=insets;
            schedule();
            return insets;
        });
        shell.addOnLayoutChangeListener((view,l,t,r,b,oldL,oldT,oldR,oldB)->schedule());
    }
    void bind(View header,View status,EditText editor,boolean analysisOnly){
        this.header=header;this.status=status;this.editor=editor;this.analysisOnly=analysisOnly;
        normalLines=editor.getMaxLines();schedule();
    }
    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
    private void schedule(){
        if(posted)return;posted=true;shell.post(()->{
            posted=false;
            if(shell.isAttachedToWindow())apply();
        });
    }
    private void apply(){
        if(shell.getWidth()<=0||shell.getHeight()<=0)return;
        Rect bounds=new Rect();
        if(Build.VERSION.SDK_INT>=30)bounds.set(activity.getWindowManager().getCurrentWindowMetrics().getBounds());
        else activity.getWindowManager().getDefaultDisplay().getRectSize(bounds);
        if(bounds.isEmpty())return;
        int left=0,top=0,right=0,bottom=0,ime=0;
        boolean reportedIme=false;
        WindowInsets insets=latest;
        if(insets!=null){
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                android.graphics.Insets keyboard=insets.getInsets(WindowInsets.Type.ime());
                left=bars.left;top=bars.top;right=bars.right;bottom=bars.bottom;
                ime=keyboard.bottom;reportedIme=insets.isVisible(WindowInsets.Type.ime())||ime>bottom;
            }else{
                left=insets.getSystemWindowInsetLeft();top=insets.getSystemWindowInsetTop();
                right=insets.getSystemWindowInsetRight();
                bottom=insets.getStableInsetBottom();ime=insets.getSystemWindowInsetBottom();
                reportedIme=ime>bottom+dp(40);
            }
        }
        Rect safe=new Rect(bounds.left+left,bounds.top+top,bounds.right-right,bounds.bottom-Math.max(bottom,ime));
        if(safe.isEmpty())return;
        // Visible display frame may already exclude an IME even if the insets
        // were consumed by Activity adjustResize. Both coordinates are on screen.
        Rect visible=new Rect();shell.getWindowVisibleDisplayFrame(visible);
        if(!visible.isEmpty()&&Rect.intersects(safe,visible))safe.intersect(visible);
        if(safe.isEmpty())return;
        int[] location=new int[2];shell.getLocationOnScreen(location);
        int l=ImeViewportPolicy.leading(location[0],safe.left,shell.getWidth());
        int t=ImeViewportPolicy.leading(location[1],safe.top,shell.getHeight());
        int r=ImeViewportPolicy.trailing(location[0]+shell.getWidth(),safe.right,shell.getWidth());
        int b=ImeViewportPolicy.trailing(location[1]+shell.getHeight(),safe.bottom,shell.getHeight());
        if(shell.getPaddingLeft()!=l||shell.getPaddingTop()!=t||shell.getPaddingRight()!=r||shell.getPaddingBottom()!=b)
            shell.setPadding(l,t,r,b);

        if(editor==null||header==null||status==null)return;
        int fullSafeHeight=Math.max(0,bounds.height()-top-bottom);
        int usable=Math.min(safe.height(),Math.max(0,shell.getHeight()-t-b));
        boolean next=ImeViewportPolicy.compactEditing(reportedIme,editor.hasFocus(),fullSafeHeight,usable,dp(80),dp(360));
        if(next==compact)return;
        compact=next;
        header.setVisibility(compact?View.GONE:View.VISIBLE);
        // The explicit shared-text safety boundary remains visible while editing.
        status.setVisibility(compact&&!analysisOnly?View.GONE:View.VISIBLE);
        // Keep the same focused EditText, selection, type and text scale. Its
        // own internal scrolling follows the caret; controls retain >=48dp.
        editor.setMaxLines(compact?1:normalLines);
        root.setPadding(leftPadding,compact?dp(4):normalTop,rightPadding,compact?dp(4):normalBottom);
    }
}

