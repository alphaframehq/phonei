package com.phonei.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.AtomicFile;
import java.io.*;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;

/** Explicit single-document SAF import; only verified data is cached, never activated. */
final class OfflinePackController implements AutoCloseable {
    static final int REQUEST=9132;
    private final MainActivity activity;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private OfflinePackManager manager;
    private volatile List<OfflinePackVerifier.Feature> active=Collections.emptyList();
    private AlertDialog dialog;
    private boolean awaitingPicker,closed;
    private long generation;
    private OfflinePackVerifier.Pack pending;
    private String pendingNotice;
    private ReadJob readJob;
    OfflinePackController(MainActivity activity){this.activity=activity;}
    private String t(String en,String hi){return activity.safety(en,hi);}
    private boolean foreground(){return !closed&&activity.foreground&&!activity.isFinishing()&&!activity.isDestroyed();}
    private boolean trusted(){
        return OfflinePackVerifier.devTrustEnabled(activity.getPackageName(),
            (activity.getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)!=0);
    }
    private synchronized OfflinePackManager manager(){
        if(manager==null){
            OfflinePackVerifier verifier=new OfflinePackVerifier(OfflinePackVerifier.trustForBuild(activity.getPackageName(),
                (activity.getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)!=0),Build.VERSION.SDK_INT);
            manager=new OfflinePackManager(verifier,new PrivateStorage(new File(activity.getFilesDir(),"offline-pack-state-v1")));
        }
        return manager;
    }
    private void dismiss(){if(dialog!=null){dialog.dismiss();dialog=null;}}
    private void clearActive(){active=Collections.emptyList();}
    private void loadActive(OfflinePackManager.Status status){
        active=foreground()&&trusted()&&status!=null&&status.active&&status.current!=null
            ?status.current.features:Collections.emptyList();
    }
    /** Already reverified data snapshot; only the offline host router may use it. */
    List<OfflinePackVerifier.Feature> activeFeatures(){return foreground()&&trusted()?active:Collections.emptyList();}
    OfflineSkillRouter.Decision route(String raw,boolean external){return OfflineSkillRouter.route(raw,external,activeFeatures());}
    private void refreshActive(){
        if(!foreground()||!trusted()){clearActive();return;}
        final long ticket=generation;
        worker.execute(()->{
            OfflinePackManager.Status status=null;
            try{status=manager().status();}catch(IOException|RuntimeException ignored){}
            OfflinePackManager.Status result=status;
            activity.runOnUiThread(()->{if(foreground()&&ticket==generation)loadActive(result);});
        });
    }
    void show(){
        if(!foreground())return;
        cancelRead();pending=null;pendingNotice=null;dismiss();final long ticket=++generation;
        // A production anchor is not provisioned and this build never trusts a
        // development fixture key without BOTH exact package and debuggable flag.
        if(!trusted()){
            clearActive();dialog=activity.dialogBuilder().setTitle(t("Offline pack manager","ऑफ़लाइन पैक प्रबंधक"))
                .setMessage(t("Production signing trust is not provisioned. Import is unavailable. Built-in offline features are unchanged; no imported model is active.",
                    "प्रोडक्शन हस्ताक्षर की विश्वसनीय कुंजी उपलब्ध नहीं है। इम्पोर्ट उपलब्ध नहीं है। बिल्ट-इन ऑफ़लाइन फ़ीचर नहीं बदले हैं; कोई इम्पोर्ट किया मॉडल सक्रिय नहीं है।"))
                .setNegativeButton(t("Close","बंद करें"),null).create();dialog.show();return;
        }
        worker.execute(()->{
            OfflinePackManager.Status status=null;
            try{status=manager().status();}catch(IOException|RuntimeException ignored){}
            OfflinePackManager.Status result=status;
            activity.runOnUiThread(()->{if(foreground()&&ticket==generation)showStatus(result,null);});
        });
    }
    private void showStatus(OfflinePackManager.Status status,String notice){
        if(!foreground())return;
        dismiss();
        loadActive(status);
        String text=(notice==null?"":notice+"\n\n")+t("Development fixture trust only. A verified pack can supplement built-in offline settings suggestions only after explicit activation. Never an automatic action or chat model.",
            "केवल डेवलपमेंट परीक्षण कुंजी विश्वसनीय है। स्पष्ट सक्रियण के बाद ही सत्यापित पैक बिल्ट-इन ऑफ़लाइन सेटिंग सुझावों में मदद करेगा। स्वतः कार्रवाई या चैट मॉडल नहीं।");
        android.widget.LinearLayout content=activity.vertical();
        content.setPadding(activity.dp(18),activity.dp(8),activity.dp(18),activity.dp(12));
        if(status==null){
            text+="\n\n"+t("Pack storage could not be verified. No import, activation or rollback will be attempted.","पैक स्टोरेज की पुष्टि नहीं हुई। इम्पोर्ट, सक्रियण या रोलबैक नहीं होगा।");
        }else{
            text+="\n\n"+(status.current==null?t("No verified pack cached.","कोई सत्यापित पैक कैश नहीं है।"):
                (status.active?t("Active verified skill data","सक्रिय सत्यापित कौशल डेटा"):t("Verified cached pack · not active","सत्यापित कैश पैक · सक्रिय नहीं"))+": "+status.current.id+" · v"+status.current.version
                    +" · "+status.current.features.size()+" "+t("data rows","डेटा पंक्तियाँ"));
            text+="\n"+t("Highest accepted version","अधिकतम स्वीकृत संस्करण")+": "+status.highWater;
            if(status.previous!=null)text+="\n"+t("Previous verified version","पिछला सत्यापित संस्करण")+": "+status.previous.version;
        }
        activity.label(content,text,14,activity.fg);
        if(status!=null){
            activity.fullButton(content,t("Choose signed pack","हस्ताक्षरित पैक चुनें"),true,v->choose());
            if(status.current!=null){
                if(status.active)activity.fullButton(content,t("Deactivate signed suggestions","हस्ताक्षरित सुझाव बंद करें"),false,v->deactivate());
                else activity.fullButton(content,t("Activate verified suggestions","सत्यापित सुझाव सक्रिय करें"),false,v->reviewActivation(status.current));
            }
            if(status.previous!=null)activity.fullButton(content,t("Roll back previous","पिछला संस्करण लौटाएँ"),false,v->reviewRollback(status));
        }
        android.widget.ScrollView scroll=new android.widget.ScrollView(activity);scroll.addView(content);
        dialog=activity.dialogBuilder().setTitle(t("Offline pack manager","ऑफ़लाइन पैक प्रबंधक"))
            .setView(scroll).setNegativeButton(t("Close","बंद करें"),null).create();dialog.show();
    }
    private void choose(){
        if(!foreground()||!trusted()||awaitingPicker)return;
        cancelRead();pending=null;pendingNotice=null;generation++;dismiss();
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        awaitingPicker=true;
        try{activity.startActivityForResult(intent,REQUEST);}
        catch(RuntimeException e){awaitingPicker=false;notice(t("Document picker unavailable.","दस्तावेज़ चयन उपलब्ध नहीं है।"));}
    }
    boolean onActivityResult(int request,int result,Intent data){
        if(request!=REQUEST)return false;
        if(closed||!awaitingPicker)return true; // no unsolicited or recreated Activity import
        awaitingPicker=false;
        if(result!=Activity.RESULT_OK||data==null||data.getData()==null){
            notice(t("No pack selected.","कोई पैक नहीं चुना गया।"));return true;
        }
        final Uri selected=data.getData();
        if(!trusted()||!"content".equals(selected.getScheme())
            ||(data.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION)==0||data.getClipData()!=null&&data.getClipData().getItemCount()>1){
            notice(t("Only one readable document may be selected.","केवल एक पढ़ने योग्य दस्तावेज़ चुनें।"));return true;
        }
        final long ticket=++generation;
        ReadJob job=new ReadJob();readJob=job;
        job.timeout=()->{
            if(closed||ticket!=generation||readJob!=job)return;
            generation++;cancelRead();notice(t("Document read timed out. Nothing was installed.","दस्तावेज़ पढ़ने का समय समाप्त हुआ। कुछ इंस्टॉल नहीं हुआ।"));
        };
        main.postDelayed(job.timeout,20000);
        job.future=worker.submit(()->{
            OfflinePackVerifier.Pack pack=null;
            try{
                ParcelFileDescriptor file=activity.getContentResolver().openFileDescriptor(selected,"r",job.signal);
                if(file==null)throw new IOException("Missing document");
                try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(file)){
                    job.attach(in);
                    // SAF grants the selected URI only. No path traversal, persistable
                    // grant, storage permission, download or content upload.
                    byte[] bytes=OfflinePackVerifier.readBounded(in,OfflinePackVerifier.MAX_PACK);
                    if(!job.cancelled)pack=manager().preview(bytes);
                }finally{job.detach();}
            }catch(IOException|RuntimeException ignored){}
            OfflinePackVerifier.Pack verified=pack;
            activity.runOnUiThread(()->{
                if(closed||ticket!=generation||job.cancelled)return;
                readJob=null;main.removeCallbacks(job.timeout);
                if(verified==null)notice(t("Pack rejected: signature, format, compatibility or version was not verified.","पैक अस्वीकृत: हस्ताक्षर, प्रारूप, संगतता या संस्करण सत्यापित नहीं हुआ।"));
                else{pending=verified;resume();}
            });
        });
        return true;
    }
    void resume(){
        if(!foreground())return;
        refreshActive();
        if(pending!=null){
            OfflinePackVerifier.Pack pack=pending;pending=null;reviewInstall(pack);
        }else if(pendingNotice!=null){
            String text=pendingNotice;pendingNotice=null;showNotice(text);
        }
    }
    private void notice(String text){pendingNotice=text;resume();}
    private void showNotice(String text){
        if(!foreground())return;
        dismiss();dialog=activity.dialogBuilder().setTitle(t("Offline pack manager","ऑफ़लाइन पैक प्रबंधक"))
            .setMessage(text).setPositiveButton(t("View pack status","पैक स्थिति देखें"),(d,w)->show())
            .setNegativeButton(t("Close","बंद करें"),null).create();dialog.show();
    }
    private void reviewInstall(OfflinePackVerifier.Pack pack){
        if(!foreground()||!trusted())return;
        dismiss();dialog=activity.dialogBuilder().setTitle(t("Cache this verified pack?","यह सत्यापित पैक कैश करें?"))
            .setMessage(pack.id+"\n"+t("Version","संस्करण")+" "+pack.version+" · "+t("Schema","स्कीमा")+" "+pack.schema
                +"\n"+pack.features.size()+" "+t("validated data rows","सत्यापित डेटा पंक्तियाँ")
                +"\nSHA-256 "+pack.sha256+"\n"+t("Development fixture signature. This stores data only. It will NOT activate a model, run an action or change permissions.",
                    "डेवलपमेंट परीक्षण हस्ताक्षर। केवल डेटा रखा जाएगा। कोई मॉडल सक्रिय नहीं होगा, कार्रवाई नहीं चलेगी और अनुमतियाँ नहीं बदलेंगी।"))
            .setNegativeButton(t("Cancel","रद्द"),null)
            .setPositiveButton(t("Install verified data","सत्यापित डेटा इंस्टॉल करें"),(d,w)->install(pack)).create();dialog.show();
    }
    private void install(OfflinePackVerifier.Pack pack){
        if(!foreground()||!trusted())return;
        clearActive();final long ticket=++generation;
        worker.execute(()->{
            OfflinePackManager.Status status=null;
            try{status=manager().install(pack);}catch(IOException|RuntimeException ignored){}
            OfflinePackManager.Status result=status;
            activity.runOnUiThread(()->{if(foreground()&&ticket==generation)showStatus(result,result==null?
                t("Pack could not be installed; no data was activated.","पैक इंस्टॉल नहीं हुआ; कोई डेटा सक्रिय नहीं है।"):
                t("Verified data cached. Not active.","सत्यापित डेटा कैश हुआ। सक्रिय नहीं है।"));});
        });
    }
    private void reviewRollback(OfflinePackManager.Status expected){
        if(!foreground()||!trusted()||expected.previous==null||expected.current==null)return;
        dismiss();dialog=activity.dialogBuilder().setTitle(t("Roll back verified cache?","सत्यापित कैश वापस करें?"))
            .setMessage("v"+expected.current.version+" → v"+expected.previous.version+"\n\n"
                +t("Restore only the previously verified package. Highest accepted version remains unchanged. The restored version will be inactive until separately reviewed and activated.",
                    "केवल पिछला सत्यापित पैक लौटाएँ। अधिकतम स्वीकृत संस्करण नहीं बदलेगा। लौटाया संस्करण अलग समीक्षा और सक्रियण तक सक्रिय नहीं होगा।"))
            .setNegativeButton(t("Cancel","रद्द"),null).setPositiveButton(t("Roll back","वापस करें"),(d,w)->rollback(expected)).create();dialog.show();
    }
    private void rollback(OfflinePackManager.Status expected){
        if(!foreground()||!trusted())return;
        clearActive();final long ticket=++generation;
        worker.execute(()->{
            OfflinePackManager.Status status=null;
            try{status=manager().rollback(expected.current.version,expected.previous.version);}catch(IOException|RuntimeException ignored){}
            OfflinePackManager.Status result=status;
            activity.runOnUiThread(()->{if(foreground()&&ticket==generation)showStatus(result,result==null?
                t("Rollback not completed.","रोलबैक पूरा नहीं हुआ।"):t("Previous verified cache restored. Not active.","पिछला सत्यापित कैश लौटाया। सक्रिय नहीं है।"));});
        });
    }
    private void reviewActivation(OfflinePackVerifier.Pack pack){
        if(!foreground()||!trusted()||pack==null)return;
        dismiss();dialog=activity.dialogBuilder().setTitle(t("Activate this verified skill data?","यह सत्यापित कौशल डेटा सक्रिय करें?"))
            .setMessage(pack.id+" · v"+pack.version+"\nSHA-256 "+pack.sha256+"\n\n"+
                t("This synthetic development pack can add evidence only for existing reviewed offline settings suggestions. Exact commands, privacy, negation, ambiguity and permissions stay unchanged. No automatic action. Updating or rolling back turns it off.",
                    "यह डेवलपमेंट परीक्षण पैक केवल मौजूदा समीक्षा वाले ऑफ़लाइन सेटिंग सुझावों में मदद कर सकता है। सटीक कमांड, गोपनीयता, नकार, अस्पष्टता और अनुमतियाँ नहीं बदलेंगी। स्वतः कार्रवाई नहीं। अपडेट या रोलबैक इसे बंद करेगा।"))
            .setNegativeButton(t("Cancel","रद्द"),null).setPositiveButton(t("Activate suggestions","सुझाव सक्रिय करें"),(d,w)->activate(pack)).create();dialog.show();
    }
    private void activate(OfflinePackVerifier.Pack pack){
        if(!foreground()||!trusted())return;
        clearActive();final long ticket=++generation;
        worker.execute(()->{
            OfflinePackManager.Status status=null;
            try{status=manager().activate(pack.version,pack.sha256);}catch(IOException|RuntimeException ignored){}
            OfflinePackManager.Status result=status;
            activity.runOnUiThread(()->{if(foreground()&&ticket==generation)showStatus(result,result==null?
                t("Activation not completed.","सक्रियण पूरा नहीं हुआ।"):t("Verified offline suggestion data enabled. Fresh review still required.","सत्यापित ऑफ़लाइन सुझाव डेटा सक्रिय है। नई समीक्षा अभी भी ज़रूरी है।"));});
        });
    }
    private void deactivate(){
        if(!foreground()||!trusted())return;
        dismiss();clearActive();final long ticket=++generation;
        worker.execute(()->{
            OfflinePackManager.Status status=null;
            try{status=manager().deactivate();}catch(IOException|RuntimeException ignored){}
            OfflinePackManager.Status result=status;
            activity.runOnUiThread(()->{if(foreground()&&ticket==generation)showStatus(result,result==null?
                t("Deactivation could not be saved. Current in-memory data is off.","बंद करने की स्थिति सहेजी नहीं गई। इस समय मेमोरी का डेटा बंद है।"):t("Signed suggestions disabled. Built-in skills unchanged.","हस्ताक्षरित सुझाव बंद। बिल्ट-इन कौशल नहीं बदले।"));});
        });
    }
    void pause(){
        generation++;clearActive();dismiss();cancelRead();pending=null;pendingNotice=null;
        // A system picker started by the explicit button may return after pause.
        // No unconfirmed import is retained across activity recreation.
    }
    private void cancelRead(){ReadJob old=readJob;readJob=null;if(old!=null){if(old.timeout!=null)main.removeCallbacks(old.timeout);old.cancel();}}
    @Override public void close(){closed=true;awaitingPicker=false;pause();worker.shutdownNow();}
    private static final class ReadJob {
        final CancellationSignal signal=new CancellationSignal();volatile boolean cancelled;
        volatile Future<?> future;Runnable timeout;private InputStream open;
        synchronized void attach(InputStream stream)throws IOException{if(cancelled)throw new IOException("Cancelled");open=stream;}
        synchronized void detach(){open=null;}
        void cancel(){
            cancelled=true;Future<?> f=future;if(f!=null)f.cancel(true);
            InputStream stream; synchronized(this){stream=open;open=null;}
            new Thread(()->{try{signal.cancel();}catch(RuntimeException ignored){}
                if(stream!=null)try{stream.close();}catch(IOException ignored){}},"offline-pack-close").start();
        }
    }
    /** AtomicFile performs fsync and rename beneath app-private storage. No paths from packs. */
    private static final class PrivateStorage implements OfflinePackManager.Storage {
        private final File path;private final AtomicFile file;
        PrivateStorage(File path){this.path=path;file=new AtomicFile(path);}
        @Override public synchronized byte[] read()throws IOException{
            try(FileInputStream input=file.openRead()){
                return OfflinePackVerifier.readBounded(input,OfflinePackManager.MAX_STATE);
            }catch(FileNotFoundException e){
                if(!path.exists()&&!new File(path.getPath()+".bak").exists()&&!new File(path.getPath()+".new").exists())return null;
                throw e;
            }
        }
        @Override public synchronized void writeAtomic(byte[] state)throws IOException{
            FileOutputStream output=null;
            try{
                output=file.startWrite();output.write(state);file.finishWrite(output);output=null;
                // AtomicFile's platform finish may log rather than throw on some IO
                // failures. Read back the exact committed state before reporting success.
                if(!Arrays.equals(state,read()))throw new IOException("Pack state did not commit");
            }catch(IOException|RuntimeException e){if(output!=null)file.failWrite(output);throw new IOException("Pack state unavailable",e);}
        }
    }
}
