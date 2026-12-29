package com.phonei.app;
import java.nio.charset.StandardCharsets;
public final class GatewayCapabilitiesTest {
    static int count;
    static void check(boolean yes,String label){count++;if(!yes)throw new AssertionError(label);}
    static byte[] b(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static String data(String state,String slots){
        return "{\"version\":1,\"operations\":[\"analyze\",\"localize\",\"respond\",\"route\"],"
            + "\"languages\":[\"Auto\",\"English\",\"Hindi\",\"Hinglish\",\"bn\",\"ur\",\"ja\"],"
            + "\"request\":{\"max_body_bytes\":16384,\"max_text_codepoints\":2000},"
            + "\"streaming\":{\"state\":\""+state+"\",\"protocol\":\"ndjson-v1\",\"operation\":\"respond\","
            + "\"eligible_target_slots\":"+slots+",\"max_frame_bytes\":8192,\"max_frames\":1024,"
            + "\"max_response_bytes\":262144,\"max_delta_utf8_bytes\":1024,\"max_text_codepoints\":12000,"
            + "\"max_text_utf8_bytes\":48000},\"provider_verification\":\"not_checked\"}";
    }
    static void invalid(String raw,String name)throws Exception{
        try{GatewayCapabilities.parse(b(raw));throw new AssertionError("accepted "+name);}
        catch(java.io.IOException expected){check(true,name);}
    }
    public static void main(String[] args)throws Exception{
        String all=data("configured","[\"analysis\",\"fast\",\"main\"]");
        String limited=data("limited","[\"main\"]"),disabled=data("disabled","[]");
        check(GatewayCapabilities.parse(b(all)).streaming==GatewayCapabilities.Streaming.CONFIGURED,"configured");
        check(GatewayCapabilities.parse(b(limited)).streaming==GatewayCapabilities.Streaming.LIMITED,"limited");
        check(GatewayCapabilities.parse(b(disabled)).streaming==GatewayCapabilities.Streaming.DISABLED,"disabled");
        invalid(all.replace("\"version\":1","\"version\":\"1\""),"typed version");
        invalid(all.replace("\"version\":1","\"version\":1,\"version\":1"),"duplicate key");
        invalid(all.replace("not_checked","healthy"),"no live health claim");
        invalid(all.replace("\"route\"","\"execute\""),"allowed operation set");
        invalid(all.replace("\"Auto\"","\"xx\""),"required fallback language");
        invalid(all.replace("\"English\"","\"Hindi\""),"duplicate languages");
        invalid(all.replace("\"ja\"","\"http://oops.invalid\""),"bounded language grammar");
        invalid(all.replace("16384","16385"),"fixed request bound");
        invalid(all.replace("8192","8193"),"fixed frame bound");
        invalid(all.replace("262144","999999"),"fixed total wire bound");
        invalid(all.replace("ndjson-v1","ndjson-v2"),"unsupported protocol");
        invalid(all.replace("\"operation\":\"respond\"","\"operation\":\"route\""),"text conversation only");
        invalid(data("configured","[\"main\"]"),"configured inconsistent slots");
        invalid(data("limited","[]"),"empty limited slots");
        invalid(data("limited","[\"fast\",\"main\",\"analysis\"]"),"limited with all slots");
        invalid(data("disabled","[\"fast\"]"),"disabled with slots");
        invalid(data("limited","[\"main\",\"main\"]"),"duplicate target");
        invalid(data("limited","[\"unknown\"]"),"unknown target slot");
        invalid(all.replace("\"version\":1","\"version\":1,\"provider_url\":\"not-a-capability\""),"sensitive extra field");
        invalid(all+" ".repeat(4096),"bounded response");
        byte[] malformed=b(all);malformed[5]=(byte)0xff;
        try{GatewayCapabilities.parse(malformed);throw new AssertionError("bad UTF8");}
        catch(java.io.IOException e){check(true,"strict UTF8");}

        GatewayCapabilityState s=new GatewayCapabilityState();
        String origin="https://fixture.example";
        GatewayCapabilityState.Mode stream=GatewayCapabilityState.Mode.STREAM_REPLY,complete=GatewayCapabilityState.Mode.COMPLETE_REPLY;
        check(s.decide(stream,true,"respond","Hindi",origin,1,100)==GatewayCapabilityState.Decision.BLOCK_UNKNOWN,"unknown never sends stream");
        check(s.decide(complete,true,"respond","Hindi",origin,1,100)==GatewayCapabilityState.Decision.SEND_COMPLETE,"manually chosen complete independent");
        s.record(origin,1,200,200,b(all));
        check(s.observation(origin,1,201)==GatewayCapabilityState.Observation.CONFIGURED,"bound current observation");
        check(s.decide(stream,true,"respond","Hindi",origin,1,201)==GatewayCapabilityState.Decision.SEND_STREAM,"explicit stream before spend supported");
        check(s.decide(stream,true,"analyze","Hindi",origin,1,201)==GatewayCapabilityState.Decision.BLOCK_UNSUPPORTED_OPERATION,"other role not stream");
        check(s.decide(stream,true,"respond","zz",origin,1,201)==GatewayCapabilityState.Decision.BLOCK_UNSUPPORTED_LANGUAGE,"unadvertised language");
        check(s.decide(stream,false,"respond","Hindi",origin,1,201)==GatewayCapabilityState.Decision.BLOCK_SETUP,"setup remains authoritative");
        check(s.observation("https://next.example",1,201)==GatewayCapabilityState.Observation.STALE,"origin change invalidates");
        check(s.observation(origin,2,201)==GatewayCapabilityState.Observation.STALE,"credential revision invalidates");
        check(s.observation(origin,1,199)==GatewayCapabilityState.Observation.STALE,"backward elapsed clock invalidates");
        check(s.observation(origin,1,200+GatewayCapabilityState.MAX_AGE_MS)==GatewayCapabilityState.Observation.STALE,"bounded snapshot expired");
        check(s.decide(stream,true,"respond","Hindi",origin,2,201)==GatewayCapabilityState.Decision.BLOCK_STALE,"stale does not downgrade");
        s.record(origin,2,202,200,b(limited));
        check(s.decide(stream,true,"respond","Auto",origin,2,203)==GatewayCapabilityState.Decision.BLOCK_LIMITED,"partial slot coverage doesn't predict route");
        check(s.decide(complete,true,"respond","Auto",origin,2,203)==GatewayCapabilityState.Decision.SEND_COMPLETE,"explicit whole reply possible");
        s.record(origin,2,204,200,b(disabled));
        check(s.decide(stream,true,"respond","Auto",origin,2,205)==GatewayCapabilityState.Decision.BLOCK_DISABLED,"disabled no stream");
        s.record(origin,2,206,404,new byte[0]);
        check(s.observation(origin,2,207)==GatewayCapabilityState.Observation.UNAVAILABLE,"old proxy route absent");
        check(s.decide(stream,true,"respond","Auto",origin,2,207)==GatewayCapabilityState.Decision.BLOCK_UNKNOWN,"old route no implicit fallback");
        s.record(origin,2,208,401,new byte[0]);
        check(s.decide(stream,true,"respond","Auto",origin,2,209)==GatewayCapabilityState.Decision.BLOCK_REAUTH,"revoked auth blocked");
        check(s.decide(complete,true,"respond","Auto",origin,2,209)==GatewayCapabilityState.Decision.BLOCK_REAUTH,"known auth rejection not routed");
        check(s.observation(origin,2,208+GatewayCapabilityState.MAX_AGE_MS)==GatewayCapabilityState.Observation.REAUTHENTICATE,"rejected auth remains sticky");
        check(s.observation(origin,3,208+GatewayCapabilityState.MAX_AGE_MS)==GatewayCapabilityState.Observation.STALE,"new revision invalidates old rejection");
        s.recordFetch(origin,2,210,GatewayCapabilities.parse(b(all)),null);
        check(s.observation(origin,2,211)==GatewayCapabilityState.Observation.CONFIGURED,"fresh authenticated result resolves previous rejection");
        s.recordFetch(origin,2,212,null,GatewayOnboarding.Code.INVALID_RESPONSE);
        check(s.observation(origin,2,213)==GatewayCapabilityState.Observation.INVALID,"typed callback malformed");
        s.recordFetch(origin,2,214,null,GatewayOnboarding.Code.INSTALLATION_REQUIRED);
        check(s.observation(origin,2,215)==GatewayCapabilityState.Observation.REAUTHENTICATE,"typed callback installation required");
        s.record(origin,2,216,200,b("garbage"));
        check(s.observation(origin,2,217)==GatewayCapabilityState.Observation.INVALID,"malformed metadata");
        s.clear();
        check(s.observation(origin,2,211)==GatewayCapabilityState.Observation.NOT_CHECKED,"clear origin/revision");
        System.out.println("GatewayCapabilities: "+count+" checks passed");
    }
}
