package com.phonei.app;

import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.*;

/** Actual host router + verified active payload, no device actions or provider traffic. */
public final class OfflineSignedSkillTest {
    private static int checks;
    static void yes(boolean b){checks++;if(!b)throw new AssertionError("Signed offline skill check "+checks);}
    static OfflineSkillRouter.Decision route(String raw,boolean shared,OfflinePackManager.Status state){
        return OfflineSkillRouter.route(raw,shared,state.active?state.current.features:Collections.emptyList());
    }
    public static void main(String[] args)throws Exception{
        OfflinePackVerifier verifier=new OfflinePackVerifier(OfflinePackVerifier.trustForBuild("com.phonei.app.dev",true),36);
        OfflinePackManager manager=new OfflinePackManager(verifier,new OfflinePackTest.Memory());
        OfflinePackVerifier.Pack three=manager.preview(OfflinePackTest.fixture(3));
        OfflinePackManager.Status cached=manager.install(three);
        String novel="how to change screen luminance";
        yes(OfflineSkillRouter.route(novel,false).kind==OfflineSkillRouter.Kind.NONE);
        yes(route(novel,false,cached).kind==OfflineSkillRouter.Kind.NONE);
        OfflinePackManager.Status active=manager.activate(three.version,three.sha256);
        OfflineSkillRouter.Decision suggestion=route(novel,false,active);
        yes(suggestion.kind==OfflineSkillRouter.Kind.SUGGESTION&&suggestion.signedEvidence);
        yes(suggestion.suggestion.kind==Command.Kind.DISPLAY&&suggestion.score==9&&suggestion.suggestion.value==0);
        yes(route(novel,true,active).kind==OfflineSkillRouter.Kind.NONE);
        for(String input:new String[]{"never change screen luminance","change screen luminance and wifi",
            "how to change screen luminance wifi","how to change screen luminance 5","how to change screen luminance; camera",
            "how to change screen luminance without permission","my password is secret how to change screen luminance",
            "http://example.net how to change screen luminance","how to change screen luminance then call",
            "screen luminance","Open calculator","no screen luminance help",
            "how to change screen luminance 否","how to change screen luminance\u200b",
            "how to change screen lumiनance"})
            yes(route(input,false,active).kind==OfflineSkillRouter.Kind.NONE);
        yes(route("calculate 2+3*4",false,active).answer.equals(OfflineSkillRouter.route("calculate 2+3*4",false).answer));
        yes(route("convert 5 km to m",false,active).answer.equals(OfflineSkillRouter.route("convert 5 km to m",false).answer));
        OfflineSkillRouter.Decision built=route("how do I change wireless network",false,active);
        yes(built.kind==OfflineSkillRouter.Kind.SUGGESTION&&!built.signedEvidence&&built.suggestion.kind==Command.Kind.WIFI);
        yes(route(novel,false,manager.deactivate()).kind==OfflineSkillRouter.Kind.NONE);
        Map<String,String> empty=Collections.emptyMap();
        yes(RequestRouter.plan("Open calculator",false,empty,empty,true,false).route==RequestRouter.Route.ACTION_REVIEW);
        yes(RequestRouter.plan("my password is secret",false,empty,empty,true,false).route==RequestRouter.Route.PRIVATE_BLOCK);
        yes(RequestRouter.plan(novel,false,empty,empty,true,false).route==RequestRouter.Route.OFFLINE_ONLY);
        // Even a signed, valid row that conflicts with a built-in domain forces
        // abstention; it cannot override an opposing built-in suggestion.
        KeyPairGenerator generator=KeyPairGenerator.getInstance("EC");generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair ephemeral=generator.generateKeyPair();
        OfflinePackVerifier other=new OfflinePackVerifier(id->ephemeral.getPublic(),36);
        OfflinePackVerifier.Pack conflict=other.verify(OfflinePackTest.signed(ephemeral,1,"WIFI\tbrightness\t7\n"));
        yes(OfflineSkillRouter.route("how to change brightness",false).kind==OfflineSkillRouter.Kind.SUGGESTION);
        yes(OfflineSkillRouter.route("how to change brightness",false,conflict.features).kind==OfflineSkillRouter.Kind.NONE);
        System.out.println(checks+" active signed skill router checks passed: reviewed safe suggestions only");
    }
}
