package com.phonei.app;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Only genuine incremental synthetic text fragments, no Android/transport calls. */
public final class StreamingTextSegmenterTest {
    private static int count;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);count++;}
    private static String joined(List<String> out){return String.join("",out);}
    private static List<String> split(String text,int max,int... lengths){
        StreamingTextSegmenter s=new StreamingTextSegmenter(max,max+32,Math.max(4096,max+32));
        List<String> out=new ArrayList<>();int at=0,index=0;
        while(at<text.length()){
            int end=Math.min(text.length(),at+lengths[index++%lengths.length]);
            out.addAll(s.push(text.substring(at,end)));at=end;
            check(s.state()==StreamingTextSegmenter.State.OPEN,"open while valid deltas");
            check(s.pendingChars()<=max+32,"pending bounded");
        }
        out.addAll(s.finish());
        check(s.state()==StreamingTextSegmenter.State.COMPLETE&&s.pendingChars()==0,"successful final flush");
        check(joined(out).equals(text),"exact reconstruction");
        for(String segment:out){
            check(!segment.isEmpty()&&segment.length()<=max,"bounded segment");
            check(segment.getBytes(StandardCharsets.UTF_8).length<=max*3,"UTF-8 transport bound");
            for(int i=0;i<segment.length();i++){
                char c=segment.charAt(i);
                if(Character.isHighSurrogate(c)){check(i+1<segment.length()&&Character.isLowSurrogate(segment.charAt(++i)),"paired surrogate");}
                else check(!Character.isLowSurrogate(c),"no lone low surrogate");
            }
        }
        return out;
    }
    private static void wholeCluster(List<String> out,String cluster,int expected){
        int count=0;
        for(String segment:out)for(int at=segment.indexOf(cluster);at>=0;at=segment.indexOf(cluster,at+cluster.length()))count++;
        check(count==expected,"whole cluster preserved: "+cluster);
    }
    public static void main(String[] args){
        StreamingTextSegmenter s=new StreamingTextSegmenter(64,96,512);
        check(s.push("Dr. Shah paid 3.").isEmpty(),"dot tail held");
        check(s.push("14 rupees.").isEmpty(),"decimal and abbreviation not false sentence");
        check(s.push(" Next sentence.").equals(Arrays.asList("Dr. Shah paid 3.14 rupees. ")),"real next sentence emitted");
        check(s.finish().equals(Arrays.asList("Next sentence.")),"terminal tail");
        check(s.push("late").isEmpty()&&s.finish().isEmpty(),"duplicate completion and late data ignored");
        s=new StreamingTextSegmenter(64,96,512);
        check(s.push("नमस्ते।").isEmpty(),"Hindi danda tail held");
        check(s.push(" अगला वाक्य॥").equals(Arrays.asList("नमस्ते। ")),"danda sentence");
        check(s.push(" आगे").equals(Arrays.asList("अगला वाक्य॥ ")),"double danda sentence");
        check(s.finish().equals(Arrays.asList("आगे")),"Hindi final tail");
        s=new StreamingTextSegmenter(64,96,512);
        check(s.push("كيف حالك؟").isEmpty(),"Arabic punctuation tail");
        check(s.push(" جيد۔ پھر").equals(Arrays.asList("كيف حالك؟ ","جيد۔ ")),"Arabic/Urdu boundaries");
        check(s.finish().equals(Arrays.asList("پھر")),"Urdu tail");
        s=new StreamingTextSegmenter(64,96,512);
        check(s.push("こんにちは。").isEmpty(),"CJK punctuation tail");
        check(s.push("次です！また").equals(Arrays.asList("こんにちは。","次です！")),"CJK without whitespace");
        check(s.finish().equals(Arrays.asList("また")),"CJK tail");
        s=new StreamingTextSegmenter(64,96,512);
        check(s.push("He said ‘yes!").isEmpty(),"quote punctuation held");
        check(s.push("’ Next").equals(Arrays.asList("He said ‘yes!’ ")),"closing quote follows prior sentence");
        s=new StreamingTextSegmenter(64,96,512);
        check(s.push("Line\r").isEmpty(),"CR pending");
        check(s.push("\nNext").equals(Arrays.asList("Line\r\n")),"CRLF intact");
        String sample="Hola. Bonjour ! नमस्ते। مرحبًا؟ こんにちは。Next";
        List<String> mixed=split(sample,16,1,2,3);
        check(mixed.size()>2,"multilingual actual incremental batches");
        check(mixed.equals(split(sample,16,7,5,2,1)),"partition-independent output order");
        check(mixed.equals(split(sample,16,1)),"one code unit at a time same output");
        String family="👩🏽‍💻",flag="🇮🇳",accent="e\u0301",indic="क्\u200dषि",hangul="\u1100\u1161\u11ab",keycap="1\ufe0f\u20e3";
        List<String> clusters=split("abc"+family+" xyz "+family+" "+flag+flag+" "+accent+accent+accent+" "+indic+indic+" "+hangul+hangul+" "+keycap+keycap,12,1);
        wholeCluster(clusters,family,2);wholeCluster(clusters,flag,2);wholeCluster(clusters,accent,3);
        wholeCluster(clusters,indic,2);wholeCluster(clusters,hangul,2);wholeCluster(clusters,keycap,2);
        List<String> cjk=split("这是没有空格的长文本需要按字安全分段。これは長い文です。",8,1,2);
        check(cjk.size()>2,"long unspaced CJK bounded");
        List<String> longWord=split("abcdefghijklmnopqrstu",8,2,3);
        check(longWord.size()>=3,"long word bounded on safe character boundary");
        List<String> decimals=split("abc 1234.5678 xyz 3.14 end",12,1);
        check(decimals.stream().anyMatch(x->x.contains("3.14")),"small decimal intact");
        s=new StreamingTextSegmenter(8,40,120);
        check(s.push("👩".substring(0,1)).isEmpty()&&s.pendingChars()==1,"high surrogate held across fragments");
        check(s.push("👩".substring(1)).isEmpty(),"low surrogate paired");
        check(s.finish().equals(Arrays.asList("👩")),"supplementary scalar restored");
        s=new StreamingTextSegmenter(8,40,120);
        check(s.push("partial").isEmpty(),"small partial not emitted");s.cancel();
        check(s.state()==StreamingTextSegmenter.State.CANCELLED&&s.pendingChars()==0&&s.finish().isEmpty()&&s.push("late").isEmpty(),"cancel drops and late ignored");
        for(String bad:new String[]{"\udc00","\ud800a","text\udc00"}){
            s=new StreamingTextSegmenter(8,40,120);
            check(s.push(bad).isEmpty()&&s.state()==StreamingTextSegmenter.State.FAILED&&s.failure()==StreamingTextSegmenter.Failure.INVALID_UTF16&&s.pendingChars()==0,"invalid surrogate fail closed");
        }
        s=new StreamingTextSegmenter(8,40,120);s.push("\ud800");
        check(s.finish().isEmpty()&&s.failure()==StreamingTextSegmenter.Failure.INVALID_UTF16,"truncated surrogate not flushed");
        s=new StreamingTextSegmenter(8,40,40);s.push("abcdefgh");
        check(s.push(String.join("",Collections.nCopies(33,"z"))).isEmpty()&&s.failure()==StreamingTextSegmenter.Failure.TOTAL_LIMIT,"total bound fail closed");
        s=new StreamingTextSegmenter(8,40,120);
        check(s.push("a"+String.join("",Collections.nCopies(9,"\u0301"))).isEmpty()&&s.failure()==StreamingTextSegmenter.Failure.SEGMENT_LIMIT,"oversize indivisible cluster fail not split");
        s=new StreamingTextSegmenter(8,40,120);
        check(s.push("Hi! Next\udc00").isEmpty()&&s.failure()==StreamingTextSegmenter.Failure.INVALID_UTF16,"malformed fragment does not return earlier batches from same call");
        s=new StreamingTextSegmenter(8,40,120);
        check(s.push(null).isEmpty()&&s.state()==StreamingTextSegmenter.State.FAILED,"null invalid");
        // Protocol maximum 12,000 supplementary scalars = 24,000 UTF-16.
        s=new StreamingTextSegmenter();String delta=String.join("",Collections.nCopies(256,"😀"));
        int units=0,segments=0;
        for(int at=0;at<12000;at+=256){
            String piece=delta.substring(0,Math.min(256,12000-at)*2);
            check(piece.getBytes(StandardCharsets.UTF_8).length<=1024,"real upstream fragment bound");
            for(String batch:s.push(piece)){units+=batch.length();segments++;check(batch.length()<=256,"default segment cap");}
        }
        for(String batch:s.finish()){units+=batch.length();segments++;}
        check(s.state()==StreamingTextSegmenter.State.COMPLETE&&units==24000&&segments>1,"protocol maximum supplementary text completes without truncation");
        System.out.println(count+" incremental multilingual text segment checks passed");
    }
}
