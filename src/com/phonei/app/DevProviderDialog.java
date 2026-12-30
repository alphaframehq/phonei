package com.phonei.app;

import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.pm.ApplicationInfo;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.IOException;
import java.util.*;

/** Debug-only, foreground settings dialog. Never stores keys or automatically calls a provider. */
final class DevProviderDialog implements AutoCloseable {
    private final MainActivity activity;
    private final DevProviderSession session;
    private final DevProviderSession.Runner runner;
    private final List<DevProviderClient.Model> models=new ArrayList<>();
    private AlertDialog dialog,reviewDialog,picker;
    private Spinner providers;private EditText base,key,model;
    private TextView destination,status;
    private Button fetch,more,pick,test,enable,disable;
    private DevProviderClient.Target current;
    private DevProviderClient.Provider lastProvider;
    private String cursor;private int pages;
    private boolean changing,busy,closed;
    private DevProviderClient.DiscoveryEvidence catalogEvidence;
    private DevProviderClient.PageState catalogState;
    private MainActivity.EndpointTest testObserved=MainActivity.EndpointTest.NOT_RUN;
    DevProviderDialog(MainActivity activity,DevProviderSession session){
        this.activity=activity;this.session=session;
        runner=new DevProviderSession.Runner(activity::runOnUiThread,DevProviderClient.Network::new);
    }
    static boolean allowed(MainActivity a){
        return DevProviderClient.allowedBuild(a.getPackageName(),(a.getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)!=0);
    }
    private String t(String en,String hi){return activity.safety(en,hi);}
    private boolean available(){
        KeyguardManager lock=activity.getSystemService(KeyguardManager.class);
        return allowed(activity)&&activity.foreground&&lock!=null&&!lock.isDeviceLocked();
    }
    void show(){
        if(!available()){close();return;}
        LinearLayout form=activity.vertical();form.setPadding(activity.dp(18),activity.dp(8),activity.dp(18),activity.dp(12));
        activity.label(form,t("Developer testing only. Use your own restricted provider key. API requests may incur charges. A foreground session is cleared when you leave the app.","केवल डेवलपर परीक्षण। अपनी सीमित API कुंजी उपयोग करें। API कॉल पर शुल्क लग सकता है। ऐप से बाहर जाने पर सेशन मिट जाएगा।"),14,activity.fg);
        providers=new Spinner(activity);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,new String[]{
            t("Choose provider","प्रदाता चुनें"),"OpenRouter","Google AI Studio (Gemini)","OpenAI-compatible"});
        providers.setAdapter(adapter);providers.setContentDescription(t("Provider","प्रदाता"));
        form.addView(providers,new LinearLayout.LayoutParams(-1,-2));
        base=field(t("HTTPS API base (e.g. https://api.your-provider.com/v1)","HTTPS API बेस URL"),false);
        form.addView(base);base.setVisibility(View.GONE);
        destination=activity.txt(t("Choose a provider first","पहले प्रदाता चुनें"),14,activity.fg);form.addView(destination);
        key=field(t("API key (session only)","API कुंजी (केवल सेशन)"),true);form.addView(key);
        model=field(t("Model ID (or choose from fetched list)","मॉडल आईडी (या सूची से चुनें)"),false);form.addView(model);
        fetch=activity.button(t("Fetch models","मॉडल सूची लाएँ"),true,v->fetch(false));form.addView(fetch);
        more=activity.button(t("Fetch next page","अगला पेज लाएँ"),false,v->fetch(true));form.addView(more);
        pick=activity.button(t("Choose fetched model","सूची से मॉडल चुनें"),false,v->choose());form.addView(pick);
        test=activity.button(t("Test selected model","चुने मॉडल का परीक्षण"),false,v->requestTest());form.addView(test);
        enable=activity.button(t("Enable reviewed AI chat for this session","इस सेशन में समीक्षा के साथ AI चैट चालू करें"),true,v->enable());form.addView(enable);
        disable=activity.button(t("Disable development AI session","डेवलपमेंट AI सेशन बंद करें"),false,v->{
            disableSession();clearDraft();update();status.setText(t("Development AI session disabled.","डेवलपमेंट AI सेशन बंद है।"));
        });form.addView(disable);
        status=activity.txt(t("No requests sent.","कोई अनुरोध नहीं भेजा गया।"),14,activity.fg);
        status.setTextIsSelectable(false);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);form.addView(status);
        ScrollView scroll=new ScrollView(activity);scroll.setFillViewport(false);scroll.addView(form);
        dialog=activity.dialogBuilder().setTitle(activity.safety("Development API tester","डेवलपमेंट API परीक्षक"))
            .setView(scroll).setNegativeButton(t("Close","बंद करें"),null).create();
        dialog.setOnDismissListener(d->{close();activity.refreshConnectionStatus();});secure(dialog);dialog.show();secure(dialog);
        providers.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int pos,long id){if(!changing)targetChanged();}
            public void onNothingSelected(AdapterView<?> p){if(!changing)targetChanged();}
        });
        watch(base,()->{if(!changing)targetChanged();});
        watch(key,()->{if(!changing){runner.cancel();busy=false;models.clear();cursor=null;pages=0;catalogEvidence=null;catalogState=null;resetTestEvidence();update();}});
        watch(model,()->{if(!changing){runner.cancel();busy=false;resetTestEvidence();update();}});
        update();
    }
    private EditText field(String hint,boolean secret){
        EditText edit=new EditText(activity);edit.setHint(hint);edit.setContentDescription(hint);edit.setSingleLine(true);
        edit.setTextColor(activity.fg);edit.setHintTextColor(activity.muted);
        edit.setSaveEnabled(false);edit.setSaveFromParentEnabled(false);edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        edit.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            |(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_VARIATION_URI));
        edit.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|EditorInfo.IME_ACTION_DONE);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(secret?512:320)});
        if(secret){
            // User-initiated paste is allowed; no app clipboard reads, copy or cut.
            ActionMode.Callback noCopy=new ActionMode.Callback(){
                public boolean onCreateActionMode(ActionMode mode,Menu menu){return true;}
                public boolean onPrepareActionMode(ActionMode mode,Menu menu){menu.removeItem(android.R.id.copy);menu.removeItem(android.R.id.cut);return true;}
                public boolean onActionItemClicked(ActionMode mode,MenuItem item){return item.getItemId()==android.R.id.copy||item.getItemId()==android.R.id.cut;}
                public void onDestroyActionMode(ActionMode mode){}
            };
            edit.setCustomSelectionActionModeCallback(noCopy);edit.setCustomInsertionActionModeCallback(noCopy);
        }
        return edit;
    }
    private void watch(EditText edit,Runnable change){edit.addTextChangedListener(new TextWatcher(){
        public void beforeTextChanged(CharSequence s,int start,int count,int after){}
        public void onTextChanged(CharSequence s,int start,int before,int count){}
        public void afterTextChanged(Editable e){change.run();}
    });}
    private void secure(AlertDialog d){if(d.getWindow()!=null)d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);}
    private DevProviderClient.Provider provider(){
        int i=providers.getSelectedItemPosition();
        return i<=0?null:DevProviderClient.Provider.values()[i-1];
    }
    private void targetChanged(){
        if(closed)return;
        DevProviderClient.Provider p=provider();base.setVisibility(p==DevProviderClient.Provider.COMPATIBLE?View.VISIBLE:View.GONE);
        DevProviderClient.Target next=null;
        try{next=DevProviderClient.Target.of(p,base.getText().toString());}catch(IOException ignored){}
        if(p!=lastProvider||!Objects.equals(next,current)){
            // Change any destination/provider invalidates previous key, catalog and enabled session.
            DevProviderSession.Review old=session.review();
            if(old!=null&&!Objects.equals(old.target,next))disableSession();
            clearDraft();current=next;lastProvider=p;
        }
        update();
    }
    private void disableSession(){
        // Remove exact recognized matches while the retiring key can still identify them.
        activity.redactDevCredentialDraft();
        session.disable();activity.clearDevEndpointEvidence();
    }
    private void resetTestEvidence(){
        testObserved=MainActivity.EndpointTest.NOT_RUN;
        if(status!=null)status.setText(activity.tr("Selection changed; verification not recorded.","चयन बदला; सत्यापन दर्ज नहीं है।"));
    }
    private void clearDraft(){
        runner.cancel();busy=false;models.clear();cursor=null;pages=0;catalogEvidence=null;catalogState=null;resetTestEvidence();changing=true;
        if(key!=null)key.setText("");if(model!=null)model.setText("");
        changing=false;
    }
    private char[] credential(){
        Editable text=key.getText();char[] value=new char[text.length()];text.getChars(0,text.length(),value,0);return value;
    }
    private String selectedModel(){return current==null?null:DevProviderClient.modelId(current.provider,model.getText().toString());}
    private void update(){
        if(closed||fetch==null)return;
        char[] secret=credential();
        boolean valid=DevProviderClient.validKey(secret),ready=current!=null&&valid;
        String id=selectedModel();boolean selected=id!=null&&!DevProviderClient.containsKey(id,secret);
        String details;
        if(current==null)details=t("Choose a valid public HTTPS API base.","मान्य सार्वजनिक HTTPS API बेस चुनें।");
        else if(DevProviderClient.containsKey(current.base,secret))details=activity.tr("Endpoint hidden","एंडपॉइंट छिपाया गया");
        else details=current.provider.label+"\nGET "+current.listEndpoint()+(selected?"\nPOST "+current.endpoint(id):"");
        Arrays.fill(secret,'\0');
        DevProviderSession.Review active=session.review();
        if(active!=null)details+="\n\n"+activity.tr("Enabled session is separate from this draft.","चालू सेशन इस ड्राफ़्ट से अलग है।")
            +"\n"+active.target.provider.label+" · "+session.redactDraft(active.model)+"\n"+session.redactDraft(active.target.endpoint(active.model));
        destination.setText(details);
        fetch.setEnabled(ready&&!busy);more.setEnabled(ready&&!busy&&cursor!=null&&pages<DevProviderClient.MAX_PAGES);
        pick.setEnabled(!busy&&!models.isEmpty());test.setEnabled(ready&&selected&&!busy);enable.setEnabled(ready&&selected&&!busy);
        disable.setEnabled(session.enabled());providers.setEnabled(!busy);base.setEnabled(!busy);
    }
    private void fetch(boolean next){
        if(closed||busy||current==null||next&&(cursor==null||pages>=DevProviderClient.MAX_PAGES))return;
        final String pageCursor=next?cursor:null;
        final DevProviderClient.Target target=current;
        try{
            DevProviderClient.Spec spec=DevProviderClient.list(target,pageCursor);
            confirm(t("Fetch model catalog?","मॉडल सूची लाएँ?"),target.provider.label+"\n"+spec.url+"\n\n"
                +t("Send your API key to this endpoint. No chat text is sent. The provider may apply quota or charges.","अपनी API कुंजी इस एंडपॉइंट पर भेजें। चैट नहीं भेजी जाएगी। कोटा या शुल्क लग सकता है।"),()->{
                if(!target.equals(current))return;
                if(!next){models.clear();pages=0;cursor=null;catalogEvidence=null;catalogState=null;}
                run(spec,pageCursor,(page,answer,error)->{
                    if(error!=null){if(catalogEvidence!=null)catalogState=DevProviderClient.PageState.UNKNOWN;status.setText(error+"\n"+t("You may enter a model ID manually.","मॉडल आईडी स्वयं डाल सकते हैं।"));update();return;}
                    catalogEvidence=page.evidence;pages++;
                    Set<String> seen=new HashSet<>();for(DevProviderClient.Model m:models)seen.add(m.id);
                    for(DevProviderClient.Model m:page.models)if(models.size()<300&&seen.add(m.id))models.add(m);
                    cursor=pages<DevProviderClient.MAX_PAGES?page.next:null;
                    catalogState=page.next!=null&&pages>=DevProviderClient.MAX_PAGES?DevProviderClient.PageState.LIMITED:page.state;
                    status.setText(models.size()+" "+t("models loaded. Choose one explicitly or enter a model ID.","मॉडल लोड हुए। स्वयं चुनें या मॉडल आईडी डालें।")+"\n"+activity.catalogEvidenceLabel(catalogEvidence,catalogState));update();
                });
            });
        }catch(IOException e){status.setText("Model catalog unavailable.");}
    }
    private void choose(){
        if(closed||models.isEmpty()||busy)return;
        String[] items=new String[models.size()];for(int i=0;i<items.length;i++)items[i]=models.get(i).label();
        picker=activity.dialogBuilder().setTitle(t("Choose model","मॉडल चुनें")).setItems(items,(d,which)->{
            if(which<models.size())model.setText(models.get(which).id);
        }).setNegativeButton(t("Cancel","रद्द"),null).create();
        secure(picker);picker.show();secure(picker);
    }
    private void requestTest(){
        if(closed||busy||current==null)return;
        final DevProviderClient.Target target=current;final String id=selectedModel();
        try{
            DevProviderClient.Spec spec=DevProviderClient.generate(target,id,DevProviderClient.TEST_PROMPT,"test");
            confirm(t("Test this model once?","इस मॉडल को एक बार जाँचें?"),target.provider.label+"\n"+spec.url+"\n"+id+"\n\n"
                +DevProviderClient.TEST_PROMPT+"\n\n"+t("One bounded request. Possible charge; no retry, no chat data.","एक सीमित अनुरोध। शुल्क लग सकता है; पुनः प्रयास या चैट डेटा नहीं।"),()->{
                if(target.equals(current)&&Objects.equals(id,selectedModel()))
                    run(spec,null,(page,answer,error)->{testObserved=error==null?MainActivity.EndpointTest.COMPLETE_TEXT:MainActivity.EndpointTest.FAILED;
                        status.setText(error==null?t("Untrusted test response:","परीक्षण उत्तर (अविश्वसनीय):")+"\n"+answer:error);update();});
            });
        }catch(IOException e){status.setText("Choose a valid model ID.");}
    }
    private void enable(){
        if(closed||busy||current==null)return;
        final DevProviderClient.Target target=current;final String id=selectedModel();
        if(id==null)return;
        confirm(t("Enable this foreground AI session?","यह फ़ोरग्राउंड AI सेशन चालू करें?"),target.provider.label+"\n"+target.endpoint(id)+"\n"+id+"\n\n"
            +t("Each AI chat or analysis request still needs your review and may cost money. No local command changes, tools, or fallback. Key is kept only in memory until pause or disable.","हर AI चैट या विश्लेषण से पहले आपकी समीक्षा होगी और शुल्क लग सकता है। लोकल कमांड नहीं बदलेंगे। कुंजी केवल फ़ोरग्राउंड मेमोरी में रहेगी।"),()->{
            if(closed||!target.equals(current)||!Objects.equals(id,selectedModel())||!available())return;
            char[] secret=credential();
            try{
                activity.redactDevCredentialDraft();
                if(session.enable(target,id,secret)){
                    // A draft entered before enabling this key might now contain a recognized secret.
                    activity.redactDevCredentialDraft();
                    activity.noteDevEndpointEvidence(catalogEvidence,catalogState,testObserved);dialog.dismiss();activity.section("ai");
                }
                else status.setText(t("Choose a valid model and API key.","मान्य मॉडल और API कुंजी चुनें।"));
            }finally{Arrays.fill(secret,'\0');}
        });
    }
    private void confirm(String title,String message,Runnable action){
        if(closed||!available())return;
        reviewDialog=activity.dialogBuilder().setTitle(title).setMessage(message)
            .setNegativeButton(t("Cancel","रद्द"),null).setPositiveButton(t("Continue","जारी रखें"),(d,w)->{
                if(!closed&&available())action.run();
            }).create();
        secure(reviewDialog);reviewDialog.show();secure(reviewDialog);
    }
    private void run(DevProviderClient.Spec spec,String pageCursor,DevProviderSession.Result callback){
        if(closed||busy||!available())return;
        char[] secret=credential();
        try{
            if(!DevProviderClient.validKey(secret)||DevProviderClient.containsKey(spec.url,secret)
                ||spec.body!=null&&DevProviderClient.containsKey(spec.body,secret))return;
            busy=true;status.setText(t("Requesting…","अनुरोध भेज रहे हैं…"));update();
            runner.start(spec,pageCursor,secret,(page,answer,error)->{
                if(closed||!available()||!Objects.equals(current,spec.target))return;
                busy=false;callback.done(page,answer,error);update();
            });
        }finally{Arrays.fill(secret,'\0');}
    }
    @Override public void close(){
        if(closed)return;closed=true;runner.close();
        if(key!=null){changing=true;key.setText("");changing=false;}
        if(reviewDialog!=null&&reviewDialog.isShowing())reviewDialog.dismiss();
        if(picker!=null&&picker.isShowing())picker.dismiss();
        if(dialog!=null&&dialog.isShowing())dialog.dismiss();
        models.clear();cursor=null;current=null;
    }
}
