package com.phonei.app;
import java.nio.charset.StandardCharsets;

/** No network, provider, token, or release override. Future enabled branch only synthetic. */
public final class GatewayReplyReviewTest {
    static int checks;
    static final String ORIGIN="https://fixture.invalid", PROD="com.phonei.app", DEV="com.phonei.app.dev";
    static final long REV=7,NOW=1000;
    static void check(boolean yes,String label){checks++;if(!yes)throw new AssertionError(label);}
    static final GatewayCapabilityState s=new GatewayCapabilityState();
    static void record(String state,String slots,long stamp){
        s.record(ORIGIN,REV,stamp,200,GatewayCapabilitiesTest.data(state,slots).getBytes(StandardCharsets.UTF_8));
    }
    static GatewayReplyReview review(String packageId,boolean debug,boolean qa,boolean release,String op,String lang,boolean ready,long now){
        return GatewayReplyReview.create(ORIGIN,REV,op,lang,ready,s,now,packageId,debug,qa,release);
    }
    static boolean send(GatewayReplyReview r,String origin,long rev,String lang,boolean ready,long now,
            String pkg,boolean debug,boolean qa,boolean approved){
        return r.canSend(origin,rev,lang,ready,s,now,pkg,debug,qa,approved);
    }
    public static void main(String[] args){
        check(!GatewayReplyReview.RELEASE_STREAMING_APPROVED,"shipped rollout explicitly closed");
        record("configured","[\"analysis\",\"fast\",\"main\"]",NOW);
        for(String pkg:new String[]{PROD,"com.phonei.app.direct",DEV,"com.phonei.app.direct.dev","other.app","com.phonei.app.dev.evil"})
            for(boolean debug:new boolean[]{false,true})
                for(boolean qa:new boolean[]{false,true}){
                    GatewayReplyReview r=review(pkg,debug,qa,GatewayReplyReview.RELEASE_STREAMING_APPROVED,"respond","Hindi",true,NOW);
                    boolean dev=DevProviderClient.allowedBuild(pkg,debug)&&qa;
                    check(r!=null&&(r.mode==GatewayReplyReview.Mode.DEVELOPMENT_STREAM)==dev,"exact independent debug fixture gate");
                    check(r.mode!=GatewayReplyReview.Mode.PRODUCTION_STREAM,"disabled production rollout resistant to flags");
                    check(send(r,ORIGIN,REV,"Hindi",true,NOW,pkg,debug,qa,false),"unchanged explicitly reviewed mode accepted");
                }
        GatewayReplyReview production=review(PROD,false,true,true,"respond","Hindi",true,NOW);
        check(production.mode==GatewayReplyReview.Mode.PRODUCTION_STREAM,"synthetic approved release requires configured all slots");
        check(review("com.phonei.app.direct",false,false,true,"respond","Auto",true,NOW).mode==GatewayReplyReview.Mode.PRODUCTION_STREAM,"direct release exact identity");
        check(review(PROD,true,true,true,"respond","Hindi",true,NOW).mode==GatewayReplyReview.Mode.COMPLETE,"debug flag cannot unlock release");
        check(review("other.app",false,true,true,"respond","Hindi",true,NOW).mode==GatewayReplyReview.Mode.COMPLETE,"unknown identity cannot unlock");
        check(review(PROD,false,true,true,"analyze","Hindi",true,NOW).mode==GatewayReplyReview.Mode.COMPLETE,"analyze not streamed");
        check(review(PROD,false,false,true,"respond","xx",true,NOW).mode==GatewayReplyReview.Mode.COMPLETE,"unadvertised language never stream");
        check(review(PROD,false,true,true,"respond","Hindi",false,NOW)==null,"not ready cannot review");
        check(review(PROD,false,true,true,"route","Hindi",true,NOW)==null,"unsupported operation not offered");
        check(send(production,ORIGIN,REV,"Hindi",true,NOW,PROD,false,false,true),"approved exact review");
        check(!send(production,ORIGIN,REV,"Hindi",true,NOW,PROD,false,true,false),"approval removed blocks, not whole reply");
        check(!send(production,ORIGIN,REV,"Hindi",true,NOW,PROD,true,true,true),"debug identity changed blocks");
        check(!send(production,ORIGIN,REV,"Hindi",true,NOW,DEV,true,true,true),"dev identity cannot substitute");
        check(!send(production,"https://other.invalid",REV,"Hindi",true,NOW,PROD,false,false,true),"origin change invalidates");
        check(!send(production,ORIGIN,REV+1,"Hindi",true,NOW,PROD,false,false,true),"credential revision change invalidates");
        check(!send(production,ORIGIN,REV,"English",true,NOW,PROD,false,false,true),"reviewed language immutable");
        check(!send(production,ORIGIN,REV,"Hindi",false,NOW,PROD,false,false,true),"ready or expiry changed");
        check(!send(production,ORIGIN,REV,"Hindi",true,NOW+GatewayCapabilityState.MAX_AGE_MS,PROD,false,false,true),"stale metadata blocks original mode");
        check(!send(production,ORIGIN,REV,"Hindi",true,NOW-1,PROD,false,false,true),"clock rollback blocks");
        record("limited","[\"main\"]",NOW);
        check(!send(production,ORIGIN,REV,"Hindi",true,NOW,PROD,false,false,true),"limited no implicit fallback");
        GatewayReplyReview complete=review(PROD,false,false,true,"respond","Hindi",true,NOW);
        check(complete.mode==GatewayReplyReview.Mode.COMPLETE,"separate new complete review");
        record("configured","[\"analysis\",\"fast\",\"main\"]",NOW);
        check(send(complete,ORIGIN,REV,"Hindi",true,NOW,PROD,false,false,true)&&!complete.streaming(),"complete review cannot silently become streaming");
        record("disabled","[]",NOW);
        check(!send(production,ORIGIN,REV,"Hindi",true,NOW,PROD,false,false,true),"disabled before send");
        s.record(ORIGIN,REV,NOW,404,new byte[0]);
        check(!send(production,ORIGIN,REV,"Hindi",true,NOW,PROD,false,false,true),"proxy denied route blocks");
        s.record(ORIGIN,REV,NOW,401,new byte[0]);
        check(!send(production,ORIGIN,REV,"Hindi",true,NOW+999999,PROD,false,false,true),"401 sticky stream rejection");
        check(!send(complete,ORIGIN,REV,"Hindi",true,NOW,PROD,false,false,true),"401 blocks previously reviewed complete");
        check(review(PROD,false,true,true,"respond","Hindi",true,NOW)==null,"401 prevents new review");
        s.clear();
        GatewayReplyReview fixture=review(DEV,true,true,false,"respond","Hindi",true,NOW);
        check(fixture.mode==GatewayReplyReview.Mode.DEVELOPMENT_STREAM,"isolated debug synthetic fixture preserved");
        check(!send(fixture,ORIGIN,REV,"Hindi",true,NOW,DEV,true,false,false),"QA toggle disabled after review");
        check(!send(fixture,ORIGIN,REV,"Hindi",true,NOW,PROD,true,true,true),"production cannot reuse fixture review");
        System.out.println("GatewayReplyReview: "+checks+" independent reviewed-mode assertions passed");
    }
}
