package com.phonei.app;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.*;
import android.speech.*;
import android.view.*;
import android.widget.*;
import java.util.*;

public class MainActivity extends Activity implements RecognitionListener {
    EditText input;
    TextView status;
    Button mic;
    AlertDialog confirmation;
    boolean wake;
    SpeechRecognizer speech;
    LinearLayout column;
    int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    TextView line(TextView v,String label,int size,int color){
        v.setText(label);
        v.setTextSize(size);
        v.setTextColor(color);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.bottomMargin=dp(12);
        column.addView(v,lp);
        return v;
    }
    Button button(String label,boolean primary,View.OnClickListener click){
        Button b=new Button(this);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER_VERTICAL | (primary?Gravity.CENTER_HORIZONTAL:Gravity.START));
        b.setPadding(dp(18),dp(12),dp(18),dp(12));
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(primary?0xff166859:0xffe3f0eb);
        bg.setCornerRadius(dp(16));
        b.setBackground(bg);
        b.setOnClickListener(click);
        line(b,label,16,primary?Color.WHITE:0xff104f44);
        return b;
    }
    public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView root=new ScrollView(this);
        root.setBackgroundColor(0xfff6faf8);
        root.setOnApplyWindowInsetsListener((v,i)->{
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            return i;
        });
        column=new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(24),dp(30),dp(24),dp(24));
        root.addView(column);
        setContentView(root);
        line(new TextView(this),"Phonei",34,0xff12332e).setTypeface(Typeface.DEFAULT_BOLD);
        status=line(new TextView(this),"What would you like to do?",19,0xff355c55);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        input=new EditText(this);
        line(input,"",18,0xff163c35);
        input.setHint("Type a command");
        input.setMaxLines(4);
        button("Review command",true,v->review());
        button("Cancel command / रद्द करें",false,v->cancelCommand());
        if(Build.VERSION.SDK_INT>=31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)){
            mic=button("Speak offline",false,v->{
                if(speech!=null){stop();status.setText("Stopped");return;}
                wake=false;
                if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},1);
                else listen();
            });
            button("Test ‘Hey Phonei’ once",false,v->{
                stop();
                wake=true;
                if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},1);
                else listen();
            });
        }
        line(new TextView(this),"Try a command",15,0xff355c55);
        for(String example:new String[]{"Subah 7 baje ka alarm lagao","५ मिनट का टाइमर लगाओ","Calculator kholo","Open Wi-Fi settings"})
            button(example,false,v->{stop(); input.setText(example);status.setText("Tap Review to check this command.");});
    }
    void cancelCommand(){
        stop();
        input.setText("");
        status.setText("Cancelled. No request sent. / अनुरोध रद्द हुआ।");
    }
    void review(){
        stop();
        Command c=Command.parse(input.getText().toString());
        Intent intent;
        String label;
        switch(c.kind){
            case ALARM:
                intent=new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR,c.value/60).putExtra(AlarmClock.EXTRA_MINUTES,c.value%60);
                label=String.format(Locale.ROOT,"Set alarm / अलार्म लगाएँ · %02d:%02d (%d:%02d %s)?",
                    c.value/60,c.value%60,(c.value/60+11)%12+1,c.value%60,c.value<720?"AM":"PM"); break;
            case TIMER:
                intent=new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH,c.value*60);
                label="Start timer / टाइमर शुरू करें · "+c.value+" min?";break;
            case CALCULATOR:
                intent=Intent.makeMainSelectorActivity(Intent.ACTION_MAIN,Intent.CATEGORY_APP_CALCULATOR);
                label="Open calculator? / कैलकुलेटर खोलें?";break;
            case WIFI:
                intent=new Intent(Settings.ACTION_WIFI_SETTINGS);label="Open Wi-Fi settings? / वाई-फाई सेटिंग्स खोलें?";break;
            case CANCEL: cancelCommand();return;
            case ASK_PERIOD:
                String time=String.format(Locale.ROOT,"%d:%02d",c.value/60,c.value%60);
                status.setText("AM या PM? Add AM or PM, e.g. alarm "+time+" AM or alarm "+time+" PM.");
                return;
            case ASK_DURATION:
                status.setText("कितने मिनट? Include units, e.g. timer 5 min (1–180 min).");return;
            default: status.setText("एक कमांड लिखें। Try one example below. Timers accept 1–180 min.");return;
        }
        confirmation=new AlertDialog.Builder(this).setTitle(label)
            .setMessage(input.getText().toString())
            .setNegativeButton("Cancel / रद्द",(d,w)->cancelCommand())
            .setOnCancelListener(d->cancelCommand())
            .setNeutralButton("Edit / बदलें",(d,w)->input.requestFocus())
            .setPositiveButton("Confirm / हाँ",(d,w)->{
                if(d!=confirmation) return;
                confirmation=null;
                if(getSystemService(KeyguardManager.class).isDeviceLocked()){
                    status.setText("Device locked. Unlock and review again.");return;
                }
                try {
                    startActivity(intent);
                    input.setText("");
                    status.setText("Request handed to Android. Check the result in the other app.");
                } catch(ActivityNotFoundException|SecurityException e){
                    status.setText("No available app for this request. Check installed apps or try again.");
                }
            }).show();
    }
    public void onRequestPermissionsResult(int id,String[] names,int[] results){
        if(id==1 && results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED) listen();
        else status.setText("Microphone unavailable. Type a command.");
    }
    void listen(){
        if(Build.VERSION.SDK_INT<31)return;
        try {
            speech=SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
            speech.setRecognitionListener(this);
            mic.setText("Stop listening");
            status.setText(wake?"Say Hey Phonei, then pause…":"Listening for one command…");
            speech.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM));
        } catch(RuntimeException e){onError(-1);}
    }
    void stop(){
        if(speech!=null){SpeechRecognizer old=speech;speech=null;old.destroy();mic.setText("Speak offline");}
    }
    protected void onPause(){
        if(confirmation!=null){
            confirmation.dismiss();
            confirmation=null;
            status.setText("Review again to continue. / फिर से जाँचें।");
        }
        if(speech!=null)status.setText("Stopped");
        stop();
        super.onPause();
    }
    public void onResults(Bundle b){
        if(speech==null)return;
        ArrayList<String> words=b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if(words==null||words.isEmpty()){onError(-1);return;}
        stop();
        if(wake){
            wake=false;
            String phrase=words.get(0).trim().toLowerCase(Locale.ROOT);
            if(phrase.matches("hey[ ,]+(phonei|phoney|phony|phone i)|हे फोनी")){
                listen();
            } else status.setText("Wake phrase missed. Tap to try again.");
            return;
        }
        input.setText(words.get(0));status.setText("Check the text before continuing.");
    }
    public void onError(int code){stop();status.setText("Voice unavailable or unclear. Try typing.");}
    public void onReadyForSpeech(Bundle b){}
    public void onBeginningOfSpeech(){}
    public void onRmsChanged(float rms){}
    public void onBufferReceived(byte[] b){}
    public void onEndOfSpeech(){}
    public void onPartialResults(Bundle b){}
    public void onEvent(int e,Bundle b){}
}
