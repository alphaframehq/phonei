package com.phonei.app;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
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
    final List<float[]> enrollment=new ArrayList<>();
    boolean capturingWake;
    boolean activeReader;
    LinearLayout root, content, transcript;
    ScrollView scroll;
    EditText input;
    TextView state;
    Button send,mic;
    SpeechRecognizer speech;
    TextToSpeech tts;
    boolean ttsReady,wake,activeCloud,foreground,sharedDraft,pendingSpeech;
    int ttsGeneration;
    int speechId;
    int bg,panel,line,fg,muted,accent,onAccent;
    String page="home",devToken="";
    JSONArray messages=new JSONArray();
    AlertDialog activeDialog;
    String draft="";
    WorkflowSession workflow;
    int sessionCommands=0,sessionUnknown=0;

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
        bg=dark?0xff111217:0xfff7f8fc;panel=dark?0xff1d202b:0xffe9ebf5;
        line=dark?0xff303543:0xffd7dbea;fg=dark?0xfff4f4fc:0xff192033;
        muted=dark?0xffb0b5ca:0xff5c657a;accent=dark?0xffbfc3ff:0xff414da8;onAccent=dark?0xff191b37:Color.WHITE;
        getWindow().setStatusBarColor(bg);getWindow().setNavigationBarColor(bg);
        int flags=dark?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);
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
        LinearLayout row=horizontal();
        Button left=button(home?"☰":"‹",false,v->{if(home)menu();else go("home");});
        left.setContentDescription(home?tr("Menu","मेनू"):tr("Back","वापस"));
        row.addView(left,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView heading=txt(title,21,fg);heading.setTypeface(Typeface.DEFAULT_BOLD);heading.setPadding(dp(14),0,0,0);
        row.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        if(home){
            Button fresh=button("+",false,v->newChat());
            fresh.setContentDescription(tr("New chat","नई चैट"));row.addView(fresh,new LinearLayout.LayoutParams(dp(48),dp(48)));
        }
        root.addView(row,new LinearLayout.LayoutParams(-1,-2));gap(root,12);
    }
    void base(String title,boolean home){
        colors();
        root=vertical();root.setBackgroundColor(bg);root.setLayoutDirection(uiLanguage().equals("ur")&&uiPack.installed("ur")?View.LAYOUT_DIRECTION_RTL:View.LAYOUT_DIRECTION_LTR);
        root.setPadding(dp(17),dp(10),dp(17),dp(10));
        root.setOnApplyWindowInsetsListener((v,i)->{
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets bars=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                android.graphics.Insets keyboard=i.getInsets(WindowInsets.Type.ime());
                v.setPadding(dp(17)+bars.left,dp(10)+bars.top,dp(17)+bars.right,dp(10)+Math.max(bars.bottom,keyboard.bottom));
            }else v.setPadding(dp(17)+i.getSystemWindowInsetLeft(),dp(10)+i.getSystemWindowInsetTop(),dp(17)+i.getSystemWindowInsetRight(),dp(10)+i.getSystemWindowInsetBottom());
            return i;
        });
        setContentView(root);root.requestApplyInsets();header(title,home);
        scroll=new ScrollView(this);scroll.setFillViewport(home);scroll.setClipToPadding(false);
        content=vertical();scroll.addView(content,new ScrollView.LayoutParams(-1,-2));
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
    }

    @Override public void onCreate(Bundle stateBundle){
        super.onCreate(stateBundle);store=new LocalStore(this);uiPack=new UiPack(this,store);
        if(store.bool("historyEnabled",false)){
            try{ messages=new JSONArray(store.str("currentChat","[]")); }catch(JSONException ignored){}
        }
        if(stateBundle!=null){draft=stateBundle.getString("draft","");sharedDraft=stateBundle.getBoolean("analysis",false);}
        go("home");
        if(stateBundle==null)readShare(getIntent());
        else if(stateBundle.getBoolean("routineStopped",false))append("assistant",tr("Routine stopped when the app was recreated. Start it again when ready.","ऐप दोबारा खुलने पर रूटीन रोक दी गई। तैयार होने पर फिर शुरू करें।"));
    }
    @Override protected void onNewIntent(Intent incoming){
        super.onNewIntent(incoming);setIntent(incoming);readShare(incoming);
    }
    void readShare(Intent incoming){
        if(incoming==null||!Intent.ACTION_SEND.equals(incoming.getAction())||!"text/plain".equals(incoming.getType()))return;
        CharSequence value=incoming.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if(value==null||value.length()==0)return;
        // Treat external shared content solely as analysis input, never as an executable command.
        draft=value.subSequence(0,Math.min(2000,value.length())).toString();
        sharedDraft=true;
        setIntent(new Intent(Intent.ACTION_MAIN));
        go("home");
        updateState(tr("Shared text · review before analysis (max 2,000 characters)","साझा टेक्स्ट · विश्लेषण से पहले देखें (अधिकतम 2,000 अक्षर)"));
    }
    @Override protected void onSaveInstanceState(Bundle stateBundle){
        super.onSaveInstanceState(stateBundle);
        stateBundle.putString("draft",page.equals("home")&&input!=null?input.getText().toString():draft);
        stateBundle.putBoolean("analysis",sharedDraft);
        stateBundle.putBoolean("routineStopped",workflow!=null&&!workflow.done());
    }
    @Override protected void onResume(){super.onResume();foreground=true;if(pendingSpeech){pendingSpeech=false;listen(wake);}}
    @Override protected void onPause(){
        foreground=false;stopSpeech();stopReading();stopWake();cancelPack();cancelReader();
        if(activeDialog!=null){activeDialog.dismiss();activeDialog=null;}
        // A cloud response may finish after leaving the screen. Cancel and ignore it.
        cancelCloud();persist();super.onPause();
    }
    @Override protected void onDestroy(){cloud.close();reader.close();personalWake.close();stopSpeech();if(tts!=null)tts.shutdown();super.onDestroy();}
    @Override public void onBackPressed(){
        if(!page.equals("home"))go("home");
        else if(capturingWake){stopWake();updateState(tr("Stopped","रोक दिया"));}
        else if(activeReader){cancelReader();updateState(tr("Stopped","रोक दिया"));}
        else if(activeCloud){cancelCloud();updateState(tr("Stopped","रोक दिया"));}
        else if(speech!=null){stopSpeech();updateState(tr("Stopped","रोक दिया"));}
        else super.onBackPressed();
    }
    void go(String target){
        if(!target.equals("home")&&page.equals("home")&&sharedDraft&&input!=null)draft=input.getText().toString();
        stopSpeech();stopReading();stopWake();cancelCloud();cancelPack();cancelReader();page=target;
        if(target.equals("home"))home();
        else if(target.equals("settings"))settings();
        else if(target.equals("history"))history();
        else section(target);
    }
    void persist(){
        if(store.bool("historyEnabled",false))store.set("currentChat",messages.toString());
    }
    void newChat(){
        if(messages.length()>0)store.saveChat(messages);
        messages=new JSONArray();persist();draft="";sharedDraft=false;if(workflow!=null)workflow.cancel();workflow=null;go("home");
    }
    AlertDialog.Builder dialogBuilder(){return new AlertDialog.Builder(this,bg==0xff111217?AlertDialog.THEME_DEVICE_DEFAULT_DARK:AlertDialog.THEME_DEVICE_DEFAULT_LIGHT);}
    void menu(){
        dialogBuilder().setTitle("Phonei")
            .setItems(new String[]{tr("New chat","नई चैट"),tr("Past chats","पुरानी चैट"),tr("Settings","सेटिंग्स")},
                (d,w)->{if(w==0)newChat();else go(w==1?"history":"settings");}).show();
    }
    void home(){
        base("Phonei",true);
        transcript=content;
        if(messages.length()==0){
            LinearLayout hero=vertical();hero.setGravity(Gravity.CENTER);
            hero.setPadding(dp(12),dp(24),dp(12),dp(18));
            TextView monogram=txt("✳",44,accent);monogram.setGravity(Gravity.CENTER);monogram.setBackground(round(panel,35));
            hero.addView(monogram,new LinearLayout.LayoutParams(dp(76),dp(76)));gap(hero,18);
            TextView greeting=txt(tr("What can I help you do?","मैं आपकी क्या मदद करूँ?"),25,fg);
            greeting.setTypeface(Typeface.DEFAULT_BOLD);greeting.setGravity(Gravity.CENTER);hero.addView(greeting,-1,-2);
            gap(hero,8);
            TextView detail=txt(tr("Use your voice or type a command.","बोलें या अपना कमांड लिखें।"),14,muted);
            detail.setGravity(Gravity.CENTER);hero.addView(detail,-1,-2);
            content.addView(hero);
            String favorite=store.preferredShortcut();
            if(favorite!=null)fullButton(content,tr("Your frequent action: ","आपकी अक्सर की कार्रवाई: ")+favorite,false,v->{input.setText(favorite);input.setSelection(input.length());});
            for(String[] example:new String[][]{
                {"Set an alarm for 7 AM","सुबह 7 बजे का अलार्म लगाओ"},
                {"Search for Android tips","सर्च Android tips"},
                {"Open calculator","कैलकुलेटर खोलो"}}){
                if(example[0].equals(favorite))continue;
                final String phrase=uiLanguage().equals("Hindi")?example[1]:example[0];
                fullButton(content,phrase,false,v->{input.setText(phrase);input.setSelection(input.length());});
            }
        }else renderMessages();
        state=txt(sharedDraft?tr("Shared text · analysis only","साझा टेक्स्ट · केवल विश्लेषण"):modeStatus(),12,muted);state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(state);gap(root,7);
        LinearLayout composer=vertical();composer.setBackground(round(panel,24));composer.setPadding(dp(12),dp(6),dp(12),dp(10));
        input=new EditText(this);input.setTextColor(fg);input.setHintTextColor(muted);input.setTextSize(17);
        input.setBackgroundColor(Color.TRANSPARENT);input.setHint(tr("Ask Phonei anything…","Phonei से कुछ भी पूछें…"));
        input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);input.setMaxLines(4);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2000)});
        input.setText(draft);draft="";
        composer.addView(input,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout controls=horizontal();
        if(hasOnDeviceSpeech()&&!sharedDraft){
            mic=button(tr("Speak","बोलें"),false,v->{if(capturingWake){stopWake();updateState(tr("Stopped","रोक दिया"));}else if(speech!=null){stopSpeech();updateState(tr("Stopped","रोक दिया"));}else requestSpeech(false);});
            controls.addView(mic,new LinearLayout.LayoutParams(-2,dp(48)));
            Button hey=button("Hey Phonei",false,v->{if(capturingWake){stopWake();updateState(tr("Stopped","रोक दिया"));}else if(PersonalWake.load(store).length==3)startPersonalWake();else requestSpeech(true);});hey.setContentDescription(tr("Test foreground wake word","वेक वर्ड का परीक्षण"));
            controls.addView(hey,new LinearLayout.LayoutParams(-2,dp(48)));
        }
        if(sharedDraft)controls.addView(button(tr("Discard","हटाएँ"),false,v->{sharedDraft=false;draft="";go("home");}),new LinearLayout.LayoutParams(-2,dp(48)));
        controls.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
        send=button(sharedDraft?tr("Analyze ↑","विश्लेषण ↑"):tr("Send ↑","भेजें ↑"),true,v->{if(activeReader){cancelReader();updateState(tr("Stopped","रोक दिया"));}else if(activeCloud){cancelCloud();updateState(tr("Stopped","रोक दिया"));}else submit();});
        controls.addView(send,new LinearLayout.LayoutParams(-2,dp(48)));
        composer.addView(controls);root.addView(composer);
        root.setFocusableInTouchMode(true);root.requestFocus();
        if(messages.length()>0)scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
    }
    String modeStatus(){
        if(store.str("mode","Cloud").equals("Offline"))return tr("Offline commands","ऑफ़लाइन कमांड");
        if(CloudClient.validEndpoint(store.str("server","")))return tr("Cloud configured · confirm before sending","क्लाउड सेटअप · भेजने से पहले पुष्टि");
        return tr("Local commands ready · cloud needs setup","लोकल कमांड तैयार · क्लाउड सेटअप बाकी");
    }
    void updateState(String s){if(page.equals("home")&&state!=null)state.setText(s);}
    void renderMessages(){
        transcript.removeAllViews();
        for(int i=0;i<messages.length();i++){
            JSONObject m=messages.optJSONObject(i);if(m==null)continue;
            boolean user=m.optString("role").equals("user");
            LinearLayout bubble=vertical();bubble.setPadding(dp(14),dp(11),dp(14),dp(11));
            if(user)bubble.setBackground(round(panel,19));
            TextView who=txt(user?tr("You","आप"):"Phonei",12,muted);bubble.addView(who);gap(bubble,4);
            TextView body=txt(m.optString("text"),16,fg);body.setTextIsSelectable(true);bubble.addView(body);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(user?dp(36):0,dp(6),user?0:dp(16),dp(6));transcript.addView(bubble,lp);
        }
        if(workflow!=null&&!workflow.done()){
            gap(transcript,12);
            LinearLayout card=vertical();card.setBackground(round(panel,18));card.setPadding(dp(12),dp(12),dp(12),dp(8));
            label(card,workflow.title,17,fg);gap(card,4);
            label(card,tr("Step ","चरण ")+workflow.ordinal()+" / "+workflow.count(),13,muted);gap(card,8);
            if(workflow.awaiting()){
                label(card,tr("Check the result in the other app first.","पहले संबंधित ऐप में परिणाम देखें।"),14,fg);gap(card,8);
                fullButton(card,safety("Step succeeded · continue","चरण सफल · आगे बढ़ें"),true,v->stepResult(true));
                fullButton(card,safety("Step failed · stop","चरण असफल · रोकें"),false,v->stepResult(false));
            }else fullButton(card,safety("Review next step","अगला चरण देखें"),true,v->{if(workflow!=null)review(workflow.next());});
            fullButton(card,tr("Cancel routine","रूटीन रद्द करें"),false,v->cancelWorkflow());
            transcript.addView(card,-1,-2);
        }
    }
    void cancelWorkflow(){
        if(workflow!=null)workflow.cancel();
        workflow=null;append("assistant",tr("Routine stopped. No further steps will run.","रूटीन रोकी गई। आगे के चरण नहीं चलेंगे।"));
    }
    void stepResult(boolean ok){
        if(workflow==null||!workflow.awaiting())return;
        if(!ok){store.observeRoutine(workflow.title,false);cancelWorkflow();return;}
        workflow.confirmResult(true);
        if(workflow.complete()){
            store.observeRoutine(workflow.title,true);workflow=null;append("assistant",tr("Routine finished. You confirmed all results.","रूटीन पूरी हुई। आपने सभी परिणामों की पुष्टि की।"));
        }else append("assistant",tr("Result confirmed. Review the next step when ready.","परिणाम की पुष्टि हुई। तैयार होने पर अगला चरण देखें।"));
    }
    void append(String role,String message){
        try{
            if(messages.length()>=80){JSONArray next=new JSONArray();for(int i=2;i<messages.length();i++)next.put(messages.opt(i));messages=next;}
            messages.put(new JSONObject().put("role",role).put("text",message));
        }catch(JSONException ignored){}
        persist();
        if(page.equals("home")){renderMessages();scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));}
    }
    void submit(){
        if(activeReader||activeCloud)return;
        stopWake();
        String raw=input.getText().toString().trim();
        if(raw.isEmpty())return;
        stopSpeech();stopReading();
        input.setText("");((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(input.getWindowToken(),0);
        boolean analysis=sharedDraft;
        if(!analysis){
            String previous=uiLanguage();
            String observed=LanguageEngine.detect(raw,"Auto");
            if(!observed.equals("Auto"))sessionLanguage=observed;
            // Learn only clear natural-language examples; don't inspect shared pages or private commands.
            if(Command.safeCloudCandidate(raw)&&raw.length()>=8&&!raw.contains("://")&&raw.trim().split("\\s+").length>=2)
                store.observeLanguage(observed);
            if(!previous.equals(uiLanguage()))home();
        }
        if(workflow!=null&&!workflow.done()){
            if(!analysis&&Command.parse(raw).kind==Command.Kind.CANCEL)cancelWorkflow();
            else append("assistant",tr("Finish or cancel your active routine first.","पहले सक्रिय रूटीन पूरी करें या रद्द करें।"));
            return;
        }
        if(analysis){
            // Never parse or execute even a valid command contained in shared content.
            sharedDraft=false;go("home");
        }
        Command command=analysis?new Command(Command.Kind.UNKNOWN,0):RouteBook.resolve(raw,store.routes());
        if(command.kind==Command.Kind.DIAL||command.kind==Command.Kind.SMS)append("user",tr("Private phone command","निजी फ़ोन कमांड"));
        else if(Command.safeCloudCandidate(raw))append("user",raw);
        else append("user",tr("Private request","निजी अनुरोध"));
        if(!analysis&&command.kind==Command.Kind.UNKNOWN){
            List<Command> learned=RouteBook.learned(raw,store.routes());
            if(learned.size()>1){
                sessionCommands++;workflow=new WorkflowSession(raw,learned);
                append("assistant",tr("Your learned offline routine is ready. Review each step and confirm its result.","आपकी सीखी ऑफ़लाइन रूटीन तैयार है। हर चरण देखें और परिणाम की पुष्टि करें।"));return;
            }
        }
        if(command.kind==Command.Kind.CANCEL){cancelCloud();append("assistant",tr("Cancelled.","रोक दिया।"));return;}
        if(command.kind!=Command.Kind.UNKNOWN){sessionCommands++;review(command);return;}
        sessionUnknown++;
        if(!analysis){
            String match=RouteBook.suggest(raw,store.suggestionRoutes());
            if(match!=null){
                String target=store.routes().get(match);
                activeDialog=dialogBuilder().setTitle(tr("Similar learned route","मिलता-जुलता सीखा रूट"))
                    .setMessage(tr("Use this saved route? Review before running.","सहेजा रूट इस्तेमाल करें? चलाने से पहले देखें।")+"\n\n"+match+"\n"+target)
                    .setNegativeButton(tr("Cancel","रद्द"),null)
                    .setPositiveButton(safety("Review","देखें"),(d,w)->{
                        List<Command> saved=RouteBook.learned(match,store.routes());
                        if(saved.size()==1)review(saved.get(0));
                        else if(saved.size()>1){workflow=new WorkflowSession(match,saved);append("assistant",tr("Your learned offline routine is ready. Review each step and confirm its result.","आपकी सीखी ऑफ़लाइन रूटीन तैयार है। हर चरण देखें और परिणाम की पुष्टि करें।"));}
                    }).create();activeDialog.show();return;
            }
        }
        if(!Command.safeCloudCandidate(raw)){append("assistant",tr("This request contains potentially sensitive information. It was not sent to AI.","इस अनुरोध में संवेदनशील जानकारी हो सकती है। इसे AI को नहीं भेजा गया।"));return;}
        if(store.str("mode","Cloud").equals("Offline")){
            append("assistant",tr("I can run local commands and your taught routes. Offline chat models are not installed in this build.","मैं लोकल कमांड और आपके सिखाए रास्ते चला सकता हूँ। इस बिल्ड में ऑफ़लाइन चैट मॉडल नहीं है।"));return;
        }
        if(!CloudClient.validEndpoint(store.str("server",""))){
            append("assistant",tr("Cloud AI is not configured yet. Local commands work now. Configure the development server in Settings → AI & intelligence.","क्लाउड AI का सेटअप बाकी है। लोकल कमांड चल रहे हैं। सेटिंग्स में सर्वर कॉन्फ़िगर करें।"));return;
        }
        cloudPrompt(raw,analysis?"analyze":"respond");
    }
    void cloudPrompt(String prompt,String role){
        String server=store.str("server","");
        activeDialog=dialogBuilder().setTitle(safety("Send to cloud AI?","क्लाउड AI को भेजें?"))
            .setMessage(safety("Only the text below will be sent to your configured AI server. The server may use an external AI provider. No phone permissions are shared.\n\n","केवल नीचे का टेक्स्ट AI सर्वर को जाएगा। सर्वर बाहरी AI प्रदाता का उपयोग कर सकता है। फ़ोन की अनुमति साझा नहीं होगी।\n\n")+prompt+"\n\n"+server)
            .setNegativeButton(tr("Cancel","रद्द"),(d,w)->append("assistant",tr("Not sent.","नहीं भेजा गया।")))
            .setPositiveButton(safety("Send","भेजें"),(d,w)->askCloud(server,prompt,role)).create();
        activeDialog.show();
    }
    void askCloud(String server,String prompt,String role){
        if(!foreground||getSystemService(KeyguardManager.class).isDeviceLocked())return;
        activeCloud=true;send.setText(tr("Stop","रोकें"));updateState(tr("Thinking…","सोच रहा है…"));
        cloud.ask(server,devToken,role,prompt,replyLanguage(),(answer,ok)->{
            activeCloud=false;
            if(!foreground||!page.equals("home"))return;
            send.setText(tr("Send ↑","भेजें ↑"));updateState(modeStatus());
            append("assistant",ok?answer:tr("Cloud AI unavailable. Check AI settings or use a local command.","क्लाउड AI उपलब्ध नहीं। AI सेटिंग्स देखें या लोकल कमांड इस्तेमाल करें।")+" ("+answer+")");
            if(ok)readAnswer(answer);
        });
    }
    void cancelCloud(){if(activeCloud){cloud.cancel();activeCloud=false;if(send!=null)send.setText(tr("Send ↑","भेजें ↑"));}}
    void review(Command c){
        if(c==null)return;
        if(c.kind==Command.Kind.READ_URL){readPage(c.arg);return;}
        final WorkflowSession run=workflow;
        Intent intent;String title;
        switch(c.kind){
            case ALARM:
                intent=new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR,c.value/60).putExtra(AlarmClock.EXTRA_MINUTES,c.value%60);
                title=tr("Set alarm for ","अलार्म लगाएँ ")+String.format(Locale.ROOT,"%02d:%02d",c.value/60,c.value%60);break;
            case TIMER:
                intent=new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH,c.value*60);
                title=tr("Timer: ","टाइमर: ")+c.value+tr(" minutes"," मिनट");break;
            case WIFI:intent=new Intent(Settings.ACTION_WIFI_SETTINGS);title=tr("Open Wi-Fi settings","Wi-Fi सेटिंग्स खोलें");break;
            case BLUETOOTH:intent=new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);title=tr("Open Bluetooth settings","ब्लूटूथ सेटिंग्स खोलें");break;
            case SETTINGS:intent=new Intent(Settings.ACTION_SETTINGS);title=tr("Open system settings","सिस्टम सेटिंग्स खोलें");break;
            case DISPLAY:intent=new Intent(Settings.ACTION_DISPLAY_SETTINGS);title=tr("Open display settings","डिस्प्ले सेटिंग्स खोलें");break;
            case SOUND:intent=new Intent(Settings.ACTION_SOUND_SETTINGS);title=tr("Open sound settings","आवाज़ सेटिंग्स खोलें");break;
            case BATTERY:intent=new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS);title=tr("Open battery settings","बैटरी सेटिंग्स खोलें");break;
            case NOTIFICATIONS:intent=new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName());title=tr("Open Phonei notification settings","Phonei नोटिफिकेशन सेटिंग्स खोलें");break;
            case STORAGE:intent=new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS);title=tr("Open storage settings","स्टोरेज सेटिंग्स खोलें");break;
            case DATE_TIME:intent=new Intent(Settings.ACTION_DATE_SETTINGS);title=tr("Open date and time settings","समय सेटिंग्स खोलें");break;
            case DATA_USAGE:intent=new Intent(Settings.ACTION_DATA_USAGE_SETTINGS);title=tr("Open data usage settings","डेटा सेटिंग्स खोलें");break;
            case CAMERA:intent=new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);title=tr("Open camera","कैमरा खोलें");break;
            case CALCULATOR:intent=Intent.makeMainSelectorActivity(Intent.ACTION_MAIN,Intent.CATEGORY_APP_CALCULATOR);title=tr("Open calculator","कैलकुलेटर खोलें");break;
            case WEATHER:
                intent=new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY,"weather");
                title=tr("Open weather search on this phone","फ़ोन में मौसम खोजें");break;
            case SEARCH:
                intent=new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY,c.arg);
                title=tr("Search on this phone: ","फ़ोन पर खोजें: ")+c.arg;break;
            case URL:
                intent=new Intent(Intent.ACTION_VIEW,Uri.parse(c.arg));title=tr("Open website: ","वेबसाइट खोलें: ")+c.arg;break;
            case MAP:
                intent=new Intent(Intent.ACTION_VIEW,Uri.parse("geo:0,0?q="+Uri.encode(c.arg)));
                title=tr("Open map for ","नक्शा खोलें: ")+c.arg;break;
            case DIAL:
                intent=new Intent(Intent.ACTION_DIAL,Uri.fromParts("tel",c.arg,null));title=tr("Open dialer for ","डायलर खोलें: ")+c.arg;break;
            case SMS:
                intent=new Intent(Intent.ACTION_SENDTO,Uri.fromParts("smsto",c.arg,null)).putExtra("sms_body",c.body);
                title=tr("Preview SMS to ","SMS का पूर्वावलोकन: ")+c.arg;break;
            default:return;
        }
        String details=c.kind==Command.Kind.SMS?c.body:tr("Android will open the appropriate app. Check the result there.","Android संबंधित ऐप खोलेगा। परिणाम वहाँ देखें।");
        activeDialog=dialogBuilder().setTitle(title).setMessage("Android handoff: "+c.kind.name()+"\n\n"+details)
            .setNegativeButton(tr("Cancel","रद्द"),(d,w)->append("assistant",tr("Cancelled.","रोक दिया।")))
            .setPositiveButton(safety("Continue","आगे बढ़ें"),(d,w)->{
                if(!foreground||getSystemService(KeyguardManager.class).isDeviceLocked())return;
                if(run!=null&&(workflow!=run||run.next()!=c))return;
                try{startActivity(intent);store.observeAction(c.kind);if(run!=null)run.handedOff();append("assistant",tr("Request handed to Android. Check the other app.","अनुरोध Android को दिया। संबंधित ऐप में देखें।"));}
                catch(ActivityNotFoundException|SecurityException e){
                    if(c.kind==Command.Kind.SEARCH||c.kind==Command.Kind.WEATHER){
                        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://www.google.com/search?q="+Uri.encode(c.kind==Command.Kind.WEATHER?"weather":c.arg))));
                            append("assistant",tr("Search opened in browser.","खोज ब्राउज़र में खुली।"));return;}catch(RuntimeException ignored){}
                    }
                    if(run!=null){run.cancel();workflow=null;}
                    append("assistant",tr("No compatible app available for this request.","इस अनुरोध के लिए उपयुक्त ऐप नहीं है।"));
                }
            }).create();activeDialog.show();
    }

    void cancelReader(){if(activeReader){activeReader=false;reader.cancel();if(send!=null)send.setText(tr("Send ↑","भेजें ↑"));}}
    void readPage(String url){
        activeDialog=dialogBuilder().setTitle(safety("Read public web page?","सार्वजनिक वेब पेज पढ़ें?"))
            .setMessage(url+"\n\n"+tr("Fetch plain text on this phone. The website sees your connection; no cloud AI request is made. No login, scripts or redirected pages.","इस फ़ोन पर सादा टेक्स्ट लाएँ। वेबसाइट आपका कनेक्शन देखेगी; क्लाउड AI अनुरोध नहीं होगा। लॉगिन, स्क्रिप्ट या रीडायरेक्ट नहीं।"))
            .setNegativeButton(safety("Cancel","रद्द"),null).setPositiveButton(safety("Read","पढ़ें"),(d,w)->{
                if(!foreground||getSystemService(KeyguardManager.class).isDeviceLocked())return;
                activeReader=true;send.setText(tr("Stop","रोकें"));updateState(tr("Reading page on this phone…","इस फ़ोन पर पेज पढ़ रहा है…"));
                reader.read(url,(body,ok)->{
                    activeReader=false;if(!foreground||!page.equals("home"))return;
                    send.setText(tr("Send ↑","भेजें ↑"));updateState(modeStatus());
                    if(!ok){append("assistant",tr("Page unavailable as static public text. Try opening it in your browser.","पेज सादे सार्वजनिक टेक्स्ट में उपलब्ध नहीं। ब्राउज़र में खोलें।"));return;}
                    TextView preview=txt(body,15,fg);preview.setTextIsSelectable(true);ScrollView previewScroll=new ScrollView(this);previewScroll.addView(preview);previewScroll.setPadding(dp(16),dp(8),dp(16),dp(8));
                    activeDialog=dialogBuilder().setTitle(tr("Page text preview","पेज टेक्स्ट देखें")).setView(previewScroll)
                        .setNegativeButton(tr("Close","बंद करें"),null)
                        .setPositiveButton(safety("Prepare analysis","विश्लेषण तैयार करें"),(x,y)->{
                            draft=body.substring(0,Math.min(2000,body.length()));sharedDraft=true;go("home");
                            updateState(tr("Shared text · analysis only","साझा टेक्स्ट · केवल विश्लेषण"));
                        }).create();activeDialog.show();
                });
            }).create();activeDialog.show();
    }
    void settings(){
        base(tr("Settings","सेटिंग्स"),false);
        String[][] categories={{"appearance",tr("Language & appearance","भाषा और रूप"),tr("Theme and response language","थीम और उत्तर की भाषा")},
            {"voice",tr("Voice & wake word","आवाज़ और वेक वर्ड"),tr("Microphone, voice and wake test","माइक्रोफ़ोन, आवाज़ और परीक्षण")},
            {"ai",tr("AI & intelligence","AI और बुद्धिमत्ता"),modeStatus()},
            {"memory",tr("Memory & learning","मेमोरी और सीखना"),tr("Local chats and taught commands","लोकल चैट और सिखाए कमांड")},
            {"privacy",tr("Permissions & privacy","अनुमतियाँ और गोपनीयता"),tr("Control access and stored data","पहुँच और संग्रहित डेटा")},
            {"advanced",tr("Advanced & device","एडवांस्ड और डिवाइस"),tr("Device capability and diagnostics","डिवाइस क्षमता और जाँच")}};
        for(String[] c:categories)row(c[1],c[2],()->go(c[0]));
    }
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
            case "Cloud":return tr("Cloud","क्लाउड");
            case "Offline":return tr("Offline","ऑफ़लाइन");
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
        if(packDownloading||LanguageEngine.builtIn(code)||uiPack.version.isEmpty())return;
        String server=store.str("server","");
        if(store.str("mode","Cloud").equals("Offline")||!CloudClient.validEndpoint(server)){
            new AlertDialog.Builder(this).setMessage(tr("Connect a cloud AI server to download a language pack. Existing packs work offline.","भाषा पैक डाउनलोड करने के लिए क्लाउड AI सर्वर जोड़ें। मौजूदा पैक ऑफ़लाइन चलते हैं।")).setPositiveButton("OK",null).show();return;
        }
        activeDialog=dialogBuilder().setTitle(safety("Download UI language pack?","UI भाषा पैक डाउनलोड करें?"))
            .setMessage(LanguageEngine.name(code)+"\n\n"+safety("Only fixed public UI labels will be translated. No chats or phone data. This uses AI provider quota; download once and cache on the phone.","केवल स्थिर सार्वजनिक UI लेबल अनुवाद होंगे। चैट या फ़ोन डेटा नहीं। AI कोटा लगेगा; पैक फ़ोन पर सहेजा जाएगा।")+"\n\n"+uiPack.chunks.size()+" AI requests · "+server)
            .setNegativeButton(safety("Cancel","रद्द"),null)
            .setPositiveButton(safety("Download","डाउनलोड"),(d,w)->{if(!foreground)return;packDownloading=true;downloadPart(code,server,0,new JSONObject());}).create();activeDialog.show();
    }
    void downloadPart(String code,String server,int index,JSONObject result){
        if(!foreground||!page.equals("appearance")||!packDownloading)return;
        if(index==uiPack.chunks.size()){
            packDownloading=false;
            if(uiPack.save(code,result)){section("appearance");new AlertDialog.Builder(this).setMessage(tr("Language pack saved for offline use.","भाषा पैक ऑफ़लाइन उपयोग के लिए सहेजा गया।")).setPositiveButton("OK",null).show();}
            return;
        }
        section("appearance");
        label(content,tr("Downloading language pack…","भाषा पैक डाउनलोड हो रहा है…")+" "+(index+1)+"/"+uiPack.chunks.size(),14,muted);
        fullButton(content,tr("Cancel download","डाउनलोड रद्द करें"),false,v->{cancelPack();section("appearance");});
        cloud.ask(server,devToken,"localize",uiPack.version+":"+index,code,(answer,ok)->{
            if(!packDownloading||!foreground||!page.equals("appearance"))return;
            if(!ok||!uiPack.merge(index,answer,result)){
                packDownloading=false;setTitle("Phonei");section("appearance");new AlertDialog.Builder(this).setMessage(tr("Language pack download failed. Existing translations were not changed.","भाषा पैक डाउनलोड विफल। मौजूदा अनुवाद नहीं बदले।")).setPositiveButton("OK",null).show();return;
            }
            downloadPart(code,server,index+1,result);
        });
    }
    void cancelPack(){if(packDownloading){packDownloading=false;cloud.cancel();setTitle("Phonei");}}
    void toggle(String title,String description,String key,boolean fallback){
        LinearLayout item=vertical();Switch sw=new Switch(this);sw.setText(title);sw.setTextColor(fg);sw.setTextSize(16);sw.setChecked(store.bool(key,fallback));item.addView(sw,-1,-2);
        label(item,description,13,muted);item.setPadding(dp(6),dp(12),dp(6),dp(12));content.addView(item);rule(content);
        sw.setOnCheckedChangeListener((v,on)->{store.set(key,on);if(key.equals("personalize")&&!on){store.clearProfile();section(page);}else if(key.equals("historyEnabled")&&!on){store.clearHistory();store.set("currentChat","[]");}else if(key.equals("historyEnabled"))persist();});
    }
    void section(String name){
        page=name;
        switch(name){
            case "appearance":
                base(tr("Language & appearance","भाषा और रूप"),false);
                chooseLanguage(tr("App language","ऐप की भाषा"),"language");
                chooseLanguage(tr("AI reply language","AI उत्तर की भाषा"),"replyLanguage");
                String ui=uiLanguage();if(!LanguageEngine.builtIn(ui))row(tr("UI language pack","UI भाषा पैक"),uiPack.installed(ui)?tr("Installed","इंस्टॉल है"):tr("English fallback","अंग्रेज़ी विकल्प"),()->offerPack(ui));
                choose(tr("Theme","थीम"),"theme",new String[]{"System","Light","Dark"},"System");
                break;
            case "voice":
                base(tr("Voice & wake word","आवाज़ और वेक वर्ड"),false);
                row(tr("Local speech","लोकल स्पीच"),hasOnDeviceSpeech()?tr("On-device recognizer available","ऑन-डिवाइस पहचान उपलब्ध"):tr("Not available on this device. Typing remains available.","इस डिवाइस पर उपलब्ध नहीं। लिखकर उपयोग करें।"),()->{
                    go("home");if(hasOnDeviceSpeech())requestSpeech(false);
                });
                if(hasOnDeviceSpeech()){
                    chooseLanguage(tr("Voice language","आवाज़ की भाषा"),"voiceLang");
                    row("Hey Phonei",tr("One-shot foreground wake phrase test","फ़ोरग्राउंड वेक वर्ड टेस्ट"),()->{go("home");requestSpeech(true);});
                }
                row(tr("Train personal wake word","अपना वेक वर्ड सिखाएँ"),PersonalWake.load(store).length==3?tr("Three voice feature samples saved","तीन आवाज़ फीचर सहेजे गए"):tr("Record three samples of Hey Phonei","Hey Phonei के तीन नमूने रिकॉर्ड करें"),()->enrollWake());
                row(tr("Delete wake training","वेक प्रशिक्षण मिटाएँ"),tr("Remove voice feature samples from this device","फ़ोन से आवाज़ फीचर मिटाएँ"),()->{store.set("wakeTemplates","[]");section("voice");});
                toggle(tr("Read replies aloud","उत्तर बोलें"),tr("Uses installed non-network TTS voices when available.","उपलब्ध ऑफ़लाइन TTS आवाज़ का उपयोग।"),"tts",false);
                break;
            case "ai":
                base(tr("AI & intelligence","AI और बुद्धिमत्ता"),false);
                choose(tr("Intelligence mode","बुद्धिमत्ता मोड"),"mode",new String[]{"Cloud","Offline"},"Cloud");
                row(tr("Development AI server","डेवलपमेंट AI सर्वर"),store.str("server","Not configured"),()->serverDialog());
                label(content,tr("Local commands require no model. Optional local chat models and background wake service are not included. The trained wake detector is a foreground prototype.","लोकल कमांड को मॉडल की ज़रूरत नहीं। लोकल चैट मॉडल और बैकग्राउंड वेक सेवा नहीं हैं। सीखा वेक डिटेक्टर फ़ोरग्राउंड प्रयोग है।"),14,muted);
                break;
            case "memory":
                base(tr("Memory & learning","मेमोरी और सीखना"),false);
                toggle(tr("Keep chat history on this device","चैट इतिहास इस डिवाइस पर रखें"),tr("Off deletes saved chats. No automatic backup or upload.","बंद करने पर सहेजी गई चैट मिटेंगी। बैकअप या अपलोड नहीं।"),"historyEnabled",false);
                toggle(tr("Adaptive preferences","अपने आप पसंद सीखें"),tr("Learn language and frequent safe actions locally. No raw text or usage upload. Turning off clears learned preferences.","भाषा और अक्सर उपयोग की सुरक्षित कार्रवाई फ़ोन पर सीखें। टेक्स्ट या उपयोग अपलोड नहीं। बंद करने पर सीखी पसंद मिटेगी।"),"personalize",true);
                String learned=store.preferredLanguage();String shortcut=store.preferredShortcut();
                row(tr("Reset learned preferences","सीखी पसंद रीसेट करें"),(learned.isEmpty()?tr("Learning locally","फ़ोन पर सीख रहा है"):LanguageEngine.name(learned))+(shortcut==null?"":" · "+shortcut),()->{store.clearProfile();section("memory");});
                row(tr("Teach a command","कमांड सिखाएँ"),tr("Create an offline alias for a supported action","समर्थित कार्रवाई का ऑफ़लाइन नाम बनाएँ"),()->teachDialog());
                for(Map.Entry<String,String> e:store.routes().entrySet()){
                    String key=e.getKey();row(key,e.getValue(),()->dialogBuilder().setTitle(key).setMessage(tr("Delete this learned route?","यह सीखा कमांड हटाएँ?")).setNegativeButton(tr("Cancel","रद्द"),null).setPositiveButton(tr("Delete","हटाएँ"),(d,w)->{store.removeRoute(key);section("memory");}).show());
                }
                break;
            case "privacy":
                base(tr("Permissions & privacy","अनुमतियाँ और गोपनीयता"),false);
                row(tr("App permissions","ऐप अनुमतियाँ"),tr("Android app settings","Android ऐप सेटिंग्स"),()->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))));
                row(tr("Clear saved chats","सहेजी गई चैट मिटाएँ"),tr("Also clears current conversation","वर्तमान चैट भी मिटेगी"),()->dialogBuilder().setTitle(tr("Clear saved chats?","सहेजी गई चैट मिटाएँ?")).setNegativeButton(tr("Cancel","रद्द"),null).setPositiveButton(tr("Clear","मिटाएँ"),(d,w)->{store.clearHistory();store.set("currentChat","[]");messages=new JSONArray();}).show());
                label(content,tr("No accessibility access, contact database access, automatic telemetry or notification reading in this build. AI text is sent only after confirmation.","इस बिल्ड में एक्सेसिबिलिटी, संपर्क डेटाबेस, टेलीमेट्री या नोटिफिकेशन पढ़ना नहीं है। AI टेक्स्ट पुष्टि के बाद ही भेजा जाता है।"),14,muted);
                break;
            default:
                base(tr("Advanced & device","एडवांस्ड और डिवाइस"),false);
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
    void serverDialog(){
        LinearLayout box=vertical();box.setPadding(dp(20),dp(6),dp(20),dp(12));
        EditText endpoint=new EditText(this);endpoint.setSingleLine(true);endpoint.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);endpoint.setHint("https://ai.example.com");endpoint.setText(store.str("server",""));box.addView(endpoint);
        EditText token=new EditText(this);token.setSingleLine(true);token.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);token.setHint("Development access token");token.setText(devToken);box.addView(token);
        label(box,tr("Use your own Phonei HTTPS server. This temporary token is never stored. Do not enter a provider API key.","अपना Phonei HTTPS सर्वर उपयोग करें। अस्थायी टोकन सहेजा नहीं जाएगा। प्रदाता की API key न डालें।"),13,muted);
        AlertDialog dialog=dialogBuilder().setTitle(tr("Development server","डेवलपमेंट सर्वर")).setView(box)
            .setNegativeButton(tr("Cancel","रद्द"),null).setPositiveButton(tr("Save","सहेजें"),null).create();
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{
            String url=endpoint.getText().toString().trim(),temp=token.getText().toString().trim();
            if(!url.isEmpty()&&!CloudClient.validEndpoint(url)){endpoint.setError(tr("HTTPS origin only","केवल HTTPS origin"));return;}
            if(temp.contains("\n")||temp.contains("\r")||temp.length()>512){token.setError("Invalid token");return;}
            store.set("server",url);devToken=temp;dialog.dismiss();section("ai");
        }));dialog.show();
    }
    void teachDialog(){
        LinearLayout box=vertical();box.setPadding(dp(20),dp(6),dp(20),dp(12));
        EditText alias=new EditText(this);alias.setHint(tr("New phrase","नया वाक्य"));box.addView(alias);
        EditText target=new EditText(this);target.setHint("Open Wi-Fi settings; Open calculator");target.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);target.setMaxLines(5);box.addView(target);
        label(box,tr("Teach up to five known safe commands separated by semicolons or new lines. Each step requires review and result confirmation.","पाँच सुरक्षित कमांड तक सिखाएँ। हर चरण और परिणाम की पुष्टि आवश्यक है।"),13,muted);
        AlertDialog dialog=dialogBuilder().setTitle(tr("Teach Phonei","Phonei को सिखाएँ")).setView(box).setNegativeButton(tr("Cancel","रद्द"),null).setPositiveButton(tr("Save","सहेजें"),null).create();
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{
            String name=alias.getText().toString(),command=target.getText().toString();
            if(!store.teach(name,command)){target.setError(tr("Use a unique phrase and an existing safe command.","नया वाक्य और सुरक्षित कमांड चुनें।"));return;}
            dialog.dismiss();section("memory");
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
                    if(messages.length()>0)store.saveChat(messages);
                    messages=chat;persist();go("home");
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
        if(!hasOnDeviceSpeech()){Toast.makeText(this,tr("On-device speech unavailable. Type your command.","लोकल स्पीच उपलब्ध नहीं। लिखें।"),Toast.LENGTH_LONG).show();return;}
        if(!wakePermission())return;
        activeDialog=dialogBuilder().setTitle(safety("Train Hey Phonei?","Hey Phonei सिखाएँ?"))
            .setMessage(tr("Say the wake phrase three times, one recording at a time. Only acoustic features are stored on this phone, not raw audio. This experimental detector is not speaker authentication.","वेक वर्ड तीन बार बोलें, एक बार में एक रिकॉर्डिंग। केवल आवाज़ के फीचर फ़ोन पर सहेजेंगे, कच्ची रिकॉर्डिंग नहीं। यह प्रयोगात्मक डिटेक्टर पहचान सत्यापन नहीं है।"))
            .setNegativeButton(tr("Cancel","रद्द"),null).setPositiveButton(safety("Start","शुरू करें"),(d,w)->{go("home");enrollment.clear();captureWakeSample();}).create();activeDialog.show();
    }
    void captureWakeSample(){
        if(!foreground||getSystemService(KeyguardManager.class).isDeviceLocked())return;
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
    void startPersonalWake(){
        if(!wakePermission()||!foreground||getSystemService(KeyguardManager.class).isDeviceLocked())return;
        stopSpeech();stopReading();stopWake();
        float[][] samples=PersonalWake.load(store);if(samples.length!=3)return;
        capturingWake=true;getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(mic!=null)mic.setText(tr("Stop","रोकें"));
        updateState(tr("Listening for trained wake word · 60 seconds","सीखा वेक वर्ड सुन रहा है · 60 सेकंड"));
        personalWake.start(samples,(features,heard)->{
            if(!capturingWake||!foreground)return;
            stopWake();
            if(heard){updateState(tr("Wake phrase heard. Say a command.","वेक वर्ड सुना। कमांड बोलें।"));requestSpeech(false);}
            else updateState(tr("Wake listening ended. Tap to retry.","वेक सुनना समाप्त। फिर दबाएँ।"));
        });
    }
    void requestSpeech(boolean wakeMode){
        stopWake();stopSpeech();stopReading();
        if(!hasOnDeviceSpeech()){updateState(tr("On-device speech unavailable. Type your command.","लोकल स्पीच उपलब्ध नहीं। लिखें।"));return;}
        wake=wakeMode;
        if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},1);
        else listen(wakeMode);
    }
    @Override public void onRequestPermissionsResult(int id,String[] names,int[] values){
        super.onRequestPermissionsResult(id,names,values);
        if(id==2){Toast.makeText(this,tr("Tap wake training again after granting microphone access.","माइक्रोफ़ोन अनुमति के बाद वेक प्रशिक्षण फिर दबाएँ।"),Toast.LENGTH_SHORT).show();return;}
        if(id==1&&values.length>0&&values[0]==PackageManager.PERMISSION_GRANTED&&page.equals("home")){if(foreground)listen(wake);else pendingSpeech=true;}
        else updateState(tr("Microphone unavailable. Type a command.","माइक्रोफ़ोन नहीं मिला। लिखें।"));
    }
    void listen(boolean wakeMode){
        if(!foreground||getSystemService(KeyguardManager.class).isDeviceLocked())return;
        stopSpeech();wake=wakeMode;
        final int id=++speechId;
        try{
            speech=SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
            speech.setRecognitionListener(new RecognitionListener(){
                boolean current(){return id==speechId&&speech!=null;}
                public void onResults(Bundle b){
                    if(!current())return;
                    ArrayList<String> words=b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    stopSpeech();
                    if(words==null||words.isEmpty()){updateState(tr("No words recognized.","आवाज़ समझ नहीं आई।"));return;}
                    String phrase=words.get(0);
                    if(wakeMode){
                        if(Command.normalize(phrase).matches("hey[ ,]+(phonei|phoney|phony|phone i)|हे फोनी")){
                            updateState(tr("Wake phrase heard. Say a command.","वेक वर्ड सुना। कमांड बोलें।"));
                            // Android speech service needs time to release the first recognition session.
                            int stoppedId=speechId;
                            new Handler(Looper.getMainLooper()).postDelayed(()->{if(foreground&&page.equals("home")&&speechId==stoppedId)listen(false);},300);
                        }else updateState(tr("Wake phrase missed. Tap to retry.","वेक वर्ड नहीं मिला। फिर प्रयास करें।"));
                    }else if(page.equals("home")){input.setText(phrase);input.setSelection(input.length());updateState(tr("Check the transcript, then send.","टेक्स्ट देखकर भेजें।"));}
                }
                public void onError(int error){if(current()){stopSpeech();updateState(tr("Voice unavailable or unclear. Try typing.","आवाज़ उपलब्ध नहीं। लिखें।"));}}
                public void onReadyForSpeech(Bundle b){}public void onBeginningOfSpeech(){}public void onRmsChanged(float v){}public void onBufferReceived(byte[] b){}public void onEndOfSpeech(){}public void onPartialResults(Bundle b){}public void onEvent(int e,Bundle b){}
            });
            Intent req=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            String lang=LanguageEngine.canonical(store.str("voiceLang","Auto"));
            req.putExtra(RecognizerIntent.EXTRA_LANGUAGE,LanguageEngine.speechTag(wakeMode?"English":speechLanguage()));
            if(!wakeMode&&lang.equals("Auto")&&Build.VERSION.SDK_INT>=34)
                req.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION,true)
                   .putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,RecognizerIntent.LANGUAGE_SWITCH_BALANCED);
            speech.startListening(req);
            if(mic!=null)mic.setText(tr("Stop","रोकें"));updateState(wakeMode?tr("Say Hey Phonei, then pause…","Hey Phonei बोलकर रुकें…"):tr("Listening for one command…","एक कमांड सुन रहा है…"));
        }catch(RuntimeException e){stopSpeech();updateState(tr("Voice service unavailable.","स्पीच सर्विस उपलब्ध नहीं।"));}
    }
    void stopSpeech(){speechId++;if(speech!=null){SpeechRecognizer old=speech;speech=null;old.destroy();}if(mic!=null)mic.setText(tr("Speak","बोलें"));}
    void readAnswer(String answer){
        if(!store.bool("tts",false)||!foreground)return;
        if(tts==null){
            final int generation=++ttsGeneration;
            tts=new TextToSpeech(this,status->{ttsReady=status==TextToSpeech.SUCCESS;if(ttsReady&&generation==ttsGeneration) speakInstalled(answer);});
        }else if(ttsReady)speakInstalled(answer);
    }
    void speakInstalled(String answer){
        if(!foreground||!page.equals("home")||tts==null||getSystemService(KeyguardManager.class).isDeviceLocked())return;
        String lang=LanguageEngine.locale(LanguageEngine.detect(answer,replyLanguage().equals("Auto")?sessionLanguage:replyLanguage())).getLanguage();
        try{
            Set<Voice> voices=tts.getVoices();if(voices==null)return;
            for(Voice v:voices)if(!v.isNetworkConnectionRequired()&&v.getLocale().getLanguage().equals(lang)&&!v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)){
                if(tts.setVoice(v)==TextToSpeech.SUCCESS)tts.speak(answer,TextToSpeech.QUEUE_FLUSH,null,"reply");return;
            }
        }catch(RuntimeException ignored){}
    }
    void stopReading(){ttsGeneration++;if(tts!=null)tts.stop();}
}
