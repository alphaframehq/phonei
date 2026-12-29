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
    boolean cachedValid=false;
    UiPack(Context context,LocalStore store){
        this.store=store;
        String ver="";
        try(InputStream in=context.getAssets().open("ui_catalog.json")){
            ByteArrayOutputStream buffer=new ByteArrayOutputStream();byte[] bytes=new byte[4096];int n;
            while((n=in.read(bytes))!=-1){if(buffer.size()+n>100000)throw new IOException();buffer.write(bytes,0,n);}
            JSONObject j=new JSONObject(new String(buffer.toByteArray(),StandardCharsets.UTF_8));ver=j.getString("version");
            if(!ver.matches("[0-9a-f]{16}"))throw new IOException();
            JSONArray entries=j.getJSONArray("chunks");
            Set<String> catalogIds=new HashSet<>();
            for(int i=0;i<entries.length();i++){
                JSONObject group=entries.getJSONObject(i);
                if(group.length()==0||group.length()>18)throw new IOException();
                chunks.add(group);
                Iterator<String> keys=group.keys();
                while(keys.hasNext()){
                    String key=keys.next();Object english=group.opt(key);
                    if(!key.matches("[0-9a-f]{16}")||!catalogIds.add(key)||!(english instanceof String)
                        ||((String)english).isEmpty()||ids.put((String)english,key)!=null)throw new IOException();
                }
            }
            if(ids.isEmpty())throw new IOException();
            JSONObject hinglish=j.getJSONObject("hinglish");
            Iterator<String> keys=hinglish.keys();while(keys.hasNext()){
                String k=keys.next();Object value=hinglish.opt(k);
                if(!ids.containsKey(k)||!(value instanceof String)||!UiPackPolicy.validValue((String)value,k))throw new IOException();
                roman.put(k,(String)value);
            }
        }catch(Exception e){chunks.clear();ids.clear();roman.clear();ver="";}
        version=ver;
    }
    static String language(LocalStore store,UiPack pack){
        String preference=LanguageEngine.canonical(store.str("language","Auto"));
        if(!preference.equals("Auto"))return preference;
        String learned=store.preferredLanguage();
        return !learned.isEmpty()&&pack!=null&&pack.installed(learned)?learned:LanguageEngine.device();
    }
    private static Map<String,Object> values(JSONObject result){
        Map<String,Object> out=new HashMap<>();
        if(result!=null){Iterator<String> keys=result.keys();while(keys.hasNext()){
            String key=keys.next();out.put(key,result.opt(key));
        }}
        return out;
    }
    boolean installed(String code){
        if(code!=null&&LanguageEngine.builtIn(code))return true;
        String key=UiPackPolicy.storageKey(code,version);
        if(key==null)return false;
        if(!loaded.equals(code)){
            loaded=code;cached=new JSONObject();cachedValid=false;
            try{
                String raw=store.str(key,"{}");
                if(raw!=null&&raw.length()<=UiPackPolicy.maxSerializedChars(ids)){
                    JSONObject candidate=new JSONObject(raw);
                    if(UiPackPolicy.complete(ids,values(candidate))){cached=candidate;cachedValid=true;}
                }
            }catch(JSONException|ClassCastException e){/* corrupt cache stays unavailable */}
        }
        return cachedValid;
    }
    String text(String code,String en,String hi){
        if(code.equals("Hindi"))return hi;
        if(code.equals("Hinglish"))return roman.containsKey(en)?roman.get(en):en;
        if(!code.equals("English")&&installed(code)){
            String id=ids.get(en);if(id!=null)return cached.optString(id,en);
        }
        return en;
    }
    static boolean validValue(String s,String original){return UiPackPolicy.validValue(s,original);}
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
        String key=UiPackPolicy.storageKey(code,version);
        if(key==null||result==null||!UiPackPolicy.complete(ids,values(result)))return false;
        store.set(key,result.toString());loaded="";cachedValid=false;return installed(code);
    }
}
