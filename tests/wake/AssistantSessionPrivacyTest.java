package com.phonei.app;

public final class AssistantSessionPrivacyTest {
    static int checks;
    static void check(boolean b,String code){checks++;if(!b)throw new AssertionError(code);}
    public static void main(String[] args){
        AssistantSessionGate g=new AssistantSessionGate();
        check(!AssistantSessionGate.permitted(true,true,false,true,true),"locked never offered");
        check(!AssistantSessionGate.captureAllowed(true,true,false,true,true,false),"locked never captures");
        check(!AssistantSessionGate.captureAllowed(true,true,true,true,true,true),"other ownership blocks");
        check(!AssistantSessionGate.captureAllowed(true,true,true,true,false,false),"unavailable on-device service no fallback");
        String token=g.offerWake(5);
        check(!g.takeWake(token,5+AssistantSessionGate.WAKE_TTL),"expiration at exact boundary");
        token=g.offerWake(10);check(g.takeWake(token,11)&&!g.takeWake(token,11),"single-use wake");
        String good="Synthetic 😀 नमस्ते";
        String id=g.offerDraft(good,1);
        check(id!=null&&good.equals(g.takeDraft(id,2)),"Unicode unchanged handoff");
        check(g.takeDraft(id,3)==null,"single-use draft");
        check(g.offerDraft(" \u2003\u00a0\u0085",0)==null,"Unicode whitespace rejected");
        check(g.offerDraft("broken\ud800",0)==null,"malformed UTF16 rejected");
        check(g.offerDraft("bad\0",0)==null,"NUL rejected");
        StringBuilder at=new StringBuilder();
        for(int i=0;i<1998;i++)at.append('x');at.append("😀");
        id=g.offerDraft(at.toString(),0);
        check(id!=null&&at.toString().equals(g.takeDraft(id,1)),"exact valid 2000 UTF16 including pair");
        check(g.offerDraft(at.append('x').toString(),0)==null,"oversize fails without splitting surrogate");
        id=g.offerDraft("sample",1);
        check(g.takeDraft(id,1+AssistantSessionGate.DRAFT_TTL)==null,"draft exact expiry");
        id=g.offerDraft("ready",2);
        check(g.offerDraft(" ",3)==null&&g.takeDraft(id,4)==null,"invalid new request wipes older draft");
        System.out.println("AssistantSessionPrivacy: "+checks+" checks passed");
    }
}

