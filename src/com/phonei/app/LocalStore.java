package com.phonei.app;
import android.content.Context;
import android.content.SharedPreferences;
import org.json.*;
import java.util.*;

final class LocalStore {
    final SharedPreferences prefs;
    private final Context context;
    LocalStore(Context c){context=c.getApplicationContext();prefs=context.getSharedPreferences("phonei_private",Context.MODE_PRIVATE);}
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
    private static boolean routineStorageFailed;
    private JSONObject routineMeta(){
        try{return new JSONObject(str("routineMeta","{}"));}catch(JSONException e){return new JSONObject();}
    }
    private static UUID routeId(JSONObject metadata){
        try{return metadata==null?null:UUID.fromString(metadata.getString("id"));}catch(JSONException|IllegalArgumentException e){return null;}
    }
    private static JSONObject newRouteMeta(JSONObject previous){
        UUID id=routeId(previous);long revision=previous==null?0:previous.optLong("revision",0);
        if(id==null||revision<1||revision==Long.MAX_VALUE){id=UUID.randomUUID();revision=0;}
        try{return new JSONObject().put("id",id.toString()).put("revision",revision+1);}
        catch(JSONException e){throw new IllegalStateException(e);}
    }
    private boolean routineCommit(SharedPreferences.Editor editor){
        if(!editor.commit()){routineStorageFailed=true;return false;}
        return true;
    }
    private void invalidateMarker(SharedPreferences.Editor editor,JSONObject oldMetadata,String oldTarget){
        UUID id=routeId(oldMetadata);
        if(id!=null&&WorkflowSession.Checkpoint.restore(str("routineCheckpoint",""),id,
                oldMetadata.optLong("revision",0),RouteBook.steps(oldTarget).size())!=null)
            editor.remove("routineCheckpoint");
    }
    RouteBook.WriteResult saveRoute(String name,String expected,String target){
        if(routineStorageFailed)return RouteBook.WriteResult.STORAGE_ERROR;
        Map<String,String> records=routes();
        String key=Command.normalize(name),oldTarget=records.get(key);
        RouteBook.WriteResult result=RouteBook.write(records,name,expected,target);
        if(result==RouteBook.WriteResult.SAVED){
            JSONObject stats=feedback();stats.remove(key);
            JSONObject meta=routineMeta(),previous=meta.optJSONObject(key);
            try{meta.put(key,newRouteMeta(previous));}catch(JSONException e){return RouteBook.WriteResult.STORAGE_ERROR;}
            SharedPreferences.Editor editor=prefs.edit().putString("routes",new JSONObject(records).toString())
                .putString("routineFeedback",stats.toString()).putString("routineMeta",meta.toString());
            invalidateMarker(editor,previous,oldTarget);
            RoutineReminder obsolete=invalidateReminder(editor,previous);
            boolean saved=routineCommit(editor);
            if(obsolete!=null)AndroidRoutineReminder.cancel(context,obsolete);
            if(!saved)return RouteBook.WriteResult.STORAGE_ERROR;
        }
        return result;
    }
    boolean removeRoute(String name){
        if(routineStorageFailed)return false;
        Map<String,String> records=routes();String oldTarget=records.remove(name);
        JSONObject stats=feedback();stats.remove(name);
        JSONObject metadata=routineMeta();JSONObject previous=metadata.optJSONObject(name);metadata.remove(name);
        SharedPreferences.Editor editor=prefs.edit().putString("routes",new JSONObject(records).toString())
            .putString("routineFeedback",stats.toString()).putString("routineMeta",metadata.toString());
        invalidateMarker(editor,previous,oldTarget);
        RoutineReminder obsolete=invalidateReminder(editor,previous);
        boolean saved=routineCommit(editor);
        if(obsolete!=null)AndroidRoutineReminder.cancel(context,obsolete);
        return saved;
    }
    static final class Recovery {
        final String name;final List<Command> steps;final WorkflowSession.Checkpoint checkpoint;
        Recovery(String name,List<Command> steps,WorkflowSession.Checkpoint checkpoint){
            this.name=name;this.steps=steps;this.checkpoint=checkpoint;
        }
    }
    Recovery recoverRoutine(){
        if(routineStorageFailed)return null;
        String wire=str("routineCheckpoint","");
        if(wire.isEmpty())return null;
        JSONObject meta=routineMeta();
        for(Map.Entry<String,String> record:routes().entrySet()){
            JSONObject data=meta.optJSONObject(record.getKey());UUID id=routeId(data);
            if(id==null)continue;
            List<Command> steps=RouteBook.steps(record.getValue());
            WorkflowSession.Checkpoint marker=WorkflowSession.Checkpoint.restore(wire,id,data.optLong("revision",0),steps.size());
            if(marker!=null)return new Recovery(record.getKey(),steps,marker);
        }
        // Invalid, removed, or revised definition: never replay an orphaned marker.
        routineCommit(prefs.edit().remove("routineCheckpoint"));
        return null;
    }
    Recovery startRoutine(String name){
        if(routineStorageFailed||recoverRoutine()!=null||routineStorageFailed)return null;
        List<Command> steps=RouteBook.learned(name,routes());if(steps.size()<2)return null;
        String key=Command.normalize(name);
        JSONObject meta=routineMeta(),info=meta.optJSONObject(key);UUID id=routeId(info);
        if(id==null||info.optLong("revision",0)<1){
            info=newRouteMeta(null);id=routeId(info);
            try{meta.put(key,info);}catch(JSONException e){return null;}
        }
        WorkflowSession.Checkpoint marker=WorkflowSession.Checkpoint.awaitingReview(UUID.randomUUID(),id,info.optLong("revision"),1);
        if(!routineCommit(prefs.edit().putString("routineMeta",meta.toString()).putString("routineCheckpoint",marker.encode())))return null;
        return new Recovery(key,steps,marker);
    }
    boolean replaceCheckpoint(WorkflowSession.Checkpoint before,WorkflowSession.Checkpoint after){
        if(before==null||!WorkflowSession.Checkpoint.validReplacement(before,after))return false;
        if(!before.encode().equals(str("routineCheckpoint","")))return false;
        if(after!=null){
            if(routineStorageFailed)return false;
            Recovery current=recoverRoutine();
            if(current==null||!current.checkpoint.encode().equals(before.encode())||after.ordinal>current.steps.size())return false;
        }
        SharedPreferences.Editor editor=prefs.edit();
        if(after==null)editor.remove("routineCheckpoint");else editor.putString("routineCheckpoint",after.encode());
        return routineCommit(editor);
    }
    // Receiver and Activity both run on the app's main thread. Route and reminder mutations
    // share one synchronous, atomic preferences transaction and no background writers.
    private RoutineReminder invalidateReminder(SharedPreferences.Editor editor,JSONObject previous){
        UUID id=routeId(previous);
        RoutineReminder old= id==null?null:RoutineReminder.restore(str("routineReminder",""),id,previous.optLong("revision",0));
        if(old!=null)editor.remove("routineReminder");
        return old;
    }
    static final class SavedReminder {
        final String name;final RoutineReminder reminder;
        SavedReminder(String name,RoutineReminder reminder){this.name=name;this.reminder=reminder;}
    }
    SavedReminder savedReminder(){
        if(routineStorageFailed)return null;
        String wire=str("routineReminder","");
        if(wire.isEmpty())return null;
        JSONObject metadata=routineMeta();
        for(Map.Entry<String,String> record:routes().entrySet()){
            JSONObject info=metadata.optJSONObject(record.getKey());UUID id=routeId(info);
            if(id==null)continue;
            RoutineReminder reminder=RoutineReminder.restore(wire,id,info.optLong("revision",0));
            if(reminder!=null)return new SavedReminder(record.getKey(),reminder);
        }
        // A deleted/revised route or invalid record cannot be delivered.
        routineCommit(prefs.edit().remove("routineReminder"));
        return null;
    }
    private static boolean pendingReminder(RoutineReminder r){
        return r!=null&&(r.state==RoutineReminder.State.ARMED||r.state==RoutineReminder.State.CLAIMED);
    }
    RoutineReminder armReminder(String name,String expectedWire,long due,long now,boolean notificationsEnabled){
        if(routineStorageFailed||!notificationsEnabled)return null;
        String key=Command.normalize(name);
        if(!routes().containsKey(key))return null;
        SavedReminder existing=savedReminder();
        if(routineStorageFailed)return null;
        RoutineReminder old=existing==null?null:existing.reminder;
        if(!Objects.equals(expectedWire,old==null?null:old.encode())
                ||(pendingReminder(old)&&!existing.name.equals(key)))return null;
        JSONObject meta=routineMeta(),info=meta.optJSONObject(key);UUID id=routeId(info);
        if(id==null||info.optLong("revision",0)<1){
            info=newRouteMeta(null);id=routeId(info);
            try{meta.put(key,info);}catch(JSONException e){return null;}
        }
        RoutineReminder next=RoutineReminder.arm(old!=null&&existing.name.equals(key)?old.reminderId:UUID.randomUUID(),
            id,info.optLong("revision"),UUID.randomUUID(),due,now,notificationsEnabled);
        if(next==null)return null;
        boolean saved=routineCommit(prefs.edit().putString("routineMeta",meta.toString()).putString("routineReminder",next.encode()));
        if(old!=null)AndroidRoutineReminder.cancel(context,old);
        return saved?next:null;
    }
    boolean replaceReminder(RoutineReminder expected,RoutineReminder next){
        if(!RoutineReminder.validReplacement(expected,next)||routineStorageFailed
                ||!expected.encode().equals(str("routineReminder","")))return false;
        SavedReminder current=savedReminder();
        if(current==null||!current.reminder.encode().equals(expected.encode()))return false;
        return routineCommit(prefs.edit().putString("routineReminder",next.encode()));
    }
    boolean cancelReminder(RoutineReminder expected){
        boolean saved=replaceReminder(expected,expected.cancel());
        // Best-effort OS cancellation also on storage failure; do not report success unless saved.
        AndroidRoutineReminder.cancel(context,expected);
        return saved;
    }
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
