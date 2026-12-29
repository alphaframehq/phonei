package com.phonei.app;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CodingErrorAction;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import javax.net.SocketFactory;
import okhttp3.*;

/** Debug provider protocol. No gateway state, tools, automatic model selection or retry. */
final class DevProviderClient {
    enum Provider {
        OPENROUTER("OpenRouter"), GEMINI("Google AI Studio (Gemini)"), COMPATIBLE("OpenAI-compatible");
        final String label;Provider(String label){this.label=label;}
    }
    static final String TEST_PROMPT="Reply with the single word OK.";
    private static final String OPENROUTER="https://openrouter.ai/api/v1";
    private static final String GEMINI="https://generativelanguage.googleapis.com/v1beta";
    private static final Pattern HOST=Pattern.compile("(?i)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern GENERIC_ID=Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/@+-]{0,199}");
    private static final Pattern GEMINI_ID=Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    // Bounded opaque token alphabet. Unsupported tokens are explicit UNKNOWN,
    // not a false terminal page. Query builder encodes the token as data.
    private static final Pattern PAGE_TOKEN=Pattern.compile("[A-Za-z0-9_+=./~-]{1,256}");
    static final int PAGE_SIZE=100,MAX_PAGES=3,MAX_PROMPT=4000;
    static final int CATALOG_BYTES=524288,TEST_BYTES=65536;
    private static final MediaType JSON=MediaType.parse("application/json; charset=utf-8");

