package com.phonei.app;

import java.io.*;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Fixed data-only container. No archive extraction, class loading, model execution or network. */
final class OfflinePackVerifier {
    static final int MAX_PAYLOAD=32768,MAX_PACK=48000;
    static final String TYPE="offline-skill-index",ID="phonei-offline-skills",DEV_KEY_ID="dev-fixture-p256-v1";
    // Synthetic fixture public anchor only. Its ephemeral signing key was never serialized.
    private static final String DEV_PUBLIC="MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEzR8JZhL18oUrAHvm4JGtqk5Q4m6WN//QXtJb9GE+iqEaUsb9qmCYzRhFV75qR+4tYwjQIwMBjU6IVJno6NmIjQ==";
    private static final String DEV_PUBLIC_V2="MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE1+w88YhT95pcUJzIPwWHbqu9yE0mxe4y4bS+QgjzgJmMcAv0hf+MFCliQkNxGbI//y9N+iY2jjC3X8xXVU0pSg==";
    private static final String DEV_KEY_ID_V2="dev-fixture-p256-v2";
    private static final BigInteger P256_ORDER=new BigInteger("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551",16);
    private static final Set<String> TARGETS=Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "WIFI","BLUETOOTH","DISPLAY","SOUND","BATTERY","STORAGE","NOTIFICATIONS","CALCULATOR","SETTINGS")));
    private static final Pattern PHRASE=Pattern.compile("\\p{L}[\\p{L}\\p{M}]*(?: \\p{L}[\\p{L}\\p{M}]*){0,2}");
    interface Trust {PublicKey key(String id);}
    static boolean devTrustEnabled(String pkg,boolean debuggable){
        return debuggable&&("com.phonei.app.dev".equals(pkg)||"com.phonei.app.direct.dev".equals(pkg));
    }
    static Trust trustForBuild(String pkg,boolean debuggable){
        // The production trust anchor is intentionally unprovisioned. Never trust
        // a key supplied in a document, or any synthetic anchor in a release build.
        if(!devTrustEnabled(pkg,debuggable))return id->null;
        try{
            KeyFactory factory=KeyFactory.getInstance("EC");
            final PublicKey key=factory.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(DEV_PUBLIC)));
            final PublicKey second=factory.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(DEV_PUBLIC_V2)));
            return id->DEV_KEY_ID.equals(id)?key:DEV_KEY_ID_V2.equals(id)?second:null;
        }catch(GeneralSecurityException|IllegalArgumentException e){return id->null;}
    }
    static final class Feature {
        final String target,phrase;final int weight;
        private Feature(String target,String phrase,int weight){this.target=target;this.phrase=phrase;this.weight=weight;}
    }
    static final class Pack {
        final String type,id,key,sha256;final int version,schema,minSdk,maxSdk,payloadBytes;
        final List<Feature> features;private final byte[] encoded;
        private Pack(int version,int min,int max,int bytes,String key,String sha,List<Feature> features,byte[] encoded){
            this.type=TYPE;this.id=ID;this.version=version;this.schema=1;this.minSdk=min;this.maxSdk=max;
            this.payloadBytes=bytes;this.key=key;this.sha256=sha;this.features=Collections.unmodifiableList(new ArrayList<>(features));
            this.encoded=encoded.clone();
        }
        byte[] encoded(){return encoded.clone();}
    }
    private final Trust trust;private final int sdk;
    OfflinePackVerifier(Trust trust,int sdk){this.trust=Objects.requireNonNull(trust);this.sdk=sdk;}
    static byte[] readBounded(InputStream stream,int limit) throws IOException {
        if(stream==null||limit<1)throw invalid();
        ByteArrayOutputStream bytes=new ByteArrayOutputStream(Math.min(limit,8192));
        byte[] buffer=new byte[4096];int count,total=0;
        while((count=stream.read(buffer))!=-1){
            if(count==0){int one=stream.read();if(one==-1)break;buffer[0]=(byte)one;count=1;}
            if(count>limit-total)throw invalid();
            bytes.write(buffer,0,count);total+=count;
        }
        return bytes.toByteArray();
    }
    Pack verify(byte[] file) throws IOException {
        if(file==null||file.length<128||file.length>MAX_PACK)throw invalid();
        for(byte b:file){int c=b&255;if(c!=10&&(c<32||c>126))throw invalid();}
        String[] lines=new String(file,StandardCharsets.US_ASCII).split("\\n",-1);
        if(lines.length!=14||!lines[0].equals("PHONEI-PACK-1")||!lines[13].isEmpty())throw invalid();
        String key=value(lines[1],"key=");
        String type=value(lines[2],"type="),id=value(lines[3],"id=");
        if(!TYPE.equals(type)||!ID.equals(id)||!key.matches("[a-z0-9-]{1,40}"))throw invalid();
        int version=decimal(value(lines[4],"version="),1,Integer.MAX_VALUE);
        if(!value(lines[5],"schema=").equals("1")||!value(lines[6],"device=").equals("android"))throw invalid();
        int min=decimal(value(lines[7],"minSdk="),26,99),max=decimal(value(lines[8],"maxSdk="),26,99);
        if(min>max||sdk<min||sdk>max)throw invalid();
        int size=decimal(value(lines[9],"bytes="),1,MAX_PAYLOAD);
        String hash=value(lines[10],"sha256=");
        if(!hash.matches("[0-9a-f]{64}"))throw invalid();
        byte[] payload=base64(value(lines[11],"payload="),MAX_PAYLOAD),
            signature=base64(value(lines[12],"signature="),80);
        if(payload.length!=size||!canonicalSignature(signature))throw invalid();
        PublicKey publicKey=trust.key(key);
        if(!(publicKey instanceof ECPublicKey))throw invalid();
        ECPublicKey ec=(ECPublicKey)publicKey;
        if(ec.getParams()==null||ec.getParams().getCurve().getField().getFieldSize()!=256
            ||!P256_ORDER.equals(ec.getParams().getOrder())||ec.getParams().getCofactor()!=1)throw invalid();
        StringBuilder canonical=new StringBuilder();
        for(int i=0;i<=10;i++)canonical.append(lines[i]).append('\n');
        try{
            Signature verify=Signature.getInstance("SHA256withECDSA");
            verify.initVerify(publicKey);verify.update(canonical.toString().getBytes(StandardCharsets.US_ASCII));
            if(!verify.verify(signature)||!hash.equals(hex(MessageDigest.getInstance("SHA-256").digest(payload))))throw invalid();
        }catch(GeneralSecurityException|RuntimeException e){throw invalid();}
        // The payload is parsed only after the signature and exact bytes/hash pass.
        List<Feature> features=validateSkills(payload);
        return new Pack(version,min,max,size,key,hash,features,file);
    }
    // DER sequence of exactly two canonical positive P-256 scalars. Reject
    // trailing bytes, nonminimal encodings and values outside the group order.
    private static boolean canonicalSignature(byte[] signature){
        if(signature.length<8||signature.length>72||(signature[0]&255)!=0x30
            ||(signature[1]&255)!=signature.length-2)return false;
        int at=2;
        for(int i=0;i<2;i++){
            if(at+2>signature.length||(signature[at++]&255)!=2)return false;
            int length=signature[at++]&255;
            if(length<1||length>33||at+length>signature.length)return false;
            int first=signature[at]&255;
            if(first>=128||length>1&&first==0&&(signature[at+1]&128)==0||length==33&&first!=0)return false;
            BigInteger scalar=new BigInteger(1,Arrays.copyOfRange(signature,at,at+length));
            if(scalar.signum()==0||scalar.compareTo(P256_ORDER)>=0)return false;
            at+=length;
        }
        return at==signature.length;
    }
    private static List<Feature> validateSkills(byte[] payload)throws IOException {
        final String text;
        try{text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(payload)).toString();}
        catch(CharacterCodingException e){throw invalid();}
        String[] rows=text.split("\\n",-1);
        if(rows.length<2||rows.length>65||!rows[rows.length-1].isEmpty())throw invalid();
        List<Feature> result=new ArrayList<>();Set<String> phrases=new HashSet<>();String previous="";
        for(int i=0;i<rows.length-1;i++){
            String[] fields=rows[i].split("\\t",-1);
            if(fields.length!=3||!TARGETS.contains(fields[0]))throw invalid();
            String phrase=fields[1];
            if(phrase.codePointCount(0,phrase.length())>40||!PHRASE.matcher(phrase).matches()||!supportedWords(phrase)
                ||!Normalizer.isNormalized(phrase,Normalizer.Form.NFC)||!phrase.toLowerCase(Locale.ROOT).equals(phrase)
                ||!phrases.add(phrase))throw invalid();
            // Only narrow, parameter-free settings suggestion categories and
            // signed-byte weights. Never interpret the string as a command.
            int weight=decimal(fields[2],4,7);
            String order=fields[0]+"\t"+phrase;
            if(order.compareTo(previous)<=0)throw invalid();
            previous=order;result.add(new Feature(fields[0],phrase,weight));
        }
        return result;
    }
    // v1 is deliberately aligned with the host EN/Hindi/Hinglish table.
    // Do not introduce an unreviewed script or confusable mixed-script token.
    static boolean supportedWords(String words){
        Character.UnicodeScript current=null;
        for(int i=0;i<words.length();){
            int cp=words.codePointAt(i);i+=Character.charCount(cp);
            if(cp==' '){current=null;continue;}
            Character.UnicodeScript script=Character.UnicodeScript.of(cp);
            int type=Character.getType(cp);
            boolean mark=type==Character.NON_SPACING_MARK||type==Character.COMBINING_SPACING_MARK||type==Character.ENCLOSING_MARK;
            if(mark&&script==Character.UnicodeScript.INHERITED&&current!=null)continue;
            if(script!=Character.UnicodeScript.LATIN&&script!=Character.UnicodeScript.DEVANAGARI)return false;
            if(current!=null&&current!=script)return false;
            if(current==null&&mark)return false;
            current=script;
        }
        return true;
    }
    static String hex(byte[] array){
        StringBuilder out=new StringBuilder(array.length*2);
        for(byte b:array){int value=b&255;out.append(Character.forDigit(value>>4,16)).append(Character.forDigit(value&15,16));}
        return out.toString();
    }
    private static String value(String line,String prefix)throws IOException{
        if(!line.startsWith(prefix)||line.length()==prefix.length())throw invalid();return line.substring(prefix.length());
    }
    private static int decimal(String value,int min,int max)throws IOException{
        if(!value.matches("[1-9][0-9]{0,9}"))throw invalid();
        try{int n=Integer.parseInt(value);if(n<min||n>max)throw invalid();return n;}
        catch(NumberFormatException e){throw invalid();}
    }
    private static byte[] base64(String value,int limit)throws IOException{
        if(value.length()>((limit+2)/3)*4)throw invalid();
        try{
            byte[] decoded=Base64.getDecoder().decode(value);
            if(decoded.length>limit||!Base64.getEncoder().encodeToString(decoded).equals(value))throw invalid();
            return decoded;
        }catch(IllegalArgumentException e){throw invalid();}
    }
    static IOException invalid(){return new IOException("Offline pack could not be verified");}
}
