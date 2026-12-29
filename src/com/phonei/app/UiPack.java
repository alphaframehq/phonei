package com.phonei.app;
import android.content.Context;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
/** Fixed, versioned public UI catalog. Model translations are inert display text only. */
final class UiPack {
    final LocalStore store;
    final String version;
    final List<JSONObject> chunks=new ArrayList<>();
    final Map<String,String> ids=new HashMap<>();
    final Map<String,String> roman=new HashMap<>();
    JSONObject cached=new JSONObject();
    String loaded="";
    UiPack(Context context,LocalStore store){
        this.store=store;
        String ver="";
        try(InputStream in=context.getAssets().open("ui_catalog.json")){
            ByteArrayOutputStream buffer=new ByteArrayOutputStream();byte[] bytes=new byte[4096];int n;
            while((n=in.read(bytes))!=-1){if(buffer.size()+n>100000)throw new IOException();buffer.write(bytes,0,n);}
            JSONObject j=new JSONObject(new String(buffer.toByteArray(),StandardCharsets.UTF_8));ver=j.getString("version");
            JSONArray entries=j.getJSONArray("chunks");
            for(int i=0;i<entries.length();i++){
                JSONObject group=entries.getJSONObject(i);chunks.add(group);
                Iterator<String> keys=group.keys();while(keys.hasNext()){String key=keys.next();ids.put(group.getString(key),key);}
            }
            JSONObject hinglish=j.getJSONObject("hinglish");
            Iterator<String> keys=hinglish.keys();while(keys.hasNext()){String k=keys.next();roman.put(k,hinglish.getString(k));}
        }catch(Exception e){chunks.clear();ids.clear();roman.clear();ver="";}
        version=ver;
    }
    boolean installed(String code){
        if(LanguageEngine.builtIn(code))return true;
        if(version.isEmpty()||code.equals("Auto"))return false;
        if(!loaded.equals(code)){
            loaded=code;
            try{cached=new JSONObject(store.str("ui_pack_"+code+"_"+version,"{}"));}catch(JSONException e){cached=new JSONObject();}
        }
        return cached.length()==ids.size()&&!ids.isEmpty();
    }
    String text(String code,String en,String hi){
        if(code.equals("Hindi"))return hi;
        if(code.equals("Hinglish"))return roman.containsKey(en)?roman.get(en):en;
        if(!code.equals("English")&&installed(code)){
            String id=ids.get(en);if(id!=null)return cached.optString(id,en);
        }
        return en;
    }
    static boolean validValue(String s,String original){
        if(s==null||s.trim().isEmpty()||s.length()>Math.max(320,original.length()*4))return false;
        for(int i=0;i<s.length();i++){
            char c=s.charAt(i);
            if((Character.isISOControl(c)&&c!='\n'&&c!='\t')||(c>=0x202a&&c<=0x202e)||(c>=0x2066&&c<=0x2069))return false;
        }
        return true;
    }
    boolean merge(int index,String response,JSONObject result){
        if(index<0||index>=chunks.size())return false;
        try{
            JSONObject part=new JSONObject(response),source=chunks.get(index);
            if(part.length()!=source.length())return false;
            Iterator<String> keys=source.keys();
            while(keys.hasNext()){
                String id=keys.next();Object value=part.opt(id);
                if(!(value instanceof String)||!validValue((String)value,source.getString(id)))return false;
            }
            keys=source.keys();while(keys.hasNext()){String id=keys.next();result.put(id,part.getString(id));}
            return true;
        }catch(JSONException e){return false;}
    }
    boolean save(String code,JSONObject result){
        if(result.length()!=ids.size()||version.isEmpty())return false;
        store.set("ui_pack_"+code+"_"+version,result.toString());loaded="";return installed(code);
    }
}
