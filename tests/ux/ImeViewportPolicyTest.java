package com.phonei.app;
public final class ImeViewportPolicyTest {
    static int count;
    static void check(boolean ok,String label){count++;if(!ok)throw new AssertionError(label);}
    public static void main(String[] args){
        // QA's real IME-visible lower edge y=570px; if Android already
        // resized the host to 570, applying positive IME padding is double subtraction.
        check(ImeViewportPolicy.trailing(570,570,570)==0,"already resized host no residual keyboard");
        check(ImeViewportPolicy.trailing(1136,570,1136)==566,"full edge-to-edge host applies only keyboard overlap");
        check(ImeViewportPolicy.trailing(590,570,590)==20,"partially resized host applies residual");
        check(ImeViewportPolicy.leading(0,48,1136)==48,"full host top status overlap");
        check(ImeViewportPolicy.leading(48,48,522)==0,"already inset top no duplicate");
        check(ImeViewportPolicy.leading(60,48,510)==0,"beyond safe edge no negative padding");
        check(ImeViewportPolicy.trailing(520,570,520)==0,"already above keyboard");
        check(ImeViewportPolicy.trailing(2000,0,500)==500,"bounded invalid geometry");
        check(ImeViewportPolicy.compactEditing(true,true,1040,522,160,720),"320dp/200% IME viewport compacts");
        check(ImeViewportPolicy.compactEditing(false,true,1040,522,160,720),"consumed IME still recognized from shrink");
        check(!ImeViewportPolicy.compactEditing(false,false,1040,522,160,720),"short unfocused window not fake keyboard");
        check(!ImeViewportPolicy.compactEditing(false,true,600,550,160,720),"short landscape without IME keeps chrome");
        check(ImeViewportPolicy.compactEditing(true,true,600,250,160,720),"landscape with IME compacts");
        check(!ImeViewportPolicy.compactEditing(true,true,1200,780,160,720),"roomy editor retains chrome");
        check(!ImeViewportPolicy.compactEditing(false,true,1040,1040,160,720),"IME dismissal restores chrome");
        check(!ImeViewportPolicy.compactEditing(true,true,1040,0,160,720),"animation invalid geometry ignored");
        System.out.println("ImeViewportPolicy: "+count+" checks passed");
    }
}

