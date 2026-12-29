package com.phonei.app;

import java.util.*;

/** Pure policy for local consent/preferences. The adapter commits each group atomically. */
final class PrivacyPreferencePolicy {
    static final String HISTORY="historyEnabled", LEARNING="personalize";
    private static final Map<String,Set<String>> GROUPS=new LinkedHashMap<>();
    static {
        GROUPS.put(HISTORY,Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList("history","currentChat"))));
        GROUPS.put(LEARNING,Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList("profileLanguages","profileActions","routineFeedback"))));
    }
    interface Storage {
        /** null means absent; a non-Boolean value is corrupt and cannot grant consent. */
        Object flag(String key);
        boolean contains(String key);
        /** One synchronous transaction. flag/value may be null for a deletion-only reset. */
        boolean commit(String flag,Boolean value,Set<String> remove);
    }
    private final Set<String> blocked=new HashSet<>();
    static boolean protectedToggle(String key){return GROUPS.containsKey(key);}
    static String groupForData(String key){
        for(Map.Entry<String,Set<String>> group:GROUPS.entrySet())if(group.getValue().contains(key))return group.getKey();
        return null;
    }
    static boolean defaultEnabled(String key){return LEARNING.equals(key);}
    synchronized boolean enabled(Storage storage,String key){
        if(!protectedToggle(key)||blocked.contains(key))return false;
        Object value=storage.flag(key);
        return value==null?defaultEnabled(key):Boolean.TRUE.equals(value);
    }
    synchronized boolean canAccess(Storage storage,String dataKey){
        String group=groupForData(dataKey);
        return group==null||enabled(storage,group);
    }
    synchronized boolean setEnabled(Storage storage,String group,boolean enabled){
        if(!protectedToggle(group))return false;
        // An enable after a disabled, failed or corrupt consent must never bring
        // legacy stale content back. A redundant enable while already on preserves it.
        Set<String> remove=(!enabled||!enabled(storage,group))?GROUPS.get(group):Collections.emptySet();
        boolean ok=commit(storage,group,enabled,remove);
        if(ok)blocked.remove(group);else blocked.add(group);
        return ok;
    }
    synchronized boolean clear(Storage storage,String group){
        if(!protectedToggle(group))return false;
        boolean ok=commit(storage,null,null,GROUPS.get(group));
        if(!ok)blocked.add(group);
        // A deletion-only reset does not grant consent or lift a failed toggle.
        return ok;
    }
    private static boolean commit(Storage storage,String flag,Boolean value,Set<String> remove){
        try{return storage.commit(flag,value,remove);}
        catch(RuntimeException failed){return false;}
    }
    synchronized void cleanupDisabled(Storage storage){
        for(String group:GROUPS.keySet()){
            if(enabled(storage,group))continue;
            for(String key:GROUPS.get(group))if(storage.contains(key)){clear(storage,group);break;}
        }
    }
}
