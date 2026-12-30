package com.phonei.app;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ApplicationInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.speech.*;
import android.speech.tts.*;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import org.json.*;
import java.util.*;

public class MainActivity extends Activity {
    LocalStore store;
    UiPack uiPack;
    boolean packDownloading;
    String sessionLanguage="Auto";
    final CloudClient cloud=new CloudClient();
    final PhoneReader reader=new PhoneReader();
    final PersonalWake personalWake=new PersonalWake();
    final SpeechCapabilityProbe speechCapabilityProbe=new SpeechCapabilityProbe();
    private AlertDialog speechCapabilityDialog;
    final List<float[]> enrollment=new ArrayList<>();
    boolean capturingWake;
    boolean activeReader;
    LinearLayout root, content, transcript;
    ScrollView scroll;
    EditText input;
    TextView state;
    ProgressBar activityIndicator;
    VoiceMeter voiceMeter;
    View normalComposerControls;
    LinearLayout headerChrome;
    ChatImeLayout chatImeLayout;
    Button voiceStop,connectAi,useAiInChat;
    private Button homeActions;
    TextView aiStatus,aiDetail,phoneActionStatus;
    enum EndpointTest { NOT_RUN, COMPLETE_TEXT, FAILED }
    private DevProviderSession.Review devEvidenceReview;
    private DevProviderClient.DiscoveryEvidence devCatalogEvidence;
    private DevProviderClient.PageState devCatalogState;
    private EndpointTest devEndpointTest=EndpointTest.NOT_RUN;
    private enum GatewayCheck { NOT_RUN, ACTIVE_SNAPSHOT, REAUTHENTICATE, UNAVAILABLE }
    private GatewayCheck gatewayCheck=GatewayCheck.NOT_RUN;
    private java.time.Instant gatewayExpiry;
    private long gatewayRevision;
    private final GatewayCapabilityState gatewayCapabilities=new GatewayCapabilityState();
    Button send,mic;
    SpeechRecognizer speech;
    TextToSpeech tts;
    boolean ttsReady,activeCloud,foreground,sharedDraft;
    private String researchSource = "";
    int ttsGeneration;
    final SpeechSession speechSession=new SpeechSession();
    final LiveSpeechDraft liveSpeechDraft=new LiveSpeechDraft();
    TextView voicePreview;
    private boolean playbackStopUnconfirmed,legacyPlaybackMayRun;
    private String legacyUtterance;
    private final Handler legacySpeechOwner=new Handler(Looper.getMainLooper());
    private ConversationReplyUi streamedReplies;
    private ConversationChunkQueue.Ticket streamTicket,streamViewTicket;
    private UUID activeStreamRequest;
    private final UUID streamConversation=UUID.randomUUID();
    private TextView streamBody;
    private String streamVisibleText="";
    private StreamingTtsAdapter<ConversationChunkQueue.Ticket> streamTts;
    private LiveReplySpeech<ConversationChunkQueue.Ticket> liveReplySpeech;
    private ConversationChunkQueue.Ticket activeSpeechTicket;
    private final Handler speechHandler=new Handler(Looper.getMainLooper());
    private boolean speechScreenOffRegistered;
    private final BroadcastReceiver speechScreenOff=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(!Intent.ACTION_SCREEN_OFF.equals(intent.getAction()))return;
            configTransferAllowed=false;
            boolean active=speech!=null||speechSession.handoffPending()||capturingWake||activeCloud||activeReader||packDownloading;
            // Screen-off can precede onPause. Invalidate every foreground owner now;
            // no deferred network stage, test credential or pending approval survives.
            redactDevCredentialDraft();
            cancelGatewayStatus();closeDevProviderDialog();devProviderSession.disable();clearDevEndpointEvidence();
            stopSpeech();stopReading();cancelPack();cancelReader();cancelCloud();stopWake();cancelSpeechCapabilityCheck();
            if(activeDialog!=null){activeDialog.dismiss();activeDialog=null;}
            if(menuDrawer!=null){menuDrawer.dismiss();menuDrawer=null;}
            if(active)updateState(tr("Stopped","रोक दिया"));
            if(page.equals("ai"))refreshConnectionStatus();
        }
    };
    int bg,panel,line,fg,muted,accent,onAccent;
    UiDesign design;
    String page="home";
    final GatewaySession gatewaySession=new GatewaySession();
    final GatewayStatusClient gatewayStatusClient=new GatewayStatusClient(run -> runOnUiThread(run));
    AlertDialog gatewayStatusDialog;
    final DevProviderSession devProviderSession=new DevProviderSession(run -> runOnUiThread(run));
    DevProviderDialog devProviderDialog;
    boolean devProviderEnabled(){return DevProviderDialog.allowed(this)&&devProviderSession.enabled();}
    void closeDevProviderDialog(){if(devProviderDialog!=null){devProviderDialog.close();devProviderDialog=null;}}
    void openDevProviderDialog(){
        if(!DevProviderDialog.allowed(this)||!visibleForegroundPage("ai"))return;
        closeDevProviderDialog();devProviderDialog=new DevProviderDialog(this,devProviderSession);devProviderDialog.show();
    }
    private boolean containsActiveSecret(String value){
        return gatewaySession.containsActiveBearer(value)||devProviderSession.containsSecret(value);
    }
    private void observeKnownChatCredentials(){
        configCredentials.inspect(messages.length(),i->{
            JSONObject row=messages.optJSONObject(i);return row==null?null:row.optString("text",null);
        },this::containsActiveSecret);
    }
    void redactDevCredentialDraft(){
        observeKnownChatCredentials();
        if(gatewaySession.containsActiveBearer(draft))draft="";
        if(devProviderSession.enabled())draft=devProviderSession.redactDraft(draft);
        if(input!=null){
            String original=input.getText().toString();
            String safe=gatewaySession.containsActiveBearer(original)?"":original;
            if(devProviderSession.enabled())safe=devProviderSession.redactDraft(safe);
            if(!original.equals(safe)){input.setText(safe);input.setSelection(input.length());}
        }
    }
    final PageTrail navigation=new PageTrail();
    JSONArray messages=new JSONArray();
    final HistoryBoundary historyBoundary=new HistoryBoundary();
    AlertDialog activeDialog;
    Dialog menuDrawer;
    String draft="";
    int restoredSelectionStart=-1,restoredSelectionEnd=-1;
    private Object historyEra;
    private boolean configTransferAllowed;
    private final CoreSessionState.CredentialBoundary configCredentials=new CoreSessionState.CredentialBoundary();
    WorkflowSession workflow;
    WorkflowSession.Checkpoint routineCheckpoint;
    TeachSession teaching;
    int sessionCommands=0,sessionUnknown=0;

    int availableWidth(){return getResources().getConfiguration().screenWidthDp;}
    int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    String uiLanguage(){
        String pref=LanguageEngine.canonical(store.str("language","Auto"));
        if(!pref.equals("Auto"))return pref;
        String learned=store.preferredLanguage();
        return !learned.isEmpty()&&uiPack!=null&&uiPack.installed(learned)?learned:LanguageEngine.device();
    }
    String tr(String en,String hindi){return uiPack==null?en:uiPack.text(uiLanguage(),en,hindi);}
    String replyLanguage(){return LanguageEngine.canonical(store.str("replyLanguage","Auto"));}
    String speechLanguage(){
        String pref=LanguageEngine.canonical(store.str("voiceLang","Auto"));
        String learned=store.preferredLanguage();
        if(!pref.equals("Auto"))return pref;
        return !sessionLanguage.equals("Auto")?sessionLanguage:!learned.isEmpty()?learned:LanguageEngine.device();
    }
    String safety(String english,String hindi){
        String translated=tr(english,hindi);
        return translated.equals(english)?english:translated+" / "+english;
    }
    void colors(){
        String theme=store.str("theme","System");
        boolean dark=theme.equals("Dark")||(theme.equals("System")&&
            (getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES);
        design=new UiDesign(dark);
        bg=design.background;panel=design.elevated;line=design.border;fg=design.text;
        muted=design.secondary;accent=design.primary;onAccent=design.onPrimary;
        getWindow().setStatusBarColor(bg);getWindow().setNavigationBarColor(bg);
        applySystemBarAppearance();
    }
    private void applySystemBarAppearance(){
        if(design==null)return;
        // PhoneWindow's controller lookup assumes its decor has already been installed.
        // getDecorView() initializes it on the first colors() call before setContentView().
        View decor=getWindow().getDecorView();
        boolean darkIcons=InputPresentationPolicy.darkSystemIcons(design.dark);
        if(Build.VERSION.SDK_INT>=30){
            WindowInsetsController controller=getWindow().getInsetsController();
            if(controller!=null){
                int mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    |WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(darkIcons?mask:0,mask);
                return;
            }
        }
        int mask=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        decor.setSystemUiVisibility((decor.getSystemUiVisibility()&~mask)|(darkIcons?mask:0));
    }
    @Override public void onWindowFocusChanged(boolean hasFocus){
        super.onWindowFocusChanged(hasFocus);
        if(hasFocus)applySystemBarAppearance();
    }
    GradientDrawable round(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    TextView txt(String value,int sp,int color){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(sp);t.setTextColor(color);
        t.setLineSpacing(dp(2),1);t.setTextIsSelectable(false);return t;
    }
    LinearLayout vertical(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    LinearLayout horizontal(){LinearLayout v=new LinearLayout(this);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
    void gap(LinearLayout parent,int h){View v=new View(this);parent.addView(v,new LinearLayout.LayoutParams(1,dp(h)));}
    void rule(LinearLayout parent){View v=new View(this);v.setBackgroundColor(line);parent.addView(v,new LinearLayout.LayoutParams(-1,dp(1)));}
    void label(LinearLayout parent,String val,int size,int color){parent.addView(txt(val,size,color),new LinearLayout.LayoutParams(-1,-2));}
    Button button(String title,boolean primary,View.OnClickListener click){
        Button b=new Button(this);b.setAllCaps(false);b.setText(title);b.setTextSize(14);
        b.setTextColor(primary?onAccent:fg);b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));b.setMinWidth(0);b.setMinimumWidth(0);
        b.setPadding(dp(12),dp(8),dp(12),dp(8));b.setBackground(round(primary?accent:panel,16));b.setOnClickListener(click);return b;
    }
    void fullButton(LinearLayout parent,String title,boolean primary,View.OnClickListener action){
        parent.addView(button(title,primary,action),new LinearLayout.LayoutParams(-1,-2));gap(parent,8);
    }
    void header(String title,boolean home){
        headerChrome=vertical();homeActions=null;
        LinearLayout row=horizontal();
        Button left=button(home?"☰":"‹",false,v->{if(home)menu();else backPage();});
        left.setContentDescription(home?tr("Menu","मेनू"):tr("Back","वापस"));
        row.addView(left,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView heading=txt(title,20,fg);heading.setTypeface(Typeface.DEFAULT_BOLD);heading.setPaddingRelative(dp(10),0,dp(6),0);
        if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
        row.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        if(home){
            homeActions=button(tr("Actions","कार्रवाइयाँ"),false,v->showHomeActions());
            row.addView(homeActions,new LinearLayout.LayoutParams(-2,-2));refreshHomeActions();
        }else{
            // Back returns to the exact prior page; Chat is a single direct route, not a tab bar.
            Button chat=button(tr("Chat","चैट"),false,v->navigateDestination("home"));
            row.addView(chat,new LinearLayout.LayoutParams(-2,-2));
        }
        headerChrome.addView(row,new LinearLayout.LayoutParams(-1,-2));
        gap(headerChrome,6);root.addView(headerChrome,new LinearLayout.LayoutParams(-1,-2));
    }
    private void refreshHomeActions(){
        if(homeActions!=null)homeActions.setVisibility(HomeEntryFlow.actionMenu(messages.length(),sharedDraft,teaching!=null,workflow!=null)?View.VISIBLE:View.GONE);
    }
    private void showHomeActions(){
        if(!foreground||!page.equals("home")||!HomeEntryFlow.actionMenu(messages.length(),sharedDraft,teaching!=null,workflow!=null))return;
        final View owner=root;
        LinearLayout body=vertical();body.setPaddingRelative(dp(24),dp(12),dp(24),dp(8));
        ScrollView scroll=new ScrollView(this);scroll.addView(body,new ScrollView.LayoutParams(-1,-2));
        final AlertDialog dialog=dialogBuilder().setTitle(tr("Actions","कार्रवाइयाँ")).setView(scroll)
            .setNegativeButton(tr("Close","बंद करें"),null).create();
        activeDialog=dialog;
        HomeScreen.entries(this,body,1,entry->{
            if(activeDialog!=dialog||!foreground||root!=owner||!page.equals("home"))return;
            dialog.dismiss();activeDialog=null;navigateDestination(entry.destination);
        });
        dialog.show();
    }

    void base(String title,boolean home){
        colors();
        LinearLayout shell=vertical();shell.setGravity(Gravity.CENTER_HORIZONTAL);shell.setBackgroundColor(bg);
        headerChrome=null;chatImeLayout=null;aiStatus=null;aiDetail=null;phoneActionStatus=null;useAiInChat=null;
        root=vertical();root.setBackgroundColor(bg);root.setLayoutDirection((uiLanguage().equals("ur")||uiLanguage().equals("ar"))&&uiPack.installed(uiLanguage())?View.LAYOUT_DIRECTION_RTL:View.LAYOUT_DIRECTION_LTR);
        int gutter=dp(UiDesign.horizontalGutter(availableWidth()));
        int vertical=home?HomeEntryFlow.rootVerticalPadding(availableWidth(),
            getResources().getConfiguration().screenHeightDp,getResources().getConfiguration().fontScale):10;
        root.setPadding(gutter,dp(vertical),gutter,dp(vertical));
        if(home)chatImeLayout=new ChatImeLayout(this,shell,root);
        else shell.setOnApplyWindowInsetsListener((v,i)->{
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets bars=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                android.graphics.Insets keyboard=i.getInsets(WindowInsets.Type.ime());
                v.setPadding(bars.left,bars.top,bars.right,Math.max(bars.bottom,keyboard.bottom));
            }else v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            return i;
        });
        int maxWidth=home?720:1000;
        shell.addView(root,new LinearLayout.LayoutParams(availableWidth()>maxWidth?dp(maxWidth):-1,-1));
        setContentView(shell);applySystemBarAppearance();
        // The platform may reapply initial Window theme flags at attachment/first focus.
        shell.post(()->{if(shell.isAttachedToWindow())applySystemBarAppearance();});
        shell.requestApplyInsets();header(title,home);
        Context scrollContext=InputPresentationPolicy.legacyDarkScrollTheme(Build.VERSION.SDK_INT,design.dark)
            ?new ContextThemeWrapper(this,android.R.style.Theme_Material_NoActionBar):this;
        scroll=home?new ChatTranscriptScroll(scrollContext):new ScrollView(scrollContext);scroll.setFillViewport(home);scroll.setClipToPadding(false);
        if(InputPresentationPolicy.paletteScrollThumb(Build.VERSION.SDK_INT,design.dark)){
            GradientDrawable thumb=round(design.secondary,2);thumb.setSize(dp(4),dp(24));
            scroll.setVerticalScrollbarThumbDrawable(thumb);scroll.setScrollBarSize(dp(4));
        }
        // The native ScrollView only shows a thumb when content overflows. Make that indication
        // persistent at increased text size, where critical controls may start below the fold.
        if(InputPresentationPolicy.persistentScrollThumb(getResources().getConfiguration().fontScale)){
            scroll.setVerticalScrollBarEnabled(true);scroll.setScrollbarFadingEnabled(false);
        }
        content=vertical();scroll.addView(content,new ScrollView.LayoutParams(-1,-2));
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
    }

    @Override public void onCreate(Bundle stateBundle){
        super.onCreate(stateBundle);store=new LocalStore(this);uiPack=new UiPack(this,store);PhoneiVoiceService.attachActivity(this);
        historyEra=store.historyEra();
        boolean retained=restoreConfigTranscript(getLastNonConfigurationInstance());
        if(!retained&&store.bool("historyEnabled",false)){
            try{ messages=new JSONArray(store.str("currentChat","[]")); }catch(JSONException ignored){}
        }
        if(stateBundle!=null){
            draft=stateBundle.getString("draft","");
            restoredSelectionStart=stateBundle.getInt("draftAnchor",-1);
            restoredSelectionEnd=stateBundle.getInt("draftFocus",-1);
            sharedDraft=stateBundle.getBoolean("analysis",false);
            String source = stateBundle.getString("researchSource", "");
            if (sharedDraft && Command.safeWebUrl(source)) researchSource = source;
        }
        LocalStore.Recovery recovered=store.recoverRoutine();
        if(recovered!=null){
            routineCheckpoint=recovered.checkpoint;
            workflow=WorkflowSession.recover(recovered.name,recovered.steps,routineCheckpoint);
        }
        if(stateBundle==null)go("home");else displayPage(navigation.restore(stateBundle.getString("page","home"),stateBundle.getStringArrayList("pageTrail")));
        if(stateBundle==null)readEntryIntent(getIntent());
        else if(AssistantEntry.isAssist(getIntent()))setIntent(new Intent(Intent.ACTION_MAIN));
        else if(getIntent()!=null&&AssistantSessionGate.DRAFT_ACTION.equals(getIntent().getAction()))setIntent(new Intent(Intent.ACTION_MAIN));
        // Restoring display history is not confirmation of a recovered checkpoint.
        // Keep the explicit review/no-replay notice, without stacking duplicates
        // when an unchanged checkpoint is recreated again with its notice visible.
        if(recovered!=null){
            String notice=tr("Recovered routine. Review or check the previous result before continuing; nothing was replayed.","रूटीन फिर मिली। आगे बढ़ने से पहले चरण या पिछला परिणाम देखें; कुछ दोबारा नहीं चला।");
            JSONObject last=messages.optJSONObject(messages.length()-1);
            if(CoreSessionState.needsRecoveryNotice(last==null?null:last.optString("role",null),
                    last==null?null:last.optString("text",null),notice))append("assistant",notice);
        }
        if(stateBundle!=null&&stateBundle.getBoolean("teachingStopped",false))
            append("assistant",tr("Teaching stopped when Phonei reopened. Unsaved teaching steps were discarded; nothing was replayed.","Phonei फिर खुलने पर सिखाना बंद हुआ। बिना सहेजे चरण हट गए; कुछ दोबारा नहीं चला।"));
    }
    // Pending speech, provider work, approvals and operation buffers belong to the outgoing
    // Activity. Only finalized display messages may cross a foreground configuration change.
    @Override public Object onRetainNonConfigurationInstance(){
        observeKnownChatCredentials();
        boolean eligible=configTransferAllowed&&isChangingConfigurations()&&!isFinishing()
            &&configCredentials.permitsHandoff()&&store.historyEra()==historyEra;
        return CoreSessionState.capture(eligible,PhoneiVoiceService.unlocked(this),historyEra,
            store.bool("historyEnabled",false),messages.length(),historyBoundary.startIndex(messages.length()),new CoreSessionState.Rows(){
                public String role(int i){JSONObject m=messages.optJSONObject(i);return m==null?null:m.optString("role",null);}
                public String text(int i){JSONObject m=messages.optJSONObject(i);return m==null?null:m.optString("text",null);}
            },getTaskId(),SystemClock.elapsedRealtime());
    }
    private boolean restoreConfigTranscript(Object retained){
        if(!(retained instanceof CoreSessionState))return false;
        CoreSessionState.Transcript chat=((CoreSessionState)retained).take(PhoneiVoiceService.unlocked(this),historyEra,
            store.bool("historyEnabled",false),getTaskId(),SystemClock.elapsedRealtime());
        if(chat==null)return false;
        JSONArray restored=new JSONArray();
        try{for(int i=0;i<chat.size();i++)restored.put(new JSONObject().put("role",chat.role(i)).put("text",chat.text(i)));}
        catch(JSONException invalid){return false;}
        messages=restored;historyBoundary.beginAfter(chat.privatePrefix);return true;
    }
    void restoreComposerSelection(){
        if(restoredSelectionStart>=0&&restoredSelectionEnd>=0){
            CharSequence value=input.getText();
            input.setSelection(CoreSessionState.caret(value,restoredSelectionStart),CoreSessionState.caret(value,restoredSelectionEnd));
        }
        restoredSelectionStart=restoredSelectionEnd=-1;
    }
    @Override protected void onNewIntent(Intent incoming){
        super.onNewIntent(incoming);setIntent(incoming);readEntryIntent(incoming);
    }
    private void readEntryIntent(Intent incoming){
        if(incoming!=null&&AssistantSessionGate.DRAFT_ACTION.equals(incoming.getAction())){readAssistantDraft(incoming);return;}
        if(!AssistantEntry.isAssist(incoming)){readShare(incoming);return;}
        // ACTION_ASSIST is exported: the action is not proof of system caller or permission.
        // Do not inspect, copy, log or retain optional context, extras, data, URI or ClipData.
        setIntent(new Intent(Intent.ACTION_MAIN));
        if(page.equals("home")&&input!=null)draft=input.getText().toString();
        if(activeDialog!=null){activeDialog.dismiss();activeDialog=null;}
        if(menuDrawer!=null){menuDrawer.dismiss();menuDrawer=null;}
        // The existing navigation path cancels pending capture/reader/cloud work. No role,
        // intent or prior approval grants authority to record, send or execute anything.
        go("home");
    }
    void readShare(Intent incoming){
        if(incoming==null||!Intent.ACTION_SEND.equals(incoming.getAction())||!"text/plain".equals(incoming.getType()))return;
        CharSequence value=incoming.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if(value==null||value.length()==0)return;
        // Treat external shared content solely as analysis input, never as an executable command.
        String incomingText=value.subSequence(0,Math.min(2000,value.length())).toString();
        if(containsActiveSecret(incomingText)){
            setIntent(new Intent(Intent.ACTION_MAIN));
            redactDevCredentialDraft();return;
        }
        if(activeDialog!=null){activeDialog.dismiss();activeDialog=null;}
        if(menuDrawer!=null){menuDrawer.dismiss();menuDrawer=null;}
        closeDevProviderDialog();cancelGatewayStatus();
        draft=incomingText;sharedDraft=true;
        researchSource="";
        setIntent(new Intent(Intent.ACTION_MAIN));
        go("home");
        updateState(tr("Shared text · review before analysis (max 2,000 characters)","साझा टेक्स्ट · विश्लेषण से पहले देखें (अधिकतम 2,000 अक्षर)"));
    }
    private void readAssistantDraft(Intent incoming){
        setIntent(new Intent(Intent.ACTION_MAIN));String token=null;
        try{token=incoming.getStringExtra(AssistantSessionGate.DRAFT_KEY);}catch(RuntimeException ignored){}
        String review=PhoneiVoiceService.GATE.takeDraft(token,SystemClock.elapsedRealtime());
        if(review!=null&&PhoneiVoiceService.selected(this)&&PhoneiVoiceService.unlocked(this)){
            // Only a valid reviewed internal handoff can dismiss an existing approval/configuration.
            // A forged exported action never affects these dialogs.
            if(activeDialog!=null){activeDialog.dismiss();activeDialog=null;}
            if(menuDrawer!=null){menuDrawer.dismiss();menuDrawer=null;}
            closeDevProviderDialog();cancelGatewayStatus();
            prepareDraft(review);
        }
    }
    @Override protected void onSaveInstanceState(Bundle stateBundle){
        redactDevCredentialDraft(); // before Android or our Bundle can snapshot the composer
        super.onSaveInstanceState(stateBundle);
        stateBundle.putString("draft",teaching==null?(page.equals("home")&&input!=null?input.getText().toString():draft):"");
        if(teaching==null&&page.equals("home")&&input!=null){
            stateBundle.putInt("draftAnchor",input.getSelectionStart());stateBundle.putInt("draftFocus",input.getSelectionEnd());
        }
        stateBundle.putBoolean("analysis",teaching==null&&sharedDraft);stateBundle.putString("researchSource",teaching==null?researchSource:"");stateBundle.putString("page",page);stateBundle.putStringArrayList("pageTrail",navigation.snapshot());
        // Routine authorization is never saved in UI state; LocalStore keeps only the recovery marker.
        // Teaching steps and pending handoff are memory-only until explicit save.
        stateBundle.putBoolean("teachingStopped",teaching!=null);
    }
    @Override protected void onResume(){super.onResume();foreground=true;configTransferAllowed=true;registerSpeechScreenOff();
        if(page.equals("home"))updateState(sharedDraft ? analysisStatus() : modeStatus());
        else refreshConnectionStatus();
    }
    @Override protected void onPause(){
        if(!isChangingConfigurations())configTransferAllowed=false;
        redactDevCredentialDraft(); // while the active key is still available for inspection
        cancelGatewayStatus();closeDevProviderDialog();devProviderSession.disable();clearDevEndpointEvidence();
        foreground=false;stopSpeech();stopReading();stopWake();cancelPack();cancelReader();unregisterSpeechScreenOff();cancelSpeechCapabilityCheck();
        if(activeDialog!=null){activeDialog.dismiss();activeDialog=null;}
        if(menuDrawer!=null){menuDrawer.dismiss();menuDrawer=null;}
        // A cloud response may finish after leaving the screen. Cancel and ignore it.
        cancelCloud();persist();super.onPause();
    }
    @Override protected void onStop(){
        if(!isChangingConfigurations())configTransferAllowed=false;
        super.onStop();
    }
    @Override protected void onDestroy(){redactDevCredentialDraft();cancelGatewayStatus();closeDevProviderDialog();devProviderSession.close();gatewayStatusClient.close();unregisterSpeechScreenOff();cancelSpeechCapabilityCheck();if(streamedReplies!=null)streamedReplies.close();if(streamTts!=null)streamTts.close();cloud.close();reader.close();personalWake.close();stopSpeech();if(tts!=null)tts.shutdown();super.onDestroy();}
    @Override public void onBackPressed(){
        if(!page.equals("home"))backPage();
        else if(capturingWake){stopWake();updateState(tr("Stopped","रोक दिया"));}
        else if(activeReader){cancelReader();updateState(tr("Stopped","रोक दिया"));}
        else if(activeCloud){cancelCloud();updateState(tr("Stopped","रोक दिया"));}
        else if(speech!=null||speechSession.handoffPending()){stopSpeech();updateState(tr("Stopped","रोक दिया"));}
        else super.onBackPressed();
    }
    void backPage(){requestNavigation(()->displayPage(navigation.back()));}
    void navigateDestination(String target){
        if(target.equals(page))return;
        requestNavigation(()->go(target));
    }
    private boolean navigationBusy(){
        return activeCloud||activeReader||packDownloading||capturingWake||speech!=null||speechSession.handoffPending();
    }
    private void requestNavigation(Runnable transition){
        if(!navigationBusy()){transition.run();return;}
        final String current=page;
        AlertDialog dialog=dialogBuilder().setTitle(tr("Switch screens?","स्क्रीन बदलें?"))
            .setMessage(tr("The current voice, AI, reading or language download will stop. Your draft, chat and active routine stay here.","अभी की आवाज़, AI, पढ़ना या भाषा डाउनलोड रुकेगा। आपका ड्राफ़्ट, चैट और सक्रिय रूटीन सुरक्षित रहेगा।"))
            .setNegativeButton(tr("Stay","यहीं रहें"),null)
            .setPositiveButton(safety("Stop and switch","रोककर बदलें"),(d,w)->{
                if(foreground&&page.equals(current)&&activeDialog==d){
                    transition.run();
                    Toast.makeText(this,tr("Previous operation stopped.","पिछली प्रक्रिया रोक दी गई।"),Toast.LENGTH_SHORT).show();
                }
            }).create();
        activeDialog=dialog;dialog.show();
    }
    void prepareDraft(String value) {
        prepareDraft(value, "");
    }

    void prepareResearchDraft(String excerpt, String source) {
        if (foreground && page.equals("home") && !excerpt.isEmpty() && Command.safeWebUrl(source))
            prepareDraft(excerpt, source);
    }

    private void prepareDraft(String value, String source) {
        if(containsActiveSecret(value)){redactDevCredentialDraft();return;}
        String current = page.equals("home") && input != null ? input.getText().toString() : draft;
        Runnable replace = ()->{
            if(containsActiveSecret(value)){redactDevCredentialDraft();return;}
            draft = value;
            researchSource = source;
            sharedDraft = !source.isEmpty();
            go("home");
            input.setSelection(input.length());
        };
        if (sharedDraft || (!current.trim().isEmpty() && !current.equals(value))) {
            String detail = source.isEmpty()
                ? tr("The suggested command will not run until you send and review it.","सुझाया कमांड भेजने और जाँचने के बाद ही चलेगा।")
                : tr("Replace your draft with the page excerpt for analysis?","विश्लेषण के लिए मौजूदा ड्राफ़्ट की जगह पेज का चुना टेक्स्ट रखें?");
            activeDialog = dialogBuilder().setTitle(tr("Replace current draft?","वर्तमान ड्राफ़्ट बदलें?"))
                .setMessage(detail).setNegativeButton(tr("Cancel","रद्द"),null)
                .setPositiveButton(safety("Replace","बदलें"),(d,w)->replace.run()).create();
            activeDialog.show();
        } else {
            replace.run();
        }
    }

    String analysisStatus() {
        if (researchSource.isEmpty()) return tr("Shared text · analysis only","साझा टेक्स्ट · केवल विश्लेषण");
        return tr("Page excerpt · analysis only","पेज का हिस्सा · केवल विश्लेषण")
            + " · " + ResearchPage.sourceHost(researchSource);
    }

    void discardAnalysisDraft() {
        sharedDraft = false;
        researchSource = "";
        draft = "";
        input.setText("");
        go("home");
    }

    void go(String target){displayPage(navigation.go(target));}
    void displayPage(String target){
        redactDevCredentialDraft(); // before copying a composer draft across pages
        cancelGatewayStatus();
        closeDevProviderDialog();
        if(!target.equals("home")&&page.equals("home")&&input!=null){
            draft=input.getText().toString();
            InputMethodManager keyboard=(InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
            if(keyboard!=null)keyboard.hideSoftInputFromWindow(input.getWindowToken(),0);
        }
        stopSpeech();stopReading();stopWake();cancelCloud();cancelPack();cancelReader();cancelSpeechCapabilityCheck();page=target;
        if(target.equals("home"))home();
        else if(target.equals("settings"))settings();
        else if(target.equals("history"))history();
        else if(WorkspaceScreen.isWorkspace(target))WorkspaceScreen.render(this,target);
        else section(target);
    }
    private JSONArray historyForStorage(){
        JSONArray eligible=new JSONArray();
        for(int i=historyBoundary.startIndex(messages.length());i<messages.length();i++)eligible.put(messages.opt(i));
        return eligible;
    }
    void persist(){
        if(store.bool("historyEnabled",false))store.saveCurrentChat(historyEra,historyForStorage());
    }
    private void privacyChangeFailed(){
        Toast.makeText(this,tr("Could not confirm local data change. Try again or clear app storage.","लोकल डेटा बदलाव की पुष्टि नहीं हुई। फिर कोशिश करें या ऐप स्टोरेज मिटाएँ।"),Toast.LENGTH_LONG).show();
    }
    void newChat(){
        if(teaching!=null){Toast.makeText(this,tr("Finish or discard teaching first.","पहले सिखाना पूरा करें या हटाएँ।"),Toast.LENGTH_LONG).show();return;}
        redactDevCredentialDraft();
        boolean hasDraft=!(page.equals("home")&&input!=null?input.getText().toString():draft).trim().isEmpty();
        if(workflow!=null||hasDraft||navigationBusy()){
            final WorkflowSession pending=workflow;
            final WorkflowSession.Checkpoint marker=routineCheckpoint;
            AlertDialog dialog=dialogBuilder().setTitle(tr("Start a new chat?","नई चैट शुरू करें?"))
                .setMessage(pending!=null?tr("Your active routine will stop. Check any previous action first; no further steps will run. An unsent draft will be discarded.","सक्रिय रूटीन रुकेगी। पिछली कार्रवाई पहले जाँचें; आगे चरण नहीं चलेंगे। बिना भेजा ड्राफ़्ट हटेगा।")
                    :tr("Any current operation will stop and your unsent draft will be discarded.","अभी की प्रक्रिया रुकेगी और बिना भेजा ड्राफ़्ट हटेगा।"))
                .setNegativeButton(tr("Keep current chat","मौजूदा चैट रखें"),null)
                .setPositiveButton(pending!=null?safety("Stop routine and start","रूटीन रोककर शुरू करें"):safety("Start new chat","नई चैट शुरू करें"),(d,w)->{
                    if(!foreground||activeDialog!=d||workflow!=pending||routineCheckpoint!=marker||teaching!=null)return;
                    if(pending!=null&&!stopRoutine())return;
                    finishNewChat();
                }).create();
            activeDialog=dialog;dialog.show();return;
        }
        finishNewChat();
    }
    private void finishNewChat(){
        store.saveChat(historyEra,historyForStorage());
        messages=new JSONArray();historyBoundary.reset();persist();draft="";sharedDraft=false;researchSource="";go("home");
    }
    AlertDialog.Builder dialogBuilder(){return new AlertDialog.Builder(this,design.dark?AlertDialog.THEME_DEVICE_DEFAULT_DARK:AlertDialog.THEME_DEVICE_DEFAULT_LIGHT);}
    void menu(){
        if(menuDrawer!=null&&menuDrawer.isShowing())return;
        Dialog drawer=new Dialog(this,design.dark?android.R.style.Theme_Material_NoActionBar:android.R.style.Theme_Material_Light_NoActionBar);
        menuDrawer=drawer;
        LinearLayout rail=vertical();rail.setBackgroundColor(design.surface);rail.setPadding(dp(18),dp(18),dp(18),dp(18));
        rail.setLayoutDirection(root.getLayoutDirection());
        TextView title=ScreenWidgets.heading(this,"Phonei");rail.addView(title);gap(rail,12);
        fullButton(rail,tr("New chat","नई चैट"),true,v->{drawer.dismiss();newChat();});
        fullButton(rail,tr("Past chats","पुरानी चैट"),false,v->{drawer.dismiss();navigateDestination("history");});
        fullButton(rail,tr("Settings","सेटिंग्स"),false,v->{drawer.dismiss();navigateDestination("settings");});
        fullButton(rail,tr("Close","बंद करें"),false,v->drawer.dismiss());
        ScrollView drawerScroll=new ScrollView(this);drawerScroll.setFillViewport(true);drawerScroll.addView(rail);
        drawer.setContentView(drawerScroll);Window window=drawer.getWindow();if(window!=null){window.setBackgroundDrawableResource(android.R.color.transparent);}
        drawer.show();
        if(window!=null){window.setLayout(dp(Math.min(320,Math.max(220,availableWidth()-38))),WindowManager.LayoutParams.MATCH_PARENT);
            window.setGravity(Gravity.TOP|Gravity.START);window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);window.setDimAmount(.45f);}
    }
    void home(){HomeScreen.render(this);}
    private boolean offlineMode(){return store.str("mode","Cloud").equals("Offline");}
    private boolean configuredDevSession(){return devProviderEnabled()&&devProviderSession.review()!=null;}
    private boolean configuredGatewaySession(){
        String origin=store.str("server","");
        return GatewaySession.originOf(origin)!=null&&!gatewaySession.tokenFor(origin).isEmpty();
    }
    private boolean gatewayExpiryPassed(){return gatewayExpiry!=null&&!java.time.Instant.now().isBefore(gatewayExpiry);}
    private RequestRouter.CloudState cloudState(boolean offline){
        String endpoint=store.str("server","");
        boolean origin=GatewaySession.originOf(endpoint)!=null;
        boolean validToken=configuredGatewaySession()&&!gatewayExpiryPassed()&&gatewayCheck!=GatewayCheck.REAUTHENTICATE;
        return RequestRouter.cloudState(offline,origin,validToken,configuredDevSession());
    }
    private RequestRouter.CloudState cloudState(){return cloudState(offlineMode());}
    boolean connectionNeedsSetup(){RequestRouter.CloudState state=cloudState();return state==RequestRouter.CloudState.NEEDS_SETUP||state==RequestRouter.CloudState.NEEDS_CREDENTIAL;}
    private boolean configuredAiSession(){return cloudState(false).ready();}
    String modeStatus(){
        if(offlineMode())return tr("Offline mode","ऑफ़लाइन मोड");
        if(configuredDevSession())return tr("Dev AI session configured","डेवलपमेंट AI सेशन सेट है");
        if(configuredGatewaySession()){
            if(gatewayExpiryPassed())return tr("AI token expiry passed","AI टोकन की अवधि बीत गई");
            if(gatewayCheck==GatewayCheck.REAUTHENTICATE)return tr("AI token needs review","AI टोकन की समीक्षा चाहिए");
            return tr("AI session configured","AI सेशन सेट है");
        }
        if(GatewaySession.originOf(store.str("server",""))!=null)return tr("AI token missing","AI टोकन बाकी है");
        return tr("Local commands ready","लोकल कमांड तैयार");
    }
    void clearDevEndpointEvidence(){devEvidenceReview=null;devCatalogEvidence=null;devCatalogState=null;devEndpointTest=EndpointTest.NOT_RUN;}
    void noteDevEndpointEvidence(DevProviderClient.DiscoveryEvidence evidence,DevProviderClient.PageState state,EndpointTest test){
        // Bind only nonsecret observations to the exact enabled session generation.
        devEvidenceReview=devProviderSession.review();devCatalogEvidence=evidence;devCatalogState=state;devEndpointTest=test;
    }
    String catalogEvidenceLabel(DevProviderClient.DiscoveryEvidence evidence,DevProviderClient.PageState state){
        if(evidence==null)return tr("Model discovery not recorded","मॉडल सूची जाँच दर्ज नहीं है");
        String discovered=evidence==DevProviderClient.DiscoveryEvidence.AUTHENTICATED_CATALOG?
            tr("Authenticated catalog response (generation separate)","प्रमाणित मॉडल सूची मिली (जनरेशन अलग है)"):
            tr("Model list fetched (not authentication proof)","मॉडल सूची मिली (पहचान का प्रमाण नहीं)");
        if(state==null||state==DevProviderClient.PageState.UNKNOWN)return discovered+"\n"+tr("Catalog completeness unknown","मॉडल सूची पूरी है या नहीं, पता नहीं");
        if(state==DevProviderClient.PageState.LIMITED)return discovered+"\n"+tr("Catalog result limited","मॉडल सूची सीमित है");
        if(state==DevProviderClient.PageState.NEXT_AVAILABLE)return discovered+"\n"+tr("More catalog pages available","मॉडल सूची के और पेज उपलब्ध हैं");
        return discovered+"\n"+tr("Catalog complete for this query","इस अनुरोध की मॉडल सूची पूरी है");
    }
    private void resetGatewayObservation(java.time.Instant expiry){
        gatewayCheck=GatewayCheck.NOT_RUN;gatewayExpiry=expiry;gatewayRevision++;gatewayCapabilities.clear();
    }
    private String connectionDetail(){
        DevProviderSession.Review active=devProviderEnabled()?devProviderSession.review():null;
        if(active!=null){
            boolean same=devProviderSession.stillCurrent(devEvidenceReview);
            String endpoint=devProviderSession.redactDraft(active.target.endpoint(active.model));
            String list=devProviderSession.redactDraft(active.target.listEndpoint());
            String model=devProviderSession.redactDraft(active.model);
            String discovered=catalogEvidenceLabel(same?devCatalogEvidence:null,same?devCatalogState:null);
            String tested=same&&devEndpointTest==EndpointTest.COMPLETE_TEXT?tr("Generation test completed (text untrusted)","जनरेशन परीक्षण पूरा हुआ (टेक्स्ट अविश्वसनीय)")
                :same&&devEndpointTest==EndpointTest.FAILED?tr("Generation test failed","जनरेशन परीक्षण विफल")
                :tr("Generation test not recorded","जनरेशन परीक्षण दर्ज नहीं है");
            return active.target.provider.label+"\n"+tr("Model","मॉडल")+": "+model+"\nGET "+list+"\nPOST "+endpoint+"\n"+discovered+"\n"+tested;
        }
        String origin=GatewaySession.originOf(store.str("server",""));
        if(origin==null)return tr("No AI endpoint configured","AI एंडपॉइंट सेट नहीं है");
        String token=gatewaySession.tokenFor(origin);
        String safeOrigin=!token.isEmpty()&&origin.contains(token)?tr("Endpoint hidden","एंडपॉइंट छिपाया गया"):origin;
        String observation=gatewayCheck==GatewayCheck.ACTIVE_SNAPSHOT?tr("Last status check: active snapshot","पिछली स्थिति जाँच: सक्रिय स्नैपशॉट")
            :gatewayCheck==GatewayCheck.REAUTHENTICATE?tr("Last status check: reauthentication required","पिछली स्थिति जाँच: दोबारा पहचान चाहिए")
            :gatewayCheck==GatewayCheck.UNAVAILABLE?tr("Last status check: unavailable","पिछली स्थिति जाँच: उपलब्ध नहीं")
            :tr("Status check not run","स्थिति जाँच नहीं हुई");
        return tr("Phonei gateway","Phonei गेटवे")+"\n"+tr("Model chosen by server","मॉडल सर्वर तय करता है")
            +"\nPOST "+safeOrigin+"/v1/ai/respond\nGET "+safeOrigin+"/v1/session/status\n"+observation
            +(gatewayExpiry==null?"":"\n"+tr("Expires (UTC): ","समाप्ति (UTC): ")+gatewayExpiry)
            +"\n"+tr("Generation test not recorded","जनरेशन परीक्षण दर्ज नहीं है")
            +"\n"+gatewayCapabilityLabel()
            +(!GatewayReplyReview.RELEASE_STREAMING_APPROVED&&!DevProviderDialog.allowed(this)
                ?"\n"+tr("Production live replies not enabled","प्रोडक्शन लाइव उत्तर चालू नहीं हैं"):"");
    }
    private String gatewayCapabilityLabel(){
        switch(gatewayCapabilities.observation(store.str("server",""),gatewayRevision,SystemClock.elapsedRealtime())){
            case CONFIGURED:return tr("Streaming configured · provider not tested","स्ट्रीमिंग सेट है · प्रदाता परीक्षण नहीं हुआ");
            case LIMITED:return tr("Streaming configured for some routes · provider not tested","कुछ रूट में स्ट्रीमिंग सेट है · प्रदाता परीक्षण नहीं हुआ");
            case DISABLED:return tr("Gateway streaming disabled","गेटवे स्ट्रीमिंग बंद");
            case STALE:return tr("Streaming configuration check is stale","स्ट्रीमिंग स्थिति पुरानी है");
            case REAUTHENTICATE:return tr("Installation token required for streaming check","स्ट्रीमिंग जाँच के लिए इंस्टॉलेशन टोकन चाहिए");
            case INVALID:return tr("Streaming configuration response invalid","स्ट्रीमिंग स्थिति का उत्तर अमान्य");
            case UNAVAILABLE:return tr("Streaming configuration unavailable","स्ट्रीमिंग स्थिति उपलब्ध नहीं");
            default:return tr("Streaming configuration not checked","स्ट्रीमिंग स्थिति जाँची नहीं गई");
        }
    }
    void refreshConnectionStatus(){
        if(devEvidenceReview!=null&&!devProviderSession.stillCurrent(devEvidenceReview))clearDevEndpointEvidence();
        if(!page.equals("ai")||aiStatus==null)return;
        aiStatus.setText(modeStatus());
        if(aiDetail!=null)aiDetail.setText(connectionDetail());
        if(useAiInChat!=null)useAiInChat.setVisibility(offlineMode()&&configuredAiSession()?View.VISIBLE:View.GONE);
    }
    void updateState(String s){
        if(page.equals("home")&&state!=null){
            state.setText(s);
            boolean busy=activeCloud||activeReader||speech!=null||speechSession.handoffPending()||capturingWake;
            state.setTextColor(busy?design.primary:muted);
            if(activityIndicator!=null)activityIndicator.setVisibility(busy?View.VISIBLE:View.GONE);
            boolean voiceActive=speech!=null||speechSession.handoffPending()||capturingWake;
            if(connectAi!=null)connectAi.setVisibility(!busy&&!sharedDraft&&connectionNeedsSetup()?View.VISIBLE:View.GONE);
            if(normalComposerControls!=null)normalComposerControls.setVisibility(voiceActive?View.GONE:View.VISIBLE);
            if(voiceStop!=null)voiceStop.setVisibility(voiceActive?View.VISIBLE:View.GONE);
            if(input!=null)input.setHint(voiceActive?tr("Transcript will appear here","ट्रांसक्रिप्ट यहाँ आएगा"):tr("Ask Phonei anything…","Phonei से कुछ भी पूछें…"));
            if(!voiceActive&&voiceMeter!=null)voiceMeter.hide();
        }
    }
    void renderMessages(){
        refreshHomeActions();transcript.removeAllViews();content.setGravity(Gravity.TOP);transcript.setGravity(Gravity.TOP);
        for(int i=0;i<messages.length();i++){
            JSONObject m=messages.optJSONObject(i);if(m==null)continue;
            boolean user=m.optString("role").equals("user");
            LinearLayout bubble=vertical();bubble.setPadding(dp(12),dp(10),dp(12),dp(10));
            if(user)bubble.setBackground(ScreenWidgets.surface(this,design.elevated,design.border,18));
            TextView who=txt(user?tr("You","आप"):"Phonei",13,muted);who.setTypeface(Typeface.DEFAULT_BOLD);bubble.addView(who);gap(bubble,4);
            TextView body=txt(m.optString("text"),16,fg);body.setTextIsSelectable(true);body.setLineSpacing(dp(4),1);bubble.addView(body);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMarginStart(user?dp(24):0);lp.setMarginEnd(user?0:dp(8));lp.topMargin=dp(6);lp.bottomMargin=dp(6);transcript.addView(bubble,lp);
        }
        if(workflow!=null&&!workflow.done()){
            gap(transcript,12);
            LinearLayout card=vertical();card.setBackground(round(panel,18));card.setPadding(dp(12),dp(12),dp(12),dp(8));
            label(card,workflow.title,17,fg);gap(card,4);
            label(card,tr("Step ","चरण ")+workflow.ordinal()+" / "+workflow.count(),13,muted);gap(card,8);
            WorkflowSession cardRun=workflow;
            WorkflowSession.Checkpoint cardCheckpoint=routineCheckpoint;
            if(workflow.awaiting()){
                label(card,tr("Check the result in the other app first. Do not repeat an uncertain step.","पहले संबंधित ऐप में परिणाम देखें। अनिश्चित चरण दोबारा न चलाएँ।"),14,fg);gap(card,8);
                fullButton(card,safety("Step succeeded · continue","चरण सफल · आगे बढ़ें"),true,v->{if(currentRoutineCard(cardRun,cardCheckpoint))stepResult(true);});
                fullButton(card,safety("Step failed · stop","चरण असफल · रोकें"),false,v->{if(currentRoutineCard(cardRun,cardCheckpoint))stepResult(false);});
            }else fullButton(card,safety("Review next step","अगला चरण देखें"),true,v->{if(currentRoutineCard(cardRun,cardCheckpoint)&&routineForeground())review(workflow.next());});
            fullButton(card,tr("Cancel routine","रूटीन रद्द करें"),false,v->{if(currentRoutineCard(cardRun,cardCheckpoint))cancelWorkflow();});
            transcript.addView(card,-1,-2);
        }
        if(teaching!=null)renderTeachingCard();
        streamBody=null;
        if(streamViewTicket!=null&&!streamVisibleText.isEmpty())renderStreamPreview();
    }
    private boolean currentTeaching(TeachSession session,long version){
        return teaching==session&&session!=null&&session.version()==version&&routineForeground();
    }
    void startTeachByDoing(){
        if(!foreground||!page.equals("automate"))return;
        KeyguardManager lock=getSystemService(KeyguardManager.class);
        if(lock.isDeviceLocked()||lock.isKeyguardLocked())return;
        if(workflow!=null||sharedDraft){
            Toast.makeText(this,tr("Finish the active routine or shared draft first.","पहले सक्रिय रूटीन या साझा ड्राफ़्ट पूरा करें।"),Toast.LENGTH_LONG).show();return;
        }
        if(teaching!=null){go("home");return;}
        activeDialog=dialogBuilder().setTitle(tr("Teach by doing","करके सिखाएँ"))
            .setMessage(tr("Only supported local commands approved here and confirmed by you are recorded as steps. Phonei does not watch other apps or save a draft until you choose Save.",
                "केवल यहाँ अनुमति दिए और आपके पुष्टि किए सुरक्षित लोकल कमांड चरण बनेंगे। Phonei दूसरे ऐप नहीं देखता और Save से पहले ड्राफ़्ट नहीं सहेजता।"))
            .setNegativeButton(tr("Cancel","रद्द"),null)
            .setPositiveButton(tr("Start teaching","सिखाना शुरू करें"),(d,w)->{
                if(!foreground||!page.equals("automate")||workflow!=null||teaching!=null||sharedDraft||lock.isDeviceLocked()||lock.isKeyguardLocked())return;
                teaching=new TeachSession();go("home");
                append("assistant",tr("Teaching is visible. Send a supported local command to review it.","सिखाना चालू है। समीक्षा के लिए समर्थित लोकल कमांड भेजें।"));
            }).create();activeDialog.show();
    }
    private void renderTeachingCard(){
        TeachSession session=teaching;long version=session.version();
        gap(transcript,12);LinearLayout card=vertical();card.setBackground(round(panel,18));
        card.setPadding(dp(12),dp(12),dp(12),dp(8));
        label(card,tr("Teach by doing","करके सिखाएँ"),17,fg);gap(card,4);
        label(card,tr("Confirmed steps: ","पुष्टि किए चरण: ")+session.count()+" / 5",13,muted);
        for(String step:session.steps())label(card,step,14,fg);
        gap(card,8);
        if(session.phase()==TeachSession.Phase.AWAITING_RESULT){
            label(card,tr("Check the result yourself. Only a confirmed success is recorded.","परिणाम खुद जाँचें। केवल पुष्ट सफलता दर्ज होगी।"),14,fg);
            if(session.pending()!=null)label(card,session.pending(),14,muted);
            fullButton(card,safety("Action worked · record step","कार्रवाई सफल · चरण दर्ज करें"),true,v->{
                if(currentTeaching(session,version)&&session.confirmResult(true))
                    append("assistant",tr("Confirmed teaching step recorded locally.","पुष्ट चरण लोकल ड्राफ़्ट में दर्ज हुआ।"));
            });
            fullButton(card,tr("Action failed · skip step","कार्रवाई असफल · चरण छोड़ें"),false,v->{
                if(currentTeaching(session,version)&&session.confirmResult(false))
                    append("assistant",tr("Unsuccessful teaching step skipped.","असफल चरण दर्ज नहीं किया गया।"));
            });
        }else if(session.phase()==TeachSession.Phase.REVIEW){
            label(card,tr("Review your local draft. Save only when ready; nothing is run automatically.","लोकल ड्राफ़्ट जाँचें। तैयार हों तभी सहेजें; कुछ अपने आप नहीं चलता।"),14,fg);
            if(session.count()>0)fullButton(card,tr("Review and save teaching","सिखाए चरण जाँचें और सहेजें"),true,v->{
                if(currentTeaching(session,version))routeEditor(null,null,session);
            });
            if(session.count()<5)fullButton(card,tr("Resume teaching","फिर सिखाएँ"),false,v->{
                if(currentTeaching(session,version)&&session.resume())append("assistant",tr("Teaching resumed.","सिखाना फिर चालू है।"));
            });
        }else label(card,tr("Send a supported local command. Every teaching action asks for permission.","समर्थित लोकल कमांड भेजें। हर सिखाने वाली कार्रवाई अनुमति माँगती है।"),14,fg);
        if(session.phase()!=TeachSession.Phase.REVIEW)fullButton(card,tr("Stop and review","रोकें और जाँचें"),false,v->{
            if(currentTeaching(session,version)){session.stop();append("assistant",tr("Teaching stopped. Unconfirmed actions were not recorded.","सिखाना बंद। अपुष्ट कार्रवाई दर्ज नहीं हुई।"));}
        });
        fullButton(card,tr("Discard teaching","सिखाए चरण हटाएँ"),false,v->{
            if(currentTeaching(session,version)){
                session.discard();teaching=null;
                if(!sharedDraft){draft="";if(input!=null)input.setText("");}
                append("assistant",tr("Teaching draft discarded.","सिखाया ड्राफ़्ट हटा दिया।"));
            }
        });
        transcript.addView(card,-1,-2);
    }
    private void submitTeaching(String raw){
        TeachSession session=teaching;
        if(session==null||!routineForeground())return;
        if(sharedDraft){
            append("assistant",tr("Shared text is not a teaching action. Discard teaching or clear the shared draft.","साझा टेक्स्ट सिखाने की कार्रवाई नहीं है। सिखाना हटाएँ या साझा ड्राफ़्ट साफ़ करें।"));return;
        }
        if(session.phase()!=TeachSession.Phase.RECORDING){
            append("assistant",tr("Confirm the previous result or review the teaching draft first.","पहले पिछला परिणाम पुष्ट करें या ड्राफ़्ट जाँचें।"));return;
        }
        Command command=Command.parse(raw);
        stopSpeech();stopReading();input.setText("");draft="";
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(input.getWindowToken(),0);
        if(!Command.safeCloudCandidate(raw)||!session.canAccept(command)){
            // Never append the rejected raw value to chat, logs, draft or learned preferences.
            append("assistant",tr("This is not a supported local teaching action. Nothing was recorded or sent.","यह समर्थित लोकल सिखाने वाली कार्रवाई नहीं है। कुछ दर्ज या भेजा नहीं गया।"));return;
        }
        reviewTeaching(session,command);
    }
    private void reviewTeaching(TeachSession session,Command command){
        if(!routineForeground()||teaching!=session||sharedDraft||!session.canAccept(command))return;
        long version=session.version();
        DeviceActionFactory.Action action=DeviceActionFactory.create(command,getPackageName(),this::safety);
        if(action==null)return;
        activeDialog=dialogBuilder().setTitle(action.title)
            .setMessage(tr("Teaching: allow once, then check the result. Saved approvals are not reused.","सिखाना: एक बार अनुमति दें, फिर परिणाम जाँचें। सहेजी अनुमति इस्तेमाल नहीं होगी।"))
            .setNegativeButton(tr("Cancel","रद्द"),null)
            .setPositiveButton(safety("Allow once","एक बार अनुमति"),(d,w)->{
                if(!currentTeaching(session,version)||sharedDraft||!session.beginHandoff(command))return;
                DeviceHandoff.Outcome outcome=launchDeviceIntent(action.intent);
                boolean opened=outcome==DeviceHandoff.Outcome.OPENED;
                session.reportHandoff(opened);
                append("assistant",opened?tr("Teaching action opened. Check and confirm the result.","सिखाने वाली कार्रवाई खुली। परिणाम जाँचें और पुष्टि करें।"):
                    tr("Teaching action could not open. Nothing was recorded.","सिखाने वाली कार्रवाई नहीं खुली। कुछ दर्ज नहीं हुआ।"));
            }).create();activeDialog.show();
    }
    private boolean currentRoutineCard(WorkflowSession run,WorkflowSession.Checkpoint marker){
        return workflow==run&&routineCheckpoint==marker&&marker!=null&&!run.done();
    }
    private boolean routineForeground(){
        KeyguardManager lock=getSystemService(KeyguardManager.class);
        return foreground&&page.equals("home")&&!lock.isDeviceLocked()&&!lock.isKeyguardLocked();
    }
    private void routineStorageError(){
        if(workflow!=null)workflow.cancel();
        workflow=null;routineCheckpoint=null;
        append("assistant",tr("Could not save routine progress. No further steps will run. Check any previous action before starting again.","रूटीन प्रगति सहेजी नहीं गई। आगे के चरण नहीं चलेंगे। फिर शुरू करने से पहले पिछली कार्रवाई जाँचें।"));
    }
    private boolean stopRoutine(){
        WorkflowSession.Checkpoint previous=routineCheckpoint;
        if(workflow!=null)workflow.cancel();
        workflow=null;routineCheckpoint=null;
        if(previous!=null&&!store.replaceCheckpoint(previous,null)){routineStorageError();return false;}
        return true;
    }
    void cancelWorkflow(){
        if(stopRoutine())append("assistant",tr("Routine stopped. No further steps will run.","रूटीन रोकी गई। आगे के चरण नहीं चलेंगे।"));
    }
    private void startSavedRoutine(String name){
        if(!routineForeground()||workflow!=null||teaching!=null)return;
        LocalStore.Recovery start=store.startRoutine(name);
        if(start==null){routineStorageError();return;}
        workflow=WorkflowSession.recover(start.name,start.steps,start.checkpoint);routineCheckpoint=start.checkpoint;
        append("assistant",tr("Your learned offline routine is ready. Review each step and confirm its result.","आपकी सीखी ऑफ़लाइन रूटीन तैयार है। हर चरण देखें और परिणाम की पुष्टि करें।"));
    }
    void stepResult(boolean ok){
        if(!routineForeground()||workflow==null||!workflow.awaiting()||routineCheckpoint==null
                ||routineCheckpoint.ordinal!=workflow.ordinal()
                ||routineCheckpoint.phase!=WorkflowSession.Checkpoint.Phase.OUTCOME_UNKNOWN)return;
        if(!ok){store.observeRoutine(workflow.title,false);cancelWorkflow();return;}
        WorkflowSession.Checkpoint next=routineCheckpoint.afterConfirmedResult(workflow.count());
        if(!store.replaceCheckpoint(routineCheckpoint,next)){routineStorageError();return;}
        routineCheckpoint=next;
        workflow.confirmResult(true);
        if(workflow.complete()){
            store.observeRoutine(workflow.title,true);workflow=null;append("assistant",tr("Routine finished. You confirmed all results.","रूटीन पूरी हुई। आपने सभी परिणामों की पुष्टि की।"));
        }else append("assistant",tr("Result confirmed. Review the next step when ready.","परिणाम की पुष्टि हुई। तैयार होने पर अगला चरण देखें।"));
    }
    void append(String role,String message){
        boolean follow=page.equals("home")&&scroll instanceof ChatTranscriptScroll&&
            ((ChatTranscriptScroll)scroll).wantsAppend("user".equals(role),messages.length()==0);
        if(containsActiveSecret(message)){
            role="assistant";message=tr("Private content blocked.","निजी सामग्री रोकी गई।");
        }
        try{
            if(messages.length()>=CoreSessionState.MAX_MESSAGES){JSONArray next=new JSONArray();for(int i=2;i<messages.length();i++)next.put(messages.opt(i));messages=next;historyBoundary.removedPrefix(2);}
            messages.put(new JSONObject().put("role",role).put("text",message));
        }catch(JSONException ignored){}
        persist();
        if(page.equals("home")){renderMessages();if(follow)followChatTail();}
    }
    void followChatTail(){
        if(page.equals("home")&&scroll instanceof ChatTranscriptScroll)((ChatTranscriptScroll)scroll).followLatest();
    }
    void submit(){
        if(activeReader||activeCloud)return;
        stopWake();
        String raw=input.getText().toString().trim();
        if(raw.isEmpty())return;
        if(containsActiveSecret(raw)){
            input.setText("");draft="";append("assistant",safety("Private request blocked. Do not put credentials in chat.","निजी अनुरोध रोका गया। चैट में कुंजी या टोकन न डालें।"));return;
        }
        if(teaching!=null){submitTeaching(raw);return;}
        if(workflow!=null&&!workflow.done()&&!sharedDraft){
            if(Command.parse(raw).kind==Command.Kind.CANCEL){
                input.setText("");
                cancelWorkflow();
            }else{
                append("assistant",tr("Finish or cancel your active routine first.","पहले सक्रिय रूटीन पूरी करें या रद्द करें।"));
            }
            return;
        }
        stopSpeech();stopReading();
        input.setText("");((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(input.getWindowToken(),0);
        boolean analysis=sharedDraft;
        String sourceHost = researchSource.isEmpty() ? "" : ResearchPage.sourceHost(researchSource);
        if(!analysis){
            String previous=uiLanguage();
            String observed=LanguageEngine.detect(raw,"Auto");
            if(!observed.equals("Auto"))sessionLanguage=observed;
            // Learn only clear natural-language examples; don't inspect shared pages or private commands.
            if(Command.safeCloudCandidate(raw)&&!raw.contains("://")
                    && (GlobalCommands.supportsLanguage(observed) || (raw.length()>=8&&raw.split("\\s+").length>=2)))
                store.observeLanguage(observed);
            if(!previous.equals(uiLanguage()))home();
        }
        if(analysis){
            // Never parse or execute even a valid command contained in shared content.
            sharedDraft=false;researchSource="";go("home");
        }
        RequestRouter.Decision plan=RequestRouter.plan(raw,analysis,store.routes(),store.suggestionRoutes(),cloudState());
        Command command=plan.command;
        if(command!=null&&(command.kind==Command.Kind.DIAL||command.kind==Command.Kind.SMS))append("user",tr("Private phone command","निजी फ़ोन कमांड"));
        else if(Command.safeCloudCandidate(raw))append("user",raw);
        else append("user",tr("Private request","निजी अनुरोध"));
        switch(plan.route){
            case ROUTINE_REVIEW:
                sessionCommands++;startSavedRoutine(plan.alias);return;
            case CANCEL:
                cancelCloud();append("assistant",tr("Cancelled.","रोक दिया।"));return;
            case ACTION_REVIEW:
                sessionCommands++;review(command,plan.directAction);return;
            case SUGGESTION_REVIEW:
                sessionUnknown++;String match=plan.alias;String target=store.routes().get(match);
                activeDialog=dialogBuilder().setTitle(tr("Similar learned route","मिलता-जुलता सीखा रूट"))
                    .setMessage(tr("Use this saved route? Review before running.","सहेजा रूट इस्तेमाल करें? चलाने से पहले देखें।")+"\n\n"+match+"\n"+target)
                    .setNegativeButton(tr("Cancel","रद्द"),null)
                    .setPositiveButton(safety("Review","देखें"),(d,w)->{
                        List<Command> saved=RouteBook.learned(match,store.routes());
                        if(saved.size()==1)review(saved.get(0));
                        else if(saved.size()>1)startSavedRoutine(match);
                    }).create();activeDialog.show();return;
            case PRIVATE_BLOCK:
                sessionUnknown++;append("assistant",tr("This request contains potentially sensitive information. It was not sent to AI.","इस अनुरोध में संवेदनशील जानकारी हो सकती है। इसे AI को नहीं भेजा गया।"));return;
            case LOCAL_SKILL:
                sessionCommands++;handleLocalSkill(plan,raw);return;
            case OFFLINE_ONLY:
                sessionUnknown++;offlineUnavailable(analysis);return;
            case CLOUD_SETUP:
                sessionUnknown++;append("assistant",plan.cloudState==RequestRouter.CloudState.NEEDS_CREDENTIAL
                    ?tr("AI needs a valid temporary token. Tap Connect AI. Nothing was sent.","AI को मान्य अस्थायी टोकन चाहिए। AI जोड़ें दबाएँ। कुछ नहीं भेजा गया।")
                    :tr("AI is not connected yet. Local commands still work. Tap Connect AI. Nothing was sent.","AI अभी जुड़ा नहीं है। लोकल कमांड काम करते हैं। AI जोड़ें दबाएँ। कुछ नहीं भेजा गया।"));return;
            case CLOUD_REPLY:
            case CLOUD_ANALYSIS:
                sessionUnknown++;cloudPrompt(raw,plan.route==RequestRouter.Route.CLOUD_ANALYSIS?"analyze":"respond",sourceHost);return;
            default:return; // no default provider call for a future/unrecognized route
        }
    }
    private void offlineUnavailable(boolean external){
        if(external){
            append("assistant",tr("Shared text stays analysis-only. Built-in offline skills do not analyze shared content.","साझा टेक्स्ट केवल विश्लेषण के लिए है। बिल्ट-इन ऑफ़लाइन कौशल साझा सामग्री का विश्लेषण नहीं करते।"));return;
        }
        append("assistant",tr("I can run supported local commands, routines and built-in offline skills. Open-ended chat needs configured cloud AI.",
            "समर्थित लोकल कमांड, रूटीन और बिल्ट-इन ऑफ़लाइन कौशल चला सकता हूँ। सामान्य चैट के लिए क्लाउड AI सेटअप चाहिए।"));
    }
    private void handleLocalSkill(RequestRouter.Decision plan,String raw){
        OfflineSkillRouter.Decision skill=plan.localSkill;
        if(skill==null)return;
        switch(skill.kind){
            case ANSWER:append("assistant",skill.answer);return;
            case DIVIDE_BY_ZERO:append("assistant",tr("Cannot divide by zero.","शून्य से भाग नहीं दे सकते।"));return;
            case HELP:append("assistant",tr("Offline skills: supported commands, saved routines, basic arithmetic, fixed unit conversions and reviewed device suggestions. Open-ended chat needs configured cloud AI.",
                "ऑफ़लाइन कौशल: समर्थित कमांड, सहेजी रूटीन, सामान्य गणना, निश्चित इकाई बदलना और समीक्षा वाली डिवाइस सुझाव। सामान्य चैट के लिए क्लाउड AI सेटअप चाहिए।"));return;
            case SUGGESTION:reviewOfflineSuggestion(skill.suggestion,raw,plan.canAskCloudInstead());return;
            default:append("assistant",tr("I can run supported local commands, routines and built-in offline skills. Open-ended chat needs configured cloud AI.",
                "समर्थित लोकल कमांड, रूटीन और बिल्ट-इन ऑफ़लाइन कौशल चला सकता हूँ। सामान्य चैट के लिए क्लाउड AI सेटअप चाहिए।"));
        }
    }
    private boolean currentLocalSuggestion(Command expected,String raw,boolean cloudAlternative){
        if(expected==null||!routineForeground()||workflow!=null||teaching!=null||sharedDraft||
            !Command.safeCloudCandidate(raw)||containsActiveSecret(raw))return false;
        RequestRouter.Decision fresh=RequestRouter.plan(raw,false,store.routes(),store.suggestionRoutes(),cloudState());
        if(fresh.route!=RequestRouter.Route.LOCAL_SKILL||fresh.localSkill==null||fresh.localSkill.kind!=OfflineSkillRouter.Kind.SUGGESTION)return false;
        Command actual=fresh.localSkill.suggestion;
        return actual!=null&&actual.kind==expected.kind&&actual.value==expected.value&&actual.arg.equals(expected.arg)&&actual.body.equals(expected.body)
            &&(!cloudAlternative||fresh.canAskCloudInstead());
    }
    private void reviewOfflineSuggestion(Command command,String raw,boolean allowCloudAlternative){
        if(!currentLocalSuggestion(command,raw,false))return;
        DeviceActionFactory.Action action=DeviceActionFactory.create(command,getPackageName(),this::safety);
        if(action==null)return;
        AlertDialog.Builder builder=dialogBuilder().setTitle(tr("Local suggestion","लोकल सुझाव"))
            .setMessage(action.title+"\n\n"+tr("This built-in table suggests a possible action. Review it first; no saved approval is reused.",
                "बिल्ट-इन तालिका संभावित कार्रवाई सुझाती है। पहले समीक्षा करें; सहेजी अनुमति इस्तेमाल नहीं होगी।"))
            .setNegativeButton(tr("Cancel","रद्द"),null).setPositiveButton(tr("Review","देखें"),(d,w)->{
                if(activeDialog==d&&currentLocalSuggestion(command,raw,false))review(command,false);
            });
        if(allowCloudAlternative)builder.setNeutralButton(safety("Ask AI instead","इसके बजाय AI से पूछें"),(d,w)->{
            if(activeDialog==d&&currentLocalSuggestion(command,raw,true))cloudPrompt(raw,"respond","");
        });
        activeDialog=builder.create();activeDialog.show();
    }
    void cloudPrompt(String prompt,String role,String sourceHost){
        RequestRouter.CloudState ready=cloudState();
        if(!routineForeground()||!Command.safeCloudCandidate(prompt)||containsActiveSecret(prompt)
            ||(!"respond".equals(role)&&!"analyze".equals(role)))return;
        if(!ready.ready()){
            append("assistant",tr("AI session no longer configured. Nothing was sent.","AI सेशन अब सेट नहीं है। कुछ नहीं भेजा गया।"));
            return;
        }
        if(ready==RequestRouter.CloudState.READY_DEV){
            DevProviderSession.Review reviewed=devProviderSession.review();
            if(reviewed==null)return;
            String source=sourceHost.isEmpty()?"":sourceHost+"\n\n";
            activeDialog=dialogBuilder().setTitle(safety("Send to development AI?","डेवलपमेंट AI को भेजें?"))
                .setMessage(source+reviewed.target.provider.label+"\n"+reviewed.target.endpoint(reviewed.model)+"\n"+reviewed.model
                    +"\n\n"+safety("This one request uses your provider key and may incur charges. The selected endpoint receives the text shown below. No tool or action execution, no automatic fallback.","यह एक अनुरोध आपकी प्रदाता कुंजी से भेजा जाएगा और शुल्क लग सकता है। नीचे दिखाया गया टेक्स्ट जाएगा। कोई टूल, कार्रवाई या स्वतः फ़ॉलबैक नहीं।")
                    +"\n\n"+DevProviderClient.reviewedText(prompt,role))
                .setNegativeButton(tr("Cancel","रद्द"),(d,w)->append("assistant",tr("Not sent.","नहीं भेजा गया।")))
                .setPositiveButton(safety("Send once","एक बार भेजें"),(d,w)->{if(activeDialog==d){activeDialog=null;askDevProvider(reviewed,prompt,role);}}).create();
            activeDialog.show();return;
        }
        final String server=GatewaySession.originOf(store.str("server",""));
        final GatewayReplyReview review=GatewayReplyReview.create(server,gatewayRevision,role,replyLanguage(),
            ready==RequestRouter.CloudState.READY_GATEWAY,gatewayCapabilities,SystemClock.elapsedRealtime(),
            getPackageName(),debuggableBuild(),store.bool("gatewayStreamQa",false),GatewayReplyReview.RELEASE_STREAMING_APPROVED);
        if(review==null){
            append("assistant",tr("Review the AI connection. Nothing was sent.","AI कनेक्शन की समीक्षा करें। कुछ नहीं भेजा गया।"));return;
        }
        String source = sourceHost.isEmpty() ? "" : tr("Source shown on this phone","इस फ़ोन पर दिखाया गया स्रोत") + " · " + sourceHost + "\n\n";
        activeDialog=dialogBuilder().setTitle(safety("Send to cloud AI?","क्लाउड AI को भेजें?"))
            .setMessage(source + safety("The server may use an external AI provider. Review the text to send and the server address.",
                "सर्वर बाहरी AI प्रदाता का इस्तेमाल कर सकता है। भेजा जाने वाला टेक्स्ट और सर्वर का पता देखें।")
                + "\n\n" + tr("Text to send","भेजने वाला टेक्स्ट") + "\n" + prompt
                + "\n\n" + tr("AI server","AI सर्वर") + "\n" + server+(review.streaming()?GatewayStreamingCall.PATH:"/v1/ai/"+review.operation)
                + "\n" + tr("Reply language: ","उत्तर की भाषा: ")+review.language
                + "\n\n" + gatewayCapabilityLabel()
                + "\n" + reviewedReplyModeLabel(review))
            .setNegativeButton(tr("Cancel","रद्द"),(d,w)->append("assistant",tr("Not sent.","नहीं भेजा गया।")))
            .setPositiveButton(safety("Send once","एक बार भेजें"),(d,w)->{if(activeDialog==d){activeDialog=null;askCloud(review,prompt);}}).create();
        activeDialog.show();
    }
    void askDevProvider(DevProviderSession.Review review,String prompt,String role){
        if(!routineForeground()||cloudState()!=RequestRouter.CloudState.READY_DEV
            ||!DevProviderDialog.allowed(this)
            ||!devProviderSession.stillCurrent(review)||!Command.safeCloudCandidate(prompt)
            ||containsActiveSecret(prompt)){
            append("assistant",safety("Development request not sent. Review the current session.","डेवलपमेंट अनुरोध नहीं भेजा गया। वर्तमान सेशन की समीक्षा करें।"));return;
        }
        activeCloud=true;send.setText(tr("Stop","रोकें"));updateState(tr("Thinking…","सोच रहा है…"));
        boolean started=devProviderSession.send(review,prompt,role,(pageResult,answer,error)->{
            if(!activeCloud||!devProviderSession.stillCurrent(review))return;
            if(!streamScreenInteractive()||!routineForeground()){cancelCloud();return;}
            activeCloud=false;
            send.setText(tr("Send ↑","भेजें ↑"));updateState(modeStatus());
            if(error!=null)append("assistant",safety("Development AI request failed. No automatic retry or fallback.","डेवलपमेंट AI अनुरोध विफल। स्वतः दोबारा प्रयास या फ़ॉलबैक नहीं।")+"\n"+error);
            else append("assistant",safety("Development AI response (untrusted):","डेवलपमेंट AI उत्तर (अविश्वसनीय):")+"\n"+answer);
        });
        if(!started){activeCloud=false;send.setText(tr("Send ↑","भेजें ↑"));updateState(modeStatus());
            append("assistant",safety("Development request not sent. Check the session or shorten the text.","डेवलपमेंट अनुरोध नहीं भेजा गया। सेशन या टेक्स्ट की लंबाई जाँचें।"));}
    }
    void askCloud(GatewayReplyReview review,String prompt){
        if(!routineForeground()||review==null||!Command.safeCloudCandidate(prompt)||containsActiveSecret(prompt))return;
        if(!review.canSend(store.str("server",""),gatewayRevision,replyLanguage(),
             cloudState()==RequestRouter.CloudState.READY_GATEWAY,gatewayCapabilities,SystemClock.elapsedRealtime(),
             getPackageName(),debuggableBuild(),store.bool("gatewayStreamQa",false),GatewayReplyReview.RELEASE_STREAMING_APPROVED)
             ||gatewaySession.tokenFor(review.origin).isEmpty()){
            append("assistant",tr("AI session no longer configured. Nothing was sent.","AI सेशन अब सेट नहीं है। कुछ नहीं भेजा गया।"));
            return;
        }
        if(review.streaming()){askGatewayStream(review,prompt);return;}
        String server=review.origin;
        activeCloud=true;send.setText(tr("Stop","रोकें"));updateState(tr("Thinking…","सोच रहा है…"));
        cloud.ask(server,gatewaySession.tokenFor(server),review.operation,prompt,review.language,(answer,ok,httpStatus)->{
            if(!activeCloud||gatewayRevision!=review.revision||
                !GatewaySession.sameOrigin(server,store.str("server","")))return;
            if(!streamScreenInteractive()||!routineForeground()){cancelCloud();return;}
            activeCloud=false;
            if(httpStatus==401)recordGatewayRejection(server,review.revision);
            send.setText(tr("Send ↑","भेजें ↑"));updateState(modeStatus());
            if(containsActiveSecret(answer)){append("assistant",tr("Private content blocked.","निजी सामग्री रोकी गई।"));return;}
            append("assistant",ok?answer:tr("Cloud AI unavailable. Check AI settings or use a local command.","क्लाउड AI उपलब्ध नहीं। AI सेटिंग्स देखें या लोकल कमांड इस्तेमाल करें।")+" ("+answer+")");
            if(ok)readAnswer(answer);
        });
    }
    private boolean debuggableBuild(){return (getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)!=0;}
    private String reviewedReplyModeLabel(GatewayReplyReview review){
        switch(review.mode){
            case DEVELOPMENT_STREAM:return tr("Development streaming test. No automatic fallback.","डेवलपमेंट स्ट्रीमिंग परीक्षण। स्वतः फ़ॉलबैक नहीं।");
            case PRODUCTION_STREAM:return tr("Live streaming reply. Configuration only; provider not tested. No automatic fallback.","लाइव स्ट्रीमिंग उत्तर। सिर्फ कॉन्फ़िगरेशन; प्रदाता परीक्षण नहीं हुआ। स्वतः फ़ॉलबैक नहीं।");
            default:return tr("Complete reply. This request is not streamed. No automatic fallback.","पूरा उत्तर। यह अनुरोध स्ट्रीम नहीं होगा। स्वतः फ़ॉलबैक नहीं।");
        }
    }
    private void recordGatewayRejection(String origin,long revision){
        if(revision!=gatewayRevision||!GatewaySession.sameOrigin(origin,store.str("server","")))return;
        gatewayCapabilities.recordFetch(origin,revision,SystemClock.elapsedRealtime(),null,GatewayOnboarding.Code.REAUTHENTICATE);
        gatewayCheck=GatewayCheck.REAUTHENTICATE;
    }
    private boolean streamScreenInteractive(){
        PowerManager power=getSystemService(PowerManager.class);
        return power!=null&&power.isInteractive();
    }
    private boolean currentStream(UUID request,long revision,String server){
        return request.equals(activeStreamRequest)&&activeCloud&&streamScreenInteractive()&&routineForeground()&&gatewayRevision==revision
            &&cloudState()==RequestRouter.CloudState.READY_GATEWAY&&GatewaySession.sameOrigin(server,store.str("server",""));
    }
    private ConversationReplyUi ensureStreamOwner(){
        if(streamedReplies==null){
            Handler main=new Handler(Looper.getMainLooper());
            streamedReplies=new ConversationReplyUi(new ConversationReplyUi.Owner(){
                public boolean isOwnerThread(){return Looper.myLooper()==Looper.getMainLooper();}
                public void post(Runnable action){main.post(action);}
            });
        }
        return streamedReplies;
    }
    private void askGatewayStream(GatewayReplyReview review,String prompt){
        final String server=review.origin;final long revision=review.revision;
        final GatewayStreamingCall source;
        final GatewayBearerGuard guard;
        try{
            String bearer=gatewaySession.tokenFor(server);
            source=new GatewayStreamingCall(server,bearer,prompt,review.language);
            guard=new GatewayBearerGuard(bearer);
        }catch(IllegalArgumentException|GatewayBearerGuard.Blocked invalid){
            append("assistant",tr("Stream request not sent. Review the AI connection.","स्ट्रीम अनुरोध नहीं भेजा गया। AI कनेक्शन देखें।"));return;
        }
        UUID request=UUID.randomUUID();
        activeStreamRequest=request;activeCloud=true;
        send.setText(tr("Stop","रोकें"));updateState(tr("Thinking…","सोच रहा है…"));
        ConversationChunkQueue.Admission started=ensureStreamOwner().begin(streamConversation,request,source,new ConversationReplyUi.Sink(){
            public boolean current(ConversationChunkQueue.Ticket t){return request.equals(t.requestId)&&currentStream(request,revision,server);}
            public void provisional(ConversationChunkQueue.Ticket t,String text){
                if(!current(t))return;
                streamViewTicket=t;streamVisibleText=text;renderStreamPreview();
                ensureReplySpeech(t);
                if(liveReplySpeech!=null)liveReplySpeech.preview(t,text);
            }
            public void clear(ConversationChunkQueue.Ticket t){clearStreamPreview(t);}
            public void complete(ConversationChunkQueue.Ticket t,String text){
                if(!current(t))return;
                ensureReplySpeech(t);
                if(liveReplySpeech!=null)liveReplySpeech.complete(t,text);
                finishStreamUi();
                append("assistant",text);
            }
            public void failure(ConversationChunkQueue.Ticket t,ConversationChunkQueue.Failure reason){
                if(liveReplySpeech!=null)liveReplySpeech.failed(t);
                if(!current(t))return;
                if(source.authenticationRejected())recordGatewayRejection(server,revision);
                finishStreamUi();
                append("assistant",source.authenticationRejected()?tr("Installation token rejected. Nothing will retry automatically.","इंस्टॉलेशन टोकन अस्वीकृत। अपने आप फिर नहीं भेजा जाएगा।"):
                    reason==ConversationChunkQueue.Failure.RATE_LIMIT
                    ?tr("AI usage limit reached. Try again later.","AI उपयोग सीमा पूरी। फिर प्रयास करें।")
                    :tr("The AI stream stopped. No automatic retry or fallback.","AI स्ट्रीम रुक गई। अपने आप दोबारा नहीं भेजा गया।"));
            }
            public void cancelled(ConversationChunkQueue.Ticket t){
                if(liveReplySpeech!=null)liveReplySpeech.cancelled(t);
                if(request.equals(activeStreamRequest))finishStreamUi();
            }
        },guard);
        if(!request.equals(activeStreamRequest))return;
        if(started.status==ConversationChunkQueue.AdmissionStatus.STARTED){streamTicket=started.ticket;return;}
        source.cancel();finishStreamUi();
        append("assistant",tr("Stream request not sent. Try again later.","स्ट्रीम अनुरोध नहीं भेजा गया। फिर प्रयास करें।"));
    }
    private void finishStreamUi(){
        activeStreamRequest=null;streamTicket=null;activeCloud=false;
        if(send!=null)send.setText(tr("Send ↑","भेजें ↑"));
        updateState(modeStatus());
    }
    private void renderStreamPreview(){
        if(transcript==null||!page.equals("home")||streamViewTicket==null)return;
        boolean follow=scroll instanceof ChatTranscriptScroll&&((ChatTranscriptScroll)scroll).wantsUpdates();
        if(streamBody==null||streamBody.getParent()!=transcript){
            streamBody=txt("",16,fg);streamBody.setTextIsSelectable(true);streamBody.setLineSpacing(dp(4),1);
            streamBody.setPadding(dp(12),dp(10),dp(12),dp(10));
            transcript.addView(streamBody,new LinearLayout.LayoutParams(-1,-2));
        }
        streamBody.setText(streamVisibleText);
        if(follow)followChatTail();
    }
    private void clearStreamPreview(ConversationChunkQueue.Ticket t){
        if(streamViewTicket!=t)return;
        streamViewTicket=null;streamVisibleText="";
        if(streamBody!=null&&streamBody.getParent() instanceof ViewGroup)((ViewGroup)streamBody.getParent()).removeView(streamBody);
        streamBody=null;
    }
    private boolean allowStreamSpeech(){
        return !playbackStopUnconfirmed&&store.bool("tts",false)&&streamScreenInteractive()&&routineForeground()&&speechSession.idle()&&speech==null&&!capturingWake
            &&!PhoneiVoiceSession.busy()&&!BackgroundWakeService.active();
    }
    private void ensureReplySpeech(ConversationChunkQueue.Ticket t){
        if(activeSpeechTicket==t||!allowStreamSpeech())return;
        if(streamTts==null){
            streamTts=AndroidStreamingTtsEngine.create(this,status->{
                if(status==StreamingTtsAdapter.Status.STOP_UNCONFIRMED)playbackStopUnconfirmed=true;
            });
            liveReplySpeech=new LiveReplySpeech<>(new LiveReplySpeech.Playback<ConversationChunkQueue.Ticket>(){
                public TtsPlaybackCoordinator.Start start(ConversationChunkQueue.Ticket id,long generation,TtsPlaybackCoordinator.Source source,boolean consent,Locale locale){
                    return streamTts.start(id,generation,source,consent,locale);
                }
                public TtsPlaybackCoordinator.Offer offer(ConversationChunkQueue.Ticket id,long ordinal,String text){
                    return streamTts.offer(id,ordinal,text);
                }
                public boolean finishInput(ConversationChunkQueue.Ticket id){return streamTts.finishInput(id);}
                public boolean stop(ConversationChunkQueue.Ticket id,TtsPlaybackCoordinator.Reason reason){return streamTts.stop(id,reason);}
            });
        }
        activeSpeechTicket=t;
        String language=replyLanguage().equals("Auto")?sessionLanguage:replyLanguage();
        liveReplySpeech.begin(t,t.generation,LanguageEngine.locale(language),this::allowStreamSpeech);
    }
    void cancelCloud(){
        devProviderSession.cancel();
        ConversationChunkQueue.Ticket old=streamTicket;
        activeStreamRequest=null;streamTicket=null;
        if(old!=null&&streamedReplies!=null)streamedReplies.cancel(old);
        if(activeCloud){cloud.cancel();activeCloud=false;if(send!=null)send.setText(tr("Send ↑","भेजें ↑"));}
    }
    private boolean currentPhoneShortcut(View owner){
        return owner!=null&&owner==root&&owner.isAttachedToWindow()&&page.equals("device")&&phoneActionStatus!=null;
    }
    private boolean phoneShortcutReady(View owner){
        KeyguardManager lock=getSystemService(KeyguardManager.class);
        return PhoneShortcutPolicy.ready(foreground,lock!=null&&!lock.isDeviceLocked()&&!lock.isKeyguardLocked(),
            currentPhoneShortcut(owner),workflow==null,teaching==null,!sharedDraft,!navigationBusy());
    }
    private void phoneStatus(View owner,String message){
        if(!currentPhoneShortcut(owner))return;
        phoneActionStatus.setText(message);phoneActionStatus.setVisibility(View.VISIBLE);
    }
    void reviewPhoneShortcut(Command.Kind kind,View owner){
        // A tap on a fixed native tile prepares exactly one typed review. No composer,
        // parser, provider, saved approval, text from another app or routine is involved.
        Command command=PhoneShortcutPolicy.command(kind);
        if(command==null||!currentPhoneShortcut(owner)||!foreground)return;
        if(!phoneShortcutReady(owner)){
            if(workflow!=null)phoneStatus(owner,tr("Finish or cancel your active routine first.","पहले सक्रिय रूटीन पूरी करें या रद्द करें।"));
            else if(teaching!=null)phoneStatus(owner,tr("Finish or discard teaching first.","पहले सिखाना पूरा करें या हटाएँ।"));
            else if(sharedDraft)phoneStatus(owner,tr("Finish or discard your shared analysis draft first.","पहले साझा विश्लेषण ड्राफ़्ट पूरा करें या हटाएँ।"));
            else if(navigationBusy())phoneStatus(owner,tr("Finish the current operation first.","पहले मौजूदा प्रक्रिया पूरी करें।"));
            return;
        }
        if(activeDialog!=null&&activeDialog.isShowing())return;
        DeviceActionFactory.Action action=DeviceActionFactory.create(command,getPackageName(),this::safety);
        if(action==null)return;
        AlertDialog dialog=dialogBuilder().setTitle(action.title)
            .setMessage(tr("Check the result in the app Android opens.","Android जो ऐप खोले उसमें परिणाम देखें।"))
            .setNegativeButton(tr("Cancel","रद्द"),(d,w)->{if(activeDialog==d)phoneStatus(owner,tr("Cancelled.","रोक दिया।"));})
            .setPositiveButton(safety("Allow once","एक बार अनुमति"),(d,w)->{
                // The real current modal and exact current Phone view are required again.
                // Clear the modal token before handing off; a duplicate/stale click cannot reopen it.
                if(activeDialog!=d||!phoneShortcutReady(owner))return;
                activeDialog=null;
                DeviceHandoff.Outcome outcome=launchDeviceIntent(action.intent);
                if(outcome==DeviceHandoff.Outcome.OPENED){
                    store.observeAction(command.kind);
                    phoneStatus(owner,tr("Request handed to Android. Check the other app.","अनुरोध Android को दिया। संबंधित ऐप में देखें।"));
                }else if(outcome==DeviceHandoff.Outcome.BLOCKED)
                    phoneStatus(owner,tr("Android blocked this action.","Android ने यह कार्रवाई रोक दी।"));
                else phoneStatus(owner,tr("No compatible app available for this request.","इस अनुरोध के लिए उपयुक्त ऐप नहीं है।"));
            }).create();
        dialog.setOnDismissListener(d->{if(activeDialog==d)activeDialog=null;});
        showActionReview(dialog);
    }
    void review(Command command) {
        review(command, false);
    }

    private void review(Command command, boolean direct) {
        if (command == null || teaching != null) return;
        if (command.kind == Command.Kind.READ_URL) {
            readPage(command.arg);
            return;
        }

        WorkflowSession run = workflow;
        boolean canRemember = ActionApproval.canRemember(command, direct, run != null);
        DeviceActionFactory.Action action = DeviceActionFactory.create(command, getPackageName(), this::safety);
        if (action == null) return;

        if (canRemember && store.hasActionApproval(command.kind) && canOpenReviewedAction(command, run)) {
            openReviewedAction(command, run, action, false);
            return;
        }

        String details = command.kind == Command.Kind.SMS
            ? tr("Review the message in your SMS app before sending.","भेजने से पहले SMS ऐप में संदेश जाँचें।") + "\n\n" + command.body
            : tr("Check the result in the app Android opens.","Android जो ऐप खोले उसमें परिणाम देखें।");
        AlertDialog.Builder review = dialogBuilder().setTitle(action.title).setMessage(details)
            .setNegativeButton(tr("Cancel","रद्द"), (d,w)->append("assistant",tr("Cancelled.","रोक दिया।")))
            .setPositiveButton(safety("Allow once","एक बार अनुमति"), (d,w)->openReviewedAction(command, run, action, false));
        if (canRemember) {
            review.setNeutralButton(safety("Always allow","हमेशा अनुमति"), (d,w)->confirmActionApproval(command, action));
        }
        showActionReview(review.create());
    }
    private void showActionReview(AlertDialog dialog){
        activeDialog=dialog;activeDialog.show();
        // Primary one-time approval is visually distinct; saved permission remains a separate review.
        Button allow=activeDialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if(allow!=null){allow.setTextColor(onAccent);allow.setBackground(round(accent,12));allow.setMinHeight(dp(48));allow.setMinimumHeight(dp(48));}
        Button cancel=activeDialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        if(cancel!=null){cancel.setMinHeight(dp(48));cancel.setMinimumHeight(dp(48));}
        Button remember=activeDialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if(remember!=null){remember.setMinHeight(dp(48));remember.setMinimumHeight(dp(48));}
    }

    private void confirmActionApproval(Command command, DeviceActionFactory.Action action) {
        if (!canOpenReviewedAction(command, null)) return;
        activeDialog = dialogBuilder().setTitle(action.title)
            .setMessage(safety("Save approval for this action? Phonei will open it when you directly request it. You can revoke it in Settings under Permissions & privacy.",
                "इस कार्रवाई की अनुमति सहेजें? आपके सीधे कहने पर Phonei यह स्क्रीन खोलेगा। इसे सेटिंग्स में अनुमतियाँ और गोपनीयता से हटा सकते हैं।"))
            .setNegativeButton(tr("Cancel","रद्द"), null)
            .setPositiveButton(safety("Save and open","सहेजें और खोलें"), (d,w)->openReviewedAction(command, null, action, true))
            .create();
        activeDialog.show();
    }

    private void openReviewedAction(Command command, WorkflowSession run, DeviceActionFactory.Action action, boolean remember) {
        if (!prepareHandoff(command, run)) return;

        DeviceHandoff.Outcome outcome = launchDeviceIntent(action.intent);
        if (remember && outcome == DeviceHandoff.Outcome.OPENED && ActionApproval.canRemember(command, true, run != null)) {
            store.allowAction(command.kind);
        }
        String alternative = DeviceHandoff.webAlternative(command, outcome);
        if (alternative != null) {
            if(!knownRoutineFailure(command,run))return;
            reviewWebAlternative(command, run, alternative);
        } else {
            reportHandoff(command, run, outcome);
        }
    }

    private boolean canOpenReviewedAction(Command command, WorkflowSession run) {
        return routineForeground()&&streamScreenInteractive()&&!sharedDraft
            && teaching == null && workflow == run && (run == null || run.next() == command);
    }

    private boolean prepareHandoff(Command command, WorkflowSession run){
        if(!canOpenReviewedAction(command,run))return false;
        if(run==null)return true;
        if(!routineForeground()||routineCheckpoint==null)return false;
        WorkflowSession.Checkpoint marker=routineCheckpoint.outcomeUnknown();
        if(marker==null||!store.replaceCheckpoint(routineCheckpoint,marker)){routineStorageError();return false;}
        routineCheckpoint=marker;
        if(!run.markUncertain(command)){routineStorageError();return false;}
        // A storage write is not an approval; verify lifecycle again before the native handoff.
        if(!routineForeground()||workflow!=run){if(page.equals("home"))renderMessages();return false;}
        return true;
    }
    private boolean knownRoutineFailure(Command command,WorkflowSession run){
        if(run==null)return true;
        if(workflow!=run||routineCheckpoint==null)return false;
        if(routineCheckpoint.phase==WorkflowSession.Checkpoint.Phase.REVIEW_REQUIRED)return true;
        WorkflowSession.Checkpoint retry=routineCheckpoint.afterKnownFailure();
        if(retry==null||!store.replaceCheckpoint(routineCheckpoint,retry)||!run.retryKnownFailure(command)){
            routineStorageError();return false;
        }
        routineCheckpoint=retry;return true;
    }
    private DeviceHandoff.Outcome launchDeviceIntent(Intent intent) {
        try {
            startActivity(intent);
            return DeviceHandoff.Outcome.OPENED;
        } catch (ActivityNotFoundException e) {
            return DeviceHandoff.Outcome.NO_HANDLER;
        } catch (SecurityException e) {
            return DeviceHandoff.Outcome.BLOCKED;
        }
    }

    private void reviewWebAlternative(Command command, WorkflowSession run, String url) {
        String query = command.kind == Command.Kind.WEATHER ? "weather" : command.arg;
        String provider = command.kind == Command.Kind.MAP ? "Google Maps" : "Google Search";
        activeDialog = dialogBuilder().setTitle(safety("Open on the web?","वेब पर खोलें?"))
            .setMessage(tr("No app handled the original request. The web service below will receive this query if you continue.",
                "मूल अनुरोध के लिए ऐप नहीं मिला। आगे बढ़ने पर नीचे की वेब सेवा को यह खोज मिलेगी।") + "\n\n"
                + provider + " (www.google.com)\n" + query)
            .setNegativeButton(tr("Cancel","रद्द"), (d,w)->{
                if (workflow == run) reportHandoff(command, run, DeviceHandoff.Outcome.NO_HANDLER);
            })
            .setPositiveButton(safety("Open link once","लिंक एक बार खोलें"), (d,w)->{
                if (!prepareHandoff(command, run)) return;
                reportHandoff(command, run, launchDeviceIntent(new Intent(Intent.ACTION_VIEW, Uri.parse(url))));
            }).create();
        activeDialog.show();
    }

    private void reportHandoff(Command command, WorkflowSession run, DeviceHandoff.Outcome outcome) {
        if (outcome == DeviceHandoff.Outcome.OPENED) {
            store.observeAction(command.kind);
            append("assistant",tr("Request handed to Android. Check the other app.","अनुरोध Android को दिया। संबंधित ऐप में देखें।"));
            return;
        }

        if(!knownRoutineFailure(command,run))return;
        String message = outcome == DeviceHandoff.Outcome.BLOCKED
            ? tr("Android blocked this action.","Android ने यह कार्रवाई रोक दी।")
            : tr("No compatible app available for this request.","इस अनुरोध के लिए उपयुक्त ऐप नहीं है।");
        if (run != null) {
            message += " " + tr("This step is pending. Review it again or cancel the routine.",
                "यह चरण बाकी है। इसे फिर से देखें या रूटीन रद्द करें।");
        }
        append("assistant",message);
    }

    void cancelReader(){if(activeReader){activeReader=false;reader.cancel();if(send!=null)send.setText(tr("Send ↑","भेजें ↑"));}}
    void readPage(String url) {
        activeDialog = dialogBuilder().setTitle(safety("Read public web page?","सार्वजनिक वेब पेज पढ़ें?"))
            .setMessage(url + "\n\n" + tr("Fetch plain text on this phone. The website sees your connection; no cloud AI request is made. No login, scripts or redirected pages.",
                "इस फ़ोन पर सादा टेक्स्ट लाएँ। वेबसाइट आपका कनेक्शन देखेगी; क्लाउड AI अनुरोध नहीं होगा। लॉगिन, स्क्रिप्ट या रीडायरेक्ट नहीं।"))
            .setNegativeButton(safety("Cancel","रद्द"),null)
            .setPositiveButton(safety("Read once","एक बार पढ़ें"),(dialog, which)->{
                if(!routineForeground()||!streamScreenInteractive())return;
                activeReader = true;
                send.setText(tr("Stop","रोकें"));
                updateState(tr("Reading page on this phone…","इस फ़ोन पर पेज पढ़ रहा है…"));
                reader.read(url,(result, failure)->{
                    if(!activeReader)return;
                    if(!visibleForegroundPage("home")){cancelReader();return;}
                    activeReader = false;
                    send.setText(tr("Send ↑","भेजें ↑"));
                    updateState(modeStatus());
                    if (result != null) ResearchPreview.show(this, result);
                    else showResearchFailure(url, failure);
                });
            }).create();
        activeDialog.show();
    }

    private void showResearchFailure(String url, PhoneReader.Failure failure) {
        String details;
        switch (failure) {
            case REDIRECT:
                details = tr("This page redirects. You can open the source with your browser.","यह पेज दूसरी जगह भेजता है। स्रोत ब्राउज़र में खोल सकते हैं।");
                break;
            case UNSUPPORTED_TYPE:
                details = tr("This file type cannot be previewed as page text.","इस फ़ाइल का टेक्स्ट पूर्वावलोकन उपलब्ध नहीं है।");
                break;
            case TOO_LARGE:
                details = tr("This page exceeds the on-device reader limit.","यह पेज फ़ोन पर पढ़ने की सीमा से बड़ा है।");
                break;
            default:
                details = tr("Page unavailable as static public text. Try opening it in your browser.","पेज सादे सार्वजनिक टेक्स्ट में उपलब्ध नहीं। ब्राउज़र में खोलें।");
        }
        activeDialog = dialogBuilder().setTitle(ResearchPage.sourceHost(url))
            .setMessage(details)
            .setNegativeButton(tr("Close","बंद करें"),null)
            .setPositiveButton(tr("Open source","स्रोत खोलें"),(dialog, which)->reviewResearchSource(url)).create();
        activeDialog.show();
    }

    void reviewResearchSource(String url) {
        if (foreground && page.equals("home") && Command.safeWebUrl(url)) review(new Command(Command.Kind.URL, url));
    }

    void settings(){SettingsHub.render(this);}
    void row(String head,String detail,Runnable run){
        LinearLayout item=horizontal();item.setPadding(dp(6),dp(14),dp(6),dp(14));
        item.setMinimumHeight(dp(68));LinearLayout copy=vertical();label(copy,head,17,fg);gap(copy,4);label(copy,detail,13,muted);
        item.addView(copy,new LinearLayout.LayoutParams(0,-2,1));TextView arrow=txt("›",24,muted);item.addView(arrow,new LinearLayout.LayoutParams(dp(22),-2));
        item.setOnClickListener(v->run.run());item.setClickable(true);item.setFocusable(true);content.addView(item,-1,-2);rule(content);
    }
    void choose(String title,String key,String[] values,String fallback){
        String current=store.str(key,fallback);String[] names=new String[values.length];for(int i=0;i<values.length;i++)names[i]=settingLabel(values[i]);
        row(title,settingLabel(current),()->dialogBuilder().setTitle(title)
            .setSingleChoiceItems(names,Arrays.asList(values).indexOf(current),(d,i)->{store.set(key,values[i]);d.dismiss();section(page);}).setNegativeButton(tr("Cancel","रद्द"),null).show());
    }
    String settingLabel(String value){
        switch(value){
            case "System":return tr("System","सिस्टम");
            case "Light":return tr("Light","हल्का");
            case "Dark":return tr("Dark","गहरा");
            case "Cloud":return tr("Smart Auto","स्मार्ट ऑटो");
            case "Offline":return tr("Offline commands","ऑफ़लाइन कमांड");
            default:return value;
        }
    }
    void chooseLanguage(String title,String key){
        String current=LanguageEngine.canonical(store.str(key,"Auto"));
        row(title,LanguageEngine.name(current),()->dialogBuilder().setTitle(title)
            .setSingleChoiceItems(LanguageEngine.NAMES,Arrays.asList(LanguageEngine.CODES).indexOf(current),(d,i)->{
                cancelPack();String value=LanguageEngine.CODES[i];store.set(key,value);d.dismiss();section(page);
            }).setNegativeButton(tr("Cancel","रद्द"),null).show());
    }
    void offerPack(String code){
        if(!visibleForegroundPage("appearance")||packDownloading||LanguageEngine.builtIn(code)||uiPack.version.isEmpty())return;
        String server=store.str("server","");
        if(store.str("mode","Cloud").equals("Offline")||!CloudClient.validEndpoint(server)||gatewaySession.tokenFor(server).isEmpty()||
            gatewayCheck==GatewayCheck.REAUTHENTICATE||gatewayExpiryPassed()){
            new AlertDialog.Builder(this).setMessage(tr("Connect a cloud AI server to download a language pack. Existing packs work offline.","भाषा पैक डाउनलोड करने के लिए क्लाउड AI सर्वर जोड़ें। मौजूदा पैक ऑफ़लाइन चलते हैं।")).setPositiveButton("OK",null).show();return;
        }
        activeDialog=dialogBuilder().setTitle(safety("Download UI language pack?","UI भाषा पैक डाउनलोड करें?"))
            .setMessage(LanguageEngine.name(code)+"\n\n"+safety("Only fixed public UI labels will be translated. No chats or phone data. This uses AI provider quota; download once and cache on the phone.","केवल स्थिर सार्वजनिक UI लेबल अनुवाद होंगे। चैट या फ़ोन डेटा नहीं। AI कोटा लगेगा; पैक फ़ोन पर सहेजा जाएगा।")+"\n\n"+uiPack.chunks.size()+" AI requests · "+server)
            .setNegativeButton(safety("Cancel","रद्द"),null)
            .setPositiveButton(safety("Download","डाउनलोड"),(d,w)->{if(!visibleForegroundPage("appearance"))return;packDownloading=true;downloadPart(code,server,0,new JSONObject());}).create();activeDialog.show();
    }
    void downloadPart(String code,String server,int index,JSONObject result){
        if(!packDownloading)return;
        if(!visibleForegroundPage("appearance")){cancelPack();return;}
        if(!GatewaySession.sameOrigin(server,store.str("server",""))||gatewaySession.tokenFor(server).isEmpty()||
            gatewayCheck==GatewayCheck.REAUTHENTICATE||gatewayExpiryPassed()){
            cancelPack();section("appearance");return;
        }
        if(index==uiPack.chunks.size()){
            packDownloading=false;
            if(uiPack.save(code,result)){section("appearance");new AlertDialog.Builder(this).setMessage(tr("Language pack saved for offline use.","भाषा पैक ऑफ़लाइन उपयोग के लिए सहेजा गया।")).setPositiveButton("OK",null).show();}
            return;
        }
        section("appearance");
        label(content,tr("Downloading language pack…","भाषा पैक डाउनलोड हो रहा है…")+" "+(index+1)+"/"+uiPack.chunks.size(),14,muted);
        fullButton(content,tr("Cancel download","डाउनलोड रद्द करें"),false,v->{cancelPack();section("appearance");});
        final long revision=gatewayRevision;
        cloud.ask(server,gatewaySession.tokenFor(server),"localize",uiPack.version+":"+index,code,(answer,ok,httpStatus)->{
            if(!packDownloading||gatewayRevision!=revision||
                !GatewaySession.sameOrigin(server,store.str("server","")))return;
            if(!visibleForegroundPage("appearance")){cancelPack();return;}
            if(httpStatus==401)recordGatewayRejection(server,revision);
            if(!ok||!uiPack.merge(index,answer,result)){
                packDownloading=false;setTitle("Phonei");section("appearance");new AlertDialog.Builder(this).setMessage(tr("Language pack download failed. Existing translations were not changed.","भाषा पैक डाउनलोड विफल। मौजूदा अनुवाद नहीं बदले।")).setPositiveButton("OK",null).show();return;
            }
            downloadPart(code,server,index+1,result);
        });
    }
    void cancelPack(){if(packDownloading){packDownloading=false;cloud.cancel();setTitle("Phonei");}}
    void toggle(String title,String description,String key,boolean fallback){
        LinearLayout item=vertical();Switch sw=new Switch(this);sw.setMinHeight(dp(48));sw.setText(title);sw.setTextColor(fg);sw.setTextSize(16);sw.setChecked(store.bool(key,fallback));item.addView(sw,-1,-2);
        label(item,description,13,muted);item.setPadding(dp(6),dp(12),dp(6),dp(12));content.addView(item);rule(content);
        sw.setOnCheckedChangeListener((v,on)->{
            if(key.equals("historyEnabled")||key.equals("personalize")){
                if(key.equals("historyEnabled"))historyBoundary.beginAfter(messages.length());
                if(!store.setPrivacyEnabled(key,on))privacyChangeFailed();
                if(key.equals("historyEnabled"))historyEra=store.historyEra();
                // Render actual fail-closed local state. Never persist the pre-opt-in visible chat.
                section(page);
            }else store.set(key,on);
        });
    }
    void section(String name){
        cancelGatewayStatus();
        cancelSpeechCapabilityCheck();page=name;
        switch(name){
            case "appearance":
                base(tr("Language & appearance","भाषा और रूप"),false);
                chooseLanguage(tr("App language","ऐप की भाषा"),"language");
                chooseLanguage(tr("AI reply language","AI उत्तर की भाषा"),"replyLanguage");
                String ui=uiLanguage();if(!LanguageEngine.builtIn(ui))row(tr("UI language pack","UI भाषा पैक"),uiPack.installed(ui)?tr("Installed","इंस्टॉल है"):tr("English fallback","अंग्रेज़ी विकल्प"),()->offerPack(ui));
                choose(tr("Theme","थीम"),"theme",new String[]{"System","Light","Dark"},"System");
                break;
            case "voice":
                base(tr("Voice & wake word","आवाज़ और वेक वर्ड"),false);gap(content,4);
                ScreenWidgets.group(this,content,tr("Talk now","अभी बोलें"));
                row(tr("Local speech","लोकल स्पीच"),hasOnDeviceSpeech()?tr("On-device recognizer available","ऑन-डिवाइस पहचान उपलब्ध"):tr("Not available on this device. Typing remains available.","इस डिवाइस पर उपलब्ध नहीं। लिखकर उपयोग करें।"),()->{
                    go("home");if(hasOnDeviceSpeech())requestSpeech(false);
                });
                row(tr("Check offline speech language","ऑफ़लाइन आवाज़ की भाषा जाँचें"),
                    tr("Check the selected local language model without recording or downloading.","बिना रिकॉर्डिंग या डाउनलोड के चुनी हुई भाषा का लोकल मॉडल जाँचें।"),()->checkSpeechCapability());
                chooseLanguage(tr("Voice language","आवाज़ की भाषा"),"voiceLang");
                toggle(tr("Read replies aloud","उत्तर बोलें"),tr("Uses installed non-network TTS voices when available.","उपलब्ध ऑफ़लाइन TTS आवाज़ का उपयोग।"),"tts",false);
                gap(content,14);ScreenWidgets.group(this,content,tr("Personal wake phrase","अपना वेक वर्ड"));
                boolean trained=PersonalWake.load(store).length==3;
                WakeLaunchPolicy.Entry wakeEntry=WakeLaunchPolicy.entry(hasOnDeviceSpeech(),trained);
                if(wakeEntry!=WakeLaunchPolicy.Entry.UNAVAILABLE){
                    boolean trainedWake=wakeEntry==WakeLaunchPolicy.Entry.TRAINED;
                    row("Hey Phonei",trainedWake?tr("Three voice feature samples saved","तीन आवाज़ फीचर सहेजे गए")
                        :tr("One-shot foreground wake phrase test","फ़ोरग्राउंड वेक वर्ड टेस्ट"),()->{
                            go("home");
                            if(trainedWake)startPersonalWake();else requestSpeech(true);
                        });
                }
                row(tr("Train personal wake word","अपना वेक वर्ड सिखाएँ"),trained?tr("Three voice feature samples saved","तीन आवाज़ फीचर सहेजे गए"):tr("Record three samples of Hey Phonei","Hey Phonei के तीन नमूने रिकॉर्ड करें"),()->enrollWake());
                row(tr("Delete wake training","वेक प्रशिक्षण मिटाएँ"),tr("Remove voice feature samples from this device","फ़ोन से आवाज़ फीचर मिटाएँ"),()->{if(backgroundMicBusy())return;store.set("wakeTemplates","[]");section("voice");});
                gap(content,14);ScreenWidgets.group(this,content,tr("Hands-free listening","हैंड्स-फ़्री सुनना"));
                row(tr("Hands-free wake listener","हैंड्स-फ़्री वेक सुनना"),
                    tr("Start or stop local background wake detection and check its status.","लोकल बैकग्राउंड वेक सुनना शुरू या बंद करें और स्थिति जाँचें।"),()->backgroundWakeDialog());
                gap(content,14);ScreenWidgets.group(this,content,tr("Android assistant integration","Android सहायक से जोड़ें"));
                row(tr("Android assistant shortcut","Android सहायक शॉर्टकट"),
                    tr("Choose a default assistant in Android settings, if supported.","अगर उपलब्ध हो तो Android सेटिंग्स में डिफ़ॉल्ट सहायक चुनें।"),()->assistantShortcutDialog());
                row(tr("Assistant voice session after wake","वेक के बाद सहायक आवाज़ सत्र"),
                    PhoneiVoiceService.optedIn(this)?tr("Opted in; Android selection and microphone are still required.","सहमति है; Android चयन और माइक्रोफ़ोन अभी भी आवश्यक हैं।"):tr("Off · optional Android-managed local speech after a wake.","बंद · वेक के बाद वैकल्पिक Android लोकल स्पीच।"),()->wakeSessionDialog());
                break;
            case "ai":
                base(tr("AI & offline","AI और ऑफ़लाइन"),false);
                aiStatus=txt(modeStatus(),17,fg);aiStatus.setTypeface(Typeface.DEFAULT_BOLD);
                aiStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);content.addView(aiStatus);
                gap(content,8);
                // Action-first setup: no network is initiated by opening these native forms.
                if(DevProviderDialog.allowed(this))fullButton(content,tr("Choose AI provider","AI प्रदाता चुनें"),true,v->openDevProviderDialog());
                fullButton(content,tr("Connect Phonei server","Phonei सर्वर जोड़ें"),!DevProviderDialog.allowed(this),v->serverDialog());
                useAiInChat=button(tr("Use AI in chat","चैट में AI इस्तेमाल करें"),true,v->{
                    if(configuredAiSession()&&offlineMode()){store.set("mode","Cloud");navigateDestination("home");}
                });
                content.addView(useAiInChat,new LinearLayout.LayoutParams(-1,-2));
                fullButton(content,tr("Return to chat","चैट पर लौटें"),false,v->navigateDestination("home"));
                aiDetail=txt(connectionDetail(),14,muted);aiDetail.setTextIsSelectable(true);aiDetail.setVisibility(View.GONE);
                fullButton(content,tr("Connection details","कनेक्शन विवरण"),false,v->{
                    if(aiDetail!=null){refreshConnectionStatus();aiDetail.setVisibility(aiDetail.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE);}
                });
                content.addView(aiDetail);gap(content,8);refreshConnectionStatus();
                row(tr("Use a one-time invitation","एक बार का आमंत्रण उपयोग करें"),tr("Activate an operator-issued installation token.","ऑपरेटर के दिए इंस्टॉलेशन टोकन का सक्रियण करें।"),()->activateGatewayInvitation());
                row(tr("Check session status","सेशन की स्थिति देखें"),tr("Check expiry and remaining AI calls with your configured server.","अपने सर्वर से सेशन की अवधि और बची AI कॉल देखें।"),()->checkGatewayStatus());
                row(tr("Check streaming configuration","स्ट्रीमिंग स्थिति जाँचें"),tr("Read gateway capabilities. No AI generation or provider call.","गेटवे की सुविधा पढ़ें। AI जनरेशन या प्रदाता कॉल नहीं।"),()->checkGatewayCapabilities());
                choose(tr("Intelligence mode","बुद्धिमत्ता मोड"),"mode",new String[]{"Cloud","Offline"},"Cloud");
                if(DevProviderDialog.allowed(this))
                    toggle(tr("Test live gateway replies","लाइव गेटवे उत्तर जाँचें"),
                        tr("Requires a streaming gateway. No automatic fallback.","स्ट्रीमिंग गेटवे चाहिए। स्वतः फ़ॉलबैक नहीं।"),"gatewayStreamQa",false);
                row(tr("Offline skills","ऑफ़लाइन कौशल"),OfflineSkillRouter.VERSION+" · "+tr("Built-in arithmetic, unit conversions and reviewed suggestions","बिल्ट-इन गणना, इकाई बदलना और समीक्षा वाले सुझाव"),()->{
                    activeDialog=dialogBuilder().setTitle(tr("Offline skills","ऑफ़लाइन कौशल"))
                        .setMessage(OfflineSkillRouter.VERSION+"\n\n"+tr("Local commands and learned routines use existing review. Try calculate 2+3*4 or convert 5 km to m. A small built-in weighted table can suggest supported device screens. It is not a chat model and never drives an action automatically.",
                            "लोकल कमांड और सीखी रूटीन मौजूदा समीक्षा इस्तेमाल करती हैं। calculate 2+3*4 या convert 5 km to m आज़माएँ। छोटी बिल्ट-इन तालिका संभावित डिवाइस स्क्रीन सुझा सकती है। यह चैट मॉडल नहीं है और अपने आप कार्रवाई नहीं चलाती।"))
                        .setPositiveButton(tr("Close","बंद करें"),null).create();activeDialog.show();
                });
                label(content,tr("Local commands work without an AI connection. A configured session is not a connection test; every AI request requires review.","लोकल कमांड बिना AI कनेक्शन काम करते हैं। सेट किया सेशन कनेक्शन परीक्षण नहीं है; हर AI अनुरोध की समीक्षा होगी।"),14,muted);
                break;
            case "memory":
                base(tr("Memory & learning","मेमोरी और सीखना"),false);
                toggle(tr("Keep chat history on this device","चैट इतिहास इस डिवाइस पर रखें"),tr("Off deletes saved chats. No automatic backup or upload.","बंद करने पर सहेजी गई चैट मिटेंगी। बैकअप या अपलोड नहीं।"),"historyEnabled",false);
                toggle(tr("Adaptive preferences","अपने आप पसंद सीखें"),tr("Learn language and frequent safe actions locally. No raw text or usage upload. Turning off clears learned preferences.","भाषा और अक्सर उपयोग की सुरक्षित कार्रवाई फ़ोन पर सीखें। टेक्स्ट या उपयोग अपलोड नहीं। बंद करने पर सीखी पसंद मिटेगी।"),"personalize",true);
                String learned=store.preferredLanguage();String shortcut=store.preferredShortcut();
                // Keep the existing personalized prepared action, without a fourth welcome entry.
                if(shortcut!=null)row(tr("Frequent action","अक्सर उपयोग"),shortcut,()->prepareDraft(shortcut));
                row(tr("Reset learned preferences","सीखी पसंद रीसेट करें"),(learned.isEmpty()?tr("Learning locally","फ़ोन पर सीख रहा है"):LanguageEngine.name(learned))+(shortcut==null?"":" · "+shortcut),()->{if(!store.clearProfile())privacyChangeFailed();section("memory");});
                row(tr("Manage learned routes","सीखी रूटीन प्रबंधित करें"),tr("Teach and edit offline routines","ऑफ़लाइन रूटीन सिखाएँ और बदलें"),()->go("actions"));
                break;
            case "actions":
                base(tr("Routines & approvals","रूटीन और अनुमतियाँ"),false);
                label(content,tr("Saved routines ask for approval and a result check at each step. You can save approval for selected commands you request directly.","सहेजी रूटीन हर चरण की अनुमति और नतीजे की पुष्टि माँगती है। सीधे दिए गए चुनिंदा कमांड की अनुमति आप सहेज सकते हैं।"),14,muted);gap(content,12);
                row(tr("Action approvals","कार्रवाई की अनुमतियाँ"),tr("Review saved approvals","सहेजी अनुमतियाँ देखें"),()->go("approvals"));
                row(tr("Teach a command","कमांड सिखाएँ"),tr("Create an offline alias for a supported action","समर्थित कार्रवाई का ऑफ़लाइन नाम बनाएँ"),()->teachDialog());
                for(Map.Entry<String,String> e:store.routes().entrySet()){
                    String key=e.getKey();
                    row(key,e.getValue(),()->manageRouteDialog(key));
                }
                break;
            case "browser":
                base(tr("Web & research","वेब और खोज"),false);
                label(content,tr("Phone-side search, map and weather handoffs. Static public HTTPS pages can be previewed on your device. No hidden login or automatic cloud upload.","फ़ोन पर खोज, मैप और मौसम ऐप खुलते हैं। सार्वजनिक HTTPS पेज फ़ोन पर देख सकते हैं। छिपा लॉगिन या अपने आप क्लाउड अपलोड नहीं होता।"),14,muted);gap(content,12);
                row(tr("Research anything","कुछ भी खोजें"),tr("Open research workspace","खोज कार्यक्षेत्र खोलें"),()->go("research"));
                break;
            case "approvals":
                showActionApprovals();
                break;
            case "privacy":
                base(tr("Permissions & privacy","अनुमतियाँ और गोपनीयता"),false);
                row(tr("Action approvals","कार्रवाई की अनुमतियाँ"),tr("View or revoke saved approvals","सहेजी अनुमतियाँ देखें या हटाएँ"),()->go("approvals"));
                row(tr("Android app permissions","Android ऐप अनुमतियाँ"),tr("Manage microphone access in Android","Android में माइक्रोफ़ोन की अनुमति बदलें"),()->{
                    DeviceHandoff.Outcome outcome = launchDeviceIntent(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:"+getPackageName())));
                    if (outcome != DeviceHandoff.Outcome.OPENED) {
                        Toast.makeText(this,tr("Android app settings could not be opened.","Android ऐप सेटिंग्स नहीं खुल सकीं।"),Toast.LENGTH_SHORT).show();
                    }
                });
                row(tr("Clear saved chats","सहेजी गई चैट मिटाएँ"),tr("Also clears current conversation","वर्तमान चैट भी मिटेगी"),()->dialogBuilder().setTitle(tr("Clear saved chats?","सहेजी गई चैट मिटाएँ?")).setNegativeButton(tr("Cancel","रद्द"),null).setPositiveButton(tr("Clear","मिटाएँ"),(d,w)->{boolean cleared=store.clearHistory();historyEra=store.historyEra();messages=new JSONArray();historyBoundary.reset();if(!cleared)privacyChangeFailed();}).show());
                label(content,tr("No accessibility access, contact database access, automatic telemetry or notification reading in this build. AI text is sent only after confirmation.","इस बिल्ड में एक्सेसिबिलिटी, संपर्क डेटाबेस, टेलीमेट्री या नोटिफिकेशन पढ़ना नहीं है। AI टेक्स्ट पुष्टि के बाद ही भेजा जाता है।"),14,muted);
                break;
            default:
                base(tr("Device diagnostics","डिवाइस की जाँच"),false);
                row(tr("Control my phone","मेरा फ़ोन नियंत्रित करें"),tr("Open device workspace","डिवाइस कार्यक्षेत्र खोलें"),()->go("device"));
                ActivityManager manager=(ActivityManager)getSystemService(ACTIVITY_SERVICE);ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();manager.getMemoryInfo(info);
                label(content,Build.MANUFACTURER+" "+Build.MODEL,20,fg);gap(content,12);
                label(content,"Android "+Build.VERSION.RELEASE+" · API "+Build.VERSION.SDK_INT,15,muted);gap(content,8);
                label(content,"RAM "+(info.totalMem/(1024*1024))+" MiB · "+(manager.isLowRamDevice()?"Low memory":"Standard profile"),15,muted);gap(content,8);
                label(content,"ABI "+String.join(", ",Build.SUPPORTED_ABIS),15,muted);gap(content,16);
                label(content,tr("This session","इस सत्र में")+": "+sessionCommands+tr(" local commands, "," लोकल कमांड, ")+sessionUnknown+tr(" other requests"," अन्य अनुरोध"),15,fg);gap(content,12);
                label(content,"Phonei 0.3-dev · "+getPackageName(),13,muted);
        }
        gap(content,12);fullButton(content,tr("All settings","सभी सेटिंग्स"),false,v->go("settings"));
    }
    private boolean backgroundMicBusy(){
        if(PhoneiVoiceSession.busy()){Toast.makeText(this,tr("Stop the Android assistant voice session before using this microphone.","यह माइक्रोफ़ोन उपयोग से पहले Android सहायक आवाज़ सत्र बंद करें।"),Toast.LENGTH_LONG).show();return true;}
        if(!BackgroundWakeService.active())return false;
        Toast.makeText(this,tr("Stop the hands-free listener in Voice settings or its notification before using the microphone here.","यहाँ माइक्रोफ़ोन उपयोग से पहले Voice सेटिंग्स या सूचना में हैंड्स-फ़्री सुनना बंद करें।"),Toast.LENGTH_LONG).show();
        return true;
    }
    private String backgroundWakeReason(BackgroundWakePolicy.Reason reason){
        switch(reason){
            case MIC_PERMISSION:return tr("Microphone permission unavailable.","माइक्रोफ़ोन अनुमति उपलब्ध नहीं।");
            case MIC_BUSY:return tr("Wait for the current microphone session to finish, then try again.","मौजूदा माइक्रोफ़ोन सत्र पूरा होने दें, फिर कोशिश करें।");
            case NOTIFICATIONS:return tr("Enable Phonei wake notification channels in Android settings.","Android सेटिंग्स में Phonei वेक सूचना चैनल चालू करें।");
            case TRAINING:return tr("Train three consistent wake samples first.","पहले वेक वर्ड के तीन मिलते-जुलते नमूने सिखाएँ।");
            case INPUT_SILENCED:return tr("Microphone input is silent or silenced. Start again when ready.","माइक्रोफ़ोन इनपुट मौन है या बंद है। तैयार होने पर फिर शुरू करें।");
            case INPUT_FAILED:return tr("Microphone input unavailable. Start again when ready.","माइक्रोफ़ोन इनपुट उपलब्ध नहीं। तैयार होने पर फिर शुरू करें।");
            case EXPIRED:return tr("Listening duration ended.","सुनने का समय पूरा हुआ।");
            case WAKE_HANDOFF:return tr("Wake phrase detected. Listener stopped for the Android voice session.","वेक वर्ड मिला। Android आवाज़ सत्र के लिए सुनना बंद हुआ।");
            case LOCKED:case NOT_VISIBLE:return tr("Open and unlock Phonei before starting.","शुरू करने से पहले फ़ोन अनलॉक करें और Phonei खोलें।");
            case SYSTEM_REJECTED:return tr("Android did not start the listener. Try again from Voice settings.","Android ने सुनना शुरू नहीं किया। Voice सेटिंग्स से फिर कोशिश करें।");
            case USER_STOPPED:return tr("Listener stopped.","सुनना बंद हुआ।");
            default:return tr("Listener is off.","सुनना बंद है।");
        }
    }
    private void backgroundWakeDialog(){
        BackgroundWakeService.Snapshot current=BackgroundWakeService.status();
        String title=tr("Hands-free wake listener","हैंड्स-फ़्री वेक सुनना");
        if(BackgroundWakeService.active()){
            String state=current.state==BackgroundWakePolicy.State.LISTENING
                ?(current.lastMatch>=0?tr("Listening locally · a wake phrase was detected.","लोकल सुनना चालू · वेक वर्ड मिला।"):tr("Listening locally.","लोकल सुनना चालू।"))
                :current.state==BackgroundWakePolicy.State.STARTING?tr("Starting microphone listener…","माइक्रोफ़ोन सुनना शुरू हो रहा है…"):tr("Stopping microphone listener…","माइक्रोफ़ोन सुनना बंद हो रहा है…");
            activeDialog=dialogBuilder().setTitle(title).setMessage(state+
                "\n\n"+tr("Android notification and microphone indicator reflect the active listener. Stop here or in the notification.","Android सूचना और माइक्रोफ़ोन संकेत सक्रिय सुनना दिखाते हैं। यहाँ या सूचना में बंद करें।"))
                .setNegativeButton(tr("Close","बंद करें"),null).setPositiveButton(tr("Stop listening","सुनना बंद करें"),(d,w)->BackgroundWakeService.stop(this)).create();
            activeDialog.show();return;
        }
        String detail=backgroundWakeReason(current.reason)+"\n\n"+tr("Phonei can listen for the trained phrase while another app is open or the screen is off, if Android permits. It processes microphone audio locally and discards it, may use battery or miss/mistake a phrase, and is not speaker authentication. A wake notification does not run a command or unlock the phone. Use the visible Android notification to stop at any time. No automatic restart.",
            "Android अनुमति दे तो Phonei दूसरे ऐप या स्क्रीन बंद होने पर सीखा वेक वर्ड सुन सकता है। आवाज़ लोकल प्रोसेस होकर मिटती है, बैटरी लग सकती है या वेक वर्ड छूट सकता है या गलत मिल सकता है। यह पहचान सत्यापन नहीं है। वेक सूचना कमांड नहीं चलाती या फ़ोन अनलॉक नहीं करती। Android सूचना से कभी भी बंद करें। अपने आप फिर शुरू नहीं होगा।");
        AlertDialog.Builder builder=dialogBuilder().setTitle(title).setMessage(detail).setNegativeButton(tr("Close","बंद करें"),null);
        if(BackgroundWakePolicy.trained(PersonalWake.load(store)))builder.setPositiveButton(safety("Choose listening duration","सुनने का समय चुनें"),(d,w)->chooseBackgroundDuration());
        else builder.setPositiveButton(tr("Train personal wake word","अपना वेक वर्ड सिखाएँ"),(d,w)->enrollWake());
        activeDialog=builder.create();activeDialog.show();
    }
    private void chooseBackgroundDuration(){
        if(!foreground||!page.equals("voice")){BackgroundWakeService.noteRejected(BackgroundWakePolicy.Reason.NOT_VISIBLE);return;}
        activeDialog=dialogBuilder().setTitle(safety("Start hands-free wake listening?","हैंड्स-फ़्री वेक सुनना शुरू करें?"))
            .setItems(new String[]{tr("15 minutes","15 मिनट"),tr("1 hour","1 घंटा"),tr("Until I stop it · uses battery","जब तक मैं बंद न करूँ · बैटरी लगेगी")},
                (d,w)->beginBackgroundWake(new long[]{BackgroundWakePolicy.FIFTEEN_MIN,BackgroundWakePolicy.ONE_HOUR,BackgroundWakePolicy.UNTIL_STOPPED}[w]))
            .setNegativeButton(tr("Cancel","रद्द"),null).create();activeDialog.show();
    }
    private void beginBackgroundWake(long duration){
        if(!foreground||!page.equals("voice")){BackgroundWakeService.noteRejected(BackgroundWakePolicy.Reason.NOT_VISIBLE);return;}
        if(backgroundMicBusy())return;
        // Each runtime grant returns to idle. Only a new, explicit duration selection arms.
        if(!wakeMicrophoneGranted()){requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},38);return;}
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},39);return;
        }
        // Never overlap Activity recognition/enrollment with the service's recorder.
        if(speech!=null||speechSession.handoffPending()||capturingWake||personalWake.busy()){
            BackgroundWakeService.noteRejected(BackgroundWakePolicy.Reason.MIC_BUSY);
            Toast.makeText(this,tr("Wait for the current microphone session to finish, then try again.","मौजूदा माइक्रोफ़ोन सत्र पूरा होने दें, फिर कोशिश करें।"),Toast.LENGTH_LONG).show();return;
        }
        BackgroundWakePolicy.Reason result=BackgroundWakeService.start(this,foreground&&page.equals("voice"),duration);
        Toast.makeText(this,result==BackgroundWakePolicy.Reason.NONE
            ?tr("Starting listener. Check the Android notification or reopen this setting.","सुनना शुरू हो रहा है। Android सूचना या यह सेटिंग फिर देखें।")
            :backgroundWakeReason(result),Toast.LENGTH_LONG).show();
    }
    private void wakeSessionDialog(){
        boolean selected=PhoneiVoiceService.selected(this),opted=PhoneiVoiceService.optedIn(this);
        String state=selected?tr("Phonei voice service selected in Android.","Android में Phonei आवाज़ सेवा चुनी गई है।")
            :tr("Android voice service is unavailable or not selected.","Android आवाज़ सेवा उपलब्ध नहीं या चुनी नहीं गई है।");
        String details=state+"\n\n"+tr("On supported Android versions, an explicitly armed wake listener can stop its microphone and ask Android to show a voice session after the trained phrase. If unlocked and the local recognizer is available, it listens briefly, then shows text for review. No command is sent or run. When locked or unavailable, only a wake notification is posted. The listener does not restart automatically.",
            "समर्थित Android पर खुद शुरू किया गया वेक सुनना माइक्रोफ़ोन बंद करके सीखे वेक वर्ड के बाद Android आवाज़ सत्र दिखाने को कह सकता है। अनलॉक और लोकल स्पीच उपलब्ध होने पर थोड़ी देर सुनकर जाँच के लिए टेक्स्ट दिखाता है। कमांड नहीं भेजा या चलाया जाता। लॉक या अनुपलब्ध होने पर केवल वेक सूचना आती है। सुनना अपने आप फिर शुरू नहीं होता।");
        AlertDialog.Builder b=dialogBuilder().setTitle(tr("Assistant voice session after wake","वेक के बाद सहायक आवाज़ सत्र")).setMessage(details).setNegativeButton(tr("Close","बंद करें"),null);
        if(opted)b.setPositiveButton(tr("Turn off","बंद करें"),(d,w)->{store.set(PhoneiVoiceService.OPT_IN,false);PhoneiVoiceService.cancelPendingWake();section("voice");});
        else if(selected)b.setPositiveButton(safety("Enable after wake","वेक के बाद चालू करें"),(d,w)->{store.set(PhoneiVoiceService.OPT_IN,true);section("voice");});
        else b.setPositiveButton(tr("Android assistant shortcut","Android सहायक शॉर्टकट"),(d,w)->assistantShortcutDialog());
        activeDialog=b.create();activeDialog.show();
    }
    private void assistantShortcutDialog(){
        AssistantEntryPolicy.Status status=AssistantEntry.status(this);
        String state;
        switch(status){
            case SELECTED:state=tr("Phonei is selected in Android.","Android में Phonei चुना गया है।");break;
            case NOT_SELECTED:state=tr("Phonei is not selected in Android.","Android में Phonei नहीं चुना गया है।");break;
            case UNAVAILABLE:state=tr("Android does not offer the assistant role here.","इस डिवाइस पर Android सहायक भूमिका उपलब्ध नहीं है।");break;
            default:state=tr("Android selection is not verifiable on this device.","इस डिवाइस पर Android का चयन जाँचा नहीं जा सकता।");
        }
        String details=state+"\n\n"+tr("If Android offers a digital assistant setting, choose or change Phonei there. Android controls the shortcut and may describe role privileges. The Activity fallback opens the composer. A selected supported voice service opens an Android-managed session; tap Speak yourself unless you separately opt in to wake handoff. Phonei does not use prior-app context, call logs, SMS or overlay access. This shortcut does not arm the separate hands-free listener.",
            "अगर Android डिजिटल सहायक सेटिंग देता है, तो वहीं Phonei चुनें या बदलें। शॉर्टकट Android नियंत्रित करता है और भूमिका की अनुमतियाँ दिखा सकता है। Activity विकल्प लिखने की स्क्रीन खोलता है। समर्थित चुनी हुई आवाज़ सेवा Android सत्र खोलती है; अलग वेक सहमति के बिना खुद Speak टैप करें। Phonei पिछले ऐप का संदर्भ, कॉल लॉग, SMS या ओवरले एक्सेस उपयोग नहीं करता। यह शॉर्टकट अलग हैंड्स-फ़्री वेक सुनना शुरू नहीं करता।");
        AlertDialog.Builder builder=dialogBuilder().setTitle(tr("Android assistant shortcut","Android सहायक शॉर्टकट")).setMessage(details)
            .setNegativeButton(tr("Close","बंद करें"),null);
        if(AssistantEntryPolicy.offerSettings(status))builder.setPositiveButton(tr("Open Android settings","Android सेटिंग्स खोलें"),(d,w)->{
            if(!AssistantEntry.openSettings(this)){
                activeDialog=dialogBuilder().setTitle(tr("Android settings unavailable","Android सेटिंग्स उपलब्ध नहीं"))
                    .setMessage(tr("This device did not open assistant settings. You can use Phonei normally from its app icon.","इस डिवाइस ने सहायक सेटिंग्स नहीं खोलीं। Phonei को उसके ऐप आइकन से सामान्य तरीके से उपयोग करें।"))
                    .setPositiveButton(tr("Close","बंद करें"),null).create();activeDialog.show();
            }
        });
        activeDialog=builder.create();activeDialog.show();
    }
    private void showActionApprovals() {
        base(tr("Action approvals","कार्रवाई की अनुमतियाँ"),false);
        label(content,tr("Saved approvals apply to direct requests for the listed Android screens. Android app permissions are managed in system settings.",
            "सहेजी अनुमतियाँ सूची में दी गई Android स्क्रीन के सीधे अनुरोध पर लागू होती हैं। Android ऐप अनुमतियाँ सिस्टम सेटिंग्स में बदलें।"),14,muted);
        gap(content,12);
        boolean any = false;
        for (Command.Kind kind : ActionApproval.SCOPES) {
            if (!store.hasActionApproval(kind)) continue;
            any = true;
            String scope = DeviceActionFactory.create(new Command(kind, 0), getPackageName(), this::safety).title;
            row(scope,tr("Always allow · tap to revoke","हमेशा अनुमति · हटाने के लिए टैप करें"),()->{
                activeDialog = dialogBuilder().setTitle(scope)
                    .setMessage(tr("Ask for approval again each time?","अब हर बार अनुमति पूछें?"))
                    .setNegativeButton(tr("Cancel","रद्द"),null)
                    .setPositiveButton(safety("Revoke","अनुमति हटाएँ"),(d,w)->{
                        store.revokeAction(kind);
                        section("approvals");
                    }).create();
                activeDialog.show();
            });
        }
        if (!any) {
            label(content,tr("No saved action approvals.","कोई कार्रवाई अनुमति सहेजी नहीं है।"),15,muted);
            return;
        }
        fullButton(content,tr("Revoke all action approvals","सभी कार्रवाई अनुमतियाँ हटाएँ"),false,v->{
            activeDialog = dialogBuilder().setTitle(safety("Revoke all action approvals?","सभी कार्रवाई अनुमतियाँ हटाएँ?"))
                .setNegativeButton(tr("Cancel","रद्द"),null)
                .setPositiveButton(safety("Revoke all","सभी अनुमतियाँ हटाएँ"),(d,w)->{
                    store.clearActionApprovals();
                    section("approvals");
                }).create();
            activeDialog.show();
        });
    }

    void cancelGatewayStatus(){
        gatewayStatusClient.cancel();
        AlertDialog dialog=gatewayStatusDialog;
        gatewayStatusDialog=null;
        if(dialog!=null)dialog.dismiss();
    }
    void checkGatewayCapabilities(){
        cancelGatewayStatus();
        if(!manualGatewayDialogAllowed())return;
        String origin=GatewaySession.originOf(store.str("server",""));
        if(origin==null||gatewaySession.tokenFor(origin).isEmpty()||offlineMode()){
            dialogBuilder().setTitle(tr("Check streaming configuration","स्ट्रीमिंग स्थिति जाँचें"))
                .setMessage(tr("Configure an installation token in cloud mode first. Nothing was sent.","पहले क्लाउड मोड में इंस्टॉलेशन टोकन सेट करें। कुछ नहीं भेजा गया।"))
                .setPositiveButton(tr("Close","बंद करें"),null).show();return;
        }
        final long revision=gatewayRevision;
        final AlertDialog dialog=dialogBuilder().setTitle(tr("Check streaming configuration","स्ट्रीमिंग स्थिति जाँचें"))
            .setMessage(tr("Checking your configured server…","आपके सर्वर की स्थिति जाँच रहे हैं…"))
            .setPositiveButton(tr("Close","बंद करें"),null).create();
        gatewayStatusDialog=dialog;
        dialog.setOnDismissListener(d->{if(gatewayStatusDialog==dialog){gatewayStatusDialog=null;gatewayStatusClient.cancel();}});
        dialog.show();
        gatewayStatusClient.checkCapabilities(origin,gatewaySession,(value,error)->{
            if(gatewayStatusDialog!=dialog||!manualGatewayDialogAllowed()||gatewayRevision!=revision
                ||offlineMode()||!GatewaySession.sameOrigin(origin,store.str("server","")))return;
            gatewayCapabilities.recordFetch(origin,revision,SystemClock.elapsedRealtime(),value,error);
            if(error==GatewayOnboarding.Code.REAUTHENTICATE||error==GatewayOnboarding.Code.INSTALLATION_REQUIRED)
                recordGatewayRejection(origin,revision);
            dialog.setMessage(gatewayCapabilityLabel()+"\n\n"+tr("Configuration only. No provider generation tested.","सिर्फ कॉन्फ़िगरेशन। प्रदाता जनरेशन नहीं जाँचा गया।"));
            refreshConnectionStatus();
        });
    }
    void checkGatewayStatus(){
        cancelGatewayStatus();
        if(!manualGatewayDialogAllowed())return;
        String origin=GatewaySession.originOf(store.str("server",""));
        if(store.str("mode","Cloud").equals("Offline")){
            dialogBuilder().setTitle(tr("Session status","सेशन की स्थिति")).setMessage(tr("Cloud is disabled in Offline mode.","ऑफ़लाइन मोड में क्लाउड बंद है।")).setPositiveButton("OK",null).show();
            return;
        }
        if(origin==null||gatewaySession.tokenFor(origin).isEmpty()){
            dialogBuilder().setTitle(tr("Session status","सेशन की स्थिति")).setMessage(tr("Configure a server and a temporary installation token first.","पहले सर्वर और अस्थायी इंस्टॉलेशन टोकन सेट करें।")).setPositiveButton("OK",null).show();
            return;
        }
        final long revision=gatewayRevision;
        final AlertDialog dialog=dialogBuilder().setTitle(tr("Session status","सेशन की स्थिति"))
            .setMessage(tr("Checking your configured server…","आपके सर्वर की स्थिति जाँच रहे हैं…"))
            .setPositiveButton(tr("Close","बंद करें"),null).create();
        gatewayStatusDialog=dialog;
        dialog.setOnDismissListener(d->{if(gatewayStatusDialog==dialog){gatewayStatusDialog=null;gatewayStatusClient.cancel();}});
        dialog.show();
        gatewayStatusClient.check(origin,gatewaySession,(status,error)->{
            if(gatewayStatusDialog!=dialog||!manualGatewayDialogAllowed()||gatewayRevision!=revision
                ||!GatewaySession.sameOrigin(origin,store.str("server",""))
                ||store.str("mode","Cloud").equals("Offline"))return;
            String message;
            if(status!=null){
                gatewayCheck=GatewayCheck.ACTIVE_SNAPSHOT;gatewayExpiry=status.expiresAt;
                message=tr("Active · status snapshot","सक्रिय · स्थिति का स्नैपशॉट")
                    +"\n\n"+tr("Expires (UTC): ","समाप्ति (UTC): ")+status.expiresAt
                    +"\n"+tr("Remaining AI calls: ","बची AI कॉल: ")+status.remainingCalls
                    +"\n"+tr("Quota resets (UTC): ","कोटा रीसेट (UTC): ")+status.quotaResetsAt
                    +"\n\n"+tr("The server checks actual quota when you use AI.","AI उपयोग पर सर्वर वास्तविक कोटा जाँचता है।");
            }else if(error==GatewayOnboarding.Code.REAUTHENTICATE||error==GatewayOnboarding.Code.INSTALLATION_REQUIRED){
                recordGatewayRejection(origin,revision);
                message=tr("A valid installation token is required. Ask your server operator. Shared staging tokens do not support status checks.","वैध इंस्टॉलेशन टोकन चाहिए। सर्वर ऑपरेटर से पूछें। साझा स्टेजिंग टोकन से स्थिति नहीं जाँची जा सकती।");
            }else{
                gatewayCheck=GatewayCheck.UNAVAILABLE;
                message=tr("Session status unavailable. Check your connection and try again manually.","सेशन की स्थिति नहीं मिली। कनेक्शन जाँचें और फिर से स्वयं कोशिश करें।");
            }
            dialog.setMessage(message);refreshConnectionStatus();
        });
    }
    void activateGatewayInvitation(){
        cancelGatewayStatus();
        if(!manualGatewayDialogAllowed())return;
        final String origin=GatewaySession.originOf(store.str("server",""));
        if(store.str("mode","Cloud").equals("Offline")||origin==null){
            dialogBuilder().setTitle(tr("One-time invitation","एक बार का आमंत्रण"))
                .setMessage(tr("Use a configured HTTPS server in cloud mode. Offline commands and typing still work.","क्लाउड मोड में HTTPS सर्वर सेट करें। ऑफ़लाइन कमांड और टाइपिंग अब भी काम करते हैं।"))
                .setPositiveButton("OK",null).show();
            return;
        }
        LinearLayout box=vertical();box.setPadding(dp(20),dp(6),dp(20),dp(12));
        label(box,tr("Activate only with an invitation from your server operator.","केवल अपने सर्वर ऑपरेटर के आमंत्रण से सक्रिय करें।"),14,fg);
        TextView target=txt(origin,14,fg);target.setTextDirection(View.TEXT_DIRECTION_LTR);box.addView(target);
        TextView notice=txt(tr("Only the invitation goes to this HTTPS server. No chat, provider API key or existing token is sent. Activation does not invoke AI; future cloud AI calls use the operator’s quota and may have costs. A successful response replaces your temporary token in memory only. If the result is lost, ask the operator for a fresh invitation.","इस HTTPS सर्वर को केवल आमंत्रण भेजा जाएगा। चैट, प्रदाता API key या वर्तमान टोकन नहीं। सक्रियण में AI नहीं चलता; आगे क्लाउड AI कॉल ऑपरेटर का कोटा उपयोग करेंगी और लागत हो सकती है। सफल होने पर अस्थायी टोकन केवल मेमोरी में बदलेगा। नतीजा न मिले तो ऑपरेटर से नया आमंत्रण लें।"),13,muted);
        box.addView(notice,new LinearLayout.LayoutParams(-1,-2));
        EditText invite=new EditText(this);invite.setHint(tr("One-time invitation","एक बार का आमंत्रण"));
        invite.setSingleLine(true);invite.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        invite.setSaveEnabled(false);invite.setSaveFromParentEnabled(false);invite.setFreezesText(false);
        invite.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        invite.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        invite.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(128)});
        box.addView(invite);
        ScrollView inviteScroll=new ScrollView(this);inviteScroll.addView(box);
        final AlertDialog dialog=dialogBuilder().setTitle(tr("Review invitation activation","आमंत्रण सक्रियण की समीक्षा"))
            .setView(inviteScroll).setNegativeButton(tr("Cancel","रद्द"),null)
            .setPositiveButton(tr("Activate once","एक बार सक्रिय करें"),null).create();
        final boolean[] submitted={false};
        gatewayStatusDialog=dialog;
        dialog.setOnDismissListener(d->{
            invite.getText().clear();
            if(gatewayStatusDialog==dialog){gatewayStatusDialog=null;gatewayStatusClient.cancel();}
        });
        if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{
            if(submitted[0])return;
            if(gatewayStatusDialog!=dialog||!manualGatewayDialogAllowed()||!GatewaySession.sameOrigin(origin,store.str("server",""))
                ||store.str("mode","Cloud").equals("Offline")){dialog.dismiss();return;}
            GatewayOnboarding.ActivationAttempt reviewed;
            try {
                reviewed=GatewayOnboarding.prepareActivation(origin,invite.getText().toString().trim(),true);
            }catch(GatewayOnboarding.Failure e){
                invite.setError(tr("Enter the operator’s valid one-time invitation.","ऑपरेटर का वैध एक बार का आमंत्रण डालें।"));return;
            }
            submitted[0]=true;dialog.getButton(-1).setEnabled(false);
            dialog.getButton(-2).setText(tr("Close","बंद करें"));
            InputMethodManager keyboard=(InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
            if(keyboard!=null)keyboard.hideSoftInputFromWindow(invite.getWindowToken(),0);
            invite.getText().clear();box.removeView(invite);
            notice.setText(tr("Activating once… If you close this dialog or the response is lost, the invitation may have been used. Do not resend it; ask for a fresh invitation.","एक बार सक्रिय कर रहे हैं… डायलॉग बंद होने या नतीजा खोने पर आमंत्रण उपयोग हो चुका हो सकता है। दोबारा न भेजें; नया आमंत्रण लें।"));
            gatewayStatusClient.activate(origin,gatewaySession,reviewed,(credential,error)->{
                String current=store.str("server","");
                if(gatewayStatusDialog!=dialog||!manualGatewayDialogAllowed()
                    ||!GatewaySession.sameOrigin(origin,current)||store.str("mode","Cloud").equals("Offline"))return;
                if(credential!=null){
                    try {
                        String installed=credential.takeFor(current);
                        cancelCloud();cancelPack();cloud.cancel();
                        gatewaySession.set(current,installed);resetGatewayObservation(credential.expiresAt);redactDevCredentialDraft();refreshConnectionStatus();
                        notice.setText(tr("Installation token activated in memory. It expires (UTC): ","इंस्टॉलेशन टोकन मेमोरी में सक्रिय है। समाप्ति (UTC): ")+credential.expiresAt
                            +"\n\n"+tr("You can check session status manually. Your token is not saved.","सेशन की स्थिति स्वयं जाँच सकते हैं। टोकन सहेजा नहीं गया है।"));
                        return;
                    }catch(GatewayOnboarding.Failure e){/* Discard stale or already claimed credentials. */}
                }
                notice.setText(tr("Activation was not completed here. Your previous token was not changed. Ask your server operator for a fresh invitation before trying again. Offline commands and typing still work.","यहाँ सक्रियण पूरा नहीं हुआ। पुराना टोकन नहीं बदला। फिर कोशिश करने से पहले सर्वर ऑपरेटर से नया आमंत्रण लें। ऑफ़लाइन कमांड और टाइपिंग अब भी काम करते हैं।"));
            });
        }));dialog.show();
    }
    void serverDialog(){
        cancelGatewayStatus();
        if(!manualGatewayDialogAllowed())return;
        final long originalGatewayRevision=gatewayRevision;
        LinearLayout box=vertical();box.setPadding(dp(20),dp(6),dp(20),dp(12));
        box.setSaveEnabled(false);box.setSaveFromParentEnabled(false);
        box.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        String savedOrigin=store.str("server","");
        EditText endpoint=new EditText(this);endpoint.setSingleLine(true);endpoint.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);endpoint.setHint("https://ai.example.com");endpoint.setText(savedOrigin);box.addView(endpoint);
        EditText token=new EditText(this);token.setSingleLine(true);token.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);token.setHint("Development access token");
        token.setSaveEnabled(false);token.setSaveFromParentEnabled(false);token.setFreezesText(false);
        token.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        token.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            |android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI|android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        box.addView(token);
        CheckBox keepToken=new CheckBox(this);
        keepToken.setText(tr("Keep current temporary token","वर्तमान अस्थायी टोकन रखें"));
        keepToken.setSaveEnabled(false);keepToken.setSaveFromParentEnabled(false);
        boolean hasToken=!gatewaySession.tokenFor(savedOrigin).isEmpty();
        keepToken.setChecked(hasToken);keepToken.setVisibility(hasToken?View.VISIBLE:View.GONE);
        box.addView(keepToken);
        token.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){if(s.length()>0)keepToken.setChecked(false);}
            public void afterTextChanged(android.text.Editable s){}
        });
        final String[] editingOrigin={GatewaySession.originOf(savedOrigin)};
        endpoint.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(android.text.Editable text){
                String next=GatewaySession.originOf(text.toString().trim());
                if(!Objects.equals(editingOrigin[0],next)){token.setText("");keepToken.setChecked(false);keepToken.setVisibility(View.GONE);editingOrigin[0]=next;}
            }
        });
        label(box,tr("Use your own Phonei HTTPS server. Leave the token blank if you will use an operator invitation. A different origin clears the old token. Temporary tokens are never stored. Do not enter a provider API key.","अपना Phonei HTTPS सर्वर उपयोग करें। ऑपरेटर का आमंत्रण उपयोग करना हो तो टोकन खाली छोड़ें। अलग origin पुराना टोकन मिटाता है। अस्थायी टोकन सहेजा नहीं जाएगा। प्रदाता की API key न डालें।"),13,muted);
        ScrollView credentialScroll=new ScrollView(this);credentialScroll.addView(box);
        credentialScroll.setSaveEnabled(false);credentialScroll.setSaveFromParentEnabled(false);
        credentialScroll.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        AlertDialog dialog=dialogBuilder().setTitle(tr("Development server","डेवलपमेंट सर्वर")).setView(credentialScroll)
            .setNegativeButton(tr("Cancel","रद्द"),null).setPositiveButton(tr("Save","सहेजें"),null).create();
        Window window=dialog.getWindow();
        if(window==null){token.getText().clear();return;}
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        // The status/dialog lifecycle also owns this manual credential form.
        gatewayStatusDialog=dialog;
        dialog.setOnDismissListener(d->{
            token.getText().clear();
            if(gatewayStatusDialog==dialog){gatewayStatusDialog=null;gatewayStatusClient.cancel();}
        });
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{
            if(gatewayStatusDialog!=dialog||gatewayRevision!=originalGatewayRevision||!manualGatewayDialogAllowed()){
                dialog.dismiss();return;
            }
            String url=endpoint.getText().toString().trim(),temp=token.getText().toString().trim();
            if(!url.isEmpty()&&!CloudClient.validEndpoint(url)){endpoint.setError(tr("HTTPS origin only","केवल HTTPS origin"));return;}
            boolean retaining=temp.isEmpty()&&keepToken.isChecked()&&GatewaySession.sameOrigin(savedOrigin,url);
            if(retaining)temp=gatewaySession.tokenFor(savedOrigin);
            if(temp.contains("\n")||temp.contains("\r")||temp.length()>512){
                token.setError("Invalid token");return;
            }
            cancelCloud();cancelPack();cloud.cancel();
            if(!retaining){gatewaySession.set(url,temp);resetGatewayObservation(null);redactDevCredentialDraft();}
            token.getText().clear();store.set("server",url);dialog.dismiss();section("ai");
        }));dialog.show();
    }
    boolean visibleForegroundPage(String expectedPage){
        KeyguardManager lock=getSystemService(KeyguardManager.class);
        return CoreSessionState.foregroundOwner(foreground,expectedPage.equals(page),streamScreenInteractive(),
            lock!=null&&!lock.isDeviceLocked()&&!lock.isKeyguardLocked());
    }
    private boolean manualGatewayDialogAllowed(){return visibleForegroundPage("ai");}
    String reminderStatus(RoutineReminder reminder){
        if(reminder.state==RoutineReminder.State.ARMED){
            if(System.currentTimeMillis()>=reminder.dueMs+RoutineReminder.GRACE_MS)
                return tr("Reminder expired. Cancel or replace it.","रिमाइंडर का समय निकल गया। रद्द करें या बदलें।");
            String due=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
                .format(new java.util.Date(reminder.dueMs));
            return tr("Saved reminder: ","सहेजा रिमाइंडर: ")+due+" · "+
                tr("Delivery may be delayed or cancelled by Android.","Android रिमाइंडर देर से भेज या रद्द कर सकता है।");
        }
        if(reminder.state==RoutineReminder.State.CLAIMED)return tr("Reminder delivery uncertain.","रिमाइंडर डिलीवरी अनिश्चित है।");
        if(reminder.state==RoutineReminder.State.POST_REQUESTED)return tr("Notification requested; display not confirmed.","नोटिफिकेशन भेजा गया; दिखना पक्का नहीं है।");
        if(reminder.state==RoutineReminder.State.CANCELLED)return tr("Reminder cancelled.","रिमाइंडर रद्द है।");
        if(reminder.state==RoutineReminder.State.EXPIRED)return tr("Reminder expired.","रिमाइंडर का समय निकल गया।");
        return tr("Reminder not posted.","रिमाइंडर नहीं भेजा गया।");
    }
    private boolean reminderForeground(){
        KeyguardManager lock=getSystemService(KeyguardManager.class);
        return foreground&&page.equals("automate")&&!lock.isDeviceLocked()&&!lock.isKeyguardLocked();
    }
    void resetInvalidReminderDialog(){
        if(!reminderForeground()||store.savedReminders()!=null)return;
        activeDialog=dialogBuilder().setTitle(tr("Reset invalid reminder data?","खराब रिमाइंडर डेटा मिटाएँ?"))
            .setMessage(tr("This discards the unreadable reminder records. No old alarm can deliver a routine reminder afterward. Your routines stay unchanged.",
                "पढ़े न जा सकने वाले रिमाइंडर हटेंगे। पुराने अलार्म से रूटीन रिमाइंडर नहीं आएगा। आपकी रूटीन नहीं बदलेंगी।"))
            .setNegativeButton(tr("Cancel","रद्द"),null).setPositiveButton(tr("Reset reminders","रिमाइंडर रीसेट करें"),(d,w)->{
                if(!reminderForeground())return;
                boolean saved=store.resetInvalidReminderLedger();
                displayPage(page);
                if(!saved)Toast.makeText(this,tr("Reminder data could not be reset. Reopen Phonei and try again.","रिमाइंडर डेटा रीसेट नहीं हुआ। Phonei फिर खोलें।"),Toast.LENGTH_LONG).show();
            }).create();activeDialog.show();
    }
    void showRoutineReadiness(String name){
        if(!reminderForeground())return;
        String target=store.routes().get(name),revision=store.routineReadinessStamp(name,target);
        RoutineReadiness.Report report=RoutineReadiness.check(name,target,revision,command->{
            DeviceActionFactory.Action action=DeviceActionFactory.create(command,getPackageName(),this::safety);
            if(action==null)return RoutineReadiness.Availability.UNVERIFIED;
            // Package visibility is intentionally narrow. A null resolver is not proof of absence.
            return action.intent.resolveActivity(getPackageManager())==null
                ?RoutineReadiness.Availability.NO_VISIBLE_HANDLER:RoutineReadiness.Availability.VISIBLE_HANDLER;
        });
        String current=store.routes().get(name);
        if(!reminderForeground()||report==null||!report.stillCurrent(current,store.routineReadinessStamp(name,current))){
            Toast.makeText(this,tr("Routine changed or unavailable. Reopen its card.","रूटीन बदली या उपलब्ध नहीं। कार्ड फिर खोलें।"),Toast.LENGTH_LONG).show();return;
        }
        StringBuilder message=new StringBuilder(report.name).append("\n\n")
            .append(tr("Dry run only. No actions launched. Every real step still needs review.","केवल परीक्षण। कोई कार्रवाई नहीं चली। असली हर चरण की समीक्षा ज़रूरी है।"));
        int number=0;
        for(RoutineReadiness.Step step:report.steps){
            DeviceActionFactory.Action action=DeviceActionFactory.create(step.command,getPackageName(),this::safety);
            message.append("\n\n").append(++number).append(". ")
                .append(action==null?tr("Unsupported handoff","असमर्थित कार्रवाई"):action.title).append("\n");
            switch(step.availability){
                case VISIBLE_HANDLER:message.append(tr("Compatible handler visible · result not checked","संगत ऐप दिख रहा है · परिणाम नहीं जाँचा"));break;
                case NO_VISIBLE_HANDLER:message.append(tr("No compatible handler visible · actual availability unknown","संगत ऐप नहीं दिखा · असली उपलब्धता अज्ञात"));break;
                default:message.append(tr("Handler could not be checked","संगत ऐप नहीं जाँचा जा सका"));
            }
            switch(step.effect){
                case TIMED_ACTION:message.append("\n").append(tr("A real run can create a timer or alarm.","असली रन टाइमर या अलार्म बना सकता है।"));break;
                case CAMERA:message.append("\n").append(tr("A real run opens the camera; no image was captured.","असली रन कैमरा खोलता है; कोई फ़ोटो नहीं ली गई।"));break;
                case WEB_LOOKUP:message.append("\n").append(tr("A real weather search may use the network; web fallback needs separate review.","असली मौसम खोज नेटवर्क इस्तेमाल कर सकती है; वेब विकल्प की अलग समीक्षा ज़रूरी है।"));break;
                default:break;
            }
            if(step.repeatsEarlier)message.append("\n").append(tr("Repeats an earlier step. Check whether you still need both.","पहला चरण दोहराता है। जाँचें कि दोनों ज़रूरी हैं।"));
        }
        message.append("\n\n").append(tr("Android can hide apps from this check. Availability can change, and results and permissions are not confirmed.","Android ऐप्स को इस जाँच से छिपा सकता है। उपलब्धता बदल सकती है; परिणाम और अनुमतियाँ पुष्ट नहीं हैं।"));
        activeDialog=dialogBuilder().setTitle(tr("Routine readiness","रूटीन की तैयारी"))
            .setMessage(message.toString()).setPositiveButton(tr("Close","बंद करें"),null).create();activeDialog.show();
    }
    void showRoutineReminder(String name){
        if(!reminderForeground())return;
        Map<String,RoutineReminder> reminders=store.savedReminders();
        if(reminders==null){resetInvalidReminderDialog();return;}
        RoutineReminder old=reminders.get(name);
        boolean pending=old!=null&&(old.state==RoutineReminder.State.ARMED||old.state==RoutineReminder.State.CLAIMED);
        LinearLayout box=vertical();box.setPadding(dp(20),dp(6),dp(20),dp(12));
        ScrollView scrollBox=new ScrollView(this);scrollBox.setFillViewport(false);
        scrollBox.addView(box,new ScrollView.LayoutParams(-1,-2));
        label(box,name,16,fg);gap(box,6);
        label(box,tr("Each routine can have one reminder. Up to eight active reminders. Android may deliver late or cancel after restart. Nothing runs automatically.",
            "हर रूटीन का एक रिमाइंडर। आठ सक्रिय रिमाइंडर तक। Android देर कर सकता है या रीस्टार्ट के बाद रद्द कर सकता है। कुछ अपने आप नहीं चलता।"),14,muted);
        gap(box,8);
        if(old!=null)label(box,reminderStatus(old),13,muted);
        AlertDialog dialog=dialogBuilder().setTitle(tr("Routine reminder","रूटीन रिमाइंडर")).setView(scrollBox)
            .setNegativeButton(tr("Close","बंद करें"),null).create();
        activeDialog=dialog;
        if(old!=null&&old.state!=RoutineReminder.State.CANCELLED){
            fullButton(box,tr("Cancel reminder","रिमाइंडर रद्द करें"),false,v->{
                if(!reminderForeground())return;
                boolean saved=store.cancelReminder(old);
                dialog.dismiss();displayPage(page);
                Toast.makeText(this,saved?tr("Reminder cancelled.","रिमाइंडर रद्द है।"):
                    tr("Could not save reminder cancellation.","रिमाइंडर रद्द करना सहेजा नहीं गया।"),Toast.LENGTH_LONG).show();
            });
        }
        if(old!=null&&!pending){
            fullButton(box,tr("Forget reminder record","रिमाइंडर रिकॉर्ड हटाएँ"),false,v->{
                if(!reminderForeground())return;
                boolean saved=store.forgetReminder(old);
                dialog.dismiss();displayPage(page);
                if(!saved)Toast.makeText(this,tr("Reminder changed. Open it again.","रिमाइंडर बदला है। फिर खोलें।"),Toast.LENGTH_LONG).show();
            });
        }
        if(pending)label(box,tr("Choose a new time to replace this routine's reminder only.","केवल इस रूटीन का रिमाइंडर बदलने के लिए नया समय चुनें।"),13,muted);
        String expected=old==null?null:old.encode();
        fullButton(box,tr("Remind in 15 minutes","15 मिनट में याद दिलाएँ"),true,v->{dialog.dismiss();armRoutineReminder(name,expected,15*60*1000L);});
        fullButton(box,tr("Remind in 1 hour","1 घंटे में याद दिलाएँ"),false,v->{dialog.dismiss();armRoutineReminder(name,expected,60*60*1000L);});
        fullButton(box,tr("Remind in 24 hours","24 घंटे में याद दिलाएँ"),false,v->{dialog.dismiss();armRoutineReminder(name,expected,24*60*60*1000L);});
        fullButton(box,tr("Remind in 30 minutes","30 मिनट में याद दिलाएँ"),false,v->{dialog.dismiss();armRoutineReminder(name,expected,30*60*1000L);});
        fullButton(box,tr("Remind in 2 hours","2 घंटे में याद दिलाएँ"),false,v->{dialog.dismiss();armRoutineReminder(name,expected,2*60*60*1000L);});
        fullButton(box,tr("Remind in 4 hours","4 घंटे में याद दिलाएँ"),false,v->{dialog.dismiss();armRoutineReminder(name,expected,4*60*60*1000L);});
        dialog.show();
    }
    private void armRoutineReminder(String name,String expected,long delay){
        if(!reminderForeground())return;
        try{AndroidRoutineReminder.ensureChannel(this);}catch(RuntimeException unavailable){
            Toast.makeText(this,tr("Notifications unavailable.","नोटिफिकेशन उपलब्ध नहीं हैं।"),Toast.LENGTH_LONG).show();return;
        }
        if(!AndroidRoutineReminder.permissionGranted(this)){
            if(Build.VERSION.SDK_INT>=33){
                activeDialog=dialogBuilder().setTitle(tr("Allow reminder notifications?","रिमाइंडर नोटिफिकेशन की अनुमति दें?"))
                    .setMessage(tr("After granting access, choose a reminder time again. Nothing is scheduled yet.","अनुमति देने के बाद फिर समय चुनें। अभी कोई रिमाइंडर सेट नहीं है।"))
                    .setNegativeButton(tr("Cancel","रद्द"),null)
                    .setPositiveButton(tr("Allow notifications","नोटिफिकेशन की अनुमति"),(d,w)->{
                        if(reminderForeground())requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},37);
                    }).create();
                activeDialog.show();
            }
            return;
        }
        if(!AndroidRoutineReminder.available(this)){
            Toast.makeText(this,tr("Enable Phonei reminder notifications in Android settings first.","पहले Android सेटिंग्स में Phonei रिमाइंडर नोटिफिकेशन चालू करें।"),Toast.LENGTH_LONG).show();return;
        }
        long now=System.currentTimeMillis();
        LocalStore.ReminderArm result=store.armReminder(name,expected,now+delay,now,true);
        RoutineReminder next=result.reminder;
        boolean scheduled=next!=null&&AndroidRoutineReminder.schedule(this,next);
        if(!scheduled&&next!=null)store.cancelReminder(next);
        displayPage(page);
        String message;
        if(scheduled)message=tr("Reminder requested. Android may deliver late.","रिमाइंडर का अनुरोध किया। Android देर कर सकता है।");
        else if(result.decision==RoutineReminderBook.Decision.OVERLAP)
            message=tr("Another reminder has a nearby time. Choose a different time.","दूसरे रिमाइंडर का समय पास है। अलग समय चुनें।");
        else if(result.decision==RoutineReminderBook.Decision.LIMIT)
            message=tr("Reminder limit reached. Cancel or forget old reminders.","रिमाइंडर सीमा पूरी। पुराने रिमाइंडर रद्द या हटाएँ।");
        else if(result.decision==RoutineReminderBook.Decision.STALE)
            message=tr("Reminder changed. Open it again.","रिमाइंडर बदला है। फिर खोलें।");
        else message=tr("Could not schedule reminder. Review the saved status.","रिमाइंडर सेट नहीं हुआ। सहेजी स्थिति देखें।");
        Toast.makeText(this,message,Toast.LENGTH_LONG).show();
    }
    private void manageRouteDialog(String name){
        activeDialog=dialogBuilder().setTitle(name).setItems(new String[]{
            tr("Edit steps","चरण बदलें"),tr("Delete","हटाएँ")
        },(d,choice)->{
            if(choice==0){editRouteDialog(name);return;}
            activeDialog=dialogBuilder().setTitle(name)
                .setMessage(tr("Delete this learned route?","यह सीखा कमांड हटाएँ?"))
                .setNegativeButton(tr("Cancel","रद्द"),null)
                .setPositiveButton(tr("Delete","हटाएँ"),(confirm,button)->{
                    if(workflow!=null&&!workflow.done()){
                        Toast.makeText(this,tr("Finish or cancel your active routine first.","पहले सक्रिय रूटीन पूरी करें या रद्द करें।"),Toast.LENGTH_LONG).show();return;
                    }
                    if(!store.removeRoute(name)){Toast.makeText(this,tr("Could not save routine changes.","रूटीन बदलाव सहेजे नहीं गए।"),Toast.LENGTH_LONG).show();return;}
                    section("actions");
                })
                .create();
            activeDialog.show();
        }).setNegativeButton(tr("Cancel","रद्द"),null).create();
        activeDialog.show();
    }
    void teachDialog(){routeEditor(null,null);}
    void editRouteDialog(String name){
        if(workflow!=null&&!workflow.done()){
            Toast.makeText(this,tr("Finish or cancel your active routine first.","पहले सक्रिय रूटीन पूरी करें या रद्द करें।"),Toast.LENGTH_LONG).show();
            return;
        }
        String existing=store.routes().get(name);
        if(existing!=null)routeEditor(name,existing);
    }
    private void routeEditor(String savedName,String existing){routeEditor(savedName,existing,null);}
    private void routeEditor(String savedName,String existing,TeachSession taught){
        if(taught!=null&&(teaching!=taught||taught.phase()!=TeachSession.Phase.REVIEW||taught.count()==0))return;
        long taughtVersion=taught==null?0:taught.version();
        boolean editing=savedName!=null;
        LinearLayout box=vertical();box.setPadding(dp(20),dp(6),dp(20),dp(12));
        EditText alias=new EditText(this);alias.setSingleLine(true);alias.setHint(tr("New phrase","नया वाक्य"));
        if(editing)label(box,savedName,16,fg);else box.addView(alias);
        EditText target=new EditText(this);target.setHint("Open Wi-Fi settings; Open calculator");
        target.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        target.setMaxLines(5);
        if(editing)target.setText(existing);
        else if(taught!=null)target.setText(taught.draft());
        box.addView(target);
        label(box,tr("Teach up to five known safe commands separated by semicolons or new lines. Each step requires review and result confirmation.","पाँच सुरक्षित कमांड तक सिखाएँ। हर चरण और परिणाम की पुष्टि आवश्यक है।"),13,muted);
        if(taught!=null)label(box,tr("You may edit this draft. Any new or edited step still needs review when the routine runs.","आप ड्राफ़्ट बदल सकते हैं। नया या बदला चरण रूटीन चलाते समय समीक्षा माँगेगा।"),13,muted);
        AlertDialog dialog=dialogBuilder()
            .setTitle(taught!=null?tr("Save taught routine","सिखाई रूटीन सहेजें"):editing?tr("Edit routine steps","रूटीन के चरण बदलें"):tr("Teach Phonei","Phonei को सिखाएँ"))
            .setView(box).setNegativeButton(tr("Cancel","रद्द"),null).setPositiveButton(tr("Save","सहेजें"),null).create();
        activeDialog=dialog;
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{
            String name=editing?savedName:alias.getText().toString();
            String command=target.getText().toString().trim();
            if(taught!=null){
                if(!currentTeaching(taught,taughtVersion)||sharedDraft)return;
                command=TeachSession.reviewedDraft(command);
                if(command==null){target.setError(tr("Enter one to five supported local teaching commands.","एक से पाँच समर्थित लोकल सिखाने वाले कमांड लिखें।"));return;}
            }
            RouteBook.WriteResult result=store.saveRoute(name,existing,command);
            switch(result){
                case INVALID:
                    if(!editing && !RouteBook.validName(name)){
                        alias.setError(tr("Use a new phrase, not a built-in command.","बिल्ट-इन कमांड के बजाय नया वाक्य लिखें।"));return;
                    }
                    target.setError(tr("Enter one to five supported safe commands.","एक से पाँच समर्थित सुरक्षित कमांड लिखें।"));return;
                case DUPLICATE:
                    alias.setError(tr("That phrase is saved. Use Edit steps to change it.","यह वाक्य सहेजा है। बदलने के लिए चरण बदलें चुनें।"));return;
                case FULL:
                    alias.setError(tr("You can save up to 100 phrases.","आप 100 वाक्य तक सहेज सकते हैं।"));return;
                case STORAGE_ERROR:
                    dialog.getButton(-1).setEnabled(false);
                    target.setError(tr("Could not save routine changes.","रूटीन बदलाव सहेजे नहीं गए।"));return;
                case STALE:
                    dialog.getButton(-1).setEnabled(false);
                    target.setError(tr("This routine changed. Cancel and reopen it.","यह रूटीन बदली है। रद्द करके फिर खोलें।"));return;
                default:
                    if(taught!=null){
                        taught.markSaved();teaching=null;dialog.dismiss();
                        draft="";if(input!=null)input.setText("");
                        append("assistant",tr("Taught routine saved locally. Review each action before running it.","सिखाई रूटीन लोकल सहेजी गई। चलाने से पहले हर कार्रवाई जाँचें।"));
                        go("automate");
                    }else{dialog.dismiss();displayPage(page);}
            }
        }));dialog.show();
    }
    void history(){
        base(tr("Past chats","पुरानी चैट"),false);
        if(!store.bool("historyEnabled",false))label(content,tr("History is off. Enable it in Memory & learning if you want to keep chats.","इतिहास बंद है। चैट रखने के लिए मेमोरी सेटिंग में चालू करें।"),15,muted);
        else {
            JSONArray archive=store.history();
            if(archive.length()==0)label(content,tr("No saved conversations yet.","अभी कोई सहेजी गई चैट नहीं।"),15,muted);
            for(int i=0;i<archive.length();i++){
                JSONArray chat=archive.optJSONArray(i);if(chat==null||chat.length()==0)continue;
                JSONObject first=chat.optJSONObject(0);String title=first==null?tr("Conversation","चैट"):first.optString("text");
                if(title.length()>70)title=title.substring(0,70)+"…";
                row(title,chat.length()+tr(" messages"," संदेश"),()->{
                    store.saveChat(historyEra,historyForStorage());
                    messages=chat;historyBoundary.reset();persist();go("home");
                });
            }
        }
    }
    boolean hasOnDeviceSpeech(){try{return Build.VERSION.SDK_INT>=31&&SpeechRecognizer.isOnDeviceRecognitionAvailable(this);}catch(RuntimeException e){return false;}}
    void stopWake(){
        capturingWake=false;personalWake.cancel();enrollment.clear();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(mic!=null)mic.setText(tr("Speak","बोलें"));
    }
    boolean wakePermission(){
        if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)return true;
        requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},2);return false;
    }
    void enrollWake(){
        if(backgroundMicBusy())return;
        if(!wakePermission())return;
        activeDialog=dialogBuilder().setTitle(safety("Train Hey Phonei?","Hey Phonei सिखाएँ?"))
            .setMessage(tr("Say the wake phrase three times, one recording at a time. Only acoustic features are stored on this phone, not raw audio. This experimental detector is not speaker authentication.","वेक वर्ड तीन बार बोलें, एक बार में एक रिकॉर्डिंग। केवल आवाज़ के फीचर फ़ोन पर सहेजेंगे, कच्ची रिकॉर्डिंग नहीं। यह प्रयोगात्मक डिटेक्टर पहचान सत्यापन नहीं है।"))
            .setNegativeButton(tr("Cancel","रद्द"),null).setPositiveButton(safety("Start","शुरू करें"),(d,w)->{go("home");enrollment.clear();captureWakeSample();}).create();activeDialog.show();
    }
    void captureWakeSample(){
        if(backgroundMicBusy())return;
        if(!foreground||getSystemService(KeyguardManager.class).isDeviceLocked())return;
        if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            stopWake();
            updateState(tr("Microphone unavailable. Type a command.","माइक्रोफ़ोन नहीं मिला। लिखें।"));
            return;
        }
        if(enrollment.size()==3){
            boolean saved=PersonalWake.save(store,enrollment);stopWake();
            updateState(saved?tr("Wake training saved. Tap Hey Phonei to listen.","वेक प्रशिक्षण सहेजा गया। सुनने के लिए Hey Phonei दबाएँ।"):tr("Samples do not match closely enough. Train again.","नमूने पर्याप्त मेल नहीं खाते। फिर सिखाएँ।"));return;
        }
        capturingWake=true;getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(mic!=null)mic.setText(tr("Stop","रोकें"));
        updateState(tr("Say Hey Phonei, then pause…","Hey Phonei बोलकर रुकें…")+" "+(enrollment.size()+1)+"/3");
        personalWake.start(null,(features,heard)->{
            if(!capturingWake||!foreground)return;
            if(!heard){stopWake();updateState(tr("Wake sample missed. Train again in settings.","वेक नमूना नहीं मिला। सेटिंग्स में फिर सिखाएँ।"));return;}
            enrollment.add(features);
            if(enrollment.size()==3){captureWakeSample();return;}
            activeDialog=dialogBuilder().setTitle(tr("Sample saved","नमूना सहेजा"))
                .setMessage(tr("Ready for the next recording?","अगली रिकॉर्डिंग के लिए तैयार?"))
                .setNegativeButton(tr("Cancel","रद्द"),(d,w)->stopWake()).setPositiveButton(tr("Next","अगला"),(d,w)->captureWakeSample()).create();
            activeDialog.setOnCancelListener(d->stopWake());activeDialog.show();
        });
    }
    private boolean foregroundWakeHome(){
        KeyguardManager lock=getSystemService(KeyguardManager.class);
        return WakeLaunchPolicy.visible(foreground,page.equals("home"),streamScreenInteractive(),
            lock!=null&&!lock.isDeviceLocked()&&!lock.isKeyguardLocked());
    }
    private boolean wakeMicrophoneGranted(){
        return checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;
    }
    void startPersonalWake(){
        if(backgroundMicBusy())return;
        if(!foregroundWakeHome())return;
        if(!hasOnDeviceSpeech()){updateState(tr("On-device speech unavailable. Type your command.","लोकल स्पीच उपलब्ध नहीं। लिखें।"));return;}
        float[][] samples=PersonalWake.load(store);
        if(samples.length!=3){updateState(tr("Wake sample missed. Train again in settings.","वेक नमूना नहीं मिला। सेटिंग्स में फिर सिखाएँ।"));return;}
        if(!wakeMicrophoneGranted()){
            // A permission result alone does not arm the recorder.
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},3);
            return;
        }
        stopSpeech();stopReading();stopWake();
        if(playbackStopUnconfirmed){speechUnavailable();return;}
        capturingWake=true;getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(mic!=null)mic.setText(tr("Stop","रोकें"));
        updateState(tr("Listening for trained wake word · 60 seconds","सीखा वेक वर्ड सुन रहा है · 60 सेकंड"));
        personalWake.start(samples,(features,heard)->{
            if(!capturingWake)return;
            boolean visible=foregroundWakeHome(),allowed=wakeMicrophoneGranted(),local=hasOnDeviceSpeech();
            stopWake();
            if(!visible)return;
            if(WakeLaunchPolicy.transcribe(visible,allowed,local,heard)){
                updateState(tr("Wake phrase heard. Say a command.","वेक वर्ड सुना। कमांड बोलें।"));
                listen(false);
            }else if(!allowed)updateState(tr("Microphone unavailable. Type a command.","माइक्रोफ़ोन नहीं मिला। लिखें।"));
            else if(!local)updateState(tr("On-device speech unavailable. Type your command.","लोकल स्पीच उपलब्ध नहीं। लिखें।"));
            else updateState(tr("Wake listening ended. Tap to retry.","वेक सुनना समाप्त। फिर दबाएँ।"));
        });
    }
    private boolean speechCapabilityPageReady(){
        return foreground&&page.equals("voice")&&getSystemService(PowerManager.class).isInteractive()
            &&!getSystemService(KeyguardManager.class).isDeviceLocked();
    }
    private void cancelSpeechCapabilityCheck(){
        speechCapabilityProbe.cancel();
        AlertDialog old=speechCapabilityDialog;
        speechCapabilityDialog=null;
        if(old!=null){
            if(activeDialog==old)activeDialog=null;
            if(old.isShowing())old.dismiss();
        }
    }
    void checkSpeechCapability(){
        if(!speechCapabilityPageReady())return;
        cancelSpeechCapabilityCheck();
        final String language=speechLanguage(),tag=LanguageEngine.speechTag(language);
        final View anchor=root;
        final String prefix=LanguageEngine.name(language)+" · "+tag+"\n\n";
        final AlertDialog dialog=dialogBuilder()
            .setTitle(tr("Check offline speech language","ऑफ़लाइन आवाज़ की भाषा जाँचें"))
            .setMessage(prefix+tr("Checking the local speech model…","लोकल आवाज़ मॉडल जाँच रहे हैं…"))
            .setNegativeButton(tr("Cancel","रद्द"),null).create();
        speechCapabilityDialog=dialog;activeDialog=dialog;
        dialog.setOnDismissListener(d->{
            if(speechCapabilityDialog==dialog){
                speechCapabilityDialog=null;
                if(activeDialog==dialog)activeDialog=null;
                speechCapabilityProbe.cancel();
            }
        });
        dialog.show();
        Intent request=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE,tag);
        // Only the explicit settings action reaches this capability query. It never arms audio.
        speechCapabilityProbe.start(this,request,hasOnDeviceSpeech(),result->{
            if(!speechCapabilityPageReady()||root!=anchor||speechCapabilityDialog!=dialog||activeDialog!=dialog
                ||!dialog.isShowing()||!tag.equals(LanguageEngine.speechTag(speechLanguage())))return;
            dialog.setMessage(prefix+speechCapabilityMessage(result.status(tag)));
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setText(tr("Close","बंद करें"));
        });
    }
    private String speechCapabilityMessage(OfflineSpeechCapabilities.State value){
        switch(value){
            case INSTALLED:return tr("Local speech model installed for this language. Tap Speak when ready.","इस भाषा का लोकल आवाज़ मॉडल मौजूद है। तैयार होने पर बोलें दबाएँ।");
            case DOWNLOAD_PENDING:return tr("Language model download is pending. Wait or type your command.","भाषा मॉडल का डाउनलोड लंबित है। प्रतीक्षा करें या कमांड लिखें।");
            case DOWNLOADABLE:return tr("Local speech model downloadable, not installed. No download was started.","लोकल आवाज़ मॉडल डाउनलोड हो सकता है, अभी मौजूद नहीं है। कोई डाउनलोड शुरू नहीं हुआ।");
            case ONLINE_ONLY:return tr("Only online speech was reported. Phonei will not use network recognition.","केवल ऑनलाइन आवाज़ पहचान की जानकारी मिली। Phonei नेटवर्क पहचान नहीं करेगा।");
            case INVALID_LANGUAGE:return tr("This voice language could not be checked. Choose a voice language or type.","इस आवाज़ की भाषा की जाँच नहीं हो पाई। कोई भाषा चुनें या लिखें।");
            case NOT_REPORTED:return tr("No local speech model was reported for this language. Try another language or type.","इस भाषा का लोकल आवाज़ मॉडल नहीं बताया गया। कोई दूसरी भाषा चुनें या लिखें।");
            case SUPPORT_UNKNOWN:
                if(Build.VERSION.SDK_INT<33)return tr("This Android version cannot report individual offline speech models. Try local speech or type.","Android का यह संस्करण अलग-अलग ऑफ़लाइन आवाज़ मॉडल नहीं बता सकता। लोकल आवाज़ आज़माएँ या लिखें।");
                return tr("Local speech support for this language could not be verified. Try local speech or type.","इस भाषा की लोकल आवाज़ सुविधा सत्यापित नहीं हो पाई। लोकल आवाज़ आज़माएँ या लिखें।");
            default:return tr("Not available on this device. Typing remains available.","इस डिवाइस पर उपलब्ध नहीं। लिखकर उपयोग करें।");
        }
    }
    private void registerSpeechScreenOff(){
        if(speechScreenOffRegistered)return;
        IntentFilter filter=new IntentFilter(Intent.ACTION_SCREEN_OFF);
        try{
            if(Build.VERSION.SDK_INT>=33)registerReceiver(speechScreenOff,filter,Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(speechScreenOff,filter);
            speechScreenOffRegistered=true;
        }catch(RuntimeException ignored){speechScreenOffRegistered=false;}
    }
    private void unregisterSpeechScreenOff(){
        if(!speechScreenOffRegistered)return;
        speechScreenOffRegistered=false;
        try{unregisterReceiver(speechScreenOff);}catch(RuntimeException ignored){}
    }
    private boolean speechUiReady(){
        return foregroundWakeHome()&&!sharedDraft&&input!=null;
    }
    private boolean speechCaptureReady(){
        return !playbackStopUnconfirmed&&SpeechSession.ready(speechUiReady(),wakeMicrophoneGranted(),hasOnDeviceSpeech(),speechScreenOffRegistered,sharedDraft);
    }
    private void speechUnavailable(){
        if(speechUiReady())updateState(tr("Voice unavailable or unclear. Try typing.","आवाज़ उपलब्ध नहीं। लिखें।"));
    }
    void requestSpeech(boolean wakeMode){
        if(backgroundMicBusy())return;
        stopWake();stopSpeech();
        if(activeCloud)cancelCloud();
        stopReading();
        if(!speechUiReady())return;
        if(playbackStopUnconfirmed){speechUnavailable();return;}
        if(!hasOnDeviceSpeech()){updateState(tr("On-device speech unavailable. Type your command.","लोकल स्पीच उपलब्ध नहीं। लिखें।"));return;}
        if(!speechScreenOffRegistered){speechUnavailable();return;}
        if(!wakeMicrophoneGranted()){
            // Android permission is necessary, but it is not permission to resume a past attempt.
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},1);
        }else listen(wakeMode);
    }
    @Override public void onRequestPermissionsResult(int id,String[] names,int[] values){
        super.onRequestPermissionsResult(id,names,values);
        if(id==38||id==39){Toast.makeText(this,tr("Open Hands-free wake listener again to start when permissions are ready.","अनुमतियाँ तैयार होने पर हैंड्स-फ़्री वेक सेटिंग फिर खोलें।"),Toast.LENGTH_LONG).show();return;}
        if(id==3){
            if(foregroundWakeHome())updateState(values.length>0&&values[0]==PackageManager.PERMISSION_GRANTED
                ?tr("Wake training saved. Tap Hey Phonei to listen.","वेक प्रशिक्षण सहेजा गया। सुनने के लिए Hey Phonei दबाएँ।")
                :tr("Microphone unavailable. Type a command.","माइक्रोफ़ोन नहीं मिला। लिखें।"));
            return;
        }
        if(id==2){Toast.makeText(this,tr("Tap wake training again after granting microphone access.","माइक्रोफ़ोन अनुमति के बाद वेक प्रशिक्षण फिर दबाएँ।"),Toast.LENGTH_SHORT).show();return;}
        if(id==1){
            if(speechUiReady()&&speechSession.idle()&&!capturingWake)
                updateState(values.length>0&&values[0]==PackageManager.PERMISSION_GRANTED&&wakeMicrophoneGranted()
                    ?tr("Microphone allowed. Tap Speak or Hey Phonei again.","माइक्रोफ़ोन की अनुमति मिली। बोलें या Hey Phonei फिर दबाएँ।")
                    :tr("Microphone unavailable. Type a command.","माइक्रोफ़ोन नहीं मिला। लिखें।"));
            return;
        }
    }
    void listen(boolean wakeMode){
        if(backgroundMicBusy())return;
        if(!speechCaptureReady()){stopSpeech();speechUnavailable();return;}
        stopSpeech();
        final long id=speechSession.begin();
        if(!wakeMode)liveSpeechDraft.begin(id);
        try{
            speech=SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
            speech.setRecognitionListener(new RecognitionListener(){
                boolean current(){return speechSession.current(id)&&speech!=null;}
                boolean eligible(){
                    if(!current())return false;
                    if(speechCaptureReady())return true;
                    stopSpeech();speechUnavailable();return false;
                }
                public void onResults(Bundle b){
                    if(!eligible())return;
                    ArrayList<String> words=b==null?null:b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String phrase=words==null||words.isEmpty()||words.get(0)==null?"":words.get(0).trim();
                    if(phrase.isEmpty()){stopSpeech();updateState(tr("No words recognized.","आवाज़ समझ नहीं आई।"));return;}
                    if(wakeMode){
                        if(Command.normalize(phrase).matches("hey[ ,]+(phonei|phoney|phony|phone i)|हे फोनी")){
                            final long followup=speechSession.reserveFollowup(id);
                            releaseSpeechRecognizer();
                            updateState(tr("Wake phrase heard. Say a command.","वेक वर्ड सुना। कमांड बोलें।"));
                            // Keep Stop available while Android releases the first recognizer.
                            speechHandler.postDelayed(()->{
                                if(!speechSession.pending(followup))return;
                                if(!speechCaptureReady()){stopSpeech();speechUnavailable();return;}
                                listen(false);
                            },300);
                        }else{stopSpeech();updateState(tr("Wake phrase missed. Tap to retry.","वेक वर्ड नहीं मिला। फिर प्रयास करें।"));}
                    }else{
                        acceptSpeechDraftFinal(id,phrase);
                    }
                }
                public void onError(int error){if(current()){stopSpeech();speechUnavailable();}}
                public void onReadyForSpeech(Bundle b){}public void onBeginningOfSpeech(){}
                public void onRmsChanged(float v){
                    if(!current())return;
                    if(!speechUiReady()||!wakeMicrophoneGranted()){stopSpeech();speechUnavailable();return;}
                    if(voiceMeter!=null)voiceMeter.level(v);
                }
                public void onBufferReceived(byte[] b){}public void onEndOfSpeech(){}
                public void onPartialResults(Bundle b){
                    if(wakeMode||!eligible())return;
                    ArrayList<String> words=b==null?null:b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String partial=words==null||words.isEmpty()?"":words.get(0);
                    presentSpeechPartial(id,partial);
                }
                public void onEvent(int e,Bundle b){}
            });
            Intent req=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            String lang=LanguageEngine.canonical(store.str("voiceLang","Auto"));
            req.putExtra(RecognizerIntent.EXTRA_LANGUAGE,LanguageEngine.speechTag(wakeMode?"English":speechLanguage()));
            req.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,!wakeMode);
            if(!wakeMode&&lang.equals("Auto")&&Build.VERSION.SDK_INT>=34)
                req.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION,true)
                   .putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,RecognizerIntent.LANGUAGE_SWITCH_BALANCED);
            speech.startListening(req);
            speechHandler.postDelayed(()->{if(speechSession.current(id)){stopSpeech();speechUnavailable();}},30000);
            if(mic!=null)mic.setText(tr("Stop","रोकें"));updateState(wakeMode?tr("Say Hey Phonei, then pause…","Hey Phonei बोलकर रुकें…"):tr("Listening for one command…","एक कमांड सुन रहा है…"));
        }catch(RuntimeException e){stopSpeech();if(speechUiReady())updateState(tr("Voice service unavailable.","स्पीच सर्विस उपलब्ध नहीं।"));}
    }
    private void releaseSpeechRecognizer(){
        speechHandler.removeCallbacksAndMessages(null);
        SpeechRecognizer old=speech;speech=null;
        if(old!=null){
            try{old.cancel();}catch(RuntimeException ignored){}
            try{old.destroy();}catch(RuntimeException ignored){}
        }
    }
    /** Shared presentation path for real on-device recognizer callbacks. */
    private void presentSpeechPartial(long id,String partial){
        if(!speechSession.current(id)||speech==null||!speechCaptureReady())return;
        if(liveSpeechDraft.partial(id,partial))showSpeechPreview();
    }
    private void acceptSpeechDraftFinal(long id,String phrase){
        if(!speechSession.current(id)||speech==null||!speechCaptureReady())return;
        String finalDraft=liveSpeechDraft.finish(id,phrase,input.getText().toString());
        stopSpeech();
        if(!speechUiReady()||!wakeMicrophoneGranted())return;
        if(finalDraft==null){speechUnavailable();return;}
        if(containsActiveSecret(finalDraft)){redactDevCredentialDraft();updateState(tr("Private content blocked.","निजी सामग्री रोकी गई।"));return;}
        input.setText(finalDraft);input.setSelection(input.length());
        updateState(tr("Check the transcript, then send.","टेक्स्ट देखकर भेजें।"));
    }
    void showSpeechPreview(){
        if(voicePreview==null)return;
        String preview=liveSpeechDraft.preview();
        voicePreview.setText(preview);
        voicePreview.setVisibility(preview.isEmpty()?View.GONE:View.VISIBLE);
    }
    void stopSpeech(){
        speechSession.invalidate();
        liveSpeechDraft.stop();showSpeechPreview();
        releaseSpeechRecognizer();
        if(voiceMeter!=null)voiceMeter.hide();
        if(mic!=null)mic.setText(tr("Speak","बोलें"));
    }
    boolean assistantOutputBlocked(){
        if(playbackStopUnconfirmed||legacyPlaybackMayRun||activeCloud)return true;
        if(streamTts==null)return false;
        StreamingTtsAdapter.Status status=streamTts.status();
        return status==StreamingTtsAdapter.Status.INITIALIZING||status==StreamingTtsAdapter.Status.READY
            ||status==StreamingTtsAdapter.Status.SPEAKING||status==StreamingTtsAdapter.Status.STOP_UNCONFIRMED;
    }
    void readAnswer(String answer){
        if(!allowStreamSpeech())return;
        if(tts==null){
            final int generation=++ttsGeneration;
            tts=new TextToSpeech(this,status->legacySpeechOwner.post(()->{
                ttsReady=status==TextToSpeech.SUCCESS&&tts!=null;
                if(ttsReady){
                    try{tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){
                        public void onStart(String id){}
                        public void onDone(String id){legacyFinished(id);}
                        public void onError(String id){legacyFinished(id);}
                        @Override public void onStop(String id,boolean interrupted){legacyFinished(id);}
                    });}catch(RuntimeException unavailable){/* Keep playback conservatively blocked until Stop. */}
                    if(generation==ttsGeneration)speakInstalled(answer);
                }
            }));
        }else if(ttsReady)speakInstalled(answer);
    }
    private void legacyFinished(String id){
        legacySpeechOwner.post(()->{
            if(id!=null&&id.equals(legacyUtterance)){legacyPlaybackMayRun=false;legacyUtterance=null;}
        });
    }
    void speakInstalled(String answer){
        if(!allowStreamSpeech()||tts==null)return;
        String lang=LanguageEngine.locale(LanguageEngine.detect(answer,replyLanguage().equals("Auto")?sessionLanguage:replyLanguage())).getLanguage();
        try{
            Set<Voice> voices=tts.getVoices();if(voices==null)return;
            for(Voice v:voices)if(!v.isNetworkConnectionRequired()&&v.getLocale().getLanguage().equals(lang)&&!v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)){
                if(tts.setVoice(v)==TextToSpeech.SUCCESS){
                    // Block the other microphone owner until this exact utterance
                    // completes or an explicit stop is acknowledged.
                    legacyUtterance="phonei-legacy-"+(++ttsGeneration);
                    legacyPlaybackMayRun=true;
                    if(tts.speak(answer,TextToSpeech.QUEUE_FLUSH,null,legacyUtterance)!=TextToSpeech.SUCCESS){
                        legacyPlaybackMayRun=false;legacyUtterance=null;
                    }
                }
                return;
            }
        }catch(RuntimeException ignored){}
    }
    void stopReading(){
        ttsGeneration++;
        if(liveReplySpeech!=null)liveReplySpeech.interrupt();
        if(tts!=null&&ttsReady){
            // An initialized engine may have a queued utterance before isSpeaking() turns true.
            try{if(tts.stop()!=TextToSpeech.SUCCESS)playbackStopUnconfirmed=true;else{legacyPlaybackMayRun=false;legacyUtterance=null;}}
            catch(RuntimeException unavailable){playbackStopUnconfirmed=true;}
        }else{legacyPlaybackMayRun=false;legacyUtterance=null;}
    }
}
