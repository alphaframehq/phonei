package com.phonei.app;

import java.io.*;

/** One atomic private state: current and prior verified package plus anti-rollback high-water mark. */
final class OfflinePackManager {
    private static final int MAGIC=0x50485031,MAGIC_ACTIVE=0x50485032; // PHP1/PHP2
    static final int MAX_STATE=2*OfflinePackVerifier.MAX_PACK+32;
    interface Storage {
        /** Null only when no state has ever been written. Corrupt/unreadable is an error. */
        byte[] read() throws IOException;
        void writeAtomic(byte[] state) throws IOException;
    }
    static final class Status {
        final int highWater;final OfflinePackVerifier.Pack current,previous;final boolean active;
        private Status(int high,OfflinePackVerifier.Pack current,OfflinePackVerifier.Pack previous,boolean active){
            highWater=high;this.current=current;this.previous=previous;this.active=active;
        }
    }
    private final OfflinePackVerifier verifier;private final Storage storage;
    OfflinePackManager(OfflinePackVerifier verifier,Storage storage){this.verifier=verifier;this.storage=storage;}
    synchronized Status status()throws IOException{
        byte[] bytes=storage.read();
        if(bytes==null)return new Status(0,null,null,false);
        if(bytes.length<16||bytes.length>MAX_STATE)throw unavailable();
        try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(bytes))){
            int format=in.readInt();if(format!=MAGIC&&format!=MAGIC_ACTIVE)throw unavailable();
            int high=in.readInt();int activeVersion=format==MAGIC_ACTIVE?in.readInt():0;
            OfflinePackVerifier.Pack current=readPack(in),previous=readPack(in);
            if(in.read()!=-1||current==null||high<current.version||high<1
                ||activeVersion!=0&&activeVersion!=current.version
                ||previous!=null&&(previous.version>=current.version||previous.version>high))throw unavailable();
            return new Status(high,current,previous,activeVersion==current.version);
        }catch(IOException|RuntimeException e){throw unavailable();}
    }
    /** Verification and version check only; no disk writes and no active consumer. */
    synchronized OfflinePackVerifier.Pack preview(byte[] bytes)throws IOException{
        OfflinePackVerifier.Pack next=verifier.verify(bytes);
        Status current=status();
        if(next.version<=current.highWater)throw unavailable();
        return next;
    }
    /** Reverify immutable reviewed content and recheck high-water inside the same atomic transaction. */
    synchronized Status install(OfflinePackVerifier.Pack reviewed)throws IOException{
        if(reviewed==null)throw unavailable();
        OfflinePackVerifier.Pack next=verifier.verify(reviewed.encoded());
        Status before=status();
        if(next.version<=before.highWater)throw unavailable();
        Status after=new Status(next.version,next,before.current,false);
        write(after);return after;
    }
    /** Exact previously verified package only, at explicit user request; high-water is never lowered. */
    synchronized Status rollback(int expectedCurrent,int expectedPrevious)throws IOException{
        Status before=status();
        if(before.current==null||before.previous==null||before.current.version!=expectedCurrent
            ||before.previous.version!=expectedPrevious)throw unavailable();
        Status after=new Status(before.highWater,before.previous,null,false);
        write(after);return after;
    }
    /** Explicit activation binds to the exact currently cached verified version and digest. */
    synchronized Status activate(int version,String digest)throws IOException{
        Status before=status();
        if(before.current==null||before.current.version!=version||!before.current.sha256.equals(digest))throw unavailable();
        if(before.active)return before;
        Status after=new Status(before.highWater,before.current,before.previous,true);
        write(after);return after;
    }
    synchronized Status deactivate()throws IOException{
        Status before=status();if(!before.active)return before;
        Status after=new Status(before.highWater,before.current,before.previous,false);
        write(after);return after;
    }
    private OfflinePackVerifier.Pack readPack(DataInputStream in)throws IOException{
        int size=in.readInt();
        if(size==0)return null;
        if(size<0||size>OfflinePackVerifier.MAX_PACK||size>in.available())throw unavailable();
        byte[] bytes=new byte[size];in.readFully(bytes);return verifier.verify(bytes);
    }
    private void write(Status state)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(DataOutputStream out=new DataOutputStream(bytes)){
            out.writeInt(MAGIC_ACTIVE);out.writeInt(state.highWater);out.writeInt(state.active?state.current.version:0);
            writePack(out,state.current);writePack(out,state.previous);
        }
        byte[] data=bytes.toByteArray();if(data.length>MAX_STATE)throw unavailable();
        storage.writeAtomic(data);
    }
    private static void writePack(DataOutputStream out,OfflinePackVerifier.Pack pack)throws IOException{
        if(pack==null){out.writeInt(0);return;}
        byte[] bytes=pack.encoded();out.writeInt(bytes.length);out.write(bytes);
    }
    private static IOException unavailable(){return new IOException("Offline pack state or version unavailable");}
}
