package com.phonei.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IllformedLocaleException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Conservative snapshot of the installed on-device speech service for one support request.
 * This class performs no Android calls, microphone work, downloads, or network fallback. */
final class OfflineSpeechCapabilities {
    enum State {
        SERVICE_UNAVAILABLE, INVALID_LANGUAGE, SUPPORT_UNKNOWN, INSTALLED,
        DOWNLOAD_PENDING, DOWNLOADABLE, ONLINE_ONLY, NOT_REPORTED
    }
    enum Action {
        USE_LOCAL_ON_EXPLICIT_TAP, TRY_LOCAL_ON_EXPLICIT_TAP, WAIT_OR_TYPE,
        OFFER_EXPLICIT_DOWNLOAD_OR_TYPE, TYPE_OR_SELECT_INSTALLED_LANGUAGE
    }
    enum SwitchStatus { SERVICE_UNAVAILABLE, API_UNAVAILABLE, EXPLICIT_LANGUAGE, SUPPORT_UNKNOWN,
        NEEDS_MULTIPLE_INSTALLED_MODELS, MAY_REQUEST }
    enum SwitchObservation { NOT_REPORTED, NOT_ATTEMPTED, SUCCEEDED_THIS_CHUNK, FAILED, SKIPPED_NO_MODEL_OR_NOT_ALLOWED }

    static final class SwitchPlan {
        final SwitchStatus status;
        final List<String> installedAllowlist;
        private SwitchPlan(SwitchStatus status,List<String> installedAllowlist){
            this.status=status;
            this.installedAllowlist=Collections.unmodifiableList(new ArrayList<>(installedAllowlist));
        }
        // This says only that the extras may be requested, not that the service honors them.
        boolean mayRequest(){return status==SwitchStatus.MAY_REQUEST;}
    }

    private final int api;
    private final boolean serviceAvailable,known;
    private final Set<String> installed,pending,downloadable,online;

    private OfflineSpeechCapabilities(int api,boolean available,boolean known,
            List<String> installed,List<String> pending,List<String> downloadable,List<String> online){
        this.api=api;this.serviceAvailable=api>=31&&available;this.known=serviceAvailable&&api>=33&&known;
        this.installed=tags(installed);this.pending=tags(pending);this.downloadable=tags(downloadable);this.online=tags(online);
    }
    static OfflineSpeechCapabilities unknown(int api,boolean serviceAvailable){
        return new OfflineSpeechCapabilities(api,serviceAvailable,false,null,null,null,null);
    }
    static OfflineSpeechCapabilities reported(int api,boolean serviceAvailable,List<String> installed,
            List<String> pending,List<String> downloadable,List<String> online){
        if(installed==null||pending==null||downloadable==null||online==null)
            return unknown(api,serviceAvailable);
        return new OfflineSpeechCapabilities(api,serviceAvailable,true,installed,pending,downloadable,online);
    }

    State status(String languageTag){
        if(!serviceAvailable)return State.SERVICE_UNAVAILABLE;
        String tag=canonicalTag(languageTag);
        if(tag==null)return State.INVALID_LANGUAGE;
        if(!known)return State.SUPPORT_UNKNOWN;
        if(installed.contains(tag))return State.INSTALLED;
        if(pending.contains(tag))return State.DOWNLOAD_PENDING;
        if(downloadable.contains(tag))return State.DOWNLOADABLE;
        if(online.contains(tag))return State.ONLINE_ONLY;
        return State.NOT_REPORTED;
    }

    Action action(String languageTag){
        switch(status(languageTag)){
            case INSTALLED:return Action.USE_LOCAL_ON_EXPLICIT_TAP;
            case SUPPORT_UNKNOWN:return Action.TRY_LOCAL_ON_EXPLICIT_TAP;
            case DOWNLOAD_PENDING:return Action.WAIT_OR_TYPE;
            case DOWNLOADABLE:return Action.OFFER_EXPLICIT_DOWNLOAD_OR_TYPE;
            default:return Action.TYPE_OR_SELECT_INSTALLED_LANGUAGE;
        }
    }

    SwitchPlan autoSwitch(boolean autoSelected,List<String> requestedTags){
        List<String> none=Collections.emptyList();
        if(!serviceAvailable)return new SwitchPlan(SwitchStatus.SERVICE_UNAVAILABLE,none);
        if(api<34)return new SwitchPlan(SwitchStatus.API_UNAVAILABLE,none);
        if(!autoSelected)return new SwitchPlan(SwitchStatus.EXPLICIT_LANGUAGE,none);
        if(!known)return new SwitchPlan(SwitchStatus.SUPPORT_UNKNOWN,none);
        List<String> ready=new ArrayList<>();
        for(String tag:tags(requestedTags))if(installed.contains(tag))ready.add(tag);
        if(ready.size()<2)return new SwitchPlan(SwitchStatus.NEEDS_MULTIPLE_INSTALLED_MODELS,ready);
        return new SwitchPlan(SwitchStatus.MAY_REQUEST,ready);
    }

    // Map the optional per-chunk Android LANGUAGE_SWITCH_RESULT only on API 34+.
    static SwitchObservation observedSwitch(int api,Integer result){
        if(api<34||result==null)return SwitchObservation.NOT_REPORTED;
        switch(result){
            case 0:return SwitchObservation.NOT_ATTEMPTED;
            case 1:return SwitchObservation.SUCCEEDED_THIS_CHUNK;
            case 2:return SwitchObservation.FAILED;
            case 3:return SwitchObservation.SKIPPED_NO_MODEL_OR_NOT_ALLOWED;
            default:return SwitchObservation.NOT_REPORTED;
        }
    }

    private static Set<String> tags(List<String> input){
        Set<String> result=new LinkedHashSet<>();
        if(input!=null)for(String value:input){
            String tag=canonicalTag(value);if(tag!=null)result.add(tag);
        }
        return result;
    }
    private static String canonicalTag(String value){
        if(value==null)return null;
        String tag=value.trim();
        if(tag.isEmpty()||tag.length()>80||"auto".equalsIgnoreCase(tag)||tag.indexOf('_')>=0)return null;
        try{
            Locale locale=new Locale.Builder().setLanguageTag(tag).build();
            if(locale.getLanguage().isEmpty()||"und".equalsIgnoreCase(locale.getLanguage()))return null;
            return locale.toLanguageTag();
        }catch(IllformedLocaleException invalid){return null;}
    }
}
