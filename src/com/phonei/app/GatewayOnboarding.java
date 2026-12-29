package com.phonei.app;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Pure gateway onboarding contract. Transport and UI are separate; no persistence. */
final class GatewayOnboarding {
    static final int MAX_RESPONSE_BYTES = 4096;
    private static final Pattern SESSION = Pattern.compile("ps1_[A-Za-z0-9_-]{43}");
    private static final Pattern INVITE = Pattern.compile("pi1_[A-Za-z0-9_-]{43}");
    private static final Pattern UTC_SECONDS = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z");

    enum Code {
        INVALID_ORIGIN, INSTALLATION_REQUIRED, REVIEW_REQUIRED, INVALID_INVITATION,
        ORIGIN_CHANGED, ALREADY_USED, REAUTHENTICATE, ACTIVATION_DENIED, DISABLED,
        LIMIT_REACHED, UNAVAILABLE, ACTIVATION_UNCERTAIN, INVALID_RESPONSE
    }

    static final class Failure extends IOException {
        final Code code;
        Failure(Code code) { super(code.name()); this.code = code; }
    }

    /** Transport must verify TLS, refuse redirects, bound reads, and never log
     * credentials. The response origin is trusted transport metadata, not body data. */
    interface Transport {
        Response exchange(Request request) throws IOException;
    }

    static final class Request implements AutoCloseable {
        final String method;
        final String url;
        private String authorization;
        private final byte[] body;

        private Request(String method, String url, String authorization, byte[] body) {
            this.method = method;
            this.url = url;
            this.authorization = authorization;
            this.body = body;
        }
        String authorization() { return authorization; }
        byte[] body() { return body.clone(); }
        boolean allowRedirects() { return false; }
        String contentType() { return body.length == 0 ? null : "application/json"; }
        @Override public void close() { authorization = null; Arrays.fill(body, (byte)0); }
        @Override public String toString() { return "Gateway onboarding request (redacted)"; }
    }

    static final class Response implements AutoCloseable {
        final String origin;
        final int status;
        final boolean redirected;
        private final byte[] body;

        Response(String actualOrigin, int status, byte[] body, boolean redirected) throws Failure {
            this.origin = GatewaySession.originOf(actualOrigin);
            this.status = status;
            this.redirected = redirected;
            if (status < 100 || status > 599 || body == null || body.length > MAX_RESPONSE_BYTES)
                throw new Failure(Code.INVALID_RESPONSE);
            this.body = body.clone();
        }
        @Override public void close() { Arrays.fill(body, (byte)0); }
        @Override public String toString() { return "Gateway onboarding response (redacted)"; }
    }

    static final class SessionStatus {
        final Instant expiresAt;
        final long remainingCalls;
        final Instant quotaResetsAt;

        private SessionStatus(Instant expiresAt, long remainingCalls, Instant quotaResetsAt) {
            this.expiresAt = expiresAt; this.remainingCalls = remainingCalls; this.quotaResetsAt = quotaResetsAt;
        }
    }

    /** Fresh credential only; caller may claim it once for the reviewed current origin.
     * No token is saved, displayed in toString, or automatically installed. */
    static final class ActivationCredential implements AutoCloseable {
        final Instant expiresAt;
        private final String origin;
        private String token;

        private ActivationCredential(String origin, String token, Instant expiresAt) {
            this.origin = origin; this.token = token; this.expiresAt = expiresAt;
        }
        synchronized String takeFor(String currentEndpoint) throws Failure {
            if (token == null) throw new Failure(Code.ALREADY_USED);
            String value = token;
            token = null;
            if (!GatewaySession.sameOrigin(origin, currentEndpoint)) throw new Failure(Code.ORIGIN_CHANGED);
            return value;
        }
        @Override public synchronized void close() { token = null; }
        @Override public String toString() { return "Activation credential (redacted)"; }
    }

    /** One user-reviewed activation attempt. Even ambiguous failure consumes the attempt;
     * use a fresh operator-approved invitation rather than automatically replaying. */
    static final class ActivationAttempt implements AutoCloseable {
        private final String origin;
        private String invitation;

        private ActivationAttempt(String origin, String invitation) {
            this.origin = origin; this.invitation = invitation;
        }

