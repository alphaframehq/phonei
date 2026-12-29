package com.phonei.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;

final class GatewayOnboardingTest {
    static final String ORIGIN = "https://gateway.example";
    static final String TOKEN = "ps1_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
    static final String INVITE = "pi1_BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB";
    static final String NEW_TOKEN = "ps1_CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC";
    static final String EXPIRY = "2026-01-02T12:00:00Z";
    static final String RESET = "2026-01-02T00:00:00Z";
    static int count;
    interface Work { void run() throws Exception; }

    static void check(boolean condition, String label) {
        count++;
        if (!condition) throw new AssertionError(label);
    }

    static void fails(GatewayOnboarding.Code code, Work work) throws Exception {
        count++;
        try { work.run(); }
        catch (GatewayOnboarding.Failure failure) {
            if (failure.code == code && failure.getMessage().equals(code.name())) return;
            throw new AssertionError("Unexpected safe failure code");
        }
        throw new AssertionError("Expected safe failure code " + code);
    }

    static String status(String amount) {
        return "{\"status\":\"active\",\"expires_at\":\"" + EXPIRY
            + "\",\"remaining_calls\":" + amount + ",\"quota_resets_at\":\"" + RESET + "\"}";
    }

    static String activated(String token) {
        return "{\"access_token\":\"" + token + "\",\"expires_at\":\"" + EXPIRY + "\"}";
    }

    static GatewayOnboarding.Response response(String origin, int status, String data)
        throws GatewayOnboarding.Failure {
        return new GatewayOnboarding.Response(origin, status, data.getBytes(StandardCharsets.UTF_8), false);
    }

    static GatewaySession session() {
        GatewaySession result = new GatewaySession();
        result.set(ORIGIN, TOKEN);
        return result;
    }

