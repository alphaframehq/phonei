package com.phonei.app;

import android.app.Dialog;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.service.voice.VoiceInteractionSession;
import android.speech.*;
import android.view.View;
import android.widget.*;
import java.lang.ref.WeakReference;
import java.util.ArrayList;

/** Visible Android-owned session. Only bounded local recognition and user-reviewed draft handoff. */
final class PhoneiVoiceSession extends VoiceInteractionSession {
    private static WeakReference<PhoneiVoiceSession> current=new WeakReference<>(null);
    private final Context context;
    private final LocalStore store;
    private final UiPack uiPack;
    private final Handler main=new Handler(Looper.getMainLooper());
    private View content;
    private TextView status,livePreview;
    private final LiveSpeechDraft liveSpeechDraft=new LiveSpeechDraft();
    private EditText draft;
    private Button speak,stop,open;
    private SpeechRecognizer recognizer;
    private long generation;
    private boolean showing,pendingAuto,fromWake;
    PhoneiVoiceSession(Context context){super(context);this.context=context;store=new LocalStore(context);uiPack=new UiPack(context,store);}
    private String tr(String english,String hindi){
        String language=LanguageEngine.canonical(store.str("language","Auto"));
        if("Auto".equals(language)){String learned=store.preferredLanguage();language=!learned.isEmpty()&&uiPack.installed(learned)?learned:LanguageEngine.device();}
        return uiPack.text(language,english,hindi);
    }
    static boolean busy(){
        PhoneiVoiceSession s=current.get();return s!=null&&(s.pendingAuto||s.recognizer!=null);
    }
    static void stopWakeCapture(){
        PhoneiVoiceSession s=current.get();
        if(s!=null&&s.fromWake){s.stopRecognition();s.clear();if(s.showing)s.hide();}
    }
    static void stopAnyCapture(){
        PhoneiVoiceSession s=current.get();
        if(s!=null){s.stopRecognition();s.clear();if(s.showing)s.hide();}
    }

