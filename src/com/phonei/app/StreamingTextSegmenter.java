package com.phonei.app;

import java.text.BreakIterator;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Bounded incremental Unicode sentence/character batching. Consumes genuine
 * decoded stream fragments; no transport, Android speech, persistence or I/O.
 * Single owner per request generation. Only a successful terminal calls finish.
 */
final class StreamingTextSegmenter {
    enum State { OPEN, COMPLETE, CANCELLED, FAILED }
    enum Failure { NONE, INVALID_UTF16, TOTAL_LIMIT, BUFFER_LIMIT, SEGMENT_LIMIT }
    static final int DEFAULT_SEGMENT_CHARS=256, DEFAULT_PENDING_CHARS=1024, DEFAULT_TOTAL_CHARS=24000;
    private final int segmentLimit,pendingLimit,totalLimit;
    private final StringBuilder pending=new StringBuilder();
    private int accepted;
    private char highSurrogate;
    private State state=State.OPEN;
    private Failure failure=Failure.NONE;
    private static final Set<String> ABBREVIATIONS=new HashSet<>(Arrays.asList(
        "mr","mrs","ms","dr","prof","sr","sra","srta","jr","dra","st","no","vs","etc","e.g","i.e","u.s","u.k",
        "mme","mlle","m","p.ex","z.b","d.h","bzw","u.a","bsp","nr","ca","jan","feb","mar","apr","jun","jul","aug","sep","sept","oct","nov","dec",
        "डॉ","प्रो","श्री","श्रीमती","डॉ॰","د","ص","م","أ","دكتور"));
    private static final Pattern INITIALISM=Pattern.compile("(?iu)\\p{L}(?:[.．]\\p{L})+");
    private static final Pattern LIST_NUMBER=Pattern.compile("\\p{Nd}{1,3}");
    StreamingTextSegmenter(){this(DEFAULT_SEGMENT_CHARS,DEFAULT_PENDING_CHARS,DEFAULT_TOTAL_CHARS);}
    StreamingTextSegmenter(int segmentLimit,int pendingLimit,int totalLimit){
        if(segmentLimit<8||segmentLimit>4096||pendingLimit<(long)segmentLimit+2
            ||pendingLimit>32768||totalLimit<pendingLimit||totalLimit>262144)throw new IllegalArgumentException("invalid text segment bounds");
        this.segmentLimit=segmentLimit;this.pendingLimit=pendingLimit;this.totalLimit=totalLimit;
    }
    State state(){return state;}
    Failure failure(){return failure;}
    int pendingChars(){return pending.length()+(highSurrogate==0?0:1);}
    List<String> push(String fragment){
        if(state!=State.OPEN)return Collections.emptyList();
        if(fragment==null)return fail(Failure.INVALID_UTF16);
        if(fragment.length()>totalLimit-accepted)return fail(Failure.TOTAL_LIMIT);
        accepted+=fragment.length();
        List<String> out=new ArrayList<>();
        for(int i=0;i<fragment.length();i++){
            char value=fragment.charAt(i);
            if(highSurrogate!=0){
                if(!Character.isLowSurrogate(value))return fail(Failure.INVALID_UTF16);
                pending.append(highSurrogate).append(value);highSurrogate=0;
            }else if(Character.isHighSurrogate(value)){
                highSurrogate=value;
                if(pendingChars()>pendingLimit)return fail(Failure.BUFFER_LIMIT);
                continue;
            }else if(Character.isLowSurrogate(value))return fail(Failure.INVALID_UTF16);
            else pending.append(value);
            if(pendingChars()>pendingLimit)return fail(Failure.BUFFER_LIMIT);
            if(!drain(out))return Collections.emptyList();
        }
        return out.isEmpty()?Collections.emptyList():Collections.unmodifiableList(out);
    }
    List<String> finish(){
        if(state!=State.OPEN)return Collections.emptyList();
        if(highSurrogate!=0)return fail(Failure.INVALID_UTF16);
        List<String> out=new ArrayList<>();
        if(!drain(out))return Collections.emptyList();
        if(pending.length()>segmentLimit)return fail(Failure.SEGMENT_LIMIT);
        if(pending.length()>0)out.add(pending.toString());
        pending.setLength(0);state=State.COMPLETE;
        return out.isEmpty()?Collections.emptyList():Collections.unmodifiableList(out);
    }
    void cancel(){
        if(state==State.OPEN){pending.setLength(0);highSurrogate=0;state=State.CANCELLED;}
    }
    private List<String> fail(Failure reason){
        pending.setLength(0);highSurrogate=0;state=State.FAILED;failure=reason;
        return Collections.emptyList();
    }
    private boolean drain(List<String> out){
        while(pending.length()>0){
            int cut=sentenceCut();
            if(cut<=0&&pending.length()>segmentLimit)cut=hardCut();
            if(cut<=0){
                if(pending.length()>segmentLimit){fail(Failure.SEGMENT_LIMIT);return false;}
                return true;
            }
            out.add(pending.substring(0,cut));pending.delete(0,cut);
        }
        return true;
    }
    private int sentenceCut(){
        int length=pending.length();
        for(int i=0;i<length;){
            int cp=Character.codePointAt(pending,i), next=i+Character.charCount(cp);
            if(!terminal(cp)){i=next;continue;}
            int end=next;
            // Hold repeated punctuation and adjacent closing quotes/brackets.
            while(end<length){
                int following=Character.codePointAt(pending,end);
                if(!terminal(following)&&!closer(following))break;
                end+=Character.charCount(following);
            }
            int beforeSpace=end;
            while(end<length){
                int following=Character.codePointAt(pending,end);
                if(!space(following))break;
                end+=Character.charCount(following);
            }
            // A punctuation at a delta tail is not enough evidence. Wait for
            // actual lookahead (next chunk may be a decimal digit, quote or mark).
            if(end==length){i=next;continue;}
            if(dot(cp)){
                boolean repeated=next<length&&dot(Character.codePointAt(pending,next));
                if(!repeated&&(end==beforeSpace||abbreviation(i))){i=next;continue;}
            }
            // Natural cuts include exact trailing spaces. Otherwise bounded hard
            // batching below may choose an earlier safe split.
            if(end<=segmentLimit&&safeCut(end))return end;
            i=next;
        }
        return 0;
    }
    private int hardCut(){
        // Look ahead at least one Unicode scalar. Character iterator supplies
        // baseline grapheme boundaries; additional conservative guards cover
        // frequent complex-script/emoji sequences on older runtimes.
        String value=pending.toString();
        BreakIterator chars=BreakIterator.getCharacterInstance(Locale.ROOT);chars.setText(value);
        int candidate=chars.preceding(Math.min(segmentLimit+1,value.length()));
        int firstSafe=0;
        for(int cut=candidate;cut!=BreakIterator.DONE&&cut>0;cut=chars.preceding(cut)){
            if(!safeCut(cut))continue;
            if(firstSafe==0)firstSafe=cut;
            if(cut<segmentLimit/2)break;
            if(space(Character.codePointBefore(pending,cut)))return cut;
        }
        return firstSafe;
    }
    private boolean abbreviation(int dotAt){
        int start=dotAt;
        while(start>0){
            int cp=Character.codePointBefore(pending,start);
            if(!Character.isLetter(cp)&&!Character.isDigit(cp)&&!isMark(cp)&&!dot(cp))break;
            start-=Character.charCount(cp);
        }
        String token=pending.substring(start,dotAt).toLowerCase(Locale.ROOT);
        if(token.isEmpty())return true;
        if(ABBREVIATIONS.contains(token))return true;
        if(token.codePointCount(0,token.length())==1&&Character.isLetter(token.codePointAt(0)))return true;
        // Initialisms and numbered list entries are conservative non-boundaries.
        return INITIALISM.matcher(token).matches()||LIST_NUMBER.matcher(token).matches();
    }
    private boolean safeCut(int index){
        if(index<=0||index>=pending.length())return false;
        if(Character.isLowSurrogate(pending.charAt(index)))return false;
        int prev=Character.codePointBefore(pending,index), next=Character.codePointAt(pending,index);
        if(prev=='\r'&&next=='\n')return false;
        if(isExtend(next)||joiner(next)||joiner(prev)||prepend(prev))return false;
        if(hangulNoBreak(prev,next))return false;
        // A conjunct linker may have marks or joiners before the following consonant.
        if(Character.isLetter(next)){
            for(int p=index;p>0;){
                int cp=Character.codePointBefore(pending,p);p-=Character.charCount(cp);
                if(virama(cp))return false;
                if(!isMark(cp)&&!joiner(cp))break;
            }
        }
        if(regional(prev)&&regional(next)){
            int count=0;
            for(int p=index;p>0;){
                int cp=Character.codePointBefore(pending,p);
                if(!regional(cp))break;p-=Character.charCount(cp);count++;
            }
            if((count&1)!=0)return false;
        }
        // Do not hard-split decimal separators between digits.
        int after=index+Character.charCount(next),before=index-Character.charCount(prev);
        if(Character.isDigit(prev)&&dot(next)&&after<pending.length()&&Character.isDigit(Character.codePointAt(pending,after)))return false;
        if(dot(prev)&&Character.isDigit(next)&&before>0&&Character.isDigit(Character.codePointBefore(pending,before)))return false;
        return true;
    }
    private static boolean dot(int cp){return cp=='.'||cp==0xff0e;}
    private static boolean terminal(int cp){
        return dot(cp)||cp=='!'||cp=='?'||cp=='\n'||cp=='\r'||cp==0x2026||cp==0x0964||cp==0x0965
            ||cp==0x061f||cp==0x06d4||cp==0x3002||cp==0xff01||cp==0xff1f||cp==0xff61;
    }
    private static boolean closer(int cp){
        int type=Character.getType(cp);
        return type==Character.END_PUNCTUATION||type==Character.FINAL_QUOTE_PUNCTUATION||cp=='"'||cp=='\'';
    }
    private static boolean space(int cp){return Character.isWhitespace(cp)||Character.isSpaceChar(cp);}
    private static boolean isMark(int cp){
        int type=Character.getType(cp);
        return type==Character.NON_SPACING_MARK||type==Character.COMBINING_SPACING_MARK||type==Character.ENCLOSING_MARK;
    }
    private static boolean joiner(int cp){return cp==0x200c||cp==0x200d;}
    private static boolean isExtend(int cp){
        return isMark(cp)||(cp>=0xfe00&&cp<=0xfe0f)||(cp>=0xe0100&&cp<=0xe01ef)
            ||(cp>=0x1f3fb&&cp<=0x1f3ff)||(cp>=0xe0020&&cp<=0xe007f);
    }
    private static boolean virama(int cp){
        if(!isMark(cp))return false;
        String name=Character.getName(cp);
        return name!=null&&(name.contains("VIRAMA")||name.contains("HALANT")||name.contains("PULLI"));
    }
    private static boolean regional(int cp){return cp>=0x1f1e6&&cp<=0x1f1ff;}
    private static boolean prepend(int cp){
        return cp>=0x0600&&cp<=0x0605||cp==0x06dd||cp==0x070f||cp>=0x0890&&cp<=0x0891||cp==0x08e2
            ||cp==0x0d4e||cp==0x110bd||cp==0x110cd||cp>=0x111c2&&cp<=0x111c3||cp==0x1193f||cp==0x11941
            ||cp==0x11a3a||cp>=0x11a84&&cp<=0x11a89||cp==0x11d46||cp==0x11f02;
    }
    // Hangul grapheme syllable classes L, V, T, LV, LVT.
    private static int hangul(int cp){
        if(cp>=0x1100&&cp<=0x115f||cp>=0xa960&&cp<=0xa97c)return 1;
        if(cp>=0x1160&&cp<=0x11a7||cp>=0xd7b0&&cp<=0xd7c6)return 2;
        if(cp>=0x11a8&&cp<=0x11ff||cp>=0xd7cb&&cp<=0xd7fb)return 3;
        if(cp>=0xac00&&cp<=0xd7a3)return (cp-0xac00)%28==0?4:5;
        return 0;
    }
    private static boolean hangulNoBreak(int a,int b){
        int left=hangul(a),right=hangul(b);
        return left==1&&(right==1||right==2||right==4||right==5)
            ||(left==4||left==2)&&(right==2||right==3)
            ||(left==5||left==3)&&right==3;
    }
}
