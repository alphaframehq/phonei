package com.phonei.app;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;

/** Pure strict parser of the read-only authenticated gateway v1 capability snapshot.
 * A configured route is metadata, never a provider/model/health or successful-call test. */
final class GatewayCapabilities {
    static final int MAX_BODY_BYTES=4096;
    enum Streaming { DISABLED, LIMITED, CONFIGURED }
    private static final Set<String> OPERATIONS=set("analyze","localize","respond","route");
    private static final Set<String> SLOTS=set("analysis","fast","main");
    final Streaming streaming;
    final Set<String> languages,eligibleSlots;
    private GatewayCapabilities(Streaming state,Set<String> languages,Set<String> targets){
        this.streaming=state;this.languages=Collections.unmodifiableSet(languages);
        eligibleSlots=Collections.unmodifiableSet(targets);
    }
    static GatewayCapabilities parse(byte[] body)throws IOException{
        if(body==null||body.length==0||body.length>MAX_BODY_BYTES)throw invalid();
        try{
            String json=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body)).toString();
            Map<String,Object> root=DevProviderJson.object(DevProviderJson.parse(json));
            fields(root,"version","operations","languages","request","streaming","provider_verification");
            exactInt(root,"version",1);literal(root,"provider_verification","not_checked");
            if(!array(root,"operations",4,"[a-z_]{1,16}").equals(OPERATIONS))throw invalid();
            Set<String> languages=array(root,"languages",64,"[A-Za-z]{2,16}(?:-[A-Za-z0-9]{2,8})?");
            if(languages.isEmpty()||!languages.contains("Auto"))throw invalid();
            Map<String,Object> req=DevProviderJson.object(root.get("request"));
            fields(req,"max_body_bytes","max_text_codepoints");
            exactInt(req,"max_body_bytes",16384);exactInt(req,"max_text_codepoints",2000);
            Map<String,Object> stream=DevProviderJson.object(root.get("streaming"));
            fields(stream,"state","protocol","operation","eligible_target_slots","max_frame_bytes","max_frames",
                "max_response_bytes","max_delta_utf8_bytes","max_text_codepoints","max_text_utf8_bytes");
            literal(stream,"protocol","ndjson-v1");literal(stream,"operation","respond");
            exactInt(stream,"max_frame_bytes",8192);exactInt(stream,"max_frames",1024);
            exactInt(stream,"max_response_bytes",262144);exactInt(stream,"max_delta_utf8_bytes",1024);
            exactInt(stream,"max_text_codepoints",12000);exactInt(stream,"max_text_utf8_bytes",48000);
            Set<String> slots=array(stream,"eligible_target_slots",3,"[a-z]{1,16}");
            if(!SLOTS.containsAll(slots))throw invalid();
            Streaming state;
            switch(DevProviderJson.str(stream.get("state"))){
                case "disabled":state=Streaming.DISABLED;break;
                case "limited":state=Streaming.LIMITED;break;
                case "configured":state=Streaming.CONFIGURED;break;
                default:throw invalid();
            }
            if((state==Streaming.DISABLED&&!slots.isEmpty())
                ||(state==Streaming.LIMITED&&(slots.isEmpty()||slots.size()==3))
                ||(state==Streaming.CONFIGURED&&!slots.equals(SLOTS)))throw invalid();
            return new GatewayCapabilities(state,languages,slots);
        }catch(IOException|RuntimeException malformed){throw invalid();}
    }
    private static Set<String> set(String... values){return new LinkedHashSet<>(Arrays.asList(values));}
    private static Set<String> array(Map<String,Object> object,String key,int max,String pattern)throws IOException{
        List<Object> raw=DevProviderJson.array(object.get(key));
        if(raw.size()>max)throw invalid();
        Set<String> values=new LinkedHashSet<>();
        for(Object item:raw){
            String value=DevProviderJson.str(item);
            if(!value.matches(pattern)||!values.add(value))throw invalid();
        }
        return values;
    }
    private static void fields(Map<String,Object> value,String... expected)throws IOException{
        if(!value.keySet().equals(set(expected)))throw invalid();
    }
    private static void literal(Map<String,Object> map,String name,String text)throws IOException{
        if(!text.equals(map.get(name)))throw invalid();
    }
    private static void exactInt(Map<String,Object> map,String name,long exact)throws IOException{
        Long value=DevProviderJson.nonnegativeInteger(map.get(name));
        if(value==null||value!=exact)throw invalid();
    }
    private static IOException invalid(){return new IOException("Invalid gateway capability response");}
}