    private int dp(int n){return Math.round(n*context.getResources().getDisplayMetrics().density);}
    private GradientDrawable bg(int color){GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(14));return g;}
    private Button button(LinearLayout root,String text,UiDesign design,Runnable action){
        Button b=new Button(context);b.setAllCaps(false);b.setText(text);b.setTextSize(15);b.setTextColor(design.text);
        b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));b.setBackground(bg(design.elevated));
        b.setPadding(dp(12),dp(8),dp(12),dp(8));b.setOnClickListener(v->action.run());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(8);root.addView(b,lp);return b;
    }
    @Override public View onCreateContentView(){
        String theme=store.str("theme","System");
        boolean dark="Dark".equals(theme)||("System".equals(theme)&&(context.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES);
        UiDesign design=new UiDesign(dark);
        ScrollView scroll=new ScrollView(context);scroll.setBackgroundColor(design.background);
        LinearLayout root=new LinearLayout(context);root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16),dp(16),dp(16),dp(16));scroll.addView(root,new ScrollView.LayoutParams(-1,-2));
        TextView title=new TextView(context);title.setText(tr("Phonei assistant","Phonei सहायक"));title.setTextColor(design.text);title.setTextSize(24);root.addView(title,-1,-2);
        status=new TextView(context);status.setTextColor(design.secondary);status.setTextSize(15);root.addView(status,-1,-2);
        draft=new EditText(context);draft.setTextColor(design.text);draft.setHintTextColor(design.secondary);
        draft.setHint(tr("Review spoken text or type","बोला टेक्स्ट जाँचें या लिखें"));draft.setTextSize(16);draft.setMinHeight(dp(56));
        draft.setBackground(bg(design.elevated));draft.setPadding(dp(12),dp(8),dp(12),dp(8));
        draft.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(AssistantSessionGate.MAX_TEXT)});
        draft.setSaveEnabled(false);draft.setSaveFromParentEnabled(false);draft.setFreezesText(false);
        draft.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        draft.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        root.addView(draft,-1,-2);
        livePreview=new TextView(context);livePreview.setTextColor(design.text);livePreview.setTextSize(15);
        livePreview.setMaxLines(3);livePreview.setEllipsize(android.text.TextUtils.TruncateAt.END);livePreview.setVisibility(View.GONE);
        root.addView(livePreview,-1,-2);
        speak=button(root,tr("Speak","बोलें"),design,()->beginRecognition(false));
        stop=button(root,tr("Stop listening","सुनना बंद करें"),design,()->{stopRecognition();showStatus(tr("Stopped. Review or type.","सुनना बंद। जाँचें या लिखें।"));});
        open=button(root,tr("Review in Phonei","Phonei में जाँचें"),design,this::reviewDraft);
        button(root,tr("Close","बंद करें"),design,()->{stopRecognition();clear();hide();});
        content=scroll;showStatus(tr("Type or tap Speak. Nothing is sent automatically.","लिखें या Speak दबाएँ। अपने आप कुछ नहीं भेजा जाता।"));buttons(false);
        return scroll;
    }
    @Override public void onShow(Bundle args,int flags){
        super.onShow(args,flags);
        stopRecognition();clear();showing=true;current=new WeakReference<>(this);
        try{setDisabledShowContext(SHOW_WITH_ASSIST|SHOW_WITH_SCREENSHOT);}catch(RuntimeException ignored){}
        // An exported ACTION_ASSIST or system gesture is not a wake token. Only the process-local,
        // one-use token from the opted-in FGS handoff can schedule automatic one-shot recognition.
        String token=null;
        try{if(args!=null)token=args.getString(AssistantSessionGate.WAKE_KEY);}catch(RuntimeException ignored){}
        fromWake=PhoneiVoiceService.GATE.takeWake(token,SystemClock.elapsedRealtime())
            &&PhoneiVoiceService.canOfferWake(context);
        if(fromWake){
            pendingAuto=true;buttons(false);showStatus(tr("Wake phrase detected. Waiting for Android's visible session.","वेक वर्ड मिला। Android का दिखने वाला सत्र आने दें।"));
            final long id=++generation,until=SystemClock.elapsedRealtime()+3000;
            awaitVisible(id,until);
        }else{buttons(false);showStatus(tr("Type or tap Speak. Nothing is sent automatically.","लिखें या Speak दबाएँ। अपने आप कुछ नहीं भेजा जाता।"));}
    }
    private void awaitVisible(long id,long until){
        if(!showing||!pendingAuto||id!=generation)return;
        if(!PhoneiVoiceService.canOfferWake(context)){pendingAuto=false;showStatus(tr("Voice session unavailable. Type or tap Speak.","आवाज़ सत्र उपलब्ध नहीं। लिखें या Speak दबाएँ।"));buttons(false);return;}
        if(windowVisible()){pendingAuto=false;beginRecognition(true);return;}
        if(SystemClock.elapsedRealtime()>=until){pendingAuto=false;showStatus(tr("Android did not display a usable voice session. Tap Speak when visible.","Android ने उपयोगी आवाज़ सत्र नहीं दिखाया। दिखने पर Speak दबाएँ।"));buttons(false);return;}
        main.postDelayed(()->awaitVisible(id,until),100);
    }
    private boolean windowVisible(){
        Dialog w=getWindow();PowerManager pm=context.getSystemService(PowerManager.class);
        return showing&&content!=null&&content.isAttachedToWindow()&&content.isShown()&&content.hasWindowFocus()
            &&w!=null&&w.isShowing()&&pm!=null&&pm.isInteractive();
    }
    private boolean allowed(){
        return AssistantSessionGate.captureAllowed(PhoneiVoiceService.selected(context),windowVisible(),
            PhoneiVoiceService.unlocked(context),BackgroundWakeService.micAllowed(context),
            PhoneiVoiceService.localSpeech(context),BackgroundWakeService.active()||PhoneiVoiceService.activityMicBusy());
    }
    private void beginRecognition(boolean automatic){
        stopRecognition();
        if(!allowed()||(automatic&&!PhoneiVoiceService.optedIn(context))){
            showStatus(tr("Local speech not available here. Unlock, allow the microphone, stop other listening, or type.","लोकल स्पीच यहाँ उपलब्ध नहीं। अनलॉक करें, माइक्रोफ़ोन अनुमति दें, अन्य सुनना बंद करें या लिखें।"));buttons(false);return;
        }
        final long id=++generation;
        liveSpeechDraft.begin(id);
        try{
            recognizer=SpeechRecognizer.createOnDeviceSpeechRecognizer(context);
            recognizer.setRecognitionListener(new RecognitionListener(){
                boolean live(){return recognizer!=null&&generation==id&&allowed()&&(!automatic||PhoneiVoiceService.optedIn(context));}
                @Override public void onReadyForSpeech(Bundle params){if(live())showStatus(tr("Listening locally. Review before sending.","लोकल सुन रहा है। भेजने से पहले जाँचें।"));}
                @Override public void onBeginningOfSpeech(){}
                @Override public void onRmsChanged(float rms){}
                @Override public void onBufferReceived(byte[] bytes){}
                @Override public void onEndOfSpeech(){if(live())showStatus(tr("Processing locally…","लोकल प्रोसेस हो रहा है…"));}
                @Override public void onError(int error){if(generation==id){stopRecognition();showStatus(tr("Local speech unavailable. Type or tap Speak again.","लोकल स्पीच उपलब्ध नहीं। लिखें या Speak फिर दबाएँ।"));}}
                @Override public void onResults(Bundle results){
                    if(!live())return;
                    ArrayList<String> values=results==null?null:results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String phrase=values==null||values.isEmpty()?null:values.get(0);
                    String completed=liveSpeechDraft.finish(id,phrase,draft.getText().toString());
                    stopRecognition();
                    if(completed!=null&&windowVisible()&&PhoneiVoiceService.unlocked(context)&&BackgroundWakeService.micAllowed(context)){
                        draft.setText(completed);draft.setSelection(draft.length());
                        showStatus(tr("Review or edit the text. Nothing has been sent.","टेक्स्ट जाँचें या बदलें। कुछ नहीं भेजा गया।"));
                    }else showStatus(tr("Local speech unavailable. Type or tap Speak again.","लोकल स्पीच उपलब्ध नहीं। लिखें या Speak फिर दबाएँ।"));
                }
                @Override public void onPartialResults(Bundle partial){
                    if(!live())return;
                    ArrayList<String> values=partial==null?null:partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String phrase=values==null||values.isEmpty()?"":values.get(0);
                    if(liveSpeechDraft.partial(id,phrase))showPreview();
                }
                @Override public void onEvent(int event,Bundle params){}
            });
            Intent request=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE,localLanguage()).putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true);
            buttons(true);showStatus(tr("Starting local speech…","लोकल स्पीच शुरू हो रही है…"));recognizer.startListening(request);
            guard(id,SystemClock.elapsedRealtime()+AssistantSessionGate.MAX_RECOGNITION,automatic);
        }catch(RuntimeException failed){stopRecognition();showStatus(tr("Local speech unavailable. Type or tap Speak again.","लोकल स्पीच उपलब्ध नहीं। लिखें या Speak फिर दबाएँ।"));}
    }
    private String localLanguage(){
        String chosen=LanguageEngine.canonical(new LocalStore(context).str("voiceLang","Auto"));
        if("Auto".equals(chosen))chosen=LanguageEngine.device();
        return LanguageEngine.locale(chosen).toLanguageTag();
    }
    private void guard(long id,long until,boolean automatic){
        if(recognizer==null||generation!=id)return;
        if(!allowed()||(automatic&&!PhoneiVoiceService.optedIn(context))){
            stopRecognition();clear();showStatus(tr("Speech stopped when the visible session or permission changed.","दिखने वाला सत्र या अनुमति बदलने पर सुनना बंद हुआ।"));return;
        }
        if(SystemClock.elapsedRealtime()>=until){stopRecognition();showStatus(tr("Speech timed out. Type or tap Speak again.","सुनने का समय पूरा हुआ। लिखें या Speak फिर दबाएँ।"));return;}
        main.postDelayed(()->guard(id,until,automatic),200);
    }
    private void reviewDraft(){
        if(!windowVisible()||!PhoneiVoiceService.selected(context)||!PhoneiVoiceService.unlocked(context)||draft==null)return;
        stopRecognition();
        String token=PhoneiVoiceService.GATE.offerDraft(draft.getText().toString(),SystemClock.elapsedRealtime());
        if(token==null){showStatus(tr("Type or speak before reviewing.","जाँचने से पहले लिखें या बोलें।"));return;}
        main.postDelayed(()->PhoneiVoiceService.GATE.clearDraft(token),AssistantSessionGate.DRAFT_TTL);
        try{
            // The actual recognized or typed text NEVER enters an exported Intent. MainActivity
            // retrieves the one-use process-local draft and keeps its usual replace/send approvals.
            startAssistantActivity(new Intent(context,MainActivity.class).setAction(AssistantSessionGate.DRAFT_ACTION)
                .putExtra(AssistantSessionGate.DRAFT_KEY,token).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP));
            clear();hide();
        }catch(RuntimeException unavailable){PhoneiVoiceService.GATE.clearDraft(token);showStatus(tr("Android could not open Phonei. Copy or review the text here.","Android Phonei नहीं खोल सका। टेक्स्ट यहाँ कॉपी या जाँचें।"));}
    }
    private void stopRecognition(){
        generation++;pendingAuto=false;liveSpeechDraft.stop();showPreview();
        SpeechRecognizer old=recognizer;recognizer=null;
        if(old!=null){try{old.cancel();}catch(RuntimeException ignored){}try{old.destroy();}catch(RuntimeException ignored){}}
        buttons(false);
    }
    private void buttons(boolean running){
        if(speak!=null)speak.setEnabled(!running&&!pendingAuto);
        if(stop!=null)stop.setEnabled(running||pendingAuto);
        if(open!=null)open.setEnabled(!running&&!pendingAuto);
    }
    private void showPreview(){
        if(livePreview==null)return;
        String text=liveSpeechDraft.preview();
        livePreview.setText(text);livePreview.setVisibility(text.isEmpty()?View.GONE:View.VISIBLE);
    }
    private void showStatus(String message){if(status!=null)status.setText(message);}
    private void clear(){if(draft!=null)draft.setText("");}
    @Override public void onHide(){showing=false;stopRecognition();clear();fromWake=false;super.onHide();}
    @Override public void onDestroy(){showing=false;stopRecognition();clear();if(current.get()==this)current=new WeakReference<>(null);super.onDestroy();}
    @Override public void onCloseSystemDialogs(){stopRecognition();clear();super.onCloseSystemDialogs();}
}
