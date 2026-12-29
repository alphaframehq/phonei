package com.phonei.app;

import java.util.*;

/** Pure validation for complete, versioned, inert UI labels before use or persistence. */
final class UiPackPolicy {
    private UiPackPolicy(){}
    static String storageKey(String code,String version){
        if(code==null||version==null||!version.matches("[0-9a-f]{16}")
            ||!Arrays.asList(LanguageEngine.CODES).contains(code)
            ||code.equals("Auto")||LanguageEngine.builtIn(code))return null;
        return "ui_pack_"+code+"_"+version;
    }
    static boolean complete(Map<String,String> ids,Map<String,?> values){
        if(ids==null||ids.isEmpty()||values==null||ids.size()!=values.size())return false;
        Set<String> seen=new HashSet<>();
        for(Map.Entry<String,String> entry:ids.entrySet()){
            String english=entry.getKey(),id=entry.getValue();
            if(english==null||id==null||!seen.add(id))return false;
            Object value=values.get(id);
            if(!(value instanceof String)||!validValue((String)value,english))return false;
        }
        return true;
    }
    // Our compact JSON may escape each UTF-16 unit as six characters. Bound
    // untrusted/corrupt cached JSON before parsing without rejecting valid labels.
    static long maxSerializedChars(Map<String,String> ids){
        long size=2;
        for(Map.Entry<String,String> entry:ids.entrySet())
            size+=8L+6L*(entry.getValue().length()+Math.max(320L,entry.getKey().length()*4L));
        return size;
    }
    static boolean validValue(String value,String original){
        if(value==null||original==null||value.length()>Math.max(320L,original.length()*4L))return false;
        boolean visible=false;
        for(int i=0;i<value.length();){
            int cp=value.codePointAt(i);i+=Character.charCount(cp);
            if(cp>=0xd800&&cp<=0xdfff)return false;
            if((Character.isISOControl(cp)&&cp!='\n'&&cp!='\t')||(cp>=0x202a&&cp<=0x202e)
                ||(cp>=0x2066&&cp<=0x2069))return false;
            int type=Character.getType(cp);
            if(!Character.isWhitespace(cp)&&!Character.isSpaceChar(cp)&&type!=Character.FORMAT
                &&type!=Character.CONTROL&&type!=Character.NON_SPACING_MARK
                &&type!=Character.COMBINING_SPACING_MARK&&type!=Character.ENCLOSING_MARK)visible=true;
        }
        // Native-script combining marks, ZWJ/ZWNJ and ordinary direction marks
        // remain permitted with visible text; invisible-only labels are not.
        return visible;
    }
}
