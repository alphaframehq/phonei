package com.phonei.app;

import java.util.*;

/** Synthetic consent, crash and storage-failure fixtures; no actual private data. */
public final class PrivacyPreferencePolicyTest {
    private static int checks;
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);checks++;}
    private static final class MemoryStore implements PrivacyPreferencePolicy.Storage {
        final Map<String,Object> disk=new LinkedHashMap<>(), memory=new LinkedHashMap<>();
        boolean fail,throwFailure;
        int commits;
        void seed(String k,Object value){disk.put(k,value);memory.put(k,value);}
        public Object flag(String key){return memory.get(key);}
        public boolean contains(String key){return memory.containsKey(key);}
        public boolean commit(String flag,Boolean value,Set<String> remove){
            commits++;
            if(throwFailure)throw new IllegalStateException("synthetic storage failure");
            Map<String,Object> next=new LinkedHashMap<>(memory);
            if(flag!=null)next.put(flag,value);
            for(String key:remove)next.remove(key);
            memory.clear();memory.putAll(next);
            if(fail)return false;
            disk.clear();disk.putAll(next);return true;
        }
        void restart(){memory.clear();memory.putAll(disk);}
    }
    public static void main(String[] ignored){
        MemoryStore store=new MemoryStore();
        PrivacyPreferencePolicy policy=new PrivacyPreferencePolicy();
        String h=PrivacyPreferencePolicy.HISTORY,l=PrivacyPreferencePolicy.LEARNING;
        check(!policy.enabled(store,h)&&policy.enabled(store,l),"history default off; existing learning default preserved");
        check(!policy.canAccess(store,"history")&&policy.canAccess(store,"profileLanguages"),"data gates");
        check(policy.canAccess(store,"routes")&&policy.canAccess(store,"routineCheckpoint")&&policy.canAccess(store,"approval_WIFI"),"unrelated approvals/routines untouched");
        store.seed("history","synthetic old archive");store.seed("currentChat","synthetic old saved chat");
        store.seed("routes","synthetic taught routine");store.seed("profileLanguages","Hindi,Hindi,Hindi");
        policy.cleanupDisabled(store);
        check(!store.disk.containsKey("history")&&!store.disk.containsKey("currentChat"),"legacy stale off-group cleaned on startup");
        check(store.disk.containsKey("routes")&&store.disk.containsKey("profileLanguages"),"cleanup retains authorized unrelated data");
        store.seed("history","stale after interrupted older build");store.seed("currentChat","stale older current");
        int before=store.commits;
        check(policy.setEnabled(store,h,true)&&store.commits==before+1,"enable atomic single transaction");
        check(policy.enabled(store,h)&&!store.disk.containsKey("history")&&!store.disk.containsKey("currentChat"),"enable cannot restore stale old data");
        store.seed("history","synthetic authorized archive");store.seed("currentChat","synthetic authorized chat");
        check(policy.setEnabled(store,h,true)&&store.disk.containsKey("history"),"redundant enable preserves previously consented data");
        before=store.commits;
        check(policy.setEnabled(store,h,false)&&store.commits==before+1,"disable atomic single transaction");
        check(Boolean.FALSE.equals(store.disk.get(h))&&!store.disk.containsKey("history")&&!store.disk.containsKey("currentChat"),"flag and both data keys removed together");
        store.restart();policy=new PrivacyPreferencePolicy();
        check(!policy.enabled(store,h)&&!policy.canAccess(store,"currentChat"),"restart after successful disable remains off");
        check(policy.setEnabled(store,h,true)&&!store.disk.containsKey("history")&&!store.disk.containsKey("currentChat"),"restart and re-enable cannot resurrect archived data");
        store.seed("history","synthetic archive");store.seed("currentChat","synthetic current");
        check(policy.clear(store,h)&&policy.enabled(store,h)&&!store.disk.containsKey("history")&&!store.disk.containsKey("currentChat"),"explicit history clear atomically removes both, keeps consent");
        store.seed("profileLanguages","Hindi,Hindi,Hindi");store.seed("profileActions","WIFI,WIFI,WIFI");
        store.seed("routineFeedback","synthetic feedback");store.seed("routineCheckpoint","synthetic opaque marker");
        check(policy.clear(store,l)&&policy.enabled(store,l),"explicit learning reset retains enabled preference");
        for(String key:new String[]{"profileLanguages","profileActions","routineFeedback"})check(!store.disk.containsKey(key),"clear learned "+key);
        check(store.disk.containsKey("routes")&&store.disk.containsKey("routineCheckpoint"),"clear profile leaves routines/recovery");
        store.seed(l,"not a boolean");store.seed("profileLanguages","synthetic stale");
        check(!policy.enabled(store,l)&&!policy.canAccess(store,"profileLanguages"),"corrupt flag fails closed even for default-on learning");
        policy.cleanupDisabled(store);
        check(!store.disk.containsKey("profileLanguages"),"corrupt consent cleanup");
        check(policy.setEnabled(store,l,true)&&policy.enabled(store,l),"explicit re-enable after corrupt flag");
        store.seed("profileLanguages","synthetic recent evidence");store.seed("routineFeedback","synthetic recent");
        check(policy.setEnabled(store,l,false)&&!policy.canAccess(store,"routineFeedback"),"disable learning gates feedback");
        check(!store.disk.containsKey("profileLanguages")&&!store.disk.containsKey("routineFeedback"),"disable learning removes data atomically");
        store.seed("history","synthetic authorized");
        store.fail=true;before=store.commits;
        check(!policy.setEnabled(store,h,false)&&store.commits==before+1,"failed commit reported, not confirmed");
        check(!policy.enabled(store,h)&&!policy.canAccess(store,"history"),"failed write blocks process access");
        check(Boolean.TRUE.equals(store.disk.get(h))&&store.disk.containsKey("history"),"failure may leave prior disk; never claim deletion");
        store.restart();
        check(!policy.canAccess(store,"history"),"blocked same-process even if old snapshot reappears");
        store.fail=false;
        check(policy.setEnabled(store,h,false)&&!store.disk.containsKey("history"),"explicit retry completes deletion");
        store.restart();policy=new PrivacyPreferencePolicy();
        check(!policy.enabled(store,h)&&!store.disk.containsKey("history"),"successful retry survives simulated crash");
        store.fail=true;
        check(!policy.setEnabled(store,h,true)&&!policy.canAccess(store,"currentChat"),"failed enable never grants access");
        store.fail=false;
        check(policy.clear(store,h)&&!policy.enabled(store,h),"deletion-only reset does not grant consent or unblock failed enable");
        check(policy.setEnabled(store,h,true)&&policy.enabled(store,h),"explicit successful retry grants future consent");
        store.seed("history","synthetic current");store.fail=true;
        check(!policy.clear(store,h)&&!policy.canAccess(store,"history"),"failed reset blocks history access");
        store.fail=false;
        store.throwFailure=true;
        check(!policy.setEnabled(store,l,true)&&!policy.canAccess(store,"profileLanguages"),"storage exception fails closed");
        store.throwFailure=false;
        check(!policy.setEnabled(store,"approval_WIFI",true),"cannot toggle unrelated permission");
        HistoryBoundary boundary=new HistoryBoundary();
        check(boundary.startIndex(5)==0,"restored authorized chat default");
        boundary.beginAfter(5);
        check(boundary.startIndex(5)==5&&boundary.startIndex(8)==5,"old visible messages excluded, only future suffix eligible");
        boundary.removedPrefix(2);
        check(boundary.startIndex(7)==3,"message rollover tracks boundary");
        boundary.removedPrefix(5);
        check(boundary.startIndex(2)==0,"all private prefix trimmed");
        boundary.beginAfter(4);
        check(boundary.startIndex(2)==2,"unexpected shorter list fails closed");
        boundary.reset();
        check(boundary.startIndex(2)==0,"explicit new/loaded authorized chat resets");
        System.out.println(checks+" privacy consent, storage and history-boundary checks passed");
    }
}
