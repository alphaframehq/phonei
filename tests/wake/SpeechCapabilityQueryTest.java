package com.phonei.app;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Pure query-generation fixtures plus source-boundary checks; no Android calls are made. */
public final class SpeechCapabilityQueryTest {
    private static int checks;
    private static void check(boolean value,String label){
        if(!value)throw new AssertionError(label);
        checks++;
    }
    public static void main(String[] args) throws Exception{
        SpeechCapabilityQuery query=new SpeechCapabilityQuery();
        long first=query.begin();
        check(query.current(first),"explicit query token is current");
        check(query.complete(first),"first callback accepted");
        check(!query.complete(first)&&!query.current(first),"duplicate callback rejected");
        long timedOut=query.begin();
        check(query.complete(timedOut),"timeout consumes query");
        check(!query.complete(timedOut),"late result after timeout rejected");
        long canceled=query.begin();
        query.cancel(); // dialog dismiss, navigation, pause, screen-off
        check(!query.current(canceled)&&!query.complete(canceled),"dismissed or invalidated query never updates UI");
        long old=query.begin(),next=query.begin();
        check(old!=next&&!query.current(old)&&query.current(next),"new query invalidates old result");
        check(!query.complete(old)&&query.current(next),"old failure cannot consume new query");
        check(query.complete(next),"new query accepts exactly one result");
        query.cancel();query.cancel();
        check(!query.current(next),"repeat cancel safe");

        String probe=read("src/com/phonei/app/SpeechCapabilityProbe.java");
        check(probe.contains("createOnDeviceSpeechRecognizer(context)")&&probe.contains(".checkRecognitionSupport("),
            "production uses local capability inquiry");
        check(!probe.matches("(?s).*\\.(startListening|triggerModelDownload|createSpeechRecognizer|requestPermissions)\\s*\\(.*"),
            "production probe cannot begin capture, download, online recognition, or request permissions");
        String activity=read("src/com/phonei/app/MainActivity.java");
        check(activity.contains("()->checkSpeechCapability()"),"settings user action opens the explicit checker");
        check(activity.contains("root!=anchor")&&activity.contains("speechCapabilityDialog!=dialog")
            &&activity.contains("!tag.equals(LanguageEngine.speechTag(speechLanguage()))"),"callback tied to current view, dialog and language");
        check(activity.contains("speechCapabilityProbe.cancel()")&&activity.contains("cancelSpeechCapabilityCheck();page=target"),
            "navigation invalidates outstanding inquiry");
        System.out.println(checks+" speech capability query checks passed");
    }
    private static String read(String path) throws Exception{
        return new String(Files.readAllBytes(Paths.get(path)),StandardCharsets.UTF_8);
    }
}
