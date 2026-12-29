package com.phonei.app;

import java.io.IOException;
import java.util.*;

/** Bounded strict JSON for the development provider protocol, usable by JVM tests. */
final class DevProviderJson {
    private final String input;
    private int at, nodes;
    private DevProviderJson(String input){this.input=input;}
    static Object parse(String input) throws IOException {
        if(input==null||input.length()>524288)throw invalid();
        DevProviderJson p=new DevProviderJson(input);
        Object value=p.value(0);p.ws();
        if(p.at!=input.length())throw invalid();
        return value;
    }
    static String quote(String input){
        StringBuilder b=new StringBuilder("\"");
        for(int i=0;i<input.length();i++){
            char c=input.charAt(i);
            switch(c){
                case '"':b.append("\\\"");break;
                case '\\':b.append("\\\\");break;
                case '\n':b.append("\\n");break;
                case '\r':b.append("\\r");break;
                case '\t':b.append("\\t");break;
                default:if(c<32)b.append(String.format(Locale.ROOT,"\\u%04x",(int)c));else b.append(c);
            }
        }
        return b.append('"').toString();
    }
    @SuppressWarnings("unchecked") static Map<String,Object> object(Object o) throws IOException {
        if(!(o instanceof Map))throw invalid();return (Map<String,Object>)o;
    }
    @SuppressWarnings("unchecked") static List<Object> array(Object o) throws IOException {
        if(!(o instanceof List))throw invalid();return (List<Object>)o;
    }
    static String str(Object o){return o instanceof String?(String)o:"";}
    static Long nonnegativeInteger(Object o){
        if(!(o instanceof NumberToken))return null;
        String value=((NumberToken)o).value;
        if(!value.matches("[0-9]{1,19}"))return null;
        try{return Long.parseLong(value);}catch(NumberFormatException overflow){return null;}
    }
    private static IOException invalid(){return new IOException("Invalid provider JSON");}
    private void ws(){while(at<input.length()&&(input.charAt(at)==' '||input.charAt(at)=='\n'||input.charAt(at)=='\r'||input.charAt(at)=='\t'))at++;}
    private boolean take(char c){ws();if(at<input.length()&&input.charAt(at)==c){at++;return true;}return false;}
    private Object value(int depth) throws IOException {
        ws();if(depth>24||++nodes>50000||at>=input.length())throw invalid();
        char c=input.charAt(at);
        if(c=='"')return string();
        if(c=='{'){
            at++;Map<String,Object> result=new LinkedHashMap<>();
            if(take('}'))return result;
            do{ws();if(at>=input.length()||input.charAt(at)!='"')throw invalid();
                String key=string();if(!take(':')||result.containsKey(key))throw invalid();
                result.put(key,value(depth+1));
            }while(take(','));
            if(!take('}'))throw invalid();return result;
        }
        if(c=='['){
            at++;List<Object> result=new ArrayList<>();
            if(take(']'))return result;
            do{result.add(value(depth+1));}while(take(','));
            if(!take(']'))throw invalid();return result;
        }
        for(String literal:new String[]{"true","false","null"})if(input.startsWith(literal,at)){
            at+=literal.length();return literal.equals("null")?null:literal.equals("true");
        }
        int start=at;
        if(c=='-')at++;
        if(at>=input.length())throw invalid();
        if(input.charAt(at)=='0')at++;
        else{
            if(input.charAt(at)<'1'||input.charAt(at)>'9')throw invalid();
            while(at<input.length()&&digit(input.charAt(at)))at++;
        }
        if(at<input.length()&&input.charAt(at)=='.'){
            at++;int digits=at;while(at<input.length()&&digit(input.charAt(at)))at++;if(at==digits)throw invalid();
        }
        if(at<input.length()&&(input.charAt(at)=='e'||input.charAt(at)=='E')){
            at++;if(at<input.length()&&(input.charAt(at)=='+'||input.charAt(at)=='-'))at++;
            int digits=at;while(at<input.length()&&digit(input.charAt(at)))at++;if(at==digits)throw invalid();
        }
        if(at-start>128)throw invalid();
        return new NumberToken(input.substring(start,at));
    }
    private static final class NumberToken{final String value;NumberToken(String value){this.value=value;}}
    private static boolean digit(char c){return c>='0'&&c<='9';}
    private String string() throws IOException {
        at++;StringBuilder b=new StringBuilder();
        while(at<input.length()){
            char c=input.charAt(at++);
            if(c=='"'){
                String s=b.toString();
                for(int i=0;i<s.length();i++){
                    char x=s.charAt(i);
                    if(Character.isHighSurrogate(x)){if(i+1>=s.length()||!Character.isLowSurrogate(s.charAt(++i)))throw invalid();}
                    else if(Character.isLowSurrogate(x))throw invalid();
                }
                return s;
            }
            if(c<32)throw invalid();
            if(c=='\\'){
                if(at>=input.length())throw invalid();
                switch(input.charAt(at++)){
                    case '"':c='"';break;case '\\':c='\\';break;case '/':c='/';break;
                    case 'b':c='\b';break;case 'f':c='\f';break;case 'n':c='\n';break;
                    case 'r':c='\r';break;case 't':c='\t';break;
                    case 'u':
                        if(at+4>input.length())throw invalid();int code=0;
                        for(int i=0;i<4;i++){char h=input.charAt(at++);int d=Character.digit(h,16);if(d<0||h>127)throw invalid();code=code*16+d;}
                        c=(char)code;break;
                    default:throw invalid();
                }
            }
            b.append(c);
        }
        throw invalid();
    }
}
