package com.phonei.app;
import android.content.Context;
import android.content.SharedPreferences;
import org.json.*;
import java.util.*;

final class LocalStore {
    final SharedPreferences prefs;
    private final Context context;
    // One process-wide privacy gate also covers additional LocalStore instances
    // used by assistant/voice entry. A failed write is never treated as success.
    private static final PrivacyPreferencePolicy PRIVACY=new PrivacyPreferencePolicy();
    private final PrivacyPreferencePolicy.Storage privacyStorage=new PrivacyPreferencePolicy.Storage(){
        public Object flag(String key){
            if(!prefs.contains(key))return null;
            try{return prefs.getBoolean(key,false);}
            catch(ClassCastException invalid){return ""; /* corrupt flag, not consent */}
        }
        public boolean contains(String key){return prefs.contains(key);}
        public boolean commit(String flag,Boolean value,Set<String> remove){
            SharedPreferences.Editor editor=prefs.edit();
            if(flag!=null)editor.putBoolean(flag,Boolean.TRUE.equals(value));
            for(String key:remove)editor.remove(key);
            return editor.commit();
        }
    };
    LocalStore(Context c){
        context=c.getApplicationContext();prefs=context.getSharedPreferences("phonei_private",Context.MODE_PRIVATE);
        PRIVACY.cleanupDisabled(privacyStorage);
    }
    boolean bool(String k,boolean d){
        return PrivacyPreferencePolicy.protectedToggle(k)?PRIVACY.enabled(privacyStorage,k):prefs.getBoolean(k,d);
    }
    String str(String k,String d){
        if(PrivacyPreferencePolicy.groupForData(k)==null)return prefs.getString(k,d);
        synchronized(PRIVACY){
            if(!PRIVACY.canAccess(privacyStorage,k))return d;
            try{return prefs.getString(k,d);}catch(ClassCastException invalid){return d;}
        }
    }
    // Invalidates old in-process display handoffs even when consent toggles off and back on.
    // It contains no chat, is never persisted, and is shared by stores in this process only.
    private static Object historyEra=new Object();
    Object historyEra(){synchronized(PRIVACY){return historyEra;}}
    boolean setPrivacyEnabled(String key,boolean enabled){
        synchronized(PRIVACY){
            if("historyEnabled".equals(key))historyEra=new Object();
            return PRIVACY.setEnabled(privacyStorage,key,enabled);
        }
    }
    void set(String k,boolean b){
        if(PrivacyPreferencePolicy.protectedToggle(k))setPrivacyEnabled(k,b);
        else prefs.edit().putBoolean(k,b).apply();
    }
    void set(String k,String v){
        synchronized(PRIVACY){
            if(PRIVACY.canAccess(privacyStorage,k))prefs.edit().putString(k,v).apply();
        }
    }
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
        synchronized(PRIVACY){
            if(bool("personalize",true))set("profileLanguages",PreferenceProfile.add(str("profileLanguages",""),code,PreferenceProfile.LANGUAGES));
        }
    }
    void observeAction(Command.Kind kind){
        synchronized(PRIVACY){
            if(bool("personalize",true))set("profileActions",PreferenceProfile.add(str("profileActions",""),kind.name(),PreferenceProfile.SHORTCUTS.keySet()));
        }
    }
    String preferredLanguage(){return bool("personalize",true)?PreferenceProfile.winner(str("profileLanguages",""),PreferenceProfile.LANGUAGES):"";}
    String preferredShortcut(){
        String winner=bool("personalize",true)?PreferenceProfile.winner(str("profileActions",""),PreferenceProfile.SHORTCUTS.keySet()):"";
        return PreferenceProfile.SHORTCUTS.get(winner);
    }
    boolean clearProfile(){return PRIVACY.clear(privacyStorage,PrivacyPreferencePolicy.LEARNING);}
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
        }catch(JSONException | ClassCastException corrupt){
            // An unreadable route collection is not an empty editable route book.
            routineStorageFailed=true;result.clear();
        }
        return result;
    }
    private static boolean routineStorageFailed;
    private JSONObject routineMeta(){
        try{return new JSONObject(str("routineMeta","{}"));}
        catch(JSONException | ClassCastException corrupt){
            routineStorageFailed=true;return new JSONObject();
        }
    }
    // A corrupt marker is never a runnable checkpoint. Recovery or an explicit route
    // edit may discard it; a live checkpoint compare-and-swap must reject it.
    private String routineCheckpointWire(){
        try{return str("routineCheckpoint","");}
        catch(ClassCastException corrupt){return null;}
    }
    private static UUID routeId(JSONObject metadata){
        try{return metadata==null?null:UUID.fromString(metadata.getString("id"));}catch(JSONException|IllegalArgumentException e){return null;}
    }
    /** Snapshot stamp for a strictly read-only readiness report. Do not create metadata here. */
    String routineReadinessStamp(String name,String expected){
        if(routineStorageFailed||expected==null||!expected.equals(routes().get(name)))return null;
        JSONObject metadata;
        try{
            JSONObject current=new JSONObject(str("routineMeta","{}"));
            if(!current.has(name))return "legacy"; // Older records have no identity until a real edit/run.
            metadata=current.optJSONObject(name);
        }catch(JSONException | ClassCastException invalid){return null;}
        if(metadata==null)return null;
        UUID id=routeId(metadata);long revision=metadata.optLong("revision",0);
        return id==null||revision<1?null:id.toString()+":"+revision;
    }
    private static JSONObject newRouteMeta(JSONObject previous){
        UUID id=routeId(previous);long revision=previous==null?0:previous.optLong("revision",0);
        if(id==null||revision<1||revision==Long.MAX_VALUE){id=UUID.randomUUID();revision=0;}
        try{return new JSONObject().put("id",id.toString()).put("revision",revision+1);}
        catch(JSONException e){throw new IllegalStateException(e);}
    }
    private boolean routineCommit(SharedPreferences.Editor editor){
        // Reads performed during planning can discover corruption after the entry
        // guard. Never commit a replacement built from an unreadable collection.
        if(routineStorageFailed)return false;
        if(!editor.commit()){routineStorageFailed=true;return false;}
        return true;
    }
    private void invalidateMarker(SharedPreferences.Editor editor,JSONObject oldMetadata,String oldTarget){
        UUID id=routeId(oldMetadata);
        String wire=routineCheckpointWire();
        if(wire==null||(id!=null&&WorkflowSession.Checkpoint.restore(wire,id,
                oldMetadata.optLong("revision",0),RouteBook.steps(oldTarget).size())!=null))
            editor.remove("routineCheckpoint");
    }
    RouteBook.WriteResult saveRoute(String name,String expected,String target){
        if(routineStorageFailed)return RouteBook.WriteResult.STORAGE_ERROR;
        Map<String,String> records=routes();
        if(routineStorageFailed)return RouteBook.WriteResult.STORAGE_ERROR;
        String key=Command.normalize(name),oldTarget=records.get(key);
        RouteBook.WriteResult result=RouteBook.write(records,name,expected,target);
        if(result==RouteBook.WriteResult.SAVED){
            JSONObject stats=feedback();stats.remove(key);
            JSONObject meta=routineMeta(),previous=meta.optJSONObject(key);
            if(routineStorageFailed)return RouteBook.WriteResult.STORAGE_ERROR;
            try{meta.put(key,newRouteMeta(previous));}catch(JSONException e){return RouteBook.WriteResult.STORAGE_ERROR;}
            SharedPreferences.Editor editor=prefs.edit().putString("routes",new JSONObject(records).toString())
                .putString("routineFeedback",stats.toString()).putString("routineMeta",meta.toString());
            invalidateMarker(editor,previous,oldTarget);
            ReminderEdit reminderEdit=editReminderLedger(previous,meta,records);
            if(reminderEdit==null)return RouteBook.WriteResult.STORAGE_ERROR;
            editor.putString(REMINDER_LEDGER,reminderEdit.wire).remove(LEGACY_REMINDER);
            RoutineReminder obsolete=reminderEdit.obsolete;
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
        if(routineStorageFailed)return false;
        SharedPreferences.Editor editor=prefs.edit().putString("routes",new JSONObject(records).toString())
            .putString("routineFeedback",stats.toString()).putString("routineMeta",metadata.toString());
        invalidateMarker(editor,previous,oldTarget);
        ReminderEdit reminderEdit=editReminderLedger(previous,metadata,records);
        if(reminderEdit==null)return false;
        editor.putString(REMINDER_LEDGER,reminderEdit.wire).remove(LEGACY_REMINDER);
        RoutineReminder obsolete=reminderEdit.obsolete;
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
        String wire=routineCheckpointWire();
        if(wire==null){ // Same fail-closed cleanup as an invalid serialized marker.
            routineCommit(prefs.edit().remove("routineCheckpoint"));return null;
        }
        if(wire.isEmpty())return null;
        JSONObject meta=routineMeta();
        Map<String,String> records=routes();
        if(routineStorageFailed)return null; // Preserve marker while definitions are unreadable.
        for(Map.Entry<String,String> record:records.entrySet()){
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
        if(routineStorageFailed)return null;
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
        if(!before.encode().equals(routineCheckpointWire()))return false;
        if(after!=null){
            if(routineStorageFailed)return false;
            Recovery current=recoverRoutine();
            if(current==null||!current.checkpoint.encode().equals(before.encode())||after.ordinal>current.steps.size())return false;
        }
        SharedPreferences.Editor editor=prefs.edit();
        if(after==null)editor.remove("routineCheckpoint");else editor.putString("routineCheckpoint",after.encode());
        return routineCommit(editor);
    }
    // Receiver and Activity both run on the app's main thread. All route/ledger
    // mutations are serialized and use synchronous atomic SharedPreferences commits.
    private static final String REMINDER_LEDGER="routineReminderLedger",LEGACY_REMINDER="routineReminder";
    private static Map<UUID,Long> routeRevisions(JSONObject metadata,Map<String,String> records){
        Map<UUID,Long> result=new LinkedHashMap<>();
        for(String name:records.keySet()){
            JSONObject info=metadata.optJSONObject(name);UUID id=routeId(info);
            if(id==null)continue; // Old routes acquire stable identities when first used.
            long revision=info.optLong("revision",0);
            if(revision<1||result.put(id,revision)!=null)return null;
        }
        return result;
    }
    private static final class LedgerView {
        final String wire;final Map<UUID,Long> revisions;final RoutineReminderLedger ledger;
        LedgerView(String wire,Map<UUID,Long> revisions,RoutineReminderLedger ledger){
            this.wire=wire;this.revisions=revisions;this.ledger=ledger;
        }
    }
    private LedgerView reminderLedger(){
        if(routineStorageFailed)return null;
        try{return readReminderLedger();}
        catch(ClassCastException|IllegalArgumentException corrupt){return null;}
    }
    private LedgerView readReminderLedger(){
        Map<UUID,Long> revisions=routeRevisions(routineMeta(),routes());
        if(routineStorageFailed||revisions==null)return null;
        if(prefs.contains(REMINDER_LEDGER)){
            String wire=str(REMINDER_LEDGER,"");
            RoutineReminderLedger ledger=RoutineReminderLedger.restore(wire,revisions);
            return ledger==null?null:new LedgerView(wire,revisions,ledger);
        }
        String old=str(LEGACY_REMINDER,"");
        RoutineReminderLedger ledger=RoutineReminderLedger.empty();
        if(!old.isEmpty()){
            RoutineReminder legacy=null;
            for(Map.Entry<UUID,Long> route:revisions.entrySet()){
                legacy=RoutineReminder.restore(old,route.getKey(),route.getValue());
                if(legacy!=null)break;
            }
            if(legacy==null)return null; // Corrupt or stale legacy record fails closed.
            ledger=RoutineReminderLedger.importLegacy(legacy,revisions);
            if(ledger==null||!routineCommit(prefs.edit().putString(REMINDER_LEDGER,ledger.encode()).remove(LEGACY_REMINDER)))return null;
        }
        String wire=ledger.encode();
        if(RoutineReminderLedger.restore(wire,revisions)==null)return null;
        return new LedgerView(wire,revisions,ledger);
    }
    private static final class ReminderEdit {
        final String wire;final RoutineReminder obsolete;
        ReminderEdit(String wire,RoutineReminder obsolete){this.wire=wire;this.obsolete=obsolete;}
    }
    private ReminderEdit editReminderLedger(JSONObject previous,JSONObject updatedMetadata,Map<String,String> updatedRoutes){
        LedgerView current=reminderLedger();
        if(current==null)return null;
        Map<UUID,Long> after=routeRevisions(updatedMetadata,updatedRoutes);
        if(after==null)return null;
        UUID id=routeId(previous);
        if(id==null||!current.revisions.containsKey(id)){
            return RoutineReminderLedger.restore(current.wire,after)==null?null:new ReminderEdit(current.wire,null);
        }
        RoutineReminderLedger.Change change=RoutineReminderLedger.prepareInvalidation(
            current.wire,current.wire,current.revisions,after,id);
        RoutineReminderLedger.State next=change==null?null:change.commit(current.wire,current.revisions);
        return next==null?null:new ReminderEdit(next.wire,change.prior);
    }
    Map<String,RoutineReminder> savedReminders(){
        LedgerView current=reminderLedger();
        if(current==null)return null;
        Map<String,RoutineReminder> result=new LinkedHashMap<>();
        JSONObject metadata=routineMeta();
        for(String name:routes().keySet()){
            UUID id=routeId(metadata.optJSONObject(name));
            for(RoutineReminder reminder:current.ledger.records)
                if(reminder.routeId.equals(id)){result.put(name,reminder);break;}
        }
        return result;
    }
    RoutineReminder findReminder(UUID id,UUID generation){
        LedgerView current=reminderLedger();
        if(current==null)return null;
        for(RoutineReminder reminder:current.ledger.records)
            if(reminder.reminderId.equals(id)&&reminder.generation.equals(generation))return reminder;
        return null;
    }
    // Explicit reset is available only when the ledger cannot be validated. No token can post
    // after reset because the new ledger has no matching generation; no alarms are rearmed.
    boolean resetInvalidReminderLedger(){
        if(routineStorageFailed||reminderLedger()!=null)return false;
        return routineCommit(prefs.edit().putString(REMINDER_LEDGER,RoutineReminderLedger.empty().encode()).remove(LEGACY_REMINDER));
    }
    static final class ReminderArm {
        final RoutineReminderBook.Decision decision;final RoutineReminder reminder;
        ReminderArm(RoutineReminderBook.Decision decision,RoutineReminder reminder){
            this.decision=decision;this.reminder=reminder;
        }
    }
    private ReminderArm refusal(RoutineReminderBook.Decision reason){return new ReminderArm(reason,null);}
    ReminderArm armReminder(String name,String expected,long due,long now,boolean notificationsEnabled){
        if(!notificationsEnabled)return refusal(RoutineReminderBook.Decision.DENIED);
        if(routineStorageFailed)return refusal(RoutineReminderBook.Decision.INVALID);
        String key=Command.normalize(name);
        if(!routes().containsKey(key))return refusal(RoutineReminderBook.Decision.STALE);
        LedgerView current=reminderLedger();
        if(current==null)return refusal(RoutineReminderBook.Decision.INVALID);
        JSONObject meta=routineMeta(),info=meta.optJSONObject(key);UUID id=routeId(info);
        if(routineStorageFailed)return refusal(RoutineReminderBook.Decision.INVALID);
        if(id==null){
            info=newRouteMeta(null);id=routeId(info);
            try{meta.put(key,info);}catch(JSONException e){return refusal(RoutineReminderBook.Decision.INVALID);}
            // Only add identity; the existing ledger remains unchanged and valid.
            Map<UUID,Long> withIdentity=routeRevisions(meta,routes());
            if(RoutineReminderLedger.restore(current.wire,withIdentity)==null||
                !routineCommit(prefs.edit().putString("routineMeta",meta.toString())))return refusal(RoutineReminderBook.Decision.INVALID);
            current=reminderLedger();
            if(current==null)return refusal(RoutineReminderBook.Decision.INVALID);
        }
        RoutineReminder prior=null;
        for(RoutineReminder item:current.ledger.records)if(item.routeId.equals(id)){prior=item;break;}
        if(!Objects.equals(expected,prior==null?null:prior.encode()))return refusal(RoutineReminderBook.Decision.STALE);
        Long revision=current.revisions.get(id);
        if(revision==null)return refusal(RoutineReminderBook.Decision.STALE);
        RoutineReminderBook.Plan plan=RoutineReminderBook.schedule(current.ledger.records,id,revision,
            UUID.randomUUID(),UUID.randomUUID(),due,now,notificationsEnabled);
        if(plan.decision!=RoutineReminderBook.Decision.CREATE&&plan.decision!=RoutineReminderBook.Decision.REPLACE)return refusal(plan.decision);
        RoutineReminderLedger.Change change=RoutineReminderLedger.preparePlan(current.wire,current.wire,current.revisions,
            plan,System.currentTimeMillis(),notificationsEnabled,true);
        if(!commitReminderChange(change))return refusal(RoutineReminderBook.Decision.INVALID);
        if(change.prior!=null)AndroidRoutineReminder.cancel(context,change.prior);
        return new ReminderArm(plan.decision,change.next);
    }
    private boolean commitReminderChange(RoutineReminderLedger.Change change){
        if(change==null||routineStorageFailed)return false;
        LedgerView current=reminderLedger();
        if(current==null)return false;
        RoutineReminderLedger.State next=change.commit(current.wire,current.revisions);
        if(next==null||!current.revisions.equals(next.routes))return false;
        return routineCommit(prefs.edit().putString(REMINDER_LEDGER,next.wire).remove(LEGACY_REMINDER));
    }
    boolean replaceReminder(RoutineReminder expected,RoutineReminder next){
        LedgerView current=reminderLedger();
        if(current==null)return false;
        return commitReminderChange(RoutineReminderLedger.prepareDelivery(current.wire,current.wire,current.revisions,expected,next));
    }
    boolean cancelReminder(RoutineReminder expected){
        if(expected==null)return false;
        LedgerView current=reminderLedger();boolean saved=false;
        if(current!=null){
            RoutineReminderBook.Plan plan=RoutineReminderBook.cancel(current.ledger.records,expected.routeId,
                expected.routeRevision,expected.reminderId,expected.generation);
            // A stale status from the same generation must not alter a newer claim.
            if(plan.prior!=null&&plan.prior.encode().equals(expected.encode()))
                saved=commitReminderChange(RoutineReminderLedger.preparePlan(current.wire,current.wire,current.revisions,
                    plan,System.currentTimeMillis(),false,true));
        }
        AndroidRoutineReminder.cancel(context,expected);
        return saved;
    }
    boolean forgetReminder(RoutineReminder expected){
        LedgerView current=reminderLedger();
        if(current==null||expected==null)return false;
        boolean saved=commitReminderChange(RoutineReminderLedger.prepareForget(current.wire,current.wire,current.revisions,expected,true));
        if(saved)AndroidRoutineReminder.cancel(context,expected);
        return saved;
    }
    JSONArray history(){if(!bool("historyEnabled",false))return new JSONArray();try{return new JSONArray(str("history","[]"));}catch(JSONException ex){return new JSONArray();}}
    void saveCurrentChat(Object ownerEra,JSONArray messages){
        synchronized(PRIVACY){
            if(ownerEra==historyEra&&bool("historyEnabled",false))set("currentChat",messages.toString());
        }
    }
    void saveChat(Object ownerEra,JSONArray messages){
        synchronized(PRIVACY){
            if(ownerEra!=historyEra||!bool("historyEnabled",false)||messages.length()==0)return;
            JSONArray old=history(), next=new JSONArray();
            // Private storage, max ten chats; no upload or backup.
            next.put(messages);
            for(int i=0;i<Math.min(old.length(),9);i++)next.put(old.opt(i));
            set("history",next.toString());
        }
    }
    boolean clearHistory(){synchronized(PRIVACY){historyEra=new Object();return PRIVACY.clear(privacyStorage,PrivacyPreferencePolicy.HISTORY);}}
}
