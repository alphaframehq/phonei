package com.phonei.app;

/** One recognizer generation: replace visible hypotheses; only a valid final enters the draft. */
final class LiveSpeechDraft {
    static final int MAX_DRAFT=2000;
    private long epoch;
    private boolean listening;
    private String preview="";
    boolean begin(long id){
        if(id<=epoch)return false;
        epoch=id;listening=true;preview="";return true;
    }
    boolean partial(long id,String phrase){
        if(!current(id)||phrase==null||!valid(phrase))return false;
        String next=spokenTrim(phrase);
        if(next.equals(preview))return false;
        preview=next;return true;
    }
    String preview(){return preview;}
    /** Finalized exactly once. A missing/invalid/overfull final never falls back to a partial. */
    String finish(long id,String phrase,String typed){
        if(!current(id))return null;
        stop();
        if(phrase==null||typed==null||!valid(phrase)||!valid(typed))return null;
        String next=spokenTrim(phrase);
        if(next.isEmpty())return null;
        String separator=typed.isEmpty()||space(typed.codePointBefore(typed.length()))?"":" ";
        if(next.length()>MAX_DRAFT-typed.length()-separator.length())return null;
        return typed+separator+next;
    }
    void stop(){listening=false;preview="";}
    private boolean current(long id){return listening&&id==epoch;}
    private static boolean space(int c){return Character.isWhitespace(c)||Character.isSpaceChar(c)||c==0x85;}
    private static String spokenTrim(String text){
        int start=0,end=text.length();
        while(start<end&&space(text.codePointAt(start)))start+=Character.charCount(text.codePointAt(start));
        while(start<end&&space(text.codePointBefore(end)))end-=Character.charCount(text.codePointBefore(end));
        return text.substring(start,end);
    }
    private static boolean valid(String s){
        if(s.length()>MAX_DRAFT)return false;
        for(int i=0;i<s.length();i++){
            char c=s.charAt(i);
            if(Character.isHighSurrogate(c)){
                if(++i==s.length()||!Character.isLowSurrogate(s.charAt(i)))return false;
            }else if(Character.isLowSurrogate(c)||c==0)return false;
        }
        return true;
    }
}
