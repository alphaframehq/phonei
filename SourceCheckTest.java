package com.phonei.app;
import java.util.*;
public final class SourceCheckTest {
    static int count=0;
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);count++;}
    static RequestRouter.Decision plan(String q,boolean content,Map<String,String> routes,boolean offline,boolean configured){
        return RequestRouter.plan(q,content,routes,routes,offline,configured);
    }
    public static void main(String[] args){
        Map<String,String> routes=new LinkedHashMap<>();
        routes.put("focus mode","Open Wi-Fi settings; Open calculator");
        routes.put("photo time","Open camera");
        check(plan("Open camera",false,routes,true,false).route==RequestRouter.Route.ACTION_REVIEW,"local actions work offline");
        check(plan("Open camera",true,routes,false,true).route==RequestRouter.Route.CLOUD_ANALYSIS,"shared command must be analysis only");
        check(plan("focus mode",false,routes,true,false).route==RequestRouter.Route.ROUTINE_REVIEW,"local learned routine");
        check(plan("focus mode",true,routes,false,true).route==RequestRouter.Route.CLOUD_ANALYSIS,"shared alias cannot execute");
        check(plan("photo time",false,routes,true,false).route==RequestRouter.Route.ACTION_REVIEW,"single learned safe command");
        check(plan("cancel",true,routes,false,true).route==RequestRouter.Route.CLOUD_ANALYSIS,"shared text cannot cancel");
        check(plan("cancel",false,routes,true,false).route==RequestRouter.Route.CANCEL,"explicit cancellation");
        check(plan("my password is abc",true,routes,false,true).route==RequestRouter.Route.PRIVATE_BLOCK,"private text blocked");
        check(plan("tell me a story",false,routes,true,true).route==RequestRouter.Route.OFFLINE_ONLY,"no cloud in offline mode");
        check(plan("tell me a story",false,routes,false,false).route==RequestRouter.Route.CLOUD_SETUP,"missing cloud config");
        check(plan("tell me a story",false,routes,false,true).route==RequestRouter.Route.CLOUD_REPLY,"normal cloud text");
        check(plan("focus modes",false,routes,true,false).route==RequestRouter.Route.SUGGESTION_REVIEW,"fuzzy route review only");
        check(plan("focus modes",true,routes,false,true).route==RequestRouter.Route.CLOUD_ANALYSIS,"shared fuzzy alias safe");
        check(plan("focus mode",false,routes,true,false).steps.size()==2,"ordered typed routine");
        checkRouteEditing();
        checkRoutineCheckpoints();
        checkRoutineReminders();
        Command weather=Command.parse("Weather");
        Command lookUp=Command.parse("Search for parks & cafés #nearby");
        Command map=Command.parse("Map नई दिल्ली & आस-पास");
        check(DeviceHandoff.webAlternative(weather,DeviceHandoff.Outcome.NO_HANDLER)
            .equals("https://www.google.com/search?q=weather"),"weather missing handler offers a web link");
        check(DeviceHandoff.webAlternative(lookUp,DeviceHandoff.Outcome.NO_HANDLER)
            .equals("https://www.google.com/search?q=parks+%26+caf%C3%A9s+%23nearby"),"search encodes reserved characters");
        String mapsLink=DeviceHandoff.webAlternative(map,DeviceHandoff.Outcome.NO_HANDLER);
        check(mapsLink.startsWith("https://www.google.com/maps/search/?api=1&query=%E0%A4")
            && mapsLink.contains("+%26+"),"map fallback encodes Unicode and keeps the destination fixed");
        check(DeviceHandoff.webAlternative(map,DeviceHandoff.Outcome.BLOCKED)==null,"Android block never offers web fallback");
        check(DeviceHandoff.webAlternative(weather,DeviceHandoff.Outcome.OPENED)==null,"successful native action offers no replacement");
        check(DeviceHandoff.webAlternative(Command.parse("Call 1234567890"),DeviceHandoff.Outcome.NO_HANDLER)==null,
            "dial data never gets a web fallback");
        WorkflowSession weatherRoutine=new WorkflowSession("Morning",Arrays.asList(weather,Command.parse("Open camera")));
        check(!weatherRoutine.recordHandoff(weather,DeviceHandoff.Outcome.NO_HANDLER)
            && weatherRoutine.next()==weather && !weatherRoutine.awaiting(),"missing handler keeps the same routine step pending");
        check(!weatherRoutine.recordHandoff(weather,DeviceHandoff.Outcome.BLOCKED)
            && !weatherRoutine.awaiting(),"blocked launch keeps the same routine step pending");
        check(weatherRoutine.recordHandoff(weather,DeviceHandoff.Outcome.OPENED)
            && weatherRoutine.awaiting() && weatherRoutine.ordinal()==1,"successful web launch waits for user confirmation");
        check(!weatherRoutine.recordHandoff(weather,DeviceHandoff.Outcome.OPENED),"duplicate handoff does not change pending confirmation");
        check(weatherRoutine.confirmResult(true) && weatherRoutine.next().kind==Command.Kind.CAMERA
            && !weatherRoutine.recordHandoff(weather,DeviceHandoff.Outcome.OPENED),"confirmation advances and stale step cannot launch");
        for(String shortcut:Arrays.asList("Open date and time settings","Open data usage settings","Open notification settings","Open settings")){
            check(plan(shortcut,false,routes,true,false).route==RequestRouter.Route.ACTION_REVIEW,
                "device shortcut reaches local review: "+shortcut);
        }
        Set<Command.Kind> fixedPhone=new HashSet<>(ActionApproval.SCOPES);fixedPhone.add(Command.Kind.CAMERA);
        for(Command.Kind kind:Command.Kind.values()){
            Command fixed=PhoneShortcutPolicy.command(kind);
            check((fixed!=null)==fixedPhone.contains(kind),"only fixed parameterless native Phone shortcuts: "+kind);
            if(fixed!=null){
                check(fixed.kind==kind&&fixed.value==0&&fixed.arg.isEmpty()&&fixed.body.isEmpty(),"exact typed shortcut with no user payload "+kind);
                check(!ActionApproval.canRemember(fixed,false,false),"shortcut never uses saved scope "+kind);
                check(DeviceHandoff.webAlternative(fixed,DeviceHandoff.Outcome.NO_HANDLER)==null,"shortcut has no web fallback "+kind);
            }
        }
        check(PhoneShortcutPolicy.command(null)==null,"null shortcut rejected");
        check(PhoneShortcutPolicy.ready(true,true,true,true,true,true,true),"all explicit Phone review guards present");
        for(int missing=0;missing<7;missing++){
            boolean[] guards={true,true,true,true,true,true,true};guards[missing]=false;
            check(!PhoneShortcutPolicy.ready(guards[0],guards[1],guards[2],guards[3],guards[4],guards[5],guards[6]),
                "Phone shortcut guard refuses missing boundary "+missing);
        }
        RequestRouter.Decision wifi = plan("Open Wi-Fi settings",false,routes,true,false);
        check(wifi.directAction && ActionApproval.canRemember(wifi.command,true,false),"direct Wi-Fi can be approved");
        routes.put("network panel","Open Wi-Fi settings");
        RequestRouter.Decision alias = plan("network panel",false,routes,true,false);
        check(alias.route==RequestRouter.Route.ACTION_REVIEW && !alias.directAction
            && !ActionApproval.canRemember(alias.command,alias.directAction,false),"saved aliases always review");
        check(!plan("Open Wi-Fi settings",true,routes,false,true).directAction,"shared content cannot use remembered approvals");
        check(!plan("network panels",false,routes,true,false).directAction,"suggestions are not direct requests");
        check(!ActionApproval.canRemember(wifi.command,true,true),"routine steps always review");
        check(!ActionApproval.canRemember(new Command(Command.Kind.WIFI,0,"unexpected",""),true,false),"parameterized actions cannot borrow screen approval");
        Set<String> approvalKeys = new HashSet<>();
        for(Command.Kind kind : ActionApproval.SCOPES) {
            check(approvalKeys.add(ActionApproval.preferenceKey(kind)), "distinct approval scope " + kind);
        }
        for(Command.Kind kind : Arrays.asList(Command.Kind.ALARM,Command.Kind.TIMER,Command.Kind.CAMERA,
            Command.Kind.SEARCH,Command.Kind.URL,Command.Kind.READ_URL,Command.Kind.MAP,Command.Kind.WEATHER,
            Command.Kind.DIAL,Command.Kind.SMS,Command.Kind.CANCEL,Command.Kind.UNKNOWN)){
            check(!ActionApproval.canRemember(new Command(kind,0),true,false),"requires per-request review " + kind);
        }
        PageTrail approvalsNav = new PageTrail();
        approvalsNav.go("settings");
        approvalsNav.go("privacy");
        check(approvalsNav.go("approvals").equals("approvals") && approvalsNav.back().equals("privacy"),"review and revoke action approvals from privacy");
        String sourceUrl = "https://example.org/article?view=mobile#intro";
        ResearchPage article = new ResearchPage(sourceUrl, "  A\n page \u202E title  ", "Open Wi-Fi settings\nSecond paragraph");
        check(article.sourceUrl.equals(sourceUrl) && ResearchPage.sourceHost(article.sourceUrl).equals("example.org"),
            "source URL remains the explicit request URL");
        check(article.title.equals("A page title"), "page title strips control characters");
        check(article.selectedExcerpt(20,0).equals("Open Wi-Fi settings"), "backward selection returns only the excerpt");
        check(article.selectedExcerpt(-1,5).isEmpty() && article.selectedExcerpt(5,5).isEmpty(),
            "invalid and empty selections create no draft");
        RequestRouter.Decision selectedAction = plan(article.selectedExcerpt(0,19),true,routes,false,true);
        check(selectedAction.route==RequestRouter.Route.CLOUD_ANALYSIS && !selectedAction.directAction,
            "command-shaped research text remains analysis only");
        String emoji = "\uD83D\uDE00";
        String oversized = new String(new char[ResearchPage.PREVIEW_LIMIT-1]).replace('\0','x') + emoji;
        ResearchPage clipped = new ResearchPage(sourceUrl, "", oversized);
        check(clipped.previewClipped && clipped.text.length()==ResearchPage.PREVIEW_LIMIT-1, "preview limit preserves surrogate pairs");
        check(clipped.openingExcerpt().length()==ResearchPage.EXCERPT_LIMIT && clipped.selectedExcerpt(0,2001).isEmpty(),
            "oversized text selection must be narrowed");
        ResearchPage emojiAtCutoff = new ResearchPage(sourceUrl, "", clipped.text.substring(0,1999)+emoji);
        check(emojiAtCutoff.openingExcerpt().length()==1999 && emojiAtCutoff.selectedExcerpt(1999,2000).isEmpty(),
            "excerpt limit and selection preserve surrogate pairs");
        check(ResearchPage.mediaType("Text/HTML; charset=UTF-8").equals("text/html")
            && !ResearchPage.mediaType("text/html-extra").equals("text/html"),"exact media type parsing");
        routes.put("शुरू काम", "Open Wi-Fi settings; abre los ajustes");
        RequestRouter.Decision mixedRoutine = plan("शुरू काम",false,routes,true,false);
        check(mixedRoutine.route==RequestRouter.Route.ROUTINE_REVIEW && mixedRoutine.steps.size()==2
            && mixedRoutine.steps.get(1).kind==Command.Kind.SETTINGS,"personal phrase resolves a mixed-language local routine");
        check(plan("abre los ajustes",true,routes,false,true).route==RequestRouter.Route.CLOUD_ANALYSIS,
            "matching a global phrase cannot execute when received as shared content");
        PageTrail nav=new PageTrail();
        nav.go("settings");nav.go("browser");nav.go("research");
        check(nav.back().equals("browser"),"workspace back returns to origin");
        check(nav.back().equals("settings"),"section back returns to hub");
        nav.go("actions");PageTrail restored=new PageTrail();
        check(restored.restore(nav.current,nav.snapshot()).equals("actions"),"restore current page");
        check(restored.back().equals("settings"),"restore navigation history");
        check(restored.go("unknown").equals("home")&&restored.back().equals("home"),"unknown destination safely resets");
        check(UiDesign.width(599)==UiDesign.Width.COMPACT,"compact threshold");
        check(UiDesign.width(600)==UiDesign.Width.MEDIUM,"medium threshold");
        check(UiDesign.width(839)==UiDesign.Width.MEDIUM,"medium threshold upper");
        check(UiDesign.width(840)==UiDesign.Width.EXPANDED,"expanded threshold");
        check(UiDesign.columns(360,1)==1,"phone single column");
        check(UiDesign.columns(900,1)==2,"wide double column");
        check(UiDesign.columns(900,1.5f)==1,"font scaling reflows");
        check(UiDesign.tileColumns(360,1)==2,"device tile grid");
        check(UiDesign.tileColumns(320,1)==1,"narrow device tiles");
        check(UiDesign.tileColumns(390,1.4f)==1,"large text device tiles");
        check(UiDesign.stackComposer(360,1),"small controls stack");
        check(UiDesign.stackComposer(440,1.3f),"font-scaled controls stack");
        check(!UiDesign.stackComposer(440,1),"ample space");
        check(UiDesign.inlineChatChrome(568,320)&&!UiDesign.inlineChatChrome(360,720)&&!UiDesign.inlineChatChrome(900,700),"landscape chat uses inline controls only for short wide viewport");
        check(UiDesign.navColumns(360,1)==4,"compact normal nav four tabs");
        check(UiDesign.navColumns(360,2)==2,"compact 200 percent nav reflows");
        check(UiDesign.navColumns(900,2)==4,"expanded nav four tabs");
        check(!UiDesign.showWelcomeMark(360,720,2)&&!UiDesign.showWelcomeMark(360,480,1),"no decorative mark consumes constrained chat");
        check(UiDesign.showWelcomeMark(360,720,1),"small welcome mark on roomy chat");
        check(UiDesign.editorLines(360,720,2)==2&&UiDesign.editorLines(900,700,1)==4,"editor bounded for constrained viewport");
        for(boolean dark:new boolean[]{true,false}){
            UiDesign d=new UiDesign(dark);
            check(contrast(d.text,d.surface)>=4.5,"primary readable");
            check(contrast(d.secondary,d.background)>=4.5,"secondary readable");
            check(contrast(d.secondary,d.surface)>=4.5,"secondary surface readable");
            check(contrast(d.onPrimary,d.primary)>=4.5,"primary button readable");
            check(contrast(d.success,d.elevated)>=4.5,"ready readable");
            for(UiDesign.Tone tone:UiDesign.Tone.values())check(contrast(d.tint(tone),d.wash(tone))>=4.5,"tone contrast "+tone);
        }
        System.out.println(count+" routing, approval, handoff, navigation, layout and contrast assertions passed");
    }
    static void checkRouteEditing(){
        Map<String,String> routes=new LinkedHashMap<>();
        String before="Open Wi-Fi settings; Open calculator";
        String after="abre los ajustes\nOpen camera";
        check(RouteBook.write(routes,"Focus Setup",null,before)==RouteBook.WriteResult.SAVED
            && before.equals(routes.get("focus setup")),"create routine saves normalized phrase and original steps");
        check(RouteBook.write(routes," FOCUS   SETUP ",null,after)==RouteBook.WriteResult.DUPLICATE
            && before.equals(routes.get("focus setup")),"teach does not silently overwrite a saved phrase");
        check(RouteBook.write(routes,"Open calculator",null,before)==RouteBook.WriteResult.INVALID
            && routes.size()==1,"built-in command cannot become a routine phrase");
        for(String unsafe:Arrays.asList("Call 1234567890","Open camera;","something unknown","Open camera; Open camera; Open camera; Open camera; Open camera; Open camera")){
            check(RouteBook.write(routes,"focus setup",before,unsafe)==RouteBook.WriteResult.INVALID
                && before.equals(routes.get("focus setup")),"invalid edit leaves original steps unchanged");
        }
        check(RouteBook.write(routes,"focus setup",before,before)==RouteBook.WriteResult.UNCHANGED,
            "identical save does not rewrite the routine");
        check(RouteBook.write(routes,"focus setup",before,after)==RouteBook.WriteResult.SAVED,
            "explicit edit saves an ordered multilingual replacement");
        RequestRouter.Decision reviewed=plan("Focus setup",false,routes,true,false);
        check(reviewed.route==RequestRouter.Route.ROUTINE_REVIEW && !reviewed.directAction
            && reviewed.steps.size()==2 && reviewed.steps.get(0).kind==Command.Kind.SETTINGS
            && reviewed.steps.get(1).kind==Command.Kind.CAMERA
            && !ActionApproval.canRemember(reviewed.steps.get(0),reviewed.directAction,true),
            "edited routine enters ordered offline review without reusable approvals");
        check(plan("Focus setup",true,routes,false,true).route==RequestRouter.Route.CLOUD_ANALYSIS,
            "edited phrase cannot run when received as shared content");
        check(RouteBook.write(routes,"focus setup",before,"Open calculator")==RouteBook.WriteResult.STALE
            && after.equals(routes.get("focus setup")),"stale editor cannot overwrite the latest version");
        check(RouteBook.write(routes,"deleted routine",before,after)==RouteBook.WriteResult.STALE
            && !routes.containsKey("deleted routine"),"stale editor cannot recreate a deleted route");
        for(int i=0;i<99;i++)routes.put("saved route "+i,"Open calculator");
        check(RouteBook.write(routes,"extra route",null,before)==RouteBook.WriteResult.FULL
            && routes.size()==100,"route limit rejects new records");
        check(RouteBook.write(routes,"focus setup",after,before)==RouteBook.WriteResult.SAVED
            && routes.size()==100,"editing an existing route works at capacity");
    }
    static void checkRoutineCheckpoints(){
        UUID run=UUID.fromString("3290390f-bc9a-4ead-930a-7ec92f738f92");
        UUID route=UUID.fromString("5204ced9-008f-4ff4-8fbf-98618695eb79");
        UUID different=UUID.fromString("de054df7-f6d9-45bc-9035-c95a90fb58fb");
        UUID nil=new UUID(0,0);
        WorkflowSession.Checkpoint review=WorkflowSession.Checkpoint.awaitingReview(run,route,9,2);
        String wire=review.encode();
        WorkflowSession.Checkpoint restored=WorkflowSession.Checkpoint.restore(wire,route,9,3);
        check(restored!=null && restored.runId.equals(run) && restored.routeId.equals(route)
            && restored.routeRevision==9 && restored.ordinal==2
            && restored.phase==WorkflowSession.Checkpoint.Phase.REVIEW_REQUIRED
            && restored.encode().equals(wire),"review-only checkpoint restores the same ordinal and opaque IDs");
        WorkflowSession.Checkpoint unknown=review.outcomeUnknown();
        check(unknown!=null && unknown.phase==WorkflowSession.Checkpoint.Phase.OUTCOME_UNKNOWN
            && unknown.ordinal==review.ordinal && unknown.runId.equals(run) && unknown.routeRevision==9
            && review.phase==WorkflowSession.Checkpoint.Phase.REVIEW_REQUIRED,
            "before-handoff marker is immutable and does not advance a step");
        WorkflowSession.Checkpoint uncertain=WorkflowSession.Checkpoint.restore(unknown.encode(),route,9,3);
        check(uncertain!=null && uncertain.ordinal==2 && uncertain.outcomeUnknown()==null
            && uncertain.phase==WorkflowSession.Checkpoint.Phase.OUTCOME_UNKNOWN,
            "an uncertain handoff never restores as ready to retry or advances the ordinal");
        check(WorkflowSession.Checkpoint.restore(wire,route,10,3)==null
            && WorkflowSession.Checkpoint.restore(wire,different,9,3)==null
            && WorkflowSession.Checkpoint.restore(wire,null,9,3)==null,
            "changed, replaced and deleted route metadata invalidates the checkpoint");
        check(WorkflowSession.Checkpoint.restore(wire,route,9,1)==null
            && WorkflowSession.Checkpoint.restore(wire,route,9,6)==null
            && WorkflowSession.Checkpoint.restore(
                WorkflowSession.Checkpoint.awaitingReview(run,route,9,4).encode(),route,9,3)==null,
            "checkpoint or route with an out-of-range step count cannot restore");
        for(String malformed:Arrays.asList(null,"","2"+wire.substring(1),wire+"|extra",wire.replace("|9|","|0|"),
                wire.replace("|9|","|9999999999999999999|"),wire.replace("|2|","|0|"),
                wire.replace(run.toString(),nil.toString()),wire.replace("REVIEW_REQUIRED","APPROVED"),wire+"\n")){
            check(WorkflowSession.Checkpoint.restore(malformed,route,9,3)==null,"malformed checkpoint is rejected");
        }
        WorkflowSession.Checkpoint max=WorkflowSession.Checkpoint.awaitingReview(run,route,Long.MAX_VALUE,5).outcomeUnknown();
        check(WorkflowSession.Checkpoint.restore(max.encode(),route,Long.MAX_VALUE,5)!=null,
            "valid maximum revision and ordinal remain round-trippable");
        check(!WorkflowSession.Checkpoint.awaitingReview(different,route,9,2).encode().equals(wire),
            "independent runs of the same route have distinct markers");
        boolean invalid=false;
        try{WorkflowSession.Checkpoint.awaitingReview(nil,route,9,2);}catch(IllegalArgumentException expected){invalid=true;}
        check(invalid,"checkpoint creation rejects an unset run identifier");
        List<Command> steps=Arrays.asList(Command.parse("Open Wi-Fi settings"),Command.parse("Set an alarm for 7 AM"),Command.parse("Open camera"));
        WorkflowSession recoveredReview=WorkflowSession.recover("Focus",steps,restored);
        check(recoveredReview.ordinal()==2&&!recoveredReview.awaiting()&&recoveredReview.next().kind==Command.Kind.ALARM,
            "recovered ready step still needs a new action review");
        WorkflowSession recoveredUnknown=WorkflowSession.recover("Focus",steps,uncertain);
        check(recoveredUnknown.ordinal()==2&&recoveredUnknown.awaiting()&&recoveredUnknown.next()==null
            &&!recoveredUnknown.markUncertain(steps.get(1)),"uncertain alarm cannot be dispatched again after recreation");
        WorkflowSession.Checkpoint after=uncertain.afterConfirmedResult(3);
        check(after!=null&&after.ordinal==3&&after.phase==WorkflowSession.Checkpoint.Phase.REVIEW_REQUIRED
            &&WorkflowSession.Checkpoint.validReplacement(uncertain,after),"explicit result schedules only next review marker");
        check(recoveredUnknown.confirmResult(true)&&recoveredUnknown.next().kind==Command.Kind.CAMERA,
            "confirmed restored step advances only after explicit result");
        check(WorkflowSession.Checkpoint.validReplacement(review,unknown)
            &&!WorkflowSession.Checkpoint.validReplacement(review,after)
            &&!WorkflowSession.Checkpoint.validReplacement(unknown,unknown),
            "marker transitions reject duplicate, skip and unapproved advance");
        check(WorkflowSession.Checkpoint.validReplacement(unknown,unknown.afterKnownFailure())
            &&unknown.afterKnownFailure().ordinal==2&&review.afterKnownFailure()==null,
            "definitive native failure returns to review at the same ordinal");
        check(!WorkflowSession.Checkpoint.validReplacement(unknown,WorkflowSession.Checkpoint.awaitingReview(different,route,9,2))
            &&!WorkflowSession.Checkpoint.validReplacement(unknown,WorkflowSession.Checkpoint.awaitingReview(run,route,10,2)),
            "stale callback from another run or revision cannot replace marker");
        check(WorkflowSession.Checkpoint.validReplacement(unknown,null)&&!WorkflowSession.Checkpoint.validReplacement(null,review)
            &&WorkflowSession.Checkpoint.validReplacement(null,WorkflowSession.Checkpoint.awaitingReview(run,route,9,1)),
            "stop can clear the current marker; new run always begins at first review");
        recoveredReview.cancel();
        check(recoveredReview.next()==null&&!recoveredReview.markUncertain(steps.get(1)),
            "stopping restored session prevents later execution");
        check(after.outcomeUnknown().afterConfirmedResult(3)==null,
            "after final explicit result, no further checkpoint is created");
    }
    static void checkRoutineReminders(){
        UUID reminder=UUID.fromString("f89f1873-c102-499b-98bb-9e83bac65bed");
        UUID route=UUID.fromString("5204ced9-008f-4ff4-8fbf-98618695eb79");
        UUID generation=UUID.fromString("3290390f-bc9a-4ead-930a-7ec92f738f92");
        UUID newer=UUID.fromString("de054df7-f6d9-45bc-9035-c95a90fb58fb");
        long now=1000000L,due=now+600000L;
        check(RoutineReminder.arm(reminder,route,1,generation,due,now,false)==null,"denied notification cannot arm reminder");
        check(RoutineReminder.arm(reminder,route,1,generation,now,now,true)==null
            &&RoutineReminder.arm(reminder,route,1,generation,now+RoutineReminder.MAX_AHEAD_MS+1,now,true)==null
            &&RoutineReminder.arm(reminder,route,1,generation,Long.MAX_VALUE,Long.MAX_VALUE-1,true)==null,
            "reject past, overly distant and overflow prone reminder times");
        RoutineReminder armed=RoutineReminder.arm(reminder,route,1,generation,due,now,true);
        check(armed!=null&&armed.state==RoutineReminder.State.ARMED,"explicit future reminder arms model only");
        check(armed.claim(reminder,generation,route,1,due-1,true)==armed,"early event does not claim");
        check(armed.claim(reminder,newer,route,1,due,true)==armed
            &&armed.claim(newer,generation,route,1,due,true)==armed,"stale or mismatched event ignored");
        check(armed.claim(reminder,generation,route,2,due,true).state==RoutineReminder.State.CANCELLED,
            "edited route generation invalidates delivery");
        check(armed.claim(reminder,generation,route,1,due,false).state==RoutineReminder.State.SUPPRESSED,
            "permission or channel disabled at delivery suppresses reminder");
        check(armed.claim(reminder,generation,route,1,due+RoutineReminder.GRACE_MS,true).state==RoutineReminder.State.EXPIRED,
            "very late reminder expires rather than posting");
        RoutineReminder claimed=armed.claim(reminder,generation,route,1,due,true);
        check(claimed.state==RoutineReminder.State.CLAIMED&&claimed.canPost(generation,route,1,due,true),
            "matching due reminder claims exactly once before a post");
        check(claimed.claim(reminder,generation,route,1,due,true)==claimed
            &&!claimed.canPost(newer,route,1,due,true)&&!claimed.canPost(generation,route,2,due,true)
            &&!claimed.canPost(generation,route,1,due,false),"stale, changed or denied claim cannot post");
        RoutineReminder restored=RoutineReminder.restore(claimed.encode(),route,1);
        check(restored!=null&&restored.state==RoutineReminder.State.CLAIMED
            &&restored.claim(reminder,generation,route,1,due,true)==restored
            &&!restored.canPost(generation,route,1,due,true)&&restored.recordPost(generation,true)==restored,
            "reloaded claim has no live post permit and cannot duplicate delivery");
        RoutineReminder posted=claimed.recordPost(generation,true);
        check(posted.state==RoutineReminder.State.POST_REQUESTED&&!posted.canPost(generation,route,1,due,true)
            &&posted.recordPost(generation,true)==posted,"posted status is terminal and not confirmed visible");
        check(RoutineReminder.validReplacement(armed,claimed)&&RoutineReminder.validReplacement(claimed,posted)
            &&!RoutineReminder.validReplacement(armed,posted)&&!RoutineReminder.validReplacement(armed,restored)
            &&!RoutineReminder.validReplacement(restored,posted),
            "durable CAS permits only a live claim and completion, never inferred delivery");
        check(claimed.recordPost(generation,false).state==RoutineReminder.State.SUPPRESSED
            &&claimed.recordPost(newer,true)==claimed,"failed or stale post completion is harmless");
        RoutineReminder cancelled=claimed.cancel();
        check(!cancelled.canPost(generation,route,1,due,true)
            &&cancelled.claim(reminder,generation,route,1,due,true)==cancelled,"cancel before post prevents delivery");
        check(armed.reschedule(route,1,generation,due+1,now,true)==null
            &&armed.reschedule(route,2,newer,due+1,now,true)==null
            &&armed.reschedule(route,1,newer,due+1,now,false)==null,"reschedule requires matching route, permission and fresh token");
        RoutineReminder scheduled=armed.reschedule(route,1,newer,due+1,now,true);
        check(scheduled!=null&&scheduled.claim(reminder,generation,route,1,due+1,true)==scheduled,
            "rescheduling rejects old alarm");
        check(RoutineReminder.restore(armed.encode(),route,2)==null
            &&RoutineReminder.restore(armed.encode(),newer,1)==null
            &&RoutineReminder.restore("2"+armed.encode().substring(1),route,1)==null
            &&RoutineReminder.restore(armed.encode()+"|approval",route,1)==null,
            "codec rejects stale route, version and extraneous fields");
        java.time.ZoneId zone=java.time.ZoneId.of("America/New_York");
        java.time.LocalDateTime gap=java.time.LocalDateTime.of(2026,3,8,2,30),fold=java.time.LocalDateTime.of(2026,11,1,1,30);
        check(RoutineReminder.resolveLocalTime(gap,zone,null)==null
            &&RoutineReminder.resolveLocalTime(fold,zone,null)==null,"DST gap and ambiguous fold require a valid explicit choice");
        Long early=RoutineReminder.resolveLocalTime(fold,zone,java.time.ZoneOffset.ofHours(-4));
        Long late=RoutineReminder.resolveLocalTime(fold,zone,java.time.ZoneOffset.ofHours(-5));
        check(early!=null&&late!=null&&late-early==3600000L
            &&RoutineReminder.resolveLocalTime(fold,zone,java.time.ZoneOffset.UTC)==null,"explicit offset preserves intended UTC instant");
    }
    static double contrast(int a,int b){double x=lum(a),y=lum(b);return (Math.max(x,y)+.05)/(Math.min(x,y)+.05);}
    static double lum(int value){return .2126*linear((value>>16)&255)+.7152*linear((value>>8)&255)+.0722*linear(value&255);}
    static double linear(int v){double c=v/255.0;return c<=.04045?c/12.92:Math.pow((c+.055)/1.055,2.4);}
}
