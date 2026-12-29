package com.phonei.app;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.*;

/** Synthetic signature, canonical data, compatibility, atomic state and explicit rollback tests. */
public final class OfflinePackTest {
    private static int checks;
    private static final String TEST_ID="ephemeral-test-p256";
    interface Run{void run()throws Exception;}
    static void yes(boolean condition){checks++;if(!condition)throw new AssertionError("Offline pack check "+checks);}
    static void reject(Run action)throws Exception{
        checks++;try{action.run();throw new AssertionError("Expected fail-closed rejection "+checks);}catch(IOException expected){}
    }
    static byte[] fixture(int v)throws IOException{return Files.readAllBytes(Paths.get("tests/packs/fixtures/offline-skills-dev-v"+v+".phpack"));}
    static byte[] change(byte[] source,String old,String next){String s=new String(source,StandardCharsets.US_ASCII);if(!s.contains(old))throw new AssertionError("Invalid test fixture");return s.replace(old,next).getBytes(StandardCharsets.US_ASCII);}
    static byte[] signed(KeyPair keys,int version,String payload,int min,int max,String type,String id,String schema)throws Exception{
        byte[] data=payload.getBytes(StandardCharsets.UTF_8);
        String rows="PHONEI-PACK-1\nkey="+TEST_ID+"\ntype="+type+"\nid="+id+"\nversion="+version+"\nschema="+schema
            +"\ndevice=android\nminSdk="+min+"\nmaxSdk="+max+"\nbytes="+data.length
            +"\nsha256="+OfflinePackVerifier.hex(MessageDigest.getInstance("SHA-256").digest(data))+"\n";
        Signature signer=Signature.getInstance("SHA256withECDSA");signer.initSign(keys.getPrivate());signer.update(rows.getBytes(StandardCharsets.US_ASCII));
        return (rows+"payload="+Base64.getEncoder().encodeToString(data)+"\nsignature="+Base64.getEncoder().encodeToString(signer.sign())+"\n").getBytes(StandardCharsets.US_ASCII);
    }
    static byte[] signed(KeyPair keys,int version,String payload)throws Exception{
        return signed(keys,version,payload,26,99,OfflinePackVerifier.TYPE,OfflinePackVerifier.ID,"1");
    }
    static final class Memory implements OfflinePackManager.Storage {
        byte[] state;boolean fail;int writes;
        public byte[] read(){return state==null?null:state.clone();}
        public void writeAtomic(byte[] bytes)throws IOException{if(fail)throw new IOException("synthetic atomic failure");state=bytes.clone();writes++;}
    }
    public static void main(String[] args)throws Exception{
        yes(OfflinePackVerifier.devTrustEnabled("com.phonei.app.dev",true));
        yes(OfflinePackVerifier.devTrustEnabled("com.phonei.app.direct.dev",true));
        yes(!OfflinePackVerifier.devTrustEnabled("com.phonei.app.dev",false));
        yes(!OfflinePackVerifier.devTrustEnabled("com.phonei.app",true));
        yes(!OfflinePackVerifier.devTrustEnabled("com.phonei.app.dev.evil",true));
        byte[] one=fixture(1),two=fixture(2);
        OfflinePackVerifier dev=new OfflinePackVerifier(OfflinePackVerifier.trustForBuild("com.phonei.app.dev",true),36);
        OfflinePackVerifier.Pack a=dev.verify(one),b=dev.verify(two);
        yes(a.version==1&&a.schema==1&&a.features.size()==1&&a.features.get(0).target.equals("WIFI"));
        yes(b.version==2&&b.features.size()==2&&b.features.get(0).target.equals("DISPLAY"));
        yes(new OfflinePackVerifier(OfflinePackVerifier.trustForBuild("com.phonei.app.direct.dev",true),26).verify(one).version==1);
        reject(()->new OfflinePackVerifier(OfflinePackVerifier.trustForBuild("com.phonei.app.dev",false),36).verify(one));
        reject(()->new OfflinePackVerifier(OfflinePackVerifier.trustForBuild("com.phonei.app",true),36).verify(one));
        reject(()->new OfflinePackVerifier(OfflinePackVerifier.trustForBuild("com.phonei.app.dev",true),25).verify(one));
        reject(()->dev.verify(change(one,"version=1","version=2")));
        reject(()->dev.verify(change(one,"version=1","version=01")));
        reject(()->dev.verify(change(one,"type=offline-skill-index","type=wake-model")));
        reject(()->dev.verify(change(one,"id=phonei-offline-skills","id=../skills")));
        reject(()->dev.verify(change(one,"schema=1","schema=2")));
        reject(()->dev.verify(change(one,"key=dev-fixture-p256-v1","key=untrusted")));
        reject(()->dev.verify(change(one,"sha256="+a.sha256,"sha256="+b.sha256)));
        reject(()->dev.verify(change(one,"bytes="+a.payloadBytes,"bytes=1")));
        reject(()->dev.verify(change(one,"payload=","payload=!!!!!")));
        reject(()->dev.verify(change(one,"signature=","signature=AAAA")));
        String oneText=new String(one,StandardCharsets.US_ASCII);String sig=oneText.substring(oneText.indexOf("signature=")+10,oneText.length()-1);
        byte[] signature=Base64.getDecoder().decode(sig),trailing=Arrays.copyOf(signature,signature.length+1);
        reject(()->dev.verify(change(one,"signature="+sig,"signature="+Base64.getEncoder().encodeToString(trailing))));

        reject(()->dev.verify(change(one,"device=android\n","device=android\r\n")));
        reject(()->dev.verify(change(one,"schema=1\n","schema=1\nschema=1\n")));
        reject(()->dev.verify(Arrays.copyOf(one,one.length-1)));
        reject(()->dev.verify(new byte[OfflinePackVerifier.MAX_PACK+1]));
        reject(()->OfflinePackVerifier.readBounded(new ByteArrayInputStream(new byte[OfflinePackVerifier.MAX_PACK+1]),OfflinePackVerifier.MAX_PACK));
        yes(Arrays.equals(one,OfflinePackVerifier.readBounded(new ByteArrayInputStream(one),OfflinePackVerifier.MAX_PACK)));
        byte[] copy=a.encoded();copy[0]=0;yes(a.encoded()[0]=='P');
        Memory storage=new Memory();OfflinePackManager manager=new OfflinePackManager(dev,storage);
        yes(manager.status().current==null&&manager.status().highWater==0);
        OfflinePackVerifier.Pack preview=manager.preview(one);
        yes(storage.writes==0&&manager.status().current==null);
        yes(manager.install(preview).current.version==1&&storage.writes==1);
        reject(()->manager.preview(one));reject(()->manager.install(preview));
        reject(()->manager.rollback(1,1));
        storage.fail=true;reject(()->manager.install(manager.preview(two)));storage.fail=false;
        yes(manager.status().current.version==1&&manager.status().highWater==1&&storage.writes==1);
        yes(manager.install(manager.preview(two)).previous.version==1&&manager.status().highWater==2);
        reject(()->manager.rollback(1,2));
        storage.fail=true;reject(()->manager.rollback(2,1));storage.fail=false;
        yes(manager.status().current.version==2&&manager.status().previous.version==1);
        OfflinePackManager.Status restored=manager.rollback(2,1);
        yes(restored.current.version==1&&restored.previous==null&&restored.highWater==2);
        reject(()->manager.preview(two));reject(()->manager.rollback(1,2));
        OfflinePackManager reopened=new OfflinePackManager(dev,storage);
        yes(reopened.status().highWater==2&&reopened.status().current.version==1);
        reject(()->new OfflinePackManager(new OfflinePackVerifier(OfflinePackVerifier.trustForBuild("com.phonei.app",true),36),storage).status());
        byte[] validState=storage.state.clone();
        storage.state[0]=0;reject(()->manager.status());reject(()->manager.preview(two));
        storage.state=Arrays.copyOf(validState,validState.length-4);reject(()->manager.status());
        storage.state=validState;

        // New temporary key exists only in this JVM test; no private key is serialized.
        KeyPairGenerator generator=KeyPairGenerator.getInstance("EC");generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair keys=generator.generateKeyPair(),wrong=generator.generateKeyPair();
        OfflinePackVerifier verified=new OfflinePackVerifier(id->TEST_ID.equals(id)?keys.getPublic():null,36);
        byte[] good=signed(keys,1,"BATTERY\tbattery\t6\nWIFI\tवाई फाई\t7\n");
        yes(verified.verify(good).features.size()==2);
        reject(()->verified.verify(signed(wrong,1,"WIFI\twifi\t6\n")));
        KeyPairGenerator other=KeyPairGenerator.getInstance("EC");other.initialize(new ECGenParameterSpec("secp384r1"));
        KeyPair otherKeys=other.generateKeyPair();
        reject(()->new OfflinePackVerifier(id->otherKeys.getPublic(),36).verify(signed(otherKeys,1,"WIFI\twifi\t6\n")));

        reject(()->verified.verify(signed(keys,1,"WIFI\twifi\t6\n",26,35,OfflinePackVerifier.TYPE,OfflinePackVerifier.ID,"1")));
        reject(()->verified.verify(signed(keys,1,"WIFI\twifi\t6\n",37,99,OfflinePackVerifier.TYPE,OfflinePackVerifier.ID,"1")));
        reject(()->verified.verify(signed(keys,1,"WIFI\twifi\t6\n",26,99,"wake-kws",OfflinePackVerifier.ID,"1")));
        reject(()->verified.verify(signed(keys,1,"WIFI\twifi\t6\n",26,99,OfflinePackVerifier.TYPE,"other-id","1")));
        reject(()->verified.verify(signed(keys,1,"WIFI\twifi\t6\n",26,99,OfflinePackVerifier.TYPE,OfflinePackVerifier.ID,"2")));
        for(String rows:new String[]{
            "DIAL\tcall\t6\n","SMS\tmessage\t6\n","WIFI\twifi\t8\n","WIFI\twifi\t3\n",
            "WIFI\twifi\t06\n","WIFI\tWiFi\t6\n","WIFI\twifi  network\t6\n","WIFI\twifi link www com\t6\n",
            "WIFI\twifi2\t6\n","WIFI\twifi;camera\t6\n","WIFI\twifi\u200b\t6\n","WIFI\twi\u202efi\t6\n",
            "WIFI\twireless\t6\targument\n","WIFI\twifi\t6","WIFI\twifi\t6\n\n",
            "WIFI\twifi\t6\nWIFI\twifi\t7\n","WIFI\twifi\t6\nDISPLAY\tbrightness\t6\n",
            "DISPLAY\twifi\t6\nWIFI\twifi\t6\n","WIFI\tcafe\u0301\t6\n","WIFI\t../wifi\t6\n","WIFI\t漢字\t6\n","WIFI\twiफाई\t6\n",
            "WIFI\tabcdefghijklmnopqrstuvwxyzabcdefghijklmno\t6\n"})reject(()->verified.verify(signed(keys,1,rows)));
        Memory nextStore=new Memory();OfflinePackManager nextManager=new OfflinePackManager(verified,nextStore);
        byte[] v1=signed(keys,1,"WIFI\twifi\t6\n"),v2=signed(keys,2,"WIFI\twireless network\t6\n"),v3=signed(keys,3,"WIFI\twifi network\t7\n");
        OfflinePackVerifier.Pack stale=nextManager.preview(v1);
        nextManager.install(nextManager.preview(v2));reject(()->nextManager.install(stale));
        nextManager.install(nextManager.preview(v3));
        yes(nextManager.rollback(3,2).highWater==3);
        reject(()->nextManager.install(verified.verify(v3)));
        yes(nextManager.status().current.version==2);
        // Fresh installation is always inactive. Activation is bound to exact current version/digest.
        yes(!nextManager.status().active);
        reject(()->nextManager.activate(3,verified.verify(v3).sha256));
        reject(()->nextManager.activate(2,verified.verify(v3).sha256));
        yes(nextManager.activate(2,verified.verify(v2).sha256).active);
        yes(new OfflinePackManager(verified,nextStore).status().active);
        yes(!nextManager.deactivate().active&&nextManager.status().highWater==3);
        activationChecks(dev);
        migrationChecks(dev);

        System.out.println(checks+" signed offline pack verification, atomic cache and rollback checks passed; no live model or network");
    }
    static void activationChecks(OfflinePackVerifier dev)throws Exception{
        Memory storage=new Memory();OfflinePackManager m=new OfflinePackManager(dev,storage);
        OfflinePackVerifier.Pack one=m.preview(fixture(1));m.install(one);
        yes(!m.status().active);yes(m.activate(1,one.sha256).active);
        OfflinePackVerifier.Pack two=m.preview(fixture(2));m.install(two);
        yes(!m.status().active&&m.status().previous.version==1);
        yes(m.activate(2,two.sha256).active);
        OfflinePackVerifier.Pack three=m.preview(fixture(3));m.install(three);
        yes(three.version==3&&!m.status().active&&m.status().highWater==3);
        reject(()->m.activate(2,two.sha256));reject(()->m.activate(3,two.sha256));
        storage.fail=true;reject(()->m.activate(3,three.sha256));storage.fail=false;
        yes(!m.status().active);
        yes(m.activate(3,three.sha256).active);
        yes(new OfflinePackManager(dev,storage).status().active);
        OfflinePackManager.Status restored=m.rollback(3,2);
        yes(!restored.active&&restored.current.version==2&&restored.highWater==3);
        reject(()->m.activate(3,three.sha256));reject(()->m.install(three));
        yes(m.activate(2,two.sha256).active&&!m.deactivate().active);
    }
    static void migrationChecks(OfflinePackVerifier dev)throws Exception{
        // The previously shipped cache-only binary state is restored inactive.
        byte[] bytes=fixture(1);ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        try(DataOutputStream out=new DataOutputStream(buffer)){
            out.writeInt(0x50485031);out.writeInt(7);out.writeInt(bytes.length);out.write(bytes);out.writeInt(0);
        }
        Memory storage=new Memory();storage.state=buffer.toByteArray();OfflinePackManager manager=new OfflinePackManager(dev,storage);
        yes(!manager.status().active&&manager.status().highWater==7&&manager.status().current.version==1);
        yes(manager.activate(1,dev.verify(bytes).sha256).active&&manager.status().highWater==7);
        reject(()->manager.preview(fixture(3)));
    }
}
