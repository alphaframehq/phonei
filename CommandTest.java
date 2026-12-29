package com.phonei.app;
public class CommandTest {
    static int count;
    static void check(String input,String result){
        Command c=Command.parse(input);
        if(!(c.kind+":"+c.value).equals(result))
            throw new AssertionError(input+" expected "+result+" got "+c.kind+":"+c.value);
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
        check("alarm 7","ASK_PERIOD:420");
        check("alarm 07:00","ALARM:420");
        check("alarm 7:15","ASK_PERIOD:435");
        check("१२ बजे का अलार्म","ASK_PERIOD:720");
        check("शाम के सात बजे का अलार्म सेट करो","ALARM:1140");
        check("अलार्म सुबह ६:३० बजे लगाओ","ALARM:390");
        check("रात ९ बजे अलार्म","ALARM:1260");
        check("set alarm at seven p.m.","ALARM:1140");
        check("alarm 12:01 am","ALARM:1");
        check("alarm 00:00","ALARM:0");
        check("alarm १ पीएम","ALARM:780");
        check("  HEY Phonei,  Set a timer for FIVE minutes!","TIMER:5");
        check("पाँच मिनट का टाइमर सेट करो","TIMER:5");
        check("टाइमर २ घंटे लगाओ","TIMER:120");
        check("ek ghanta ka timer lagao","TIMER:60");
        check("timer 3 hours","TIMER:180");
        check("timer 5","ASK_DURATION:0");
        check("टाइमर","ASK_DURATION:0");
        check("कैलकुलेटर खोलो","CALCULATOR:0");
        check("Open calculator app","CALCULATOR:0");
        check("वाई-फाई सेटिंग्स खोलो","WIFI:0");
        check("wifi settings kholo","WIFI:0");
        check("रद्द करो","CANCEL:0");
        for(String s:new String[]{"","alarm 25:00","alarm 12:60","7 am","timer 0 min","181 min timer","send OTP","unlock phone","calculator and call","alarm 7 pm delete","subah 7 pm alarm","alarm 13 pm","upi://pay","shaam 12 alarm",
            "alarm 24:00","alarm 00 pm","alarm 7:5","alarm -1","timer 4 hours","timer 2.5 min",
            "timer -1 min","5 min","open settings","open wifi","open calculator and wifi settings",
            "open com.example","open https://example.org","calculator://","calculator; timer 1 min",
            "alarm 07:00 timer 5 min","cancel alarm","stop timer","अलार्म ७ बजे और टाइमर","टाइमर ५ सेकंड"})
            check(s,"UNKNOWN:0");
        for(int minutes=1;minutes<=180;minutes++) check("timer "+minutes+" min","TIMER:"+minutes);
        for(int minutes=0;minutes<1440;minutes++){
            String time=String.format(java.util.Locale.ROOT,"%02d:%02d",minutes/60,minutes%60);
            check("alarm "+time,"ALARM:"+minutes);
        }
        System.out.println(count+" parser checks passed");
    }
}
