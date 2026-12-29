package com.phonei.app;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Dependency-free adaptive first-screen policy + actual source wiring; not screenshot evidence. */
public final class HomeEntryFlowTest {
    static int checks;
    static void check(boolean yes,String label){checks++;if(!yes)throw new AssertionError(label);}
    static String read(String file)throws Exception{return new String(Files.readAllBytes(Paths.get(file)),StandardCharsets.UTF_8);}
    static int count(String text,String needle){int n=0,at=0;while((at=text.indexOf(needle,at))>=0){n++;at+=needle.length();}return n;}
    public static void main(String[] args)throws Exception{
        Set<String> routes=new LinkedHashSet<>();
        for(HomeEntryFlow.Entry e:HomeEntryFlow.Entry.values())routes.add(e.destination);
        check(routes.equals(new LinkedHashSet<>(Arrays.asList("device","research","automate"))),"exact three distinct real route IDs");
        for(int n:new int[]{0,1,100})for(boolean shared:new boolean[]{false,true})
            for(boolean teaching:new boolean[]{false,true})for(boolean routine:new boolean[]{false,true}){
                boolean empty=n==0&&!shared&&!teaching&&!routine;
                check(HomeEntryFlow.welcome(n,shared,teaching,routine)==empty,"welcome only empty ordinary chat");
                check(HomeEntryFlow.actionMenu(n,shared,teaching,routine)!=empty,"one alternative contextual entry surface");
            }
        check(HomeEntryFlow.orbDp(360,800,1f)==104,"original preview mark normal portrait");
        check(HomeEntryFlow.orbDp(320,568,2f)==64,"small phone 200% mark reduced not text scaled");
        check(HomeEntryFlow.orbDp(800,360,1f)==48,"landscape mark yields viewport");
        check(HomeEntryFlow.orbDp(720,800,2f)==64,"large font avoids excessive ornament");
        check(HomeEntryFlow.orbDp(720,800,Float.NaN)==64,"invalid scale conservative");
        check(HomeEntryFlow.entryColumns(320,2f)==1,"320dp 200% actions stack");
        check(HomeEntryFlow.entryColumns(360,1f)==1,"phone buttons not cramped in a row");
        check(HomeEntryFlow.entryColumns(640,1f)==3,"wide landscape single adaptive row");
        check(HomeEntryFlow.entryColumns(720,1.2f)==3,"720dp content max and scaled text budget");
        check(HomeEntryFlow.entryColumns(1200,2f)==1,"tablet 200% respects capped rail");
        check(HomeEntryFlow.entryColumns(720,Float.NaN)==1,"invalid scale single column");
        String main=read("src/com/phonei/app/MainActivity.java"),home=read("src/com/phonei/app/HomeScreen.java"),
            orb=read("src/com/phonei/app/GlowOrb.java"),work=read("src/com/phonei/app/WorkspaceScreen.java");
        String header=main.substring(main.indexOf("void header("),main.indexOf("void base("));
        check(header.contains("homeActions=button(tr(\"Actions\"")&&header.contains("HomeEntryFlow.actionMenu"),"contextual Action owner wired to currently visible state");
        check(!header.contains("String[] pages=")&&!header.contains("for(int i=0;i<pages.length")&&!header.contains("button(\"⚙\""),"no duplicate old navigation tab bar or settings gear");
        check(header.contains("navigateDestination(\"home\")")&&header.contains("else backPage()"),"nonhome direct Chat and native Back retained");
        check(header.contains("HomeScreen.entries(this,body,1")&&header.contains("activeDialog!=dialog")&&header.contains("root!=owner"),"same three entries with current dialog/view guard");
        String drawer=main.substring(main.indexOf("void menu(){"),main.indexOf("void home(){"));
        check(count(drawer,"fullButton(rail,")==4&&drawer.contains("tr(\"New chat\"")&&drawer.contains("tr(\"Past chats\"")&&drawer.contains("tr(\"Settings\"")&&drawer.contains("tr(\"Close\""),"exact three drawer actions plus dismissal");
        check(!drawer.contains("navigateDestination(\"research\")")&&!drawer.contains("navigateDestination(\"device\")")&&!drawer.contains("navigateDestination(\"automate\")"),"no duplicate workspace menus");
        check(home.contains("HomeEntryFlow.welcome")&&home.contains("Your personal AI agent")&&home.contains("Gravity.CENTER_HORIZONTAL"),"original empty greeting/orb");
        for(String label:new String[]{"Control my phone","Research anything","Automate my tasks"})check(count(home,"\""+label+"\"")==1,"one semantic label definition "+label);
        check(home.contains("navigateDestination(entry.destination)")&&home.contains("a.root==owner")&&!home.contains("Ready · Hey Phonei"),"navigation only, no fake wake-ready claim");
        check(count(home,"new EditText(a)")==1&&home.contains("a.input.setMinHeight(a.dp(48))")&&home.contains("a.input,a.sharedDraft"),"single unchanged accessible composer/analysis-aware IME");
        check(home.contains("a.followChatTail()")&&main.contains(".wantsAppend(")&&main.contains("review.canSend"),"real tail and prior reviewed transport preserved");
        check(main.contains("if(shortcut!=null)row(tr(\"Frequent action\"")&&main.contains("()->prepareDraft(shortcut)"),"existing learned shortcut still available as explicit prepared draft");
        check(orb.contains("0xffb5e5ff,0xff748af9,0xff4236a1,0xff101114")&&orb.contains("c.rotate(-35")&&orb.contains("c.rotate(35")&&orb.contains("IMPORTANT_FOR_ACCESSIBILITY_NO"),"static original design gradient and rings, decorative only");
        check(work.contains("reviewPhoneShortcut(kind,owner)")&&work.contains("Prepare search")&&work.contains("Teach by doing"),"all real workspaces intact");
        System.out.println("HomeEntryFlow: "+checks+" checks passed");
    }
}
