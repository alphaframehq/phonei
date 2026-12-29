package com.phonei.app;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
public final class TranscriptTailPolicyTest {
    static int checks;
    static void check(boolean ok,String reason){checks++;if(!ok)throw new AssertionError(reason);}
    static String text(String p)throws Exception{return new String(Files.readAllBytes(Paths.get(p)),StandardCharsets.UTF_8);}
    public static void main(String[] args)throws Exception{
        TranscriptTailPolicy p=new TranscriptTailPolicy();
        check(!p.following()&&!p.wantsUpdates(false),"no auto follow on historic browse");
        check(p.wantsUpdates(true),"new stream at actual bottom may follow");
        p.appendedOrRestored();
        int first=TranscriptTailPolicy.bottomOffset(900,300,0,0);
        int shrink=TranscriptTailPolicy.bottomOffset(900,240,0,0);
        int restored=TranscriptTailPolicy.bottomOffset(980,360,0,0);
        check(first==600&&shrink==660&&restored==620&&p.following(),"tail remains intended across measured reflows");
        check(p.wantsUpdates(false),"temporary reflow cannot lose follow intent");
        p.userBrowse();check(!p.following()&&!p.wantsUpdates(false),"actual user browse pauses stream following");
        check(!p.wantsAppend(false,false,false),"assistant final does not force older-message browsing to tail");
        check(p.wantsAppend(true,false,false)&&p.wantsAppend(false,true,false),"explicit user turn and first message follow");
        check(p.wantsUpdates(true),"explicit return to real bottom permits new chunk");
        p.appendedOrRestored();check(p.following(),"new intentional turn or navigation restore follows latest");
        check(TranscriptTailPolicy.bottomOffset(400,400,4,6)==10,"viewport padding accounted");
        check(TranscriptTailPolicy.bottomOffset(100,500,0,0)==0,"short conversation no overscroll");
        check(TranscriptTailPolicy.bottomOffset(100,0,4,6)==100,"zero measured viewport no negative range");
        String main=text("src/com/phonei/app/MainActivity.java"),home=text("src/com/phonei/app/HomeScreen.java"),
            nativeScroll=text("src/com/phonei/app/ChatTranscriptScroll.java"),ime=text("src/com/phonei/app/ChatImeLayout.java");
        check(main.contains("home?new ChatTranscriptScroll(scrollContext):new ScrollView(scrollContext)"),"native chat only, workspace untouched");
        check(main.contains("renderMessages();if(follow)followChatTail();")&&main.contains(".wantsAppend(\"user\".equals(role),messages.length()==0)")&&home.contains("a.followChatTail();"),"append and restored chat use persistent tail");
        check(main.contains("((ChatTranscriptScroll)scroll).wantsUpdates()")&&main.contains("if(follow)followChatTail();"),"stream respects prior intent");
        check(nativeScroll.contains("super.onLayout(changed,l,t,r,b);settleTail();")&&nativeScroll.contains("scrollTo(0,bottom)")&&!nativeScroll.contains("fullScroll("),"post-layout tail without focus movement");
        check(nativeScroll.contains("Math.abs(e.getY()-downY)>slop")&&nativeScroll.contains("ACTION_SCROLL_BACKWARD"),"actual user touch and accessibility browsing pause follow");
        check(ime.contains("compact&&!analysisOnly?View.GONE:View.VISIBLE")&&home.contains("a.input,a.sharedDraft"),"shared analysis safety status never hidden by compact editing");
        check(home.contains("a.input.setMinHeight(a.dp(48))")&&ime.contains("editor.setMaxLines(compact?1:normalLines)"),"IME editor geometry preserved");
        System.out.println("TranscriptTailPolicy: "+checks+" checks passed");
    }
}