        ActivationCredential execute(String currentEndpoint, Transport transport) throws Failure {
            final String once;
            synchronized (this) {
                if (invitation == null) throw new Failure(Code.ALREADY_USED);
                once = invitation;
                invitation = null;
            }
            if (!GatewaySession.sameOrigin(origin, currentEndpoint)) throw new Failure(Code.ORIGIN_CHANGED);
            byte[] body = ("{\"invitation\":\"" + once + "\"}").getBytes(StandardCharsets.UTF_8);
            try (Request request = new Request("POST", origin + "/v1/session/activate", null, body);
                 Response response = transport.exchange(request)) {
                requireOrigin(response, origin);
                if (response.status != 200) throw new Failure(activationError(response.status));
                Map<String,Object> value = parse(response.body);
                exact(value, "access_token", "expires_at");
                String token = text(value, "access_token");
                if (!SESSION.matcher(token).matches()) throw new Failure(Code.INVALID_RESPONSE);
                return new ActivationCredential(origin, token, instant(value, "expires_at"));
            } catch (Failure e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                // Transport failure may be a lost successful redemption. Never replay.
                throw new Failure(Code.ACTIVATION_UNCERTAIN);
            }
        }
        @Override public synchronized void close() { invitation = null; }
        @Override public String toString() { return "Activation attempt (redacted)"; }
    }

    static ActivationAttempt prepareActivation(String endpoint, String invitation, boolean reviewed) throws Failure {
        String origin = GatewaySession.originOf(endpoint);
        if (origin == null) throw new Failure(Code.INVALID_ORIGIN);
        if (!reviewed) throw new Failure(Code.REVIEW_REQUIRED);
        if (invitation == null || !INVITE.matcher(invitation).matches()) throw new Failure(Code.INVALID_INVITATION);
        return new ActivationAttempt(origin, invitation);
    }

    static SessionStatus fetchStatus(String endpoint, GatewaySession session, Transport transport) throws Failure {
        String origin = GatewaySession.originOf(endpoint);
        if (origin == null) throw new Failure(Code.INVALID_ORIGIN);
        String token = session.tokenFor(origin);
        if (!SESSION.matcher(token).matches()) throw new Failure(Code.INSTALLATION_REQUIRED);
        try (Request request = new Request("GET", origin + "/v1/session/status", "Bearer " + token, new byte[0]);
             Response response = transport.exchange(request)) {
            requireOrigin(response, origin);
            if (!token.equals(session.tokenFor(origin))) throw new Failure(Code.ORIGIN_CHANGED);
            if (response.status != 200) throw new Failure(response.status == 401 ? Code.REAUTHENTICATE : Code.UNAVAILABLE);
            Map<String,Object> value = parse(response.body);
            exact(value, "status", "expires_at", "remaining_calls", "quota_resets_at");
            if (!"active".equals(text(value,"status")) || !(value.get("remaining_calls") instanceof Long))
                throw new Failure(Code.INVALID_RESPONSE);
            // Server authorization and actual quota admission remain authoritative;
            // local clocks can be skewed and no credential is cleared by this snapshot.
            return new SessionStatus(instant(value,"expires_at"), (Long)value.get("remaining_calls"),
                                     instant(value,"quota_resets_at"));
        } catch (Failure e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new Failure(Code.UNAVAILABLE);
        }
    }

    /** Authenticated read-only metadata snapshot. No provider work or quota admission. */
    static GatewayCapabilities fetchCapabilities(String endpoint,GatewaySession session,Transport transport)throws Failure{
        String origin=GatewaySession.originOf(endpoint);
        if(origin==null)throw new Failure(Code.INVALID_ORIGIN);
        String token=session.tokenFor(origin);
        if(!SESSION.matcher(token).matches())throw new Failure(Code.INSTALLATION_REQUIRED);
        try(Request request=new Request("GET",origin+"/v1/capabilities","Bearer "+token,new byte[0]);
            Response response=transport.exchange(request)){
            requireOrigin(response,origin);
            if(!token.equals(session.tokenFor(origin)))throw new Failure(Code.ORIGIN_CHANGED);
            if(response.status!=200)throw new Failure(response.status==401?Code.REAUTHENTICATE:Code.UNAVAILABLE);
            try{return GatewayCapabilities.parse(response.body);}
            catch(IOException invalid){throw new Failure(Code.INVALID_RESPONSE);}
        }catch(Failure error){throw error;}
        catch(IOException|RuntimeException unavailable){throw new Failure(Code.UNAVAILABLE);}
    }

    private static void requireOrigin(Response response, String expected) throws Failure {
        if (response == null || response.redirected) throw new Failure(Code.INVALID_RESPONSE);
        if (!GatewaySession.sameOrigin(expected, response.origin)) throw new Failure(Code.ORIGIN_CHANGED);
    }

    private static Code activationError(int status) {
        if (status == 401) return Code.ACTIVATION_DENIED;
        if (status == 404) return Code.DISABLED;
        if (status == 429) return Code.LIMIT_REACHED;
        return Code.ACTIVATION_UNCERTAIN;
    }