    public static void main(String[] args) throws Exception {
        GatewaySession session = session();
        GatewayOnboarding.Request[] captured = new GatewayOnboarding.Request[1];
        int[] calls = {0};
        GatewayOnboarding.SessionStatus snapshot = GatewayOnboarding.fetchStatus(
            "HTTPS://GATEWAY.EXAMPLE:443/",session,request -> {
                calls[0]++; captured[0] = request;
                check(request.method.equals("GET"),"status is GET");
                check(request.url.equals(ORIGIN+"/v1/session/status"),"canonical status URL");
                check(request.authorization().equals("Bearer "+TOKEN),"bound installation authorization");
                check(request.body().length==0 && request.contentType()==null,"status no body");
                check(!request.allowRedirects(),"status no redirects");
                check(!request.toString().contains(TOKEN),"redacted request");
                return response(ORIGIN,200,status("17"));
            });
        check(calls[0]==1,"one status exchange");
        check(snapshot.remainingCalls==17 && snapshot.expiresAt.equals(Instant.parse(EXPIRY))
              && snapshot.quotaResetsAt.equals(Instant.parse(RESET)),"status fields");
        check(captured[0].authorization()==null,"request drops authorization after exchange");

        fails(GatewayOnboarding.Code.INSTALLATION_REQUIRED,() ->
            GatewayOnboarding.fetchStatus("https://other.example",session,request->{throw new AssertionError("credential leak");}));
        fails(GatewayOnboarding.Code.INVALID_ORIGIN,() ->
            GatewayOnboarding.fetchStatus("http://gateway.example",session,request->{throw new AssertionError("unsafe origin");}));
        GatewaySession shared = new GatewaySession(); shared.set(ORIGIN,"synthetic shared token");
        fails(GatewayOnboarding.Code.INSTALLATION_REQUIRED,() ->
            GatewayOnboarding.fetchStatus(ORIGIN,shared,request->{throw new AssertionError("shared bearer not status auth");}));
        fails(GatewayOnboarding.Code.ORIGIN_CHANGED,() ->
            GatewayOnboarding.fetchStatus(ORIGIN,session,request->response("https://other.example",200,status("0"))));
        fails(GatewayOnboarding.Code.INVALID_RESPONSE,() ->
            GatewayOnboarding.fetchStatus(ORIGIN,session,request->new GatewayOnboarding.Response(
                ORIGIN,200,status("0").getBytes(StandardCharsets.UTF_8),true)));
        fails(GatewayOnboarding.Code.REAUTHENTICATE,() ->
            GatewayOnboarding.fetchStatus(ORIGIN,session,request->response(ORIGIN,401,TOKEN)));
        fails(GatewayOnboarding.Code.UNAVAILABLE,() ->
            GatewayOnboarding.fetchStatus(ORIGIN,session,request->{throw new IOException(TOKEN);}));
        GatewaySession changed = session();
        fails(GatewayOnboarding.Code.ORIGIN_CHANGED,() ->
            GatewayOnboarding.fetchStatus(ORIGIN,changed,request->{
                changed.set("https://other.example",NEW_TOKEN);
                return response(ORIGIN,200,status("1"));
            }));

        for (String malformed : new String[] {
            "", "{}", "{\"status\":\"inactive\",\"expires_at\":\""+EXPIRY
                +"\",\"remaining_calls\":0,\"quota_resets_at\":\""+RESET+"\"}",
            status("0").replace("\"status\":\"active\"","\"status\":\"active\",\"status\":\"active\""),
            status("0").replace("\"status\":\"active\"","\"status\":\"active\",\"\\u0073tatus\":\"active\""),
            status("0").replace("\"remaining_calls\":0","\"remaining_calls\":0,\"installation_id\":\"x\""),
            status("-1"),status("1.0"),status("1e2"),status("01"),status("9223372036854775808"),status("\"1\""),
            status("true"),status("{}"),status("0")+"{}",status("0").replace(EXPIRY,"2026-02-30T12:00:00Z"),
            status("0").replace(EXPIRY,"2026-01-02T24:00:00Z"),
            status("0").replace(EXPIRY,"2026-01-02T12:00:00+00:00"),
            status("0").replace(EXPIRY,"2026-01-02T12:00:00.1Z"),
            status("0").replace("active","\\uD800")
        }) {
            fails(GatewayOnboarding.Code.INVALID_RESPONSE,() ->
                GatewayOnboarding.fetchStatus(ORIGIN,session,request->response(ORIGIN,200,malformed)));
        }
        fails(GatewayOnboarding.Code.INVALID_RESPONSE,() ->
            GatewayOnboarding.fetchStatus(ORIGIN,session,request->new GatewayOnboarding.Response(
                ORIGIN,200,new byte[]{(byte)0xc3,0x28},false)));
        fails(GatewayOnboarding.Code.INVALID_RESPONSE,() ->
            GatewayOnboarding.fetchStatus(ORIGIN,session,request->new GatewayOnboarding.Response(
                ORIGIN,200,new byte[GatewayOnboarding.MAX_RESPONSE_BYTES+1],false)));
        check(GatewayOnboarding.fetchStatus(ORIGIN,session,request->response(ORIGIN,200,status("0"))).remainingCalls==0,
            "zero quota valid");

        fails(GatewayOnboarding.Code.REVIEW_REQUIRED,() -> GatewayOnboarding.prepareActivation(ORIGIN,INVITE,false));
        fails(GatewayOnboarding.Code.INVALID_INVITATION,() -> GatewayOnboarding.prepareActivation(ORIGIN,TOKEN,true));
        fails(GatewayOnboarding.Code.INVALID_INVITATION,() -> GatewayOnboarding.prepareActivation(ORIGIN,"invalid",true));
        GatewayOnboarding.ActivationAttempt attempt = GatewayOnboarding.prepareActivation(ORIGIN,INVITE,true);
        check(!attempt.toString().contains(INVITE),"attempt redacted");
        GatewayOnboarding.ActivationCredential credential = attempt.execute("https://gateway.example:443/",request->{
            calls[0]++; captured[0]=request;
            check(request.method.equals("POST") && request.url.equals(ORIGIN+"/v1/session/activate"),"activation contract");
            check(request.authorization()==null,"no activation Authorization");
            check("application/json".equals(request.contentType()) && !request.allowRedirects(),"activation media/no redirects");
            check(new String(request.body(),StandardCharsets.UTF_8).equals("{\"invitation\":\""+INVITE+"\"}"),"one-field invite body");
            check(!request.toString().contains(INVITE),"activation request redacted");
            GatewayOnboarding.Response result=response(ORIGIN,200,activated(NEW_TOKEN));
            check(!result.toString().contains(NEW_TOKEN),"response redacted");
            return result;
        });
        byte[] retired = captured[0].body();
        byte[] zero = new byte[retired.length];
        check(Arrays.equals(retired,zero),"temporary activation body cleared after exchange");
        check(credential.expiresAt.equals(Instant.parse(EXPIRY)) && !credential.toString().contains(NEW_TOKEN),
            "memory-only expiry and redaction");
        check(credential.takeFor(ORIGIN).equals(NEW_TOKEN),"credential claimed at same origin once");
        fails(GatewayOnboarding.Code.ALREADY_USED,()->credential.takeFor(ORIGIN));
        fails(GatewayOnboarding.Code.ALREADY_USED,()->attempt.execute(ORIGIN,request->{throw new AssertionError("unsafe replay");}));

        GatewayOnboarding.ActivationAttempt stale=GatewayOnboarding.prepareActivation(ORIGIN,INVITE,true);
        fails(GatewayOnboarding.Code.ORIGIN_CHANGED,()->stale.execute("https://other.example",
            request->{throw new AssertionError("invite leak");}));
        fails(GatewayOnboarding.Code.ALREADY_USED,()->stale.execute(ORIGIN,request->{throw new AssertionError("unsafe replay");}));
        GatewayOnboarding.ActivationCredential late=GatewayOnboarding.prepareActivation(ORIGIN,INVITE,true)
            .execute(ORIGIN,request->response(ORIGIN,200,activated(NEW_TOKEN)));
        fails(GatewayOnboarding.Code.ORIGIN_CHANGED,()->late.takeFor("https://other.example"));
        fails(GatewayOnboarding.Code.ALREADY_USED,()->late.takeFor(ORIGIN));
        for (int http : new int[]{401,404,429,503,302}) {
            GatewayOnboarding.Code expected=http==401?GatewayOnboarding.Code.ACTIVATION_DENIED:
                http==404?GatewayOnboarding.Code.DISABLED:http==429?GatewayOnboarding.Code.LIMIT_REACHED:
                GatewayOnboarding.Code.ACTIVATION_UNCERTAIN;
            GatewayOnboarding.ActivationAttempt denied=GatewayOnboarding.prepareActivation(ORIGIN,INVITE,true);
            fails(expected,()->denied.execute(ORIGIN,request->response(ORIGIN,http,INVITE)));
            fails(GatewayOnboarding.Code.ALREADY_USED,()->denied.execute(ORIGIN,request->{throw new AssertionError("unsafe retry");}));
        }
        GatewayOnboarding.ActivationAttempt uncertain=GatewayOnboarding.prepareActivation(ORIGIN,INVITE,true);
        fails(GatewayOnboarding.Code.ACTIVATION_UNCERTAIN,()->uncertain.execute(ORIGIN,request->{throw new IOException(INVITE);}));
        fails(GatewayOnboarding.Code.ALREADY_USED,()->uncertain.execute(ORIGIN,request->{throw new AssertionError("unsafe retry");}));
        for (String invalid : new String[]{activated(INVITE),activated("short"),
                 activated(NEW_TOKEN).replace(EXPIRY,"invalid"),
                 activated(NEW_TOKEN).replace("\"expires_at\"","\"extra\"")}) {
            GatewayOnboarding.ActivationAttempt bad=GatewayOnboarding.prepareActivation(ORIGIN,INVITE,true);
            fails(GatewayOnboarding.Code.INVALID_RESPONSE,()->bad.execute(ORIGIN,request->response(ORIGIN,200,invalid)));
            fails(GatewayOnboarding.Code.ALREADY_USED,()->bad.execute(ORIGIN,request->{throw new AssertionError("unsafe retry");}));
        }
        GatewayOnboarding.ActivationAttempt off=GatewayOnboarding.prepareActivation(ORIGIN,INVITE,true);
        off.close();
        fails(GatewayOnboarding.Code.ALREADY_USED,()->off.execute(ORIGIN,request->{throw new AssertionError("closed invite");}));
        System.out.println(count+" gateway onboarding contract checks passed");
    }
}
