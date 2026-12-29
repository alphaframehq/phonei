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
    boolean hasActionApproval(Command.Kind kind) {
        return ActionApproval.SCOPES.contains(kind) && bool(ActionApproval.preferenceKey(kind), false);
    }
    void allowAction(Command.Kind kind) {
        set(ActionApproval.preferenceKey(kind), true);
    }
    void revokeAction(Command.Kind kind) {
        prefs.edit().remove(ActionApproval.preferenceKey(kind)).apply();
    }
    void clearActionApprovals() {
        SharedPreferences.Editor editor = prefs.edit();
        for (Command.Kind kind : ActionApproval.SCOPES) editor.remove(ActionApproval.preferenceKey(kind));
        editor.apply();
    }
    void observeLanguage(String code){
        if(bool("personalize",true))set("profileLanguages",PreferenceProfile.add(str("profileLanguages",""),code,PreferenceProfile.LANGUAGES));
    }
    void observeAction(Command.Kind kind){
        if(bool("personalize",true))set("profileActions",PreferenceProfile.add(str("profileActions",""),kind.name(),PreferenceProfile.SHORTCUTS.keySet()));
    }
    String preferredLanguage(){return bool("personalize",true)?PreferenceProfile.winner(str("profileLanguages",""),PreferenceProfile.LANGUAGES):"";}
    String preferredShortcut(){
        String winner=bool("personalize",true)?PreferenceProfile.winner(str("profileActions",""),PreferenceProfile.SHORTCUTS.keySet()):"";
        return PreferenceProfile.SHORTCUTS.get(winner);
    }
    void clearProfile(){prefs.edit().remove("profileLanguages").remove("profileActions").remove("routineFeedback").apply();}
    JSONObject feedback(){try{return new JSONObject(str("routineFeedback","{}"));}catch(JSONException e){return new JSONObject();}}
    void observeRoutine(String name,boolean success){
        String key=Command.normalize(name);if(!bool("personalize",true)||!routes().containsKey(key))return;
        JSONObject stats=feedback();int score=stats.optInt(key,0);
        try{stats.put(key,Math.max(-3,Math.min(3,score+(success?1:-1))));set("routineFeedback",stats.toString());}catch(JSONException ignored){}
    }
    Map<String,String> suggestionRoutes(){
        Map<String,String> result=routes();if(!bool("personalize",true))return result;
        JSONObject stats=feedback();for(String alias:new ArrayList<>(result.keySet()))if(stats.optInt(alias,0)<=-2)result.remove(alias);
        return result;
    }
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
    RouteBook.WriteResult saveRoute(String name,String expected,String target){
        Map<String,String> records=routes();
        RouteBook.WriteResult result=RouteBook.write(records,name,expected,target);
        if(result==RouteBook.WriteResult.SAVED){
            JSONObject stats=feedback();stats.remove(Command.normalize(name));
            prefs.edit().putString("routes",new JSONObject(records).toString())
                .putString("routineFeedback",stats.toString()).apply();
        }
        return result;
    }
    void removeRoute(String name){Map<String,String> r=routes();r.remove(name);set("routes",new JSONObject(r).toString());JSONObject feedback=feedback();feedback.remove(name);set("routineFeedback",feedback.toString());}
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