    private static void exact(Map<String,Object> fields, String... names) throws Failure {
        if (fields.size() != names.length || !fields.keySet().containsAll(Arrays.asList(names)))
            throw new Failure(Code.INVALID_RESPONSE);
    }

    private static String text(Map<String,Object> fields, String name) throws Failure {
        Object value = fields.get(name);
        if (!(value instanceof String)) throw new Failure(Code.INVALID_RESPONSE);
        return (String)value;
    }

    private static Instant instant(Map<String,Object> fields, String name) throws Failure {
        String value = text(fields,name);
        if (!UTC_SECONDS.matcher(value).matches() || value.startsWith("0000"))
            throw new Failure(Code.INVALID_RESPONSE);
        try {
            Instant timestamp = Instant.parse(value);
            // Instant.parse can accept leap-second/24:00 normalization; backend
            // emits canonical whole UTC seconds only, so require that form.
            if (!timestamp.toString().equals(value)) throw new Failure(Code.INVALID_RESPONSE);
            return timestamp;
        } catch (DateTimeParseException e) { throw new Failure(Code.INVALID_RESPONSE); }
    }

    private static Map<String,Object> parse(byte[] bytes) throws Failure {
        if (bytes.length == 0 || bytes.length > MAX_RESPONSE_BYTES) throw new Failure(Code.INVALID_RESPONSE);
        try {
            String value = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
            return new FlatJson(value).object();
        } catch (CharacterCodingException | RuntimeException e) { throw new Failure(Code.INVALID_RESPONSE); }
    }

    /** Only the flat string/nonnegative-integer objects in these two response schemas.
     * Reject duplicate decoded keys, nesting, trailing data and malformed escapes. */
    private static final class FlatJson {
        private final String value;
        private int pos;
        FlatJson(String value) { this.value = value; }
        private Failure invalid() { return new Failure(Code.INVALID_RESPONSE); }
        private void space() {
            while (pos < value.length() && " \t\r\n".indexOf(value.charAt(pos)) >= 0) pos++;
        }
        private boolean take(char c) {
            space();
            if (pos < value.length() && value.charAt(pos) == c) { pos++; return true; }
            return false;
        }
        private void expect(char c) throws Failure { if (!take(c)) throw invalid(); }

        Map<String,Object> object() throws Failure {
            Map<String,Object> result = new HashMap<>();
            expect('{');
            if (!take('}')) {
                do {
                    String key = string();
                    expect(':');
                    space();
                    Object item = pos < value.length() && value.charAt(pos) == '"' ? string() : number();
                    if (result.containsKey(key)) throw invalid();
                    result.put(key,item);
                } while (take(','));
                expect('}');
            }
            space();
            if (pos != value.length()) throw invalid();
            return result;
        }

        private String string() throws Failure {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (pos < value.length()) {
                char c = value.charAt(pos++);
                if (c == '"') {
                    for (int i=0;i<out.length();i++) {
                        char ch = out.charAt(i);
                        if (Character.isHighSurrogate(ch)) {
                            if (++i >= out.length() || !Character.isLowSurrogate(out.charAt(i))) throw invalid();
                        } else if (Character.isLowSurrogate(ch)) throw invalid();
                    }
                    return out.toString();
                }
                if (c < 32) throw invalid();
                if (c != '\\') { out.append(c); continue; }
                if (pos == value.length()) throw invalid();
                char e = value.charAt(pos++);
                switch (e) {
                    case '"': case '\\': case '/': out.append(e); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case 'u':
                        if (pos+4 > value.length()) throw invalid();
                        int code = 0;
                        for (int i=0;i<4;i++) {
                            char h = value.charAt(pos++);
                            int digit = h >= '0' && h <= '9' ? h-'0' :
                                        h >= 'a' && h <= 'f' ? h-'a'+10 :
                                        h >= 'A' && h <= 'F' ? h-'A'+10 : -1;
                            if (digit < 0) throw invalid();
                            code = code*16 + digit;
                        }
                        out.append((char)code); break;
                    default: throw invalid();
                }
            }
            throw invalid();
        }

        private Long number() throws Failure {
            space();
            int start = pos;
            while (pos < value.length() && value.charAt(pos) >= '0' && value.charAt(pos) <= '9') pos++;
            if (start == pos || (pos-start > 1 && value.charAt(start) == '0')) throw invalid();
            try { return Long.parseLong(value.substring(start,pos)); }
            catch (NumberFormatException e) { throw invalid(); }
        }
    }
}