    static boolean allowedBuild(String packageName,boolean debuggable){
        return debuggable&&("com.phonei.app.dev".equals(packageName)||"com.phonei.app.direct.dev".equals(packageName));
    }
    enum TokenProfile {OPENROUTER_MODERN,GEMINI_NATIVE,OPENAI_MODERN,COMPATIBLE_LEGACY}
    enum DiscoveryEvidence {AUTHENTICATED_CATALOG,CATALOG_ONLY}
    enum PageState {COMPLETE,NEXT_AVAILABLE,LIMITED,UNKNOWN}
    enum CompletionState {INCOMPLETE,BLOCKED,REFUSED,TOOL_OUTPUT,PROVIDER_ERROR,UNVERIFIED}
    static final class OutcomeException extends IOException {
        final CompletionState state;
        OutcomeException(CompletionState state){super(outcomeMessage(state));this.state=state;}
    }
    static final class Target {
        final Provider provider;final String base,host;
        private Target(Provider provider,String base,String host){this.provider=provider;this.base=base;this.host=host;}
        static Target of(Provider provider,String candidate) throws IOException {
            if(provider==null)throw unavailable();
            String value=provider==Provider.OPENROUTER?OPENROUTER:provider==Provider.GEMINI?GEMINI:candidate;
            if(value==null||value.length()>320||!value.equals(value.trim()))throw unavailable();
            try{
                URI uri=new URI(value);String host=uri.getHost();
                if(!"https".equals(uri.getScheme())||host==null||host.length()>253||!HOST.matcher(host).matches()
                    ||uri.getRawUserInfo()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null
                    ||(uri.getPort()!=-1&&uri.getPort()!=443))throw unavailable();
                host=host.toLowerCase(Locale.ROOT);
                if(host.endsWith(".local")||host.endsWith(".localhost")||host.endsWith(".internal")||host.endsWith(".onion")
                    ||host.endsWith(".test")||host.endsWith(".invalid")||host.endsWith(".example")||host.endsWith(".home.arpa"))throw unavailable();
                String rawAuthority=uri.getRawAuthority();
                if(!rawAuthority.equalsIgnoreCase(host+(uri.getPort()==443?":443":"")))throw unavailable();
                String path=uri.getRawPath();
                if(path==null||path.equals("/"))path="";
                if(path.endsWith("/"))path=path.substring(0,path.length()-1);
                if(provider==Provider.COMPATIBLE&&!Arrays.asList("","/v1","/api/v1","/openai/v1").contains(path))throw unavailable();
                String base="https://"+host+path;
                if(provider!=Provider.COMPATIBLE&&!base.equals(value))throw unavailable();
                return new Target(provider,base,host);
            }catch(java.net.URISyntaxException e){throw unavailable();}
        }
        String origin(){return "https://"+host;}
        String endpoint(String model){return provider==Provider.GEMINI?base+"/models/"+model+":generateContent":base+"/chat/completions";}
        String listEndpoint(){return provider==Provider.OPENROUTER?base+"/models/user":base+"/models";}
        boolean knownOpenAI(){return provider==Provider.COMPATIBLE&&"https://api.openai.com/v1".equals(base);}
        TokenProfile tokenProfile(){return provider==Provider.OPENROUTER?TokenProfile.OPENROUTER_MODERN
            :provider==Provider.GEMINI?TokenProfile.GEMINI_NATIVE:knownOpenAI()?TokenProfile.OPENAI_MODERN:TokenProfile.COMPATIBLE_LEGACY;}
        DiscoveryEvidence discoveryEvidence(){return provider==Provider.COMPATIBLE&&!knownOpenAI()
            ?DiscoveryEvidence.CATALOG_ONLY:DiscoveryEvidence.AUTHENTICATED_CATALOG;}
        @Override public boolean equals(Object other){return other instanceof Target&&provider==((Target)other).provider&&base.equals(((Target)other).base);}
        @Override public int hashCode(){return Objects.hash(provider,base);}
    }
    static String modelId(Provider p,String id){
        if(id==null||!id.equals(id.trim()))return null;
        if(p==Provider.GEMINI){
            if(id.startsWith("models/"))id=id.substring(7);
            return GEMINI_ID.matcher(id).matches()?id:null;
        }
        if(!GENERIC_ID.matcher(id).matches()||id.contains("..")||id.endsWith("/")||id.contains("//"))return null;
        String lower=id.toLowerCase(Locale.ROOT);
        if(p==Provider.OPENROUTER&&(lower.startsWith("openrouter/")||lower.equals("typesafe/jev-router")))return null;
        return id;
    }
    static boolean validKey(char[] key){
        if(key==null||key.length<8||key.length>512)return false;
        for(char c:key)if(c<33||c>126)return false;
        return true;
    }
    static final class Model {
        final String id,name,capability;
        Model(String id,String name,String capability){this.id=id;this.name=name;this.capability=capability;}
        String label(){return name.equals(id)?id+" · "+capability:name+"\n"+id+" · "+capability;}
    }
    static final class Page {
        final List<Model> models;final String next;
        final DiscoveryEvidence evidence;final PageState state;final int rawCount;
        Page(List<Model> models,String next,DiscoveryEvidence evidence,PageState state,int rawCount){
            this.models=Collections.unmodifiableList(new ArrayList<>(models));this.next=next;
            this.evidence=evidence;this.state=state;this.rawCount=rawCount;
        }
    }
    static final class Spec {
        final Target target;final String url,body;final boolean list;
        private Spec(Target t,String url,String body,boolean list){target=t;this.url=url;this.body=body;this.list=list;}
    }
    static Spec list(Target t,String cursor) throws IOException {
        if(t==null)throw unavailable();
        HttpUrl.Builder url=Objects.requireNonNull(HttpUrl.parse(t.listEndpoint())).newBuilder();
        if(t.provider==Provider.OPENROUTER){
            if(cursor!=null&&!cursor.equals("100")&&!cursor.equals("200"))throw unavailable();
            // Authenticated user catalogue supports offset/limit/output modality;
            // filter exact chat capability from returned metadata, not unsupported query args.
            url.addQueryParameter("limit","100").addQueryParameter("offset",cursor==null?"0":cursor)
                .addQueryParameter("output_modalities","text");
        }else if(t.provider==Provider.GEMINI){
            url.addQueryParameter("pageSize","100");
            if(cursor!=null){if(!PAGE_TOKEN.matcher(cursor).matches())throw unavailable();url.addQueryParameter("pageToken",cursor);}
        }else if(t.knownOpenAI()){
            url.addQueryParameter("limit","100");
            if(cursor!=null){if(modelId(t.provider,cursor)==null)throw unavailable();url.addQueryParameter("after",cursor);}
        }else if(cursor!=null)throw unavailable();
        return new Spec(t,url.build().toString(),null,true);
    }
    static String reviewedText(String prompt,String role){
        return "analyze".equals(role)?"Analyze the following user-provided text. Return only explanation, never actions.\n\n"+prompt:prompt;
    }
    static Spec generate(Target t,String model,String prompt,String role) throws IOException {
        if(t==null||modelId(t.provider,model)==null||prompt==null||prompt.isEmpty()
            ||prompt.length()>MAX_PROMPT||!Command.safeCloudCandidate(prompt)
            ||(!"respond".equals(role)&&!"analyze".equals(role)&&!"test".equals(role)))throw unavailable();
        String id=modelId(t.provider,model);
        String text=reviewedText(prompt,role);
        if("test".equals(role)&&!TEST_PROMPT.equals(prompt))throw unavailable();
        int tokens="test".equals(role)?64:512;
        String body;
        if(t.provider==Provider.GEMINI)body="{\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":"+DevProviderJson.quote(text)+"}]}],\"generationConfig\":{\"candidateCount\":1,\"maxOutputTokens\":"+tokens+"}}";
        else body="{\"model\":"+DevProviderJson.quote(id)+",\"messages\":[{\"role\":\"user\",\"content\":"+DevProviderJson.quote(text)+"}],\"stream\":false,"
            +(t.provider==Provider.OPENROUTER?"\"max_completion_tokens\":"+tokens+",\"provider\":{\"allow_fallbacks\":false,\"require_parameters\":true}"
                :t.knownOpenAI()?"\"max_completion_tokens\":"+tokens:"\"max_tokens\":"+tokens)+"}";
        return new Spec(t,t.endpoint(id),body,false);
    }
    static Page parsePage(Target t,String cursor,String json,char[] key) throws IOException {
        Map<String,Object> root=DevProviderJson.object(DevProviderJson.parse(json));
        if(root.get("error")!=null)throw new OutcomeException(CompletionState.PROVIDER_ERROR);
        List<Object> rows=DevProviderJson.array(root.get(t.provider==Provider.GEMINI?"models":"data"));
        List<Model> models=new ArrayList<>();Set<String> seen=new HashSet<>();
        // Bound raw rows, not just the filtered result. Never turn an oversized
        // page into a silently complete catalog or infer skipped offsets.
        for(int n=0;n<Math.min(rows.size(),PAGE_SIZE);n++){
            Map<String,Object> item=DevProviderJson.object(rows.get(n));
            boolean gemini=t.provider==Provider.GEMINI;
            String id=modelId(t.provider,DevProviderJson.str(item.get(gemini?"name":"id")));
            if(id==null||containsKey(id,key)||seen.contains(id))continue;
            String capability="Chat compatibility unverified";
            if(gemini){
                Object methods=item.get("supportedGenerationMethods");
                if(!(methods instanceof List)||!((List<?>)methods).contains("generateContent"))continue;
                capability="generateContent · text unverified";
            }else if(t.provider==Provider.OPENROUTER){
                Object endpoints=item.get("endpoints"),architecture=item.get("architecture");
                if(endpoints instanceof List&&!((List<?>)endpoints).contains("/api/v1/chat/completions"))continue;
                boolean text=false;
                if(architecture instanceof Map){
                    Object input=((Map<?,?>)architecture).get("input_modalities"),output=((Map<?,?>)architecture).get("output_modalities");
                    if(input instanceof List&&!((List<?>)input).contains("text")||output instanceof List&&!((List<?>)output).contains("text"))continue;
                    text=input instanceof List&&output instanceof List;
                }
                // Missing endpoint/modality metadata is not positive capability evidence.
                if(text&&endpoints instanceof List)capability="Text chat advertised · not tested";
            }
            if(!seen.add(id))continue;
            String name=display(DevProviderJson.str(item.get(gemini?"displayName":"name")),key,120).replace('\n',' ').replace('\t',' ').trim();
            models.add(new Model(id,name.isEmpty()?id:name,capability));
        }
        String next=null;PageState state=PageState.UNKNOWN;
        if(rows.size()>PAGE_SIZE){
            state=PageState.LIMITED;
        }else if(t.provider==Provider.GEMINI){
            Object token=root.get("nextPageToken");
            if(token==null||"".equals(token))state=PageState.COMPLETE;
            else if(token instanceof String&&PAGE_TOKEN.matcher((String)token).matches()
                    &&!token.equals(cursor)&&!containsKey((String)token,key)){
                next=(String)token;state=PageState.NEXT_AVAILABLE;
            }
        }else if(t.provider==Provider.OPENROUTER){
            // Official pagination links can even point at the public catalog.
            // Treat them as a presence/terminal hint only; never follow the URL.
            Object links=root.get("links");
            if(links instanceof Map&&((Map<?,?>)links).containsKey("next")){
                Object hint=((Map<?,?>)links).get("next");
                int offset=cursor==null?0:cursor.equals("100")?100:cursor.equals("200")?200:-1;
                Long total=DevProviderJson.nonnegativeInteger(root.get("total_count"));
                boolean validTotal=!root.containsKey("total_count")||total!=null;
                if(hint==null){
                    if(validTotal&&offset>=0&&(total==null||total<=offset+rows.size()))state=PageState.COMPLETE;
                }else if(validTotal&&offset>=0&&hint instanceof String&&routerNextHint((String)hint,offset+PAGE_SIZE,key)
                        &&(total==null||total>offset+rows.size())){
                    if(offset+PAGE_SIZE<PAGE_SIZE*MAX_PAGES)next=Integer.toString(offset+PAGE_SIZE);
                    state=next==null?PageState.LIMITED:PageState.NEXT_AVAILABLE;
                }
            }
        }else{
            Object hasMore=root.get("has_more");
            if(Boolean.FALSE.equals(hasMore))state=PageState.COMPLETE;
            else if(Boolean.TRUE.equals(hasMore)){
                if(t.knownOpenAI()){
                    String last=DevProviderJson.str(root.get("last_id"));
                    String finalRow=rows.isEmpty()?"":DevProviderJson.str(DevProviderJson.object(rows.get(rows.size()-1)).get("id"));
                    if(modelId(t.provider,last)!=null&&last.equals(finalRow)&&!last.equals(cursor)&&!containsKey(last,key)){
                        next=last;state=PageState.NEXT_AVAILABLE;
                    }
                }else state=PageState.LIMITED; // custom compatible pagination is not assumed
            }
        }
        return new Page(models,next,t.discoveryEvidence(),state,rows.size());
    }
    private static boolean routerNextHint(String hint,int nextOffset,char[] key){
        if(hint==null||hint.length()>1024||containsKey(hint,key))return false;
        // Check only the documented pagination hint. Never navigate to it or
        // copy its query: the next actual URL is built from our trusted base.
        try{
            URI uri=new URI(hint);
            if(uri.getRawUserInfo()!=null||uri.getRawFragment()!=null||uri.getRawQuery()==null)return false;
            if(uri.isAbsolute()){
                if(!"https".equals(uri.getScheme())||!"openrouter.ai".equalsIgnoreCase(uri.getHost())
                    ||uri.getPort()!=-1&&uri.getPort()!=443)return false;
            }else if(uri.getRawAuthority()!=null)return false;
            String path=uri.getRawPath();
            if(!"/api/v1/models".equals(path)&&!"/api/v1/models/user".equals(path))return false;
            HttpUrl parsed=HttpUrl.parse("https://openrouter.ai"+path+"?"+uri.getRawQuery());
            if(parsed==null||parsed.queryParameterValues("offset").size()!=1||parsed.queryParameterValues("limit").size()!=1)return false;
            return Integer.toString(nextOffset).equals(parsed.queryParameter("offset"))
                &&Integer.toString(PAGE_SIZE).equals(parsed.queryParameter("limit"));
        }catch(java.net.URISyntaxException e){return false;}
    }
    static String outcomeMessage(CompletionState state){
        switch(state){
            case INCOMPLETE:return "Provider response incomplete (token limit or continuation). Generation not verified.";
            case BLOCKED:return "Provider response blocked or filtered. Generation not verified.";
            case REFUSED:return "Provider refused the request. Generation not verified.";
            case TOOL_OUTPUT:return "Provider returned a tool or unsupported output. Nothing was executed.";
            case PROVIDER_ERROR:return "Provider reported an error inside its response. Generation not verified.";
            default:return "Provider response has no verified complete text. Generation not verified.";
        }
    }
    private static boolean present(Object value){
        if(value==null)return false;
        if(value instanceof String)return !((String)value).trim().isEmpty();
        if(value instanceof List)return !((List<?>)value).isEmpty();
        return true;
    }
    private static boolean blockedRatings(Object value)throws IOException{
        if(value==null)return false;
        for(Object item:DevProviderJson.array(value))
            if(Boolean.TRUE.equals(DevProviderJson.object(item).get("blocked")))return true;
        return false;
    }
    private static void geminiFinish(String reason)throws OutcomeException{
        if("STOP".equals(reason))return;
        if("MAX_TOKENS".equals(reason)||"CONTINUATION".equals(reason))throw new OutcomeException(CompletionState.INCOMPLETE);
        if(Arrays.asList("SAFETY","RECITATION","LANGUAGE","BLOCKLIST","PROHIBITED_CONTENT","SPII","IMAGE_SAFETY",
            "IMAGE_PROHIBITED_CONTENT","IMAGE_RECITATION","ESCALATION","PUP_LIMITED_DISABLED").contains(reason))
            throw new OutcomeException(CompletionState.BLOCKED);
        if(Arrays.asList("MALFORMED_FUNCTION_CALL","UNEXPECTED_TOOL_CALL","TOO_MANY_TOOL_CALLS","NO_IMAGE","IMAGE_OTHER").contains(reason))
            throw new OutcomeException(CompletionState.TOOL_OUTPUT);
        throw new OutcomeException(CompletionState.UNVERIFIED);
    }
    private static void chatFinish(String reason)throws OutcomeException{
        if("stop".equals(reason))return;
        if("length".equals(reason))throw new OutcomeException(CompletionState.INCOMPLETE);
        if("content_filter".equals(reason))throw new OutcomeException(CompletionState.BLOCKED);
        if("tool_calls".equals(reason)||"function_call".equals(reason))throw new OutcomeException(CompletionState.TOOL_OUTPUT);
        if("error".equals(reason))throw new OutcomeException(CompletionState.PROVIDER_ERROR);
        throw new OutcomeException(CompletionState.UNVERIFIED);
    }
    static String parseAnswer(Target t,String json,char[] key) throws IOException {
        Map<String,Object> root=DevProviderJson.object(DevProviderJson.parse(json));
        // A provider may report a generation error in a successful HTTP status
        // alongside partial content. Never present that as a completed test.
        if(root.get("error")!=null)throw new OutcomeException(CompletionState.PROVIDER_ERROR);
        String text;
        if(t.provider==Provider.GEMINI){
            Object feedback=root.get("promptFeedback");
            if(feedback!=null){
                Map<String,Object> prompt=DevProviderJson.object(feedback);
                Object reason=prompt.get("blockReason");
                if(present(reason)&&!"BLOCK_REASON_UNSPECIFIED".equals(reason)||blockedRatings(prompt.get("safetyRatings")))
                    throw new OutcomeException(CompletionState.BLOCKED);
            }
            List<Object> candidates=DevProviderJson.array(root.get("candidates"));
            if(candidates.size()!=1)throw new OutcomeException(CompletionState.UNVERIFIED);
            Map<String,Object> candidate=DevProviderJson.object(candidates.get(0));
            if(blockedRatings(candidate.get("safetyRatings")))throw new OutcomeException(CompletionState.BLOCKED);
            geminiFinish(DevProviderJson.str(candidate.get("finishReason")));
            Map<String,Object> content=DevProviderJson.object(candidate.get("content"));
            StringBuilder parts=new StringBuilder();
            for(Object part:DevProviderJson.array(content.get("parts"))){
                Map<String,Object> p=DevProviderJson.object(part);
                if(present(p.get("functionCall"))||present(p.get("functionResponse"))||present(p.get("executableCode"))
                    ||present(p.get("codeExecutionResult"))||present(p.get("inlineData"))||present(p.get("fileData")))
                    throw new OutcomeException(CompletionState.TOOL_OUTPUT);
                if(Boolean.TRUE.equals(p.get("thought")))continue;
                String value=DevProviderJson.str(p.get("text"));if(!value.isEmpty())parts.append(value).append('\n');
            }
            text=parts.toString();
        }else{
            List<Object> choices=DevProviderJson.array(root.get("choices"));
            if(choices.size()!=1)throw new OutcomeException(CompletionState.UNVERIFIED);
            Map<String,Object> choice=DevProviderJson.object(choices.get(0));
            if(choice.get("error")!=null)throw new OutcomeException(CompletionState.PROVIDER_ERROR);
            // Some compatible providers omit message on blocked/partial output;
            // classify the finish first if the message is absent.
            Object value=choice.get("message");
            if(value!=null){
                Map<String,Object> message=DevProviderJson.object(value);
                if(present(message.get("refusal")))throw new OutcomeException(CompletionState.REFUSED);
                if(present(message.get("tool_calls"))||present(message.get("function_call"))||present(message.get("audio")))
                    throw new OutcomeException(CompletionState.TOOL_OUTPUT);
                chatFinish(DevProviderJson.str(choice.get("finish_reason")));
                text=DevProviderJson.str(message.get("content"));
            }else{
                chatFinish(DevProviderJson.str(choice.get("finish_reason")));
                throw new OutcomeException(CompletionState.UNVERIFIED);
            }
        }
        text=text.trim();
        if(text.length()>8000)throw new OutcomeException(CompletionState.INCOMPLETE);
        // Do not silently clip a provider-complete result and report it as a
        // verified text answer when even local display bounds were exceeded.
        text=display(text,key,10001).trim();
        if(text.length()>8000)throw new OutcomeException(CompletionState.INCOMPLETE);
        if(text.isEmpty())throw new OutcomeException(CompletionState.UNVERIFIED);return text;
    }
    static boolean containsKey(String value,char[] key){
        if(value==null||key==null||key.length==0)return false;
        for(int i=0;i+key.length<=value.length();i++){
            int j=0;while(j<key.length&&value.charAt(i+j)==key[j])j++;
            if(j==key.length)return true;
        }return false;
    }
    /** Redact only literal active-key matches; preserve all unrelated draft text exactly. */
    static String redactDraft(String value,char[] key){
        if(value==null||key==null||key.length==0||!containsKey(value,key))return value;
        String result=replaceDraftKey(value,key,"[redacted]");
        // A legal printable-ASCII compatible key can itself match the marker or
        // be re-created across a marker boundary. A non-ASCII separator cannot.
        return containsKey(result,key)?replaceDraftKey(value,key,"█"):result;
    }
    private static String replaceDraftKey(String value,char[] key,String marker){
        StringBuilder safe=new StringBuilder(value.length());int last=0;
        for(int i=0;i+key.length<=value.length();){
            int j=0;while(j<key.length&&value.charAt(i+j)==key[j])j++;
            if(j==key.length){safe.append(value,last,i).append(marker);i+=j;last=i;}
            else i++;
        }
        return safe.append(value,last,value.length()).toString();
    }
    static String display(String value,char[] key,int limit){
        // Remove unsafe display controls before key redaction as well: a provider
        // cannot make an echoed key visible by inserting zero-width controls.
        StringBuilder clean=new StringBuilder(value.length());
        for(int i=0;i<value.length();){
            int cp=value.codePointAt(i);i+=Character.charCount(cp);
            int type=Character.getType(cp);
            if(cp=='\n'||cp=='\t'||type!=Character.CONTROL&&type!=Character.FORMAT&&type!=Character.SURROGATE)clean.appendCodePoint(cp);
        }
        StringBuilder safe=new StringBuilder();
        for(int i=0;i<clean.length()&&safe.length()<limit;){
            if(key!=null&&key.length>0&&i+key.length<=clean.length()){
                int j=0;while(j<key.length&&clean.charAt(i+j)==key[j])j++;
                if(j==key.length){
                    if(safe.length()+10>limit)break; // keep marker within display bound
                    safe.append("[redacted]");i+=j;continue;
                }
            }
            int cp=clean.codePointAt(i);i+=Character.charCount(cp);
            if(safe.length()+Character.charCount(cp)>limit)break;
            safe.appendCodePoint(cp);
        }
        // A printable compatible key can itself match a marker or be
        // reconstructed across a marker boundary. Recheck the bounded output.
        String valueSafe=redactDraft(safe.toString(),key);
        if(valueSafe.length()>limit){
            int end=limit;
            if(end>0&&Character.isHighSurrogate(valueSafe.charAt(end-1)))end--;
            valueSafe=valueSafe.substring(0,end);
        }
        return valueSafe;
    }
    static final class Reply {
        final int status;final String json;Reply(int status,String json){this.status=status;this.json=json;}
    }
    interface Exchange {Reply exchange(Spec spec,char[] key,AtomicBoolean stopped) throws IOException;}
    static String error(int status){
        if(status==401||status==403)return "HTTP "+status+" Authorization denied. Check key and model access.";
        if(status==402)return "HTTP 402 provider payment or credits required. No automatic retry.";
        if(status==400||status==422)return "HTTP "+status+" request or parameter not supported. Check the reviewed endpoint/model.";
        if(status==404||status==405)return "HTTP "+status+" endpoint or model unavailable. For unsupported listing, enter a model ID manually.";
        if(status==408||status==504)return "HTTP "+status+" provider timeout. Result uncertain; no automatic retry.";
        if(status==429)return "HTTP 429 provider quota or rate limit reached.";
        if(status>=300&&status<400)return "Redirect refused.";
        if(status>=500)return "HTTP "+status+" provider unavailable. No automatic retry.";
        return "HTTP "+status+" provider rejected the request.";
    }
    static Request prepare(Spec spec,char[] key) throws IOException {
        if(spec==null||!validKey(key)||containsKey(spec.url,key)||containsKey(spec.body,key))throw unavailable();
        HttpUrl url=HttpUrl.parse(spec.url);
        if(url==null||!url.isHttps()||url.port()!=443||!url.host().equals(spec.target.host)
            ||!url.username().isEmpty()||!url.password().isEmpty()||url.fragment()!=null)throw unavailable();
        Request.Builder request=new Request.Builder().url(url).header("Accept","application/json")
            .header("Accept-Encoding","identity").header("Cache-Control","no-store");
        String secret=new String(key);
        if(spec.target.provider==Provider.GEMINI)request.header("x-goog-api-key",secret);
        else request.header("Authorization","Bearer "+secret);
        if(spec.list)request.get();else request.post(RequestBody.create(JSON,spec.body));
        return request.build();
    }
    static final class Network implements Exchange {
        private final Dns resolver;private final SocketFactory dialer;private volatile Call active;
        Network(){this(Dns.SYSTEM,null);}
        Network(Dns resolver,SocketFactory dialer){this.resolver=resolver;this.dialer=dialer;}
        void cancel(){Call call=active;if(call!=null)call.cancel();}
        @Override public Reply exchange(Spec spec,char[] key,AtomicBoolean stopped) throws IOException {
            if(stopped.get())throw unavailable();
            Request request=prepare(spec,key);
            HttpUrl url=request.url();
            ReviewedDns reviewed=new ReviewedDns(spec.target.host,resolver);AtomicBoolean sent=new AtomicBoolean();
            OkHttpClient.Builder builder=new OkHttpClient.Builder().dns(reviewed).proxy(Proxy.NO_PROXY)
                .proxyAuthenticator(Authenticator.NONE).authenticator(Authenticator.NONE).cookieJar(CookieJar.NO_COOKIES)
                .cache(null).followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .connectionPool(new ConnectionPool(0,1,TimeUnit.SECONDS)).connectTimeout(8,TimeUnit.SECONDS)
                .readTimeout(12,TimeUnit.SECONDS).writeTimeout(8,TimeUnit.SECONDS).callTimeout(20,TimeUnit.SECONDS)
                .addNetworkInterceptor(chain->{
                    if(stopped.get()||!sent.compareAndSet(false,true)||chain.connection()==null
                        ||!reviewed.vetted(chain.connection().socket().getInetAddress())
                        ||!chain.request().url().equals(url))throw unavailable();
                    return chain.proceed(chain.request());
                });
            if(dialer!=null)builder.socketFactory(dialer);
            Call call=builder.build().newCall(request);active=call;
            try{
                if(stopped.get()){call.cancel();throw unavailable();}
                try(Response response=call.execute()){
                    int status=response.code();
                    if(!response.request().url().equals(url)||status!=200)return new Reply(status,"");
                    ResponseBody body=response.body();
                    if(body==null||body.contentType()==null||!body.contentType().type().equals("application")||!body.contentType().subtype().equals("json"))throw unavailable();
                    String encoding=response.header("Content-Encoding","identity");
                    if(!encoding.equalsIgnoreCase("identity"))throw unavailable();
                    int limit=spec.list?CATALOG_BYTES:TEST_BYTES;
                    if(body.contentLength()>limit)throw unavailable();
                    byte[] data=new byte[limit+1];
                    try(InputStream stream=body.byteStream()){
                        int used=0,count;
                        while((count=stream.read(data,used,data.length-used))!=-1){
                            used+=count;if(used>limit||stopped.get())throw unavailable();
                        }
                        return new Reply(status,StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data,0,used)).toString());
                    }finally{Arrays.fill(data,(byte)0);}
                }
            }finally{active=null;}
        }
    }
    static final class ReviewedDns implements Dns {
        private final String host;private final Dns resolver;private List<InetAddress> addresses;
        ReviewedDns(String host,Dns resolver){this.host=host;this.resolver=resolver;}
        @Override public synchronized List<InetAddress> lookup(String name) throws UnknownHostException {
            if(!host.equals(name))throw new UnknownHostException("Provider unavailable");
            if(addresses!=null)return addresses;
            List<InetAddress> resolved=resolver.lookup(name);
            if(resolved==null)throw new UnknownHostException("Provider unavailable");
            List<InetAddress> snapshot=new ArrayList<>(resolved);
            if(!ResearchAddressPolicy.allPublicCandidates(snapshot.toArray(new InetAddress[0])))throw new UnknownHostException("Provider unavailable");
            addresses=Collections.unmodifiableList(snapshot);return addresses;
        }
        synchronized boolean vetted(InetAddress peer){return addresses!=null&&addresses.contains(peer);}
    }
    static IOException unavailable(){return new IOException("Development provider request unavailable");}
}
