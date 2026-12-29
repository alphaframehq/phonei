package com.phonei.emulator;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.net.TrafficStats;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;
import org.json.JSONObject;

/** Native picker QA only against a dedicated scratch overlay APK and local TLS fixture. */
public final class DevProviderPickerSmoke extends Instrumentation {
    private static final String APP="com.phonei.app.dev";
    private static final String BASE="https://api.example.net/openai/v1";
    private static final String KEY="synthetic-provider-contract-key";
    private static final String BASE_FIELD="HTTPS API base (e.g. https://api.your-provider.com/v1)";
    private static final String KEY_FIELD="API key (session only)";
    private static final String MODEL_FIELD="Model ID (or choose from fetched list)";
    private static final long WAIT=18000;
    private UiAutomation ui;
    private Bundle args;
    private String stage="startup";
    private Class<?> adapter;
    private String profile,provider,endpoint,catalog,selected,modelLabel;
    @Override public void onCreate(Bundle arguments){super.onCreate(arguments);args=arguments;start();}
    @Override public void onStart(){
        Bundle out=new Bundle();
        try{
            ui=getUiAutomation();
            Context context=getTargetContext();
            if(!APP.equals(context.getPackageName())||!(("1".equals(shell("getprop ro.kernel.qemu").trim()))||
                "1".equals(shell("getprop ro.boot.qemu").trim()))||(context.getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0)
                throw new AssertionError("Isolated development emulator required");
            profile=args==null?"":args.getString("provider","");
            switch(profile){
                case "openrouter":
                    provider="OpenRouter";catalog="https://openrouter.ai/api/v1/models/user";endpoint="https://openrouter.ai/api/v1/chat/completions";
                    selected="vendor/second";modelLabel=selected+" · Chat compatibility unverified";break;
                case "gemini":
                    provider="Google AI Studio (Gemini)";catalog="https://generativelanguage.googleapis.com/v1beta/models";
                    selected="gemini-second";endpoint=catalog+"/"+selected+":generateContent";modelLabel=selected+" · generateContent · text unverified";break;
                case "custom":
                    provider="OpenAI-compatible";catalog=BASE+"/models";endpoint=BASE+"/chat/completions";
                    selected="custom-second";modelLabel=selected+" · Chat compatibility unverified";break;
                default:throw new AssertionError("Unknown synthetic provider profile");
            }
            int port=Integer.parseInt(args.getString("fixture_port","0"));
            // The QA overlay's actual two provider factories are bound to this loopback-only adapter.
            // A normal APK lacks this class and fails before opening any native provider review.
            adapter=Class.forName("com.phonei.app.ProviderQaExchange",true,context.getClassLoader());
            Object marker=adapter.getMethod("configure",Context.class,int.class,String.class).invoke(null,context,port,shell("cat /data/local/tmp/phonei-provider-qa/ca.pem"));
            if(!"PHONEI_PROVIDER_QA_LOOPBACK_ONLY".equals(marker))throw new AssertionError("Fixture not verified");
            AccessibilityServiceInfo info=ui.getServiceInfo();info.flags|=AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;ui.setServiceInfo(info);
            SharedPreferences prefs=context.getSharedPreferences("phonei_private",Context.MODE_PRIVATE);
            if(!prefs.getAll().isEmpty()||!prefs.edit().putString("language","English").putString("theme","System")
                .putString("mode","Cloud").putBoolean("historyEnabled",false).commit())
                throw new AssertionError("Fresh fixture data required");
            stage="provider setup";launch();await("Send ↑");
            tap("Connect AI");await("AI & offline");tapReachable("Choose AI provider");await("Development API tester");
            chooseProvider(provider);if(profile.equals("custom"))setNamed(BASE_FIELD,BASE,false);
            setNamed(KEY_FIELD,KEY,true);requireBlankModel();
            requireCounts(0,0);

            stage="fetch actual review cancellation";
            tapReachable("Fetch models");await("Fetch model catalog?");awaitContains(catalog);tap("Cancel");
            await("Development API tester");requireCounts(0,0);requireBlankModel();
            stage="first page actual review and result";
            tapReachable("Fetch models");await("Fetch model catalog?");awaitContains(catalog);tap("Continue");
            awaitContains((profile.equals("openrouter")?"98":profile.equals("gemini")?"1":"2")+" models loaded.");
            requireCounts(1,0);requireBlankModel();
            int pages=1;
            if(!profile.equals("custom")){
                stage="explicit next page review";
                tapReachable("Fetch next page");await("Fetch model catalog?");awaitContains(catalog);tap("Cancel");
                await("Development API tester");requireCounts(1,0);
                tapReachable("Fetch next page");await("Fetch model catalog?");awaitContains(catalog);tap("Continue");
                awaitContains((profile.equals("openrouter")?"99":"2")+" models loaded.");
                pages=2;requireCounts(pages,0);requireBlankModel();
            }
            stage="actual fetched model selection";
            tapReachable("Choose fetched model");await("Choose model");
            tapReachable(modelLabel);
            AccessibilityNodeInfo field=reachableField(MODEL_FIELD);
            if(field.getText()==null||!selected.contentEquals(field.getText()))throw new AssertionError("Actual selected model not applied");
            requireCounts(pages,0);
            stage="test reviewed cancel then success";
            tapReachable("Test selected model");await("Test this model once?");awaitContains(endpoint);awaitContains(selected);tap("Cancel");
            await("Development API tester");requireCounts(pages,0);
            testSelected("normal","Untrusted test response:");requireCounts(pages,1);
            stage="test reviewed 401 review";
            testSelected("401","Authorization denied");stage="test reviewed 401 count";requireCounts(pages,2);
            stage="test reviewed 429 review";
            testSelected("429","quota or rate limit");stage="test reviewed 429 count";requireCounts(pages,3);
            stage="test reviewed timeout review";
            testSelected("timeout","outcome may be uncertain");stage="test reviewed timeout count";requireCounts(pages,4);
            if(fixtureState().getInt("timeoutMode")!=1)throw new AssertionError("Reviewed fixture timeout request not accepted");

            stage="active model edit cancels stale test";
            adapter.getMethod("selectMode",String.class).invoke(null,"cancel");
            tapReachable("Test selected model");await("Test this model once?");awaitContains(endpoint);awaitContains(selected);tap("Continue");
            long started=SystemClock.uptimeMillis()+4000;boolean arrived=false;
            while(SystemClock.uptimeMillis()<started){JSONObject status=fixtureState();
                if(status.getInt("generations")==5&&status.getInt("cancelMode")==1&&status.getInt("cancelReplyAttempted")==0){arrived=true;break;}
                SystemClock.sleep(75);}
            if(!arrived)throw new AssertionError("Reviewed synthetic test did not reach held provider");
            requireCounts(pages,5);
            setNamed(MODEL_FIELD,selected+"-changed",false);
            awaitContains("Selection changed; verification not recorded.");
            adapter.getMethod("releaseCancelled").invoke(null);
            long returned=SystemClock.uptimeMillis()+4000;boolean attempted=false;
            while(SystemClock.uptimeMillis()<returned){if(fixtureState().getInt("cancelReplyAttempted")==1){attempted=true;break;}SystemClock.sleep(75);}
            if(!attempted)throw new AssertionError("Held fixture did not attempt stale result");
            long quiet=SystemClock.uptimeMillis()+800;
            while(SystemClock.uptimeMillis()<quiet){
                if(contains(root(),"Untrusted test response:")||!contains(root(),"Selection changed; verification not recorded."))
                    throw new AssertionError("Old verification reappeared after actual model edit");
                SystemClock.sleep(60);}
            requireCounts(pages,5);
            stage="provider change invalidates model";
            chooseProvider(profile.equals("gemini")?"OpenRouter":"Google AI Studio (Gemini)");
            requireBlankModel();AccessibilityNodeInfo choose=reachable("Choose fetched model",false);
            if(choose.isEnabled())throw new AssertionError("Old catalog still selectable");
            requireCounts(pages,5);
            if(contains(root(),KEY))throw new AssertionError("Fixture credential exposed");
            for(Map.Entry<String,?> item:prefs.getAll().entrySet())if(String.valueOf(item.getValue()).contains(KEY))
                throw new AssertionError("Fixture key persisted");
            out.putString("stream","PHONEI_PROVIDER_PICKER_PASS provider="+profile+" actualReviews=true explicitModel=true noAutoSelect=true noAccidentalSend=true fixtureLists="+pages+" fixtureTests=5 editInvalidatesInFlight=true staleCatalogCleared=true realTls=true\n");
            finish(Activity.RESULT_OK,out);
        }catch(Throwable failure){
            // Keep diagnostic substages and fixture counts fixed, no payloads,
            // credential values, request paths or provider/body error details.
            String marker="PHONEI_PROVIDER_PICKER_FAIL stage="+stage+" type="+failure.getClass().getSimpleName()+"\n";
            try{JSONObject counts=fixtureState();if("openrouter".equals(profile)||"gemini".equals(profile)||"custom".equals(profile))
                marker+="PHONEI_PROVIDER_PICKER_STATE provider="+profile+" calls="+counts.getInt("calls")+" lists="+counts.getInt("lists")
                    +" generations="+counts.getInt("generations")+" rejected="+counts.getInt("rejected")+" timeoutMode="+counts.getInt("timeoutMode")
                    +" cancelMode="+counts.getInt("cancelMode")+"\n";
            }catch(Exception unavailable){}
            out.putString("stream",marker);finish(Activity.RESULT_CANCELED,out);
        }
    }
    private void chooseProvider(String label){
        if(find(root(),"Choose provider",false)!=null)tapReachable("Choose provider");else tapReachable("Provider");
        tap(label);
        // Wait for actual provider selection to be reflected before filling credentials.
        awaitContains(label.equals("OpenAI-compatible")?BASE_FIELD:label);
    }
    private void requireBlankModel(){
        AccessibilityNodeInfo n=reachableField(MODEL_FIELD);CharSequence text=n.getText();
        if(text!=null&&text.length()!=0&&!MODEL_FIELD.contentEquals(text))throw new AssertionError("Model was automatically selected");
    }
    private JSONObject fixtureState()throws Exception{return new JSONObject((String)adapter.getMethod("snapshot").invoke(null));}
    private void requireCounts(int lists,int generated)throws Exception{
        JSONObject state=fixtureState();
        if(state.getInt("lists")!=lists||state.getInt("generations")!=generated||state.getInt("calls")!=lists+generated||state.getInt("rejected")!=0)
            throw new AssertionError("Unexpected synthetic network attempt");
    }
    private void testSelected(String mode,String evidence)throws Exception{
        adapter.getMethod("selectMode",String.class).invoke(null,mode);
        tapReachable("Test selected model");await("Test this model once?");awaitContains(endpoint);awaitContains(selected);tap("Continue");
        if("401".equals(mode)||"429".equals(mode)||"timeout".equals(mode))stage="test reviewed "+mode+" response";
        awaitContains(evidence);await("Development API tester");
    }
    private long traffic(boolean tx){
        int uid=getTargetContext().getApplicationInfo().uid;
        if(uid!=android.os.Process.myUid())return TrafficStats.UNSUPPORTED;
        try{return tx?TrafficStats.getUidTxBytes(uid):TrafficStats.getUidRxBytes(uid);}
        catch(RuntimeException ignored){return TrafficStats.UNSUPPORTED;}
    }
    private void launch(){
        getTargetContext().startActivity(new Intent(Intent.ACTION_MAIN)
            .setClassName(APP,"com.phonei.app.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP));
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){if(APP.equals(packageName()))return;SystemClock.sleep(120);}
        throw new AssertionError("Target app did not open");
    }
    private void awaitAway(){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            String current=packageName();
            if(!current.isEmpty()&&!APP.equals(current))return;
            SystemClock.sleep(120);
        }
        throw new AssertionError("App did not leave foreground");
    }
    private AccessibilityNodeInfo root(){return ui.getRootInActiveWindow();}
    private String packageName(){
        AccessibilityNodeInfo r=root();return r==null||r.getPackageName()==null?"":r.getPackageName().toString();
    }
    private static boolean label(CharSequence value,String expected){
        if(value==null)return false;
        String s=value.toString().toLowerCase(Locale.ROOT),e=expected.toLowerCase(Locale.ROOT);
        return s.equals(e)||s.startsWith(e+", ");
    }
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node,String expected,boolean editable){
        if(node==null)return null;
        if(node.isVisibleToUser()&&(!editable||node.isEditable())&&
            (label(node.getText(),expected)||label(node.getContentDescription(),expected)||label(node.getHintText(),expected)))return node;
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo found=find(node.getChild(i),expected,editable);if(found!=null)return found;
        }
        return null;
    }
    private static AccessibilityNodeInfo firstField(AccessibilityNodeInfo node){
        if(node==null)return null;
        if(node.isVisibleToUser()&&node.isEditable())return node;
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo found=firstField(node.getChild(i));if(found!=null)return found;
        }
        return null;
    }
    private static boolean contains(AccessibilityNodeInfo node,String expected){
        if(node==null)return false;
        if(node.getText()!=null&&node.getText().toString().contains(expected))return true;
        if(node.getContentDescription()!=null&&node.getContentDescription().toString().contains(expected))return true;
        for(int i=0;i<node.getChildCount();i++)if(contains(node.getChild(i),expected))return true;
        return false;
    }
    private void await(String expected){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            if(find(root(),expected,false)!=null)return;SystemClock.sleep(130);
        }
        throw new AssertionError("Expected control missing");
    }
    private void awaitContains(String expected){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            if(contains(root(),expected))return;SystemClock.sleep(130);
        }
        throw new AssertionError("Expected review text missing");
    }
    private void assertAbsent(String expected,long duration){
        long until=SystemClock.uptimeMillis()+duration;
        while(SystemClock.uptimeMillis()<until){
            if(find(root(),expected,false)!=null)throw new AssertionError("Unexpected review");
            SystemClock.sleep(90);
        }
    }
    private static boolean click(AccessibilityNodeInfo node){
        for(AccessibilityNodeInfo n=node;n!=null;n=n.getParent())
            if(n.isEnabled()&&n.isClickable()&&n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return true;
        return false;
    }
    private void tap(String expected){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            if(click(find(root(),expected,false)))return;SystemClock.sleep(130);
        }
        throw new AssertionError("Could not click expected control");
    }
    private static AccessibilityNodeInfo scrollable(AccessibilityNodeInfo node){
        if(node==null)return null;
        if(node.isVisibleToUser()&&node.isScrollable())return node;
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo sc=scrollable(node.getChild(i));if(sc!=null)return sc;
        }
        return null;
    }
    private AccessibilityNodeInfo reachable(String expected,boolean editable){
        // Re-query after each bounded accessibility scroll; never click coordinates
        // or guess at a clipped row in the secure credential dialog.
        for(int phase=0;phase<2;phase++)for(int i=0;i<14;i++){
            AccessibilityNodeInfo n=find(root(),expected,editable);
            if(n!=null)return n;
            AccessibilityNodeInfo sc=scrollable(root());
            if(sc==null||!sc.performAction(phase==0?AccessibilityNodeInfo.ACTION_SCROLL_FORWARD:AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD))break;
            SystemClock.sleep(220);
        }
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            AccessibilityNodeInfo n=find(root(),expected,editable);
            if(n!=null)return n;SystemClock.sleep(130);
        }
        throw new AssertionError("Expected accessible target not reachable");
    }
    private AccessibilityNodeInfo reachableField(String expected){return reachable(expected,true);}
    private void tapReachable(String expected){reachable(expected,false);tap(expected);}
    private static boolean set(AccessibilityNodeInfo target,String value){
        if(target==null)return false;
        Bundle b=new Bundle();b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value);
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,b);
    }
    private void setNamed(String expected,String value,boolean password){
        AccessibilityNodeInfo target=reachableField(expected);
        if(password&&!target.isPassword())throw new AssertionError("Password field not marked as password");
        if(!set(target,value))throw new AssertionError("Could not enter synthetic field");
        SystemClock.sleep(220);target=reachableField(expected);
        if(!password&&(target.getText()==null||!value.contentEquals(target.getText())))throw new AssertionError("Synthetic field changed");
    }
    private void setComposer(String value){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            AccessibilityNodeInfo target=firstField(root());
            if(set(target,value)){SystemClock.sleep(180);AccessibilityNodeInfo f=firstField(root());
                if(f!=null&&f.getText()!=null&&value.contentEquals(f.getText()))return;}
            SystemClock.sleep(120);
        }
        throw new AssertionError("Could not enter synthetic composer text");
    }
    private String shell(String command)throws Exception{
        try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command));
            ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] bytes=new byte[1024];int count;
            while((count=in.read(bytes))!=-1)out.write(bytes,0,count);
            return out.toString("UTF-8");
        }
    }
}
