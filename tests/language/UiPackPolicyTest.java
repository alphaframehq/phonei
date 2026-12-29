package com.phonei.app;

import java.util.*;

/** Synthetic fixed UI labels only: no model, provider, user text or Android service. */
public final class UiPackPolicyTest {
    private static int count;
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);count++;}
    private static Map<String,Object> copy(Map<String,Object> map){return new HashMap<>(map);}
    public static void main(String[] args){
        Map<String,String> ids=new LinkedHashMap<>();
        ids.put("Chat","0123456789abcdef");ids.put("Allow once","fedcba9876543210");
        Map<String,Object> ar=new HashMap<>();
        ar.put("0123456789abcdef","محادثة");ar.put("fedcba9876543210","السماح مرة واحدة");
        check(UiPackPolicy.complete(ids,ar),"complete Arabic");
        Map<String,Object> ur=copy(ar);ur.put("0123456789abcdef","گفتگو");ur.put("fedcba9876543210","ایک بار اجازت");
        check(UiPackPolicy.complete(ids,ur),"complete Urdu");
        Map<String,Object> nativeJoiner=copy(ar);nativeJoiner.put("0123456789abcdef","क्\u200dष");
        check(UiPackPolicy.complete(ids,nativeJoiner),"native ZWJ/combining text");
        nativeJoiner.put("0123456789abcdef","می\u200cروم\u200f");
        check(UiPackPolicy.complete(ids,nativeJoiner),"native ZWNJ and directional mark");
        Map<String,Object> wrong=copy(ar);wrong.remove("0123456789abcdef");wrong.put("aaaaaaaaaaaaaaaa","محادثة");
        check(wrong.size()==ids.size()&&!UiPackPolicy.complete(ids,wrong),"wrong equal-count IDs");
        wrong=copy(ar);wrong.remove("0123456789abcdef");
        check(!UiPackPolicy.complete(ids,wrong),"partial pack");
        wrong=copy(ar);wrong.put("aaaaaaaaaaaaaaaa","محادثة");
        check(!UiPackPolicy.complete(ids,wrong),"extra ID");
        for(Object value:new Object[]{null,42,true,""," ","\u00a0","\u200b\u200d","\u0301",
            "text\u202eevil","text\u2066evil","text\u0001evil","text\ud800","text\udc00",
            String.join("",Collections.nCopies(321,"x"))}){
            wrong=copy(ar);wrong.put("0123456789abcdef",value);
            check(!UiPackPolicy.complete(ids,wrong),"bad cache value type/length/controls");
        }
        check(UiPackPolicy.validValue("سطر\nثانٍ","Two lines"),"native text newline");
        check(UiPackPolicy.validValue("日本語","Japan"),"native Japanese");
        check(UiPackPolicy.validValue("🗣️","Voice"),"emoji accessibility label");
        check(!UiPackPolicy.complete(Collections.emptyMap(),Collections.emptyMap()),"empty catalog is not installed");
        Map<String,String> duplicate=new HashMap<>(ids);duplicate.put("Allow once","0123456789abcdef");
        check(!UiPackPolicy.complete(duplicate,ar),"catalog duplicate IDs");
        check(!UiPackPolicy.complete(ids,null),"missing cache");
        String old=UiPackPolicy.storageKey("ar","3a83998dcc7d1f3c");
        String current=UiPackPolicy.storageKey("ar","3c5670e532c57531");
        check(old!=null&&current!=null&&!old.equals(current),"version namespaces exact");
        check(!current.equals(UiPackPolicy.storageKey("ur","3c5670e532c57531")),"locale namespace exact");
        for(String code:new String[]{"Auto","Hindi","English","Hinglish","ar-SA","zz","../ar","",null})
            check(UiPackPolicy.storageKey(code,"3c5670e532c57531")==null,"not a downloadable exact locale");
        for(String version:new String[]{"","bad","3C5670E532C57531","3c5670e532c57531/anything",null})
            check(UiPackPolicy.storageKey("ar",version)==null,"bad version");
        check(UiPackPolicy.maxSerializedChars(ids)>2*320L,"escaped cache size bound generous");
        check(LanguageEngine.canonical("ar-SA").equals("ar")&&LanguageEngine.canonical("ur-PK").equals("ur"),"explicit locale canonicalization");
        check(LanguageEngine.builtIn("English")&&LanguageEngine.builtIn("Hindi")&&LanguageEngine.builtIn("Hinglish")&&!LanguageEngine.builtIn("ar"),"built-in vs downloaded fallback boundary");
        check(PreferenceProfile.winner("ar,ar,ar",PreferenceProfile.LANGUAGES).equals("ar"),"saved learned preference remains language evidence, not pack proof");
        System.out.println(count+" UI pack lifecycle policy checks passed");
    }
}
