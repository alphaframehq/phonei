package com.phonei.app;
import android.content.Context;
import android.content.SharedPreferences;
import org.json.*;
import java.util.*;

final class LocalStore {
    final SharedPreferences prefs;
    LocalStore(Context c){prefs=c.getSharedPreferences("phonei_private",Context.MODE_PRIVATE);}
    boolean bool(String k,boolean d){return prefs.getBoolean(k,d);}
    String str(String k,String d){return prefs.getString(k,d);}
    void set(String k,boolean b){prefs.edit().putBoolean(k,b).apply();}
    void set(String k,String v){prefs.edit().putString(k,v).apply();}
    Map<String,String> routes(){
        Map<String,String> result=new LinkedHashMap<>();
        try{
            JSONObject obj=new JSONObject(str("routes","{}"));
            Iterator<String> it=obj.keys();
            while(it.hasNext()){
                String key=it.next(),value=obj.optString(key);
                if(RouteBook.validAlias(key,value))result.put(key,value);
            }
        }catch(JSONException ignored){}
        return result;
    }
    boolean teach(String name,String target){
        if(!RouteBook.validAlias(name,target))return false;
        Map<String,String> routes=routes();
        if(routes.size()>=100&&!routes.containsKey(Command.normalize(name)))return false;
        routes.put(Command.normalize(name),target);
        set("routes",new JSONObject(routes).toString());
        return true;
    }
    void removeRoute(String name){Map<String,String> r=routes();r.remove(name);set("routes",new JSONObject(r).toString());}
    JSONArray history(){try{return new JSONArray(str("history","[]"));}catch(JSONException ex){return new JSONArray();}}
    void saveChat(JSONArray messages){
        if(!bool("historyEnabled",false)||messages.length()==0)return;
        JSONArray old=history(), next=new JSONArray();
        // Private storage, max ten chats; no upload or backup.
        next.put(messages);
        for(int i=0;i<Math.min(old.length(),9);i++)next.put(old.opt(i));
        set("history",next.toString());
    }
    void clearHistory(){prefs.edit().remove("history").apply();}
}
