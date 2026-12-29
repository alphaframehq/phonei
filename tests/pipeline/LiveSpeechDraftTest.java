package com.phonei.app;

public final class LiveSpeechDraftTest {
    static int checks;
    static void expect(boolean b,String desc){checks++;if(!b)throw new AssertionError(desc);}
    public static void main(String[] ignored){
        LiveSpeechDraft draft=new LiveSpeechDraft();
        expect(!draft.partial(1,"stale"),"no previews while idle");
        expect(draft.begin(1),"capture starts");
        expect(draft.partial(1,"set al"),"first partial");
        expect(draft.partial(1,"set alarm"),"revised partial");
        expect(draft.preview().equals("set alarm"),"replace, never append");
        expect(!draft.partial(1,"set alarm"),"duplicate hypothesis ignored");
        expect(!draft.partial(1,"x".repeat(2001)),"oversize hypothesis ignored");
        expect(!draft.partial(1,"\ud800"),"malformed hypothesis ignored");
        expect(draft.partial(1,""),"recognizer may retract earlier hypothesis");
        expect(draft.preview().isEmpty(),"retracted preview cleared");
        expect(draft.partial(1,"नमस्ते 😀"),"language and supplementary chars preserved");
        expect(draft.finish(1,"final text","user typed ").equals("user typed final text"),"final and current typed draft preserved");
        expect(draft.preview().isEmpty()&&draft.finish(1,"late","typed")==null,"no duplicate final");
        expect(!draft.begin(1)&&draft.begin(2),"new generation only");
        expect(!draft.partial(1,"old")&&draft.partial(2,"current"),"old hypothesis cannot affect new capture");
        draft.stop();
        expect(draft.preview().isEmpty()&&draft.finish(2,"late","typed")==null,"stop drops previous data");
        expect(draft.begin(3)&&draft.partial(3,"partial"),"new preview active");
        expect(draft.finish(3," ","typed")==null&&draft.preview().isEmpty(),"no fabricated final from partial");
        expect(draft.begin(4)&&draft.finish(4,"over","x".repeat(1999))==null,"no silent truncation of typed+spoken words");
        expect(draft.begin(5)&&"final-only".equals(draft.finish(5,"final-only","")),"valid real final with no partial support");
        expect(draft.begin(6)&&draft.partial(6,"test")&&draft.partial(6,"\u00a0\u2003")&&draft.preview().isEmpty(),"Unicode space-only partial clears preview");
        expect(draft.finish(6,"\u00a0\u2003","typed")==null,"Unicode space-only final rejected");
        expect(draft.begin(7)&&"kept\u00a0words".equals(draft.finish(7,"\u2003words\u00a0","kept\u00a0")),"Unicode whitespace trimmed from spoken phrase, preserved typed separator");
        System.out.println("LiveSpeechDraft: "+checks+" checks passed");
    }
}
