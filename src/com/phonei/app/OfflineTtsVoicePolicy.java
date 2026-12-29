package com.phonei.app;

import java.util.Locale;

/** Pure filter/ranking for declared installed offline TTS voice metadata. */
final class OfflineTtsVoicePolicy {
    private OfflineTtsVoicePolicy(){}
    static boolean eligible(Locale requested,Locale actual,boolean networkRequired,boolean installedMetadata){
        if(requested==null||actual==null||requested.getLanguage().isEmpty()||networkRequired||!installedMetadata)return false;
        if(!requested.getLanguage().equals(actual.getLanguage()))return false;
        return requested.getScript().isEmpty()||requested.getScript().equals(actual.getScript());
    }
    static int score(Locale requested,Locale actual){
        return actual.toLanguageTag().equalsIgnoreCase(requested.toLanguageTag())?4
            :actual.getCountry().equalsIgnoreCase(requested.getCountry())?2:1;
    }
}
