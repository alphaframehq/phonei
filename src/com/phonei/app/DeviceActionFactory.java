package com.phonei.app;

import android.app.SearchManager;
import android.content.Intent;
import android.net.Uri;
import android.provider.*;
import java.util.Locale;

/** Builds only typed, reviewed native handoffs; does not start activities. */
final class DeviceActionFactory {
    interface Translate { String label(String english,String hindi); }
    static final class Action {
        final Intent intent;final String title;
        Action(Intent intent,String title){this.intent=intent;this.title=title;}
    }
    static Action create(Command c,String packageName,Translate translate){
        Intent intent;String title;
        switch(c.kind){
            case ALARM:
                intent=new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR,c.value/60).putExtra(AlarmClock.EXTRA_MINUTES,c.value%60);
                title=translate.label("Set alarm for ","अलार्म लगाएँ ")+String.format(Locale.ROOT,"%02d:%02d",c.value/60,c.value%60);break;
            case TIMER:
                intent=new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH,c.value*60);
                title=translate.label("Timer: ","टाइमर: ")+c.value+translate.label(" minutes"," मिनट");break;
            case WIFI:intent=new Intent(Settings.ACTION_WIFI_SETTINGS);title=translate.label("Open Wi-Fi settings","Wi-Fi सेटिंग्स खोलें");break;
            case BLUETOOTH:intent=new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);title=translate.label("Open Bluetooth settings","ब्लूटूथ सेटिंग्स खोलें");break;
            case SETTINGS:intent=new Intent(Settings.ACTION_SETTINGS);title=translate.label("Open system settings","सिस्टम सेटिंग्स खोलें");break;
            case DISPLAY:intent=new Intent(Settings.ACTION_DISPLAY_SETTINGS);title=translate.label("Open display settings","डिस्प्ले सेटिंग्स खोलें");break;
            case SOUND:intent=new Intent(Settings.ACTION_SOUND_SETTINGS);title=translate.label("Open sound settings","आवाज़ सेटिंग्स खोलें");break;
            case BATTERY:intent=new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS);title=translate.label("Open battery settings","बैटरी सेटिंग्स खोलें");break;
            case NOTIFICATIONS:intent=new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName);title=translate.label("Open Phonei notification settings","Phonei नोटिफिकेशन सेटिंग्स खोलें");break;
            case STORAGE:intent=new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS);title=translate.label("Open storage settings","स्टोरेज सेटिंग्स खोलें");break;
            case DATE_TIME:intent=new Intent(Settings.ACTION_DATE_SETTINGS);title=translate.label("Open date and time settings","समय सेटिंग्स खोलें");break;
            case DATA_USAGE:intent=new Intent(Settings.ACTION_DATA_USAGE_SETTINGS);title=translate.label("Open data usage settings","डेटा सेटिंग्स खोलें");break;
            case CAMERA:intent=new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);title=translate.label("Open camera","कैमरा खोलें");break;
            case CALCULATOR:intent=Intent.makeMainSelectorActivity(Intent.ACTION_MAIN,Intent.CATEGORY_APP_CALCULATOR);title=translate.label("Open calculator","कैलकुलेटर खोलें");break;
            case WEATHER:
                intent=new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY,"weather");
                title=translate.label("Open weather search on this phone","फ़ोन में मौसम खोजें");break;
            case SEARCH:
                intent=new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY,c.arg);
                title=translate.label("Search on this phone: ","फ़ोन पर खोजें: ")+c.arg;break;
            case URL:
                intent=new Intent(Intent.ACTION_VIEW,Uri.parse(c.arg));title=translate.label("Open website: ","वेबसाइट खोलें: ")+c.arg;break;
            case MAP:
                intent=new Intent(Intent.ACTION_VIEW,Uri.parse("geo:0,0?q="+Uri.encode(c.arg)));
                title=translate.label("Open map for ","नक्शा खोलें: ")+c.arg;break;
            case DIAL:
                intent=new Intent(Intent.ACTION_DIAL,Uri.fromParts("tel",c.arg,null));title=translate.label("Open dialer for ","डायलर खोलें: ")+c.arg;break;
            case SMS:
                intent=new Intent(Intent.ACTION_SENDTO,Uri.fromParts("smsto",c.arg,null)).putExtra("sms_body",c.body);
                title=translate.label("Preview SMS to ","SMS का पूर्वावलोकन: ")+c.arg;break;
            default:return null;
        }
        return new Action(intent,title);
    }
    private DeviceActionFactory(){}
}
