package com.phonei.app;

import java.io.IOException;

/** In-memory observation binding. No bearer, persistence, provider call or retry. */
final class GatewayCapabilityState {
    static final long MAX_AGE_MS=5*60_000L;
    enum Observation { NOT_CHECKED, UNAVAILABLE, REAUTHENTICATE, INVALID, DISABLED, LIMITED, CONFIGURED, STALE }
    enum Mode { COMPLETE_REPLY, STREAM_REPLY }
    enum Decision { SEND_COMPLETE, SEND_STREAM, BLOCK_SETUP, BLOCK_REAUTH, BLOCK_UNKNOWN, BLOCK_STALE,
        BLOCK_UNSUPPORTED_OPERATION, BLOCK_UNSUPPORTED_LANGUAGE, BLOCK_DISABLED, BLOCK_LIMITED }
    private String origin;
    private long revision,observed;
    private Observation result=Observation.NOT_CHECKED;
    private GatewayCapabilities value;
    void clear(){origin=null;revision=0;observed=0;value=null;result=Observation.NOT_CHECKED;}
    void record(String endpoint,long currentRevision,long elapsedNow,int status,byte[] body){
        String normalized=GatewaySession.originOf(endpoint);
        if(normalized==null||currentRevision<0||elapsedNow<0){clear();return;}
        origin=normalized;revision=currentRevision;observed=elapsedNow;value=null;
        if(status==401){result=Observation.REAUTHENTICATE;return;}
        if(status!=200){result=Observation.UNAVAILABLE;return;}
        try{
            value=GatewayCapabilities.parse(body);
            switch(value.streaming){
                case DISABLED:result=Observation.DISABLED;break;
                case LIMITED:result=Observation.LIMITED;break;
                case CONFIGURED:result=Observation.CONFIGURED;break;
                default:result=Observation.INVALID;
            }
        }catch(IOException invalid){result=Observation.INVALID;}
    }
    void recordFetch(String endpoint,long currentRevision,long elapsedNow,GatewayCapabilities capabilities,GatewayOnboarding.Code error){
        String normalized=GatewaySession.originOf(endpoint);
        if(normalized==null||currentRevision<0||elapsedNow<0){clear();return;}
        origin=normalized;revision=currentRevision;observed=elapsedNow;value=null;
        if(error!=null||capabilities==null){
            if(error==GatewayOnboarding.Code.REAUTHENTICATE||error==GatewayOnboarding.Code.INSTALLATION_REQUIRED)result=Observation.REAUTHENTICATE;
            else if(error==GatewayOnboarding.Code.INVALID_RESPONSE)result=Observation.INVALID;
            else result=Observation.UNAVAILABLE;
            return;
        }
        value=capabilities;
        switch(value.streaming){
            case DISABLED:result=Observation.DISABLED;break;
            case LIMITED:result=Observation.LIMITED;break;
            case CONFIGURED:result=Observation.CONFIGURED;break;
            default:result=Observation.INVALID;
        }
    }
    Observation observation(String endpoint,long rev,long now){
        if(result==Observation.NOT_CHECKED)return result;
        if(revision!=rev||!GatewaySession.sameOrigin(origin,endpoint))return Observation.STALE;
        // A rejected credential is not made valid by the passage of time.
        // Only a new credential/revision or a fresh authenticated result clears it.
        if(result==Observation.REAUTHENTICATE)return result;
        if(now<observed||now-observed>=MAX_AGE_MS)return Observation.STALE;
        return result;
    }
    Decision decide(Mode explicitlyReviewed,boolean gatewayReady,String operation,String language,
                    String endpoint,long rev,long now){
        if(!gatewayReady||explicitlyReviewed==null)return Decision.BLOCK_SETUP;
        if(!"respond".equals(operation)&&!"analyze".equals(operation))return Decision.BLOCK_UNSUPPORTED_OPERATION;
        Observation current=observation(endpoint,rev,now);
        if(current==Observation.REAUTHENTICATE)return Decision.BLOCK_REAUTH;
        // Complete replies are an independent reviewed choice; never a fallback from failed stream.
        if(explicitlyReviewed==Mode.COMPLETE_REPLY)return Decision.SEND_COMPLETE;
        if(!"respond".equals(operation))return Decision.BLOCK_UNSUPPORTED_OPERATION;
        switch(current){
            case CONFIGURED:
                return value!=null&&value.languages.contains(language)?Decision.SEND_STREAM:Decision.BLOCK_UNSUPPORTED_LANGUAGE;
            case LIMITED:return Decision.BLOCK_LIMITED;
            case DISABLED:return Decision.BLOCK_DISABLED;
            case STALE:return Decision.BLOCK_STALE;
            default:return Decision.BLOCK_UNKNOWN;
        }
    }
}
