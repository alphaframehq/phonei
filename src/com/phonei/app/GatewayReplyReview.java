package com.phonei.app;

/** Owner-thread, one reviewed destination/protocol. No transport, secret, or fallback. */
final class GatewayReplyReview {
    // Only a separate reviewed release configuration change may enable production rollout.
    // The current public gateway proxy intentionally denies the capabilities/stream routes.
    static final boolean RELEASE_STREAMING_APPROVED=false;
    enum Mode { COMPLETE, DEVELOPMENT_STREAM, PRODUCTION_STREAM }
    final String origin,operation,language;
    final long revision;
    final Mode mode;
    private GatewayReplyReview(String origin,long revision,String operation,String language,Mode mode){
        this.origin=origin;this.revision=revision;this.operation=operation;this.language=language;this.mode=mode;
    }
    static boolean releaseIdentity(String id,boolean debug){
        return !debug&&("com.phonei.app".equals(id)||"com.phonei.app.direct".equals(id));
    }
    // Selection takes place BEFORE the dialog. The resulting mode must be displayed and reviewed.
    static GatewayReplyReview create(String origin,long revision,String operation,String language,
            boolean ready,GatewayCapabilityState capabilities,long now,
            String packageId,boolean debug,boolean qaToggle,boolean releaseApproved){
        String normalized=GatewaySession.originOf(origin);
        if(normalized==null||!ready||revision<0||language==null||language.isEmpty()||
                !("respond".equals(operation)||"analyze".equals(operation)))return null;
        if(capabilities.observation(normalized,revision,now)==GatewayCapabilityState.Observation.REAUTHENTICATE)return null;
        Mode mode=Mode.COMPLETE;
        if("respond".equals(operation)){
            if(DevProviderClient.allowedBuild(packageId,debug)&&qaToggle)mode=Mode.DEVELOPMENT_STREAM;
            else if(releaseApproved&&releaseIdentity(packageId,debug)&&
                    capabilities.decide(GatewayCapabilityState.Mode.STREAM_REPLY,ready,operation,language,
                        normalized,revision,now)==GatewayCapabilityState.Decision.SEND_STREAM)
                mode=Mode.PRODUCTION_STREAM;
        }
        return new GatewayReplyReview(normalized,revision,operation,language,mode);
    }
    boolean streaming(){return mode!=Mode.COMPLETE;}
    // Does not reselect transport. If a reviewed stream stops being eligible, nothing is sent.
    boolean canSend(String currentOrigin,long currentRevision,String currentLanguage,boolean ready,
            GatewayCapabilityState capabilities,long now,String packageId,boolean debug,
            boolean qaToggle,boolean releaseApproved){
        if(!ready||revision!=currentRevision||!GatewaySession.sameOrigin(origin,currentOrigin)||
                !language.equals(currentLanguage)||
                capabilities.observation(origin,revision,now)==GatewayCapabilityState.Observation.REAUTHENTICATE)return false;
        switch(mode){
            case DEVELOPMENT_STREAM:
                return DevProviderClient.allowedBuild(packageId,debug)&&qaToggle&&"respond".equals(operation);
            case PRODUCTION_STREAM:
                return releaseApproved&&releaseIdentity(packageId,debug)&&
                    capabilities.decide(GatewayCapabilityState.Mode.STREAM_REPLY,ready,operation,language,origin,revision,now)
                        ==GatewayCapabilityState.Decision.SEND_STREAM;
            case COMPLETE:
                return capabilities.decide(GatewayCapabilityState.Mode.COMPLETE_REPLY,ready,operation,language,origin,revision,now)
                    ==GatewayCapabilityState.Decision.SEND_COMPLETE;
            default:return false;
        }
    }
}
