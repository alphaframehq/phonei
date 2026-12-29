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
        check("Open Bluetooth settings","BLUETOOTH:0");
        check("Camera kholo","CAMERA:0");
        check("Weather","WEATHER:0");
        check("Open https://example.org/article","URL:0");
        check("Open https://user@example.org","UNKNOWN:0");
        check("Open javascript:alert(1)","UNKNOWN:0");
        check("Open http://example.org","UNKNOWN:0");
        check("Search for Phonei","SEARCH:0");
        check("Map Indore","MAP:0");
        check("Call +919876543210","DIAL:0");
        check("SMS 9876543210: Arrive at 5 PM","SMS:0");
        if(!Command.parse("SMS 9876543210: Hello World!").body.equals("Hello World!")) throw new AssertionError("message changed");
        for(String s:new String[]{"call 112","call *123#","sms 123: hi","sms 9876543210","call 9876543210 and send OTP"})check(s,"UNKNOWN:0");
        java.util.Map<String,String> routes=new java.util.HashMap<>();
        routes.put("office mode","Open Wi-Fi settings");
        if(RouteBook.resolve(" OFFICE   MODE ",routes).kind!=Command.Kind.WIFI) throw new AssertionError("alias");
        if(RouteBook.validAlias("send otp","open calculator")||RouteBook.validAlias("office mode","call 9876543210")||RouteBook.validAlias("open calculator","open wifi settings")) throw new AssertionError("unsafe alias");
        if(Command.safeCloudCandidate("My OTP is 123456")||Command.safeCloudCandidate("Call 9876543210")||!Command.safeCloudCandidate("Explain black holes")) throw new AssertionError("cloud filter");
        java.util.List<Command> steps=RouteBook.steps("Open Wi-Fi settings; Open calculator; alarm 7 am");
        if(steps.size()!=3||RouteBook.steps("Open calculator;send OTP").size()!=0||RouteBook.steps("Open calculator;").size()!=0) throw new AssertionError("routine validation");
        WorkflowSession run=new WorkflowSession("morning",steps);
        if(run.confirmResult(true)||run.next().kind!=Command.Kind.WIFI) throw new AssertionError("premature confirmation");
        run.handedOff();
        if(run.next()!=null||!run.awaiting())throw new AssertionError("must await verification");
        if(!run.confirmResult(true)||run.next().kind!=Command.Kind.CALCULATOR)throw new AssertionError("next step");
        run.handedOff();run.confirmResult(false);
        if(!run.done()||run.complete()||run.next()!=null)throw new AssertionError("failed step");
        System.out.println(count+" parser checks + alias, workflow and privacy checks passed");
    }
}
