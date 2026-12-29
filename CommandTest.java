package com.phonei.app;
public class CommandTest {
    static int count;
    static void check(String input,String result){
        Command c=Command.parse(input);
        if(!(c.kind+":"+c.value).equals(result)) throw new AssertionError(input);
        count++;
    }
    public static void main(String[] args){
        check("Hey Phonei, subah 7 baje ka alarm lagao","ALARM:420");
        check("सुबह ७ बजे का अलार्म लगाओ","ALARM:420");
        check("Set an alarm for 12:30 pm","ALARM:750");
        check("Alarm 12 am","ALARM:0");
        check("Alarm 23:59","ALARM:1439");
        check("Start a timer for 5 minutes","TIMER:5");
        check("१० मिनट का टाइमर लगाओ","TIMER:10");
        check("calculator kholo","CALCULATOR:0");
        check("Open Wi-Fi settings","WIFI:0");
        check("cancel karo","CANCEL:0");
        for(String s:new String[]{"","alarm 7","alarm 25:00","alarm 12:60","7 am","timer 0 min","181 min timer","send OTP","unlock phone","calculator and call","alarm 7 pm delete","subah 7 pm alarm","alarm 13 pm","upi://pay","shaam 12 alarm"}) check(s,"UNKNOWN:0");
        System.out.println(count+" parser checks passed");
    }
}
