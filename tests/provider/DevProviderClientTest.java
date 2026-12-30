package com.phonei.app;

import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.net.SocketFactory;
import okhttp3.Request;

/** Pure protocol, transport-policy and foreground-session checks; no real provider traffic. */
public final class DevProviderClientTest {
    private static int checks;
    private static final char[] KEY="synthetic-secret-987654".toCharArray();
    interface Work{void run() throws Exception;}
    static void yes(boolean value){checks++;if(!value)throw new AssertionError("Dev provider check "+checks);}
    static void blocked(Work action)throws Exception{
        checks++;try{action.run();throw new AssertionError("Expected rejection "+checks);}catch(IOException expected){}
    }
    static DevProviderClient.Target target(DevProviderClient.Provider p,String base)throws Exception{return DevProviderClient.Target.of(p,base);}
    public static void main(String[] args)throws Exception{
        yes(DevProviderClient.allowedBuild("com.phonei.app.dev",true));
        yes(DevProviderClient.allowedBuild("com.phonei.app.direct.dev",true));
        yes(!DevProviderClient.allowedBuild("com.phonei.app.dev",false));
        yes(!DevProviderClient.allowedBuild("com.phonei.app",true));
        yes(!DevProviderClient.allowedBuild("com.phonei.app.dev.evil",true));
        DevProviderClient.Target router=target(DevProviderClient.Provider.OPENROUTER,null),
            gemini=target(DevProviderClient.Provider.GEMINI,null),
            generic=target(DevProviderClient.Provider.COMPATIBLE,"https://api.example.net/v1");
        yes(router.base.equals("https://openrouter.ai/api/v1"));
        yes(gemini.base.equals("https://generativelanguage.googleapis.com/v1beta"));
        yes(generic.base.equals("https://api.example.net/v1"));
        yes(target(DevProviderClient.Provider.COMPATIBLE,"https://API.example.net:443/openai/v1/").base.equals("https://api.example.net/openai/v1"));
        for(String bad:new String[]{"http://api.example.net/v1","https://127.0.0.1/v1","https://[::1]/v1","https://localhost/v1",
            "https://foo.local/v1","https://x.internal/v1","https://api.example.net:444/v1","https://user@api.example.net/v1",
            "https://api.example.net/v1?key=bad","https://api.example.net/v1#bad","https://api.example.net/%76%31",
            "https://api.example.net/a/../v1","https://api.example.net/custom","https://api.example.net//v1","https://api.example.net./v1",
            "https://api.example.net\\evil/v1","https://api.example.net/v1 "})
            blocked(()->target(DevProviderClient.Provider.COMPATIBLE,bad));
        yes(DevProviderClient.modelId(router.provider,"openai/model:test").equals("openai/model:test"));
        yes(DevProviderClient.modelId(router.provider,"openrouter/free")==null);
        yes(DevProviderClient.modelId(router.provider,"openrouter/auto")==null);
        yes(DevProviderClient.modelId(gemini.provider,"models/gemini-synthetic")==null?false:true);
        yes(DevProviderClient.modelId(gemini.provider,"models/../secret")==null);
        yes(DevProviderClient.modelId(generic.provider,"model\nx")==null);
        yes(!DevProviderClient.validKey("short".toCharArray()));
        yes(!DevProviderClient.validKey("header\r\ninjection".toCharArray()));
        DevProviderClient.Spec rlist=DevProviderClient.list(router,null);
        yes(rlist.url.startsWith("https://openrouter.ai/api/v1/models/user?")&&rlist.url.contains("limit=100")&&!rlist.url.contains("input_modalities"));
        yes(DevProviderClient.list(router,"100").url.contains("offset=100"));
        blocked(()->DevProviderClient.list(router,"300"));
        DevProviderClient.Spec glist=DevProviderClient.list(gemini,"next-token");
        yes(glist.url.contains("pageSize=100")&&glist.url.contains("pageToken=next-token"));
        blocked(()->DevProviderClient.list(gemini,"bad token&key=x"));
        yes(DevProviderClient.list(generic,null).url.equals("https://api.example.net/v1/models"));
        blocked(()->DevProviderClient.list(generic,"next"));
        Request req=DevProviderClient.prepare(rlist,KEY);
        yes(req.method().equals("GET")&&req.header("Authorization").equals("Bearer "+new String(KEY))&&req.header("x-goog-api-key")==null);
        req=DevProviderClient.prepare(glist,KEY);
        yes(req.header("x-goog-api-key").equals(new String(KEY))&&req.header("Authorization")==null);
        yes(!req.url().toString().contains(new String(KEY)));
        DevProviderClient.Spec rtest=DevProviderClient.generate(router,"vendor/model",DevProviderClient.TEST_PROMPT,"test");
        yes(rtest.url.equals("https://openrouter.ai/api/v1/chat/completions")&&rtest.body.contains("\"allow_fallbacks\":false")&&rtest.body.contains("\"require_parameters\":true")&&rtest.body.contains("\"max_completion_tokens\":64"));
        yes(rtest.body.contains("\"stream\":false")&&!rtest.body.contains("\"tools\""));
        blocked(()->DevProviderClient.generate(router,"vendor/model","not the fixed prompt","test"));
        DevProviderClient.Spec gchat=DevProviderClient.generate(gemini,"models/gemini-synthetic","Explain clouds","respond");
        yes(gchat.url.equals("https://generativelanguage.googleapis.com/v1beta/models/gemini-synthetic:generateContent")&&gchat.body.contains("\"maxOutputTokens\":512"));
        DevProviderClient.Spec a=DevProviderClient.generate(generic,"model","Clouds","analyze");
        yes(a.body.contains("never actions")&&a.body.contains("\"max_tokens\":512")&&a.body.contains("\"model\":\"model\""));
        blocked(()->DevProviderClient.generate(generic,"model","My password is secret","respond"));
        blocked(()->DevProviderClient.generate(generic,"model","Review this","route"));
        blocked(()->DevProviderClient.prepare(DevProviderClient.generate(generic,"model",new String(KEY),"respond"),KEY));
        DevProviderClient.Page rp=DevProviderClient.parsePage(router,null,
            "{\"data\":[{\"id\":\"vendor/model\",\"name\":\"Test model\",\"architecture\":{\"input_modalities\":[\"text\"],\"output_modalities\":[\"text\"]}},"
            +"{\"id\":\"openrouter/auto\"},{\"id\":\"vendor/image\",\"architecture\":{\"output_modalities\":[\"image\"]}},{\"id\":\"vendor/model\"}]}",KEY);
        yes(rp.models.size()==1&&rp.models.get(0).id.equals("vendor/model"));
        DevProviderClient.Page gp=DevProviderClient.parsePage(gemini,null,
            "{\"models\":[{\"name\":\"models/gemini-synthetic\",\"displayName\":\"Test\",\"supportedGenerationMethods\":[\"generateContent\"]},"
            +"{\"name\":\"models/embed\",\"supportedGenerationMethods\":[\"embedContent\"]}],\"nextPageToken\":\"next-token\"}",KEY);
        yes(gp.models.size()==1&&gp.models.get(0).id.equals("gemini-synthetic")&&gp.next.equals("next-token"));
        yes(DevProviderClient.parsePage(gemini,"next-token","{\"models\":[],\"nextPageToken\":\"next-token\"}",KEY).next==null);
        yes(DevProviderClient.parsePage(generic,null,"{\"data\":[{\"id\":\"model\"}]}",KEY).models.get(0).capability.contains("unverified"));
        blocked(()->DevProviderClient.parsePage(generic,null,"{\"data\":[],\"data\":[]}",KEY));
        blocked(()->DevProviderClient.parsePage(generic,null,"{\"data\":[{\"id\":\"abc\"}],\"x\":\"\\ud800\"}",KEY));
        String answer=DevProviderClient.parseAnswer(generic,"{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"Result "+new String(KEY)+"\\u202e\"}}]}",KEY);
        yes(answer.equals("Result [redacted]"));
        yes(DevProviderClient.display("synthetic-\u200bsecret-987654",KEY,100).equals("[redacted]"));
        yes(DevProviderClient.reviewedText("Clouds","analyze").endsWith("\n\nClouds"));
        yes(DevProviderClient.reviewedText("Clouds","respond").equals("Clouds"));
        yes(DevProviderClient.parseAnswer(gemini,"{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"private thought\",\"thought\":true},{\"text\":\"OK\"}]}}]}",KEY).equals("OK"));
        blocked(()->DevProviderClient.parseAnswer(generic,"{\"choices\":[{\"message\":{\"tool_calls\":[]}}]}",KEY));
        yes(DevProviderClient.error(401).contains("Authorization"));
        yes(DevProviderClient.error(302).equals("Redirect refused."));
        catalogAndFinishChecks(router,gemini,generic);
        dnsChecks(generic);
        routeChecks();
        sessionChecks(generic);
        draftRedactionChecks(generic);
        System.out.println(checks+" development provider protocol, DNS, gate and foreground-session checks passed (no real provider calls)");
    }
    static void outcome(Work action,DevProviderClient.CompletionState state)throws Exception{
        checks++;
        try{action.run();throw new AssertionError("Expected safe outcome rejection "+checks);}
        catch(DevProviderClient.OutcomeException expected){
            if(expected.state!=state||expected.getMessage().contains(new String(KEY)))throw new AssertionError("Wrong safe outcome "+checks);
        }
    }
    static String rows(int count,String prefix){
        StringBuilder rows=new StringBuilder("[");
        for(int i=0;i<count;i++){
            if(i>0)rows.append(',');
            rows.append("{\"id\":\"").append(prefix).append(i).append("\"}");
        }
        return rows.append(']').toString();
    }
    static void catalogAndFinishChecks(DevProviderClient.Target router,DevProviderClient.Target gemini,DevProviderClient.Target generic)throws Exception{
        DevProviderClient.Target official=target(DevProviderClient.Provider.COMPATIBLE,"https://api.openai.com/v1");
        DevProviderClient.Target literal=target(DevProviderClient.Provider.COMPATIBLE,"https://api.example.net");
        yes(literal.listEndpoint().equals("https://api.example.net/models")&&literal.endpoint("model").equals("https://api.example.net/chat/completions"));
        yes(literal.tokenProfile()==DevProviderClient.TokenProfile.COMPATIBLE_LEGACY);
        yes(official.tokenProfile()==DevProviderClient.TokenProfile.OPENAI_MODERN);
        yes(DevProviderClient.generate(official,"model",DevProviderClient.TEST_PROMPT,"test").body.contains("\"max_completion_tokens\":64"));
        yes(!DevProviderClient.generate(official,"model",DevProviderClient.TEST_PROMPT,"test").body.contains("\"max_tokens\""));
        yes(DevProviderClient.list(official,null).url.equals("https://api.openai.com/v1/models?limit=100"));
        yes(DevProviderClient.list(official,"model-1").url.contains("after=model-1"));
        DevProviderClient.Page p=DevProviderClient.parsePage(router,null,
            "{\"data\":[{\"id\":\"vendor/chat\",\"endpoints\":[\"/api/v1/chat/completions\"],\"architecture\":{\"input_modalities\":[\"text\"],\"output_modalities\":[\"text\"]}},"
            +"{\"id\":\"vendor/responses-only\",\"endpoints\":[\"/api/v1/responses\"]},{\"id\":\"vendor/unknown\"}],\"links\":{\"next\":null},\"total_count\":3}",KEY);
        yes(p.evidence==DevProviderClient.DiscoveryEvidence.AUTHENTICATED_CATALOG&&p.state==DevProviderClient.PageState.COMPLETE);
        yes(p.models.size()==2&&p.models.get(0).capability.contains("advertised")&&p.models.get(1).capability.contains("unverified"));
        p=DevProviderClient.parsePage(router,null,"{\"data\":"+rows(100,"vendor/")+ ",\"links\":{\"next\":null},\"total_count\":100}",KEY);
        yes(p.state==DevProviderClient.PageState.COMPLETE&&p.next==null&&p.rawCount==100);
        p=DevProviderClient.parsePage(router,null,"{\"data\":"+rows(100,"vendor/")+
            ",\"links\":{\"next\":\"/api/v1/models?offset=100&limit=100\"},\"total_count\":250}",KEY);
        yes(p.state==DevProviderClient.PageState.NEXT_AVAILABLE&&"100".equals(p.next));
        yes(DevProviderClient.list(router,p.next).url.startsWith("https://openrouter.ai/api/v1/models/user?"));
        p=DevProviderClient.parsePage(router,null,"{\"data\":"+rows(100,"vendor/")+
            ",\"links\":{\"next\":\"https://other.example.net/api/v1/models?offset=100&limit=100\"}}",KEY);
        yes(p.state==DevProviderClient.PageState.UNKNOWN&&p.next==null);
        p=DevProviderClient.parsePage(router,"200","{\"data\":"+rows(100,"vendor/")+
            ",\"links\":{\"next\":\"/api/v1/models?offset=300&limit=100\"},\"total_count\":400}",KEY);
        yes(p.state==DevProviderClient.PageState.LIMITED&&p.next==null);
        p=DevProviderClient.parsePage(router,null,"{\"data\":"+rows(100,"vendor/")+
            ",\"links\":{\"next\":null},\"total_count\":101}",KEY);
        yes(p.state==DevProviderClient.PageState.UNKNOWN&&p.next==null);
        p=DevProviderClient.parsePage(generic,null,"{\"data\":"+rows(105,"model-")+",\"has_more\":true,\"last_id\":\"model-104\"}",KEY);
        yes(p.evidence==DevProviderClient.DiscoveryEvidence.CATALOG_ONLY&&p.state==DevProviderClient.PageState.LIMITED&&p.models.size()==100&&p.next==null);
        p=DevProviderClient.parsePage(generic,null,"{\"data\":[{\"id\":\"manual-model\"}]}",KEY);
        yes(p.state==DevProviderClient.PageState.UNKNOWN);
        p=DevProviderClient.parsePage(official,null,"{\"data\":[{\"id\":\"model-1\"}],\"has_more\":true,\"last_id\":\"model-1\"}",KEY);
        yes(p.state==DevProviderClient.PageState.NEXT_AVAILABLE&&"model-1".equals(p.next)&&p.evidence==DevProviderClient.DiscoveryEvidence.AUTHENTICATED_CATALOG);
        p=DevProviderClient.parsePage(official,null,"{\"data\":[{\"id\":\"model-1\"}],\"has_more\":true,\"last_id\":\"other\"}",KEY);
        yes(p.state==DevProviderClient.PageState.UNKNOWN&&p.next==null);
        p=DevProviderClient.parsePage(official,"model-1","{\"data\":[{\"id\":\"model-2\"}],\"has_more\":false,\"last_id\":\"model-2\"}",KEY);
        yes(p.state==DevProviderClient.PageState.COMPLETE&&p.next==null);
        p=DevProviderClient.parsePage(gemini,null,"{\"models\":[],\"nextPageToken\":\"opaque~token\"}",KEY);
        yes(p.state==DevProviderClient.PageState.NEXT_AVAILABLE&&"opaque~token".equals(p.next));
        p=DevProviderClient.parsePage(gemini,null,"{\"models\":[],\"nextPageToken\":\"bad token\"}",KEY);
        yes(p.state==DevProviderClient.PageState.UNKNOWN&&p.next==null);
        p=DevProviderClient.parsePage(gemini,null,"{\"models\":[]}",KEY);
        yes(p.state==DevProviderClient.PageState.COMPLETE&&p.evidence==DevProviderClient.DiscoveryEvidence.AUTHENTICATED_CATALOG);
        outcome(()->DevProviderClient.parseAnswer(generic,"{\"choices\":[{\"finish_reason\":\"length\",\"message\":{\"content\":\"partial\"}}]}",KEY),DevProviderClient.CompletionState.INCOMPLETE);
        outcome(()->DevProviderClient.parseAnswer(router,"{\"error\":{\"message\":\"synthetic private error\"},\"choices\":[{\"finish_reason\":\"error\",\"message\":{\"content\":\"partial\"}}]}",KEY),DevProviderClient.CompletionState.PROVIDER_ERROR);
        outcome(()->DevProviderClient.parseAnswer(router,"{\"choices\":[{\"finish_reason\":\"stop\",\"error\":{\"code\":500},\"message\":{\"content\":\"partial\"}}]}",KEY),DevProviderClient.CompletionState.PROVIDER_ERROR);
        outcome(()->DevProviderClient.parseAnswer(generic,"{\"choices\":[{\"finish_reason\":\"content_filter\",\"message\":{\"content\":\"partial\"}}]}",KEY),DevProviderClient.CompletionState.BLOCKED);
        outcome(()->DevProviderClient.parseAnswer(generic,"{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"partial\",\"refusal\":\"untrusted\"}}]}",KEY),DevProviderClient.CompletionState.REFUSED);
        outcome(()->DevProviderClient.parseAnswer(generic,"{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"partial\",\"tool_calls\":[{}]}}]}",KEY),DevProviderClient.CompletionState.TOOL_OUTPUT);
        outcome(()->DevProviderClient.parseAnswer(generic,"{\"choices\":[{\"message\":{\"content\":\"unknown finish\"}}]}",KEY),DevProviderClient.CompletionState.UNVERIFIED);
        outcome(()->DevProviderClient.parseAnswer(gemini,"{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\",\"content\":{\"parts\":[{\"text\":\"partial\"}]}}]}",KEY),DevProviderClient.CompletionState.INCOMPLETE);
        outcome(()->DevProviderClient.parseAnswer(gemini,"{\"candidates\":[{\"finishReason\":\"CONTINUATION\",\"content\":{\"parts\":[{\"text\":\"partial\"}]}}]}",KEY),DevProviderClient.CompletionState.INCOMPLETE);
        outcome(()->DevProviderClient.parseAnswer(gemini,"{\"promptFeedback\":{\"blockReason\":\"SAFETY\"},\"candidates\":[]}",KEY),DevProviderClient.CompletionState.BLOCKED);
        outcome(()->DevProviderClient.parseAnswer(gemini,"{\"candidates\":[{\"finishReason\":\"SAFETY\",\"content\":{\"parts\":[{\"text\":\"partial\"}]}}]}",KEY),DevProviderClient.CompletionState.BLOCKED);
        outcome(()->DevProviderClient.parseAnswer(gemini,"{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"functionCall\":{}}]}}]}",KEY),DevProviderClient.CompletionState.TOOL_OUTPUT);
        outcome(()->DevProviderClient.parseAnswer(gemini,"{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"unknown finish\"}]}}]}",KEY),DevProviderClient.CompletionState.UNVERIFIED);
        char[] longText=new char[8001];Arrays.fill(longText,'x');
        outcome(()->DevProviderClient.parseAnswer(generic,"{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\""+new String(longText)+"\"}}]}",KEY),DevProviderClient.CompletionState.INCOMPLETE);
        yes(DevProviderClient.error(402).contains("402")&&DevProviderClient.error(402).contains("credits"));
        yes(DevProviderClient.error(408).contains("uncertain")&&DevProviderClient.error(429).contains("quota"));
        char[] marker="[redacted]".toCharArray();
        yes(!DevProviderClient.containsKey(DevProviderClient.display("echo "+new String(marker),marker,100),marker));
    }
    static void dnsChecks(DevProviderClient.Target generic)throws Exception{
        InetAddress local=InetAddress.getByAddress(new byte[]{127,0,0,1}),publicIp=InetAddress.getByAddress(new byte[]{8,8,8,8});
        AtomicInteger resolverCalls=new AtomicInteger();
        DevProviderClient.ReviewedDns reviewed=new DevProviderClient.ReviewedDns(generic.host,name->{resolverCalls.incrementAndGet();return Arrays.asList(publicIp);});
        yes(reviewed.lookup(generic.host).equals(Arrays.asList(publicIp)));
        yes(reviewed.lookup(generic.host).equals(Arrays.asList(publicIp))&&resolverCalls.get()==1);
        yes(reviewed.vetted(publicIp)&&!reviewed.vetted(local));
        blocked(()->reviewed.lookup("other.example.net"));
        DevProviderClient.ReviewedDns mixed=new DevProviderClient.ReviewedDns(generic.host,name->Arrays.asList(publicIp,local));
        blocked(()->mixed.lookup(generic.host));
        AtomicInteger sockets=new AtomicInteger();
        SocketFactory never=new SocketFactory(){
            private Socket fail()throws IOException{sockets.incrementAndGet();throw new IOException("synthetic");}
            @Override public Socket createSocket()throws IOException{return fail();}
            public Socket createSocket(String h,int p)throws IOException{return fail();}
            public Socket createSocket(String h,int p,InetAddress a,int l)throws IOException{return fail();}
            public Socket createSocket(InetAddress a,int p)throws IOException{return fail();}
            public Socket createSocket(InetAddress a,int p,InetAddress b,int l)throws IOException{return fail();}
        };
        DevProviderClient.Network network=new DevProviderClient.Network(name->Arrays.asList(publicIp,local),never);
        blocked(()->network.exchange(DevProviderClient.list(generic,null),KEY,new AtomicBoolean()));
        yes(sockets.get()==0);
    }
    static void routeChecks(){
        Map<String,String> empty=Collections.emptyMap();
        yes(RequestRouter.plan("Explain clouds",false,empty,empty,false,true).route==RequestRouter.Route.CLOUD_REPLY);
        yes(RequestRouter.plan("Open calculator",false,empty,empty,false,true).route==RequestRouter.Route.ACTION_REVIEW);
        yes(RequestRouter.plan("Open calculator",true,empty,empty,false,true).route==RequestRouter.Route.CLOUD_ANALYSIS);
        yes(RequestRouter.plan("Explain clouds",false,empty,empty,true,true).route==RequestRouter.Route.OFFLINE_ONLY);
        yes(RequestRouter.plan("Explain clouds",false,empty,empty,false,false).route==RequestRouter.Route.CLOUD_SETUP);
        yes(RequestRouter.plan("My password is secret",false,empty,empty,false,true).route==RequestRouter.Route.PRIVATE_BLOCK);
        yes(RequestRouter.plan("My password is secret",true,empty,empty,false,true).route==RequestRouter.Route.PRIVATE_BLOCK);
    }
    static void draftRedactionChecks(DevProviderClient.Target generic)throws Exception{
        DevProviderSession session=new DevProviderSession(Runnable::run,()->(spec,key,stop)->{
            throw new AssertionError("Draft redaction must never call a provider");
        });
        try{
            yes(session.enable(generic,"model",KEY));
            String ordinary="Keep this Hindi ड्राफ्ट\nwith contextual joiner \u200c and spaces. ";
            yes(session.redactDraft(ordinary)==ordinary);
            String key=new String(KEY);
            String raw=ordinary+key+" + "+key+" tail";
            String clean=session.redactDraft(raw);
            yes(clean.equals(ordinary+"[redacted] + [redacted] tail"));
            yes(!session.containsSecret(clean));
            yes(session.redactDraft(key).equals("[redacted]"));
            yes(session.redactDraft("prefix "+key.substring(1)+" suffix").equals("prefix "+key.substring(1)+" suffix"));
            String savedDraft=session.redactDraft(raw);session.disable();
            yes(savedDraft.equals(clean)&&!savedDraft.contains(key));
            yes(session.redactDraft(ordinary)==ordinary);

            // The user could type a future key before navigating to configure it.
            // Replacing the session must remove old matches, then newly recognized matches.
            String nextKey="test-only-replacement-value";
            String preexisting=ordinary+key+" then "+nextKey+" tail";
            yes(session.redactDraft(preexisting)==preexisting);
            yes(session.enable(generic,"model",KEY));
            String beforeReplace=session.redactDraft(preexisting);
            yes(beforeReplace.equals(ordinary+"[redacted] then "+nextKey+" tail"));
            yes(session.enable(generic,"next-model",nextKey.toCharArray()));
            String afterReplace=session.redactDraft(beforeReplace);
            yes(afterReplace.equals(ordinary+"[redacted] then [redacted] tail"));
            session.disable();
            yes(session.redactDraft(afterReplace).equals(afterReplace));
        }finally{session.close();}
        char[] markerKey="[redacted]".toCharArray();
        String markerDraft=DevProviderClient.redactDraft("Keep "+new String(markerKey)+" tail",markerKey);
        yes(markerDraft.equals("Keep █ tail")&&!DevProviderClient.containsKey(markerDraft,markerKey));
        char[] boundaryKey="abcd[red".toCharArray();
        String boundary=DevProviderClient.redactDraft("abcd"+new String(boundaryKey)+" tail",boundaryKey);
        yes(boundary.equals("abcd█ tail")&&!DevProviderClient.containsKey(boundary,boundaryKey));
        // The actual Activity must redact before each state/navigation capture or key invalidation.
        String source=new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("src/com/phonei/app/MainActivity.java")),
            java.nio.charset.StandardCharsets.UTF_8);
        String redaction=source.substring(source.indexOf("void redactDevCredentialDraft("),source.indexOf("final PageTrail navigation"));
        yes(redaction.contains("input.setSelection(input.length())"));
        String saved=source.substring(source.indexOf("void onSaveInstanceState("),source.indexOf("void onResume()"));
        yes(saved.indexOf("redactDevCredentialDraft();")>=0&&saved.indexOf("redactDevCredentialDraft();")<saved.indexOf("super.onSaveInstanceState("));
        String pause=source.substring(source.indexOf("void onPause()"),source.indexOf("void onDestroy()"));
        yes(pause.indexOf("redactDevCredentialDraft();")>=0&&pause.indexOf("redactDevCredentialDraft();")<pause.indexOf("devProviderSession.disable()"));
        String nav=source.substring(source.indexOf("void displayPage("),source.indexOf("void persist()"));
        yes(nav.indexOf("redactDevCredentialDraft();")>=0&&nav.indexOf("redactDevCredentialDraft();")<nav.indexOf("draft=input.getText()"));

        String dialog=new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("src/com/phonei/app/DevProviderDialog.java")),
            java.nio.charset.StandardCharsets.UTF_8);
        String redact="activity.redactDevCredentialDraft();";
        String enable=dialog.substring(dialog.indexOf("private void enable()"),dialog.indexOf("private void confirm("));
        int oldKey=enable.indexOf(redact),replaceKey=enable.indexOf("session.enable(target,id,secret)"),newKey=enable.lastIndexOf(redact);
        if(!(oldKey>=0&&oldKey<replaceKey&&replaceKey<newKey&&newKey<enable.indexOf("dialog.dismiss()")))
            throw new AssertionError("Redact the retiring and newly recognized credentials before returning to the app");
        checks++;
        int startDisable=dialog.indexOf("private void disableSession()");
        yes(startDisable>=0);
        String disable=dialog.substring(startDisable,dialog.indexOf("private void resetTestEvidence()"));
        yes(disable.indexOf(redact)>=0&&disable.indexOf(redact)<disable.indexOf("session.disable()"));
        yes(dialog.contains("disableSession();clearDraft();"));
        yes(dialog.contains("if(old!=null&&!Objects.equals(old.target,next))disableSession();"));
    }
    static void sessionChecks(DevProviderClient.Target generic)throws Exception{
        AtomicInteger calls=new AtomicInteger();CountDownLatch reply=new CountDownLatch(1);AtomicReference<String> result=new AtomicReference<>();
        DevProviderSession session=new DevProviderSession(Runnable::run,()->(spec,key,stopped)->{
            calls.incrementAndGet();yes(Arrays.equals(KEY,key));yes(spec.url.equals(generic.base+"/chat/completions"));
            return new DevProviderClient.Reply(200,"{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"OK\"}}]}");
        });
        try{
            yes(!session.enabled()&&session.review()==null);
            yes(session.enable(generic,"model",KEY));
            DevProviderSession.Review review=session.review();
            yes(review!=null&&session.stillCurrent(review));
            yes(!session.send(null,"Explain clouds","respond",(p,a,e)->{}));
            yes(!session.send(review,"My password is secret","respond",(p,a,e)->{}));
            yes(!session.send(review,new String(KEY),"respond",(p,a,e)->{}));
            yes(calls.get()==0);
            yes(session.send(review,"Explain clouds","respond",(p,a,e)->{result.set(a);reply.countDown();}));
            yes(reply.await(4,TimeUnit.SECONDS)&&"OK".equals(result.get())&&calls.get()==1);
            session.disable();yes(!session.enabled()&&!session.stillCurrent(review));
            yes(!session.send(review,"Explain clouds","respond",(p,a,e)->{}));
            yes(session.enable(generic,"other",KEY)&&!session.stillCurrent(review));
            yes(!session.send(review,"Explain clouds","respond",(p,a,e)->{}));
        }finally{session.close();}
        AtomicInteger rejectedCalls=new AtomicInteger();CountDownLatch failed=new CountDownLatch(1);
        DevProviderSession one=new DevProviderSession(Runnable::run,()->(spec,key,stop)->{
            rejectedCalls.incrementAndGet();return new DevProviderClient.Reply(401,"untrusted "+new String(KEY));
        });
        try{
            yes(one.enable(generic,"model",KEY));
            yes(one.send(one.review(),"Explain clouds","respond",(p,a,e)->{yes(a==null&&e!=null&&!e.contains(new String(KEY)));failed.countDown();}));
            yes(failed.await(4,TimeUnit.SECONDS)&&rejectedCalls.get()==1);
        }finally{one.close();}
        AtomicInteger incompleteCalls=new AtomicInteger();CountDownLatch incompleteDone=new CountDownLatch(1);
        DevProviderSession incomplete=new DevProviderSession(Runnable::run,()->(spec,key,stop)->{
            incompleteCalls.incrementAndGet();
            return new DevProviderClient.Reply(200,"{\"choices\":[{\"finish_reason\":\"length\",\"message\":{\"content\":\"partial "+new String(KEY)+"\"}}]}");
        });
        try{
            yes(incomplete.enable(generic,"model",KEY));
            DevProviderSession.Review current=incomplete.review();
            yes(incomplete.send(current,"Explain clouds","respond",(p,a,e)->{
                yes(a==null&&e.contains("incomplete")&&e.contains("not verified")&&!e.contains(new String(KEY)));incompleteDone.countDown();
            }));
            yes(incompleteDone.await(4,TimeUnit.SECONDS)&&incompleteCalls.get()==1&&incomplete.stillCurrent(current));
        }finally{incomplete.close();}
        CountDownLatch started=new CountDownLatch(1),release=new CountDownLatch(1);
        AtomicInteger callbacks=new AtomicInteger();
        DevProviderSession pending=new DevProviderSession(Runnable::run,()->(spec,key,stop)->{
            started.countDown();
            try{release.await(2,TimeUnit.SECONDS);}catch(InterruptedException ignored){}
            return new DevProviderClient.Reply(200,"{\"choices\":[{\"finish_reason\":\"length\",\"message\":{\"content\":\"late\"}}]}");
        });
        try{
            yes(pending.enable(generic,"model",KEY));
            yes(pending.send(pending.review(),"Explain clouds","respond",(p,a,e)->callbacks.incrementAndGet()));
            yes(started.await(4,TimeUnit.SECONDS));pending.disable();release.countDown();Thread.sleep(100);
            yes(callbacks.get()==0&&!pending.enabled());
        }finally{pending.close();}
    }
}
