package com.phonei.app;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Pull-based consumer of Phonei gateway NDJSON v1. The transport owner validates HTTP status,
 * media type, origin and request authorization, supplies a bounded-timeout InputStream, and
 * calls pump on one worker. This class never opens a connection, retries, logs or executes text.
 * It owns the stream; close/cancel invalidates queue delivery and closes the source. A source
 * must support cancellation or a bounded read timeout to unblock a running read.
 */
final class NdjsonStreamBridge implements AutoCloseable {
    static final int MAX_FRAME_BYTES=8192, MAX_WIRE_BYTES=256*1024, MAX_FRAMES=1024;
    static final int MAX_DELTA_BYTES=1024, MAX_TEXT_CHARS=12000, MAX_TEXT_BYTES=48000;
    enum State { OPEN, COMPLETE, ERROR, CANCELLED, STALE }
    enum Progress { START, DELTA, BACKPRESSURE, TERMINAL, STOPPED, BUSY }
    private enum Type { START, DELTA, DONE, ERROR }
    private static final class Fault extends IOException {
        final ConversationChunkQueue.Failure failure;
        Fault(ConversationChunkQueue.Failure failure){super("Invalid or incomplete stream");this.failure=failure;}
    }
    private static final class Frame {
        final Type type;final int seq,chars,bytes;final String text;
        final boolean meaningful,cancelled;
        final ConversationChunkQueue.Failure failure;
        Frame(Type type,int seq,String text,int chars,int bytes,boolean meaningful,boolean cancelled,ConversationChunkQueue.Failure failure){
            this.type=type;this.seq=seq;this.text=text;this.chars=chars;this.bytes=bytes;
            this.meaningful=meaningful;this.cancelled=cancelled;this.failure=failure;
        }
    }
    private final InputStream source;
    private final ConversationChunkQueue queue;
    private final ConversationChunkQueue.Ticket ticket;
    private final String requestId;
    private final Object lock=new Object();
    private final AtomicBoolean pumping=new AtomicBoolean(), sourceClosed=new AtomicBoolean();
    private volatile State state=State.OPEN;
    private volatile ConversationChunkQueue.Failure failure;
    // Only one producer pumps. One validated delta can wait on queue backpressure; no other
    // frame is read or buffered until that exact delta is accepted or the request is stopped.
    private Frame pending;
    private int nextSequence,wireBytes,textChars,textBytes;
    private boolean meaningful;

    NdjsonStreamBridge(InputStream source,ConversationChunkQueue queue,ConversationChunkQueue.Ticket ticket){
        this.source=Objects.requireNonNull(source);this.queue=Objects.requireNonNull(queue);this.ticket=Objects.requireNonNull(ticket);
        this.requestId=ticket.requestId.toString();
        if(!queue.current(ticket)){state=State.STALE;closeSource();}
    }
    State state(){return state;}
    ConversationChunkQueue.Failure failure(){return failure;}
    /** One actual frame at most, or try the same held delta. BACKPRESSURE consumes no next
     * frame or queue ordinal; the caller waits for drain capacity, then explicitly pumps again.
     * A Progress value is not an output or permission; consumers drain the exact queue ticket.
     */
    Progress pump(){
        if(!pumping.compareAndSet(false,true))return Progress.BUSY;
        try{
            synchronized(lock){
                if(state!=State.OPEN)return Progress.STOPPED;
                if(!queue.current(ticket)){stale();return Progress.STOPPED;}
                if(pending!=null)return advance(pending);
            }
            Frame frame=readFrame();
            synchronized(lock){
                if(state!=State.OPEN)return Progress.STOPPED;
                if(!queue.current(ticket)){stale();return Progress.STOPPED;}
                return advance(frame);
            }
        }catch(Fault invalid){return reject(invalid.failure);}
        catch(InterruptedIOException timeout){return reject(ConversationChunkQueue.Failure.TIMEOUT);}
        catch(IOException unavailable){return reject(ConversationChunkQueue.Failure.UNAVAILABLE);}
        catch(RuntimeException invalid){return reject(ConversationChunkQueue.Failure.INVALID);}
        finally{
            if(state!=State.OPEN)closeSource();
            pumping.set(false);
        }
    }
    /** Can run from a different thread while pump is blocked on the transport. Never holds
     * the state lock across source.close. No second terminal after a sealed completion/error.
     */
    boolean cancel(){
        boolean accepted=false;
        synchronized(lock){
            if(state==State.OPEN){
                pending=null;
                accepted=queue.cancel(ticket)==ConversationChunkQueue.Result.ACCEPTED;
                state=accepted?State.CANCELLED:State.STALE;
            }
        }
        closeSource();return accepted;
    }
    @Override public void close(){cancel();}
    private void closeSource(){
        if(sourceClosed.compareAndSet(false,true))try{source.close();}catch(IOException|RuntimeException ignored){/* Never report raw transport errors. */}
    }
    private void stale(){pending=null;state=State.STALE;}
    private Progress reject(ConversationChunkQueue.Failure reason){
        synchronized(lock){
            if(state!=State.OPEN)return Progress.STOPPED;
            pending=null;
            if(queue.fail(ticket,reason)!=ConversationChunkQueue.Result.ACCEPTED){stale();return Progress.STOPPED;}
            failure=reason;state=State.ERROR;return Progress.TERMINAL;
        }
    }
    /** Called only under lock; queue never calls back into this bridge. */
    private Progress advance(Frame frame){
        if(frame.type==Type.START){nextSequence++;pending=null;return Progress.START;}
        long ordinal=frame.seq-1L;
        ConversationChunkQueue.Stream output=ConversationChunkQueue.Stream.OUTPUT_TEXT;
        ConversationChunkQueue.Result result;
        switch(frame.type){
            case DELTA:
                result=queue.offer(ticket,ConversationChunkQueue.Kind.OUTPUT_TEXT,ordinal,frame.text);
                if(result==ConversationChunkQueue.Result.BACKPRESSURE){pending=frame;return Progress.BACKPRESSURE;}
                if(result==ConversationChunkQueue.Result.ACCEPTED){
                    textChars+=frame.chars;textBytes+=frame.bytes;meaningful|=frame.meaningful;
                    nextSequence++;pending=null;return Progress.DELTA;
                }
                break;
            case DONE:result=queue.complete(ticket,output,ordinal);break;
            case ERROR:result=frame.cancelled?queue.cancel(ticket,output,ordinal):queue.fail(ticket,output,ordinal,frame.failure);break;
            default:return reject(ConversationChunkQueue.Failure.INVALID);
        }
        pending=null;
        if(result==ConversationChunkQueue.Result.ACCEPTED){
            nextSequence++;
            State terminal=frame.type==Type.DONE?State.COMPLETE:frame.cancelled?State.CANCELLED:State.ERROR;
            if(terminal==State.ERROR)failure=frame.failure;
            state=terminal;
            return Progress.TERMINAL;
        }
        if(result==ConversationChunkQueue.Result.STALE||result==ConversationChunkQueue.Result.CLOSED||result==ConversationChunkQueue.Result.TERMINAL){
            stale();return Progress.STOPPED;
        }
        // A resource limit or inconsistent producer ordinal is not an excuse to retry,
        // skip, fall back to another model, or invent a provider terminal sequence.
        return reject(result==ConversationChunkQueue.Result.LIMIT?ConversationChunkQueue.Failure.LIMIT:ConversationChunkQueue.Failure.INVALID);
    }
    private static Fault invalid(){return new Fault(ConversationChunkQueue.Failure.INVALID);}
    private static Fault limit(){return new Fault(ConversationChunkQueue.Failure.LIMIT);}
    private static Fault incomplete(){return new Fault(ConversationChunkQueue.Failure.INCOMPLETE);}
    private Frame readFrame()throws IOException{
        if(nextSequence>=MAX_FRAMES||wireBytes>=MAX_WIRE_BYTES)throw limit();
        byte[] raw=new byte[MAX_FRAME_BYTES-1];int length=0;
        while(true){
            if(state!=State.OPEN)throw incomplete();
            if(wireBytes>=MAX_WIRE_BYTES)throw limit();
            // Deliberately no BufferedReader, read-ahead chunk or input.available(): never
            // ask this source for any byte past one LF. Transport internals may buffer.
            int value=source.read();
            if(state!=State.OPEN)throw incomplete();
            if(value<0)throw incomplete();
            wireBytes++;
            if(value==10)break;
            if(value==13||value>255)throw invalid(); // v1 is LF only, no CRLF.
            if(length==raw.length)throw limit();
            raw[length++]=(byte)value;
        }
        String line;
        try{line=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw,0,length)).toString();}
        catch(CharacterCodingException malformed){throw invalid();}
        Map<String,Object> fields=FlatJson.parse(line);
        if(!Integer.valueOf(1).equals(fields.get("v"))||!requestId.equals(fields.get("request_id"))
                ||!Integer.valueOf(nextSequence).equals(fields.get("seq")))throw invalid();
        Object name=fields.get("type");Type type;
        if("start".equals(name))type=Type.START;
        else if("delta".equals(name))type=Type.DELTA;
        else if("done".equals(name))type=Type.DONE;
        else if("error".equals(name))type=Type.ERROR;
        else throw invalid();
        if((nextSequence==0)!=(type==Type.START))throw invalid();
        boolean ordinary=type==Type.START||type==Type.DELTA;
        if(ordinary&&(nextSequence>=MAX_FRAMES-1||wireBytes>MAX_WIRE_BYTES-MAX_FRAME_BYTES))throw limit();
        if(fields.size()!=(type==Type.DELTA||type==Type.ERROR?5:4))throw invalid();
        if(type==Type.DELTA){
            Object value=fields.get("text");if(!(value instanceof String)||((String)value).isEmpty())throw invalid();
            String text=(String)value;int chars=0,bytes=0;boolean hasMeaning=false;
            for(int i=0;i<text.length();){
                int cp=text.codePointAt(i);i+=Character.charCount(cp);chars++;
                bytes+=cp<128?1:cp<2048?2:cp<65536?3:4;
                // Match the backend's meaningful-text check, including Unicode whitespace.
                if(!Character.isWhitespace(cp)&&!Character.isSpaceChar(cp)&&cp!=0x85)hasMeaning=true;
            }
            if(bytes>MAX_DELTA_BYTES||chars>MAX_TEXT_CHARS-textChars||bytes>MAX_TEXT_BYTES-textBytes)throw limit();
            return new Frame(type,nextSequence,text,chars,bytes,hasMeaning,false,null);
        }
        if(type==Type.DONE&&!meaningful)throw incomplete(); // backend never emits an empty successful answer.
        if(type==Type.ERROR){
            Object value=fields.get("code");if(!(value instanceof String))throw invalid();
            String code=(String)value;boolean cancelled="cancelled".equals(code);
            ConversationChunkQueue.Failure reason=null;
            switch(code){
                case "cancelled":break;
                case "timeout":reason=ConversationChunkQueue.Failure.TIMEOUT;break;
                case "incomplete":reason=ConversationChunkQueue.Failure.INCOMPLETE;break;
                case "refusal":reason=ConversationChunkQueue.Failure.REFUSAL;break;
                case "invalid":reason=ConversationChunkQueue.Failure.INVALID;break;
                case "unavailable":reason=ConversationChunkQueue.Failure.UNAVAILABLE;break;
                case "rate_limit":reason=ConversationChunkQueue.Failure.RATE_LIMIT;break;
                case "limit":reason=ConversationChunkQueue.Failure.LIMIT;break;
                default:throw invalid();
            }
            return new Frame(type,nextSequence,null,0,0,false,cancelled,reason);
        }
        return new Frame(type,nextSequence,null,0,0,false,false,null);
    }

    /** Narrow flat JSON parser for the exact v1 fields. No nested structures, floats, boolean
     * coercions, duplicate keys, BOM, trailing data, or malformed scalar escapes. Field count,
     * string input and numbers are bounded by the frame contract; no generic parser dependency.
     */
    private static final class FlatJson {
        private final String text;private int at;
        FlatJson(String text){this.text=text;}
        static Map<String,Object> parse(String text)throws Fault{return new FlatJson(text).object();}
        private void spaces(){while(at<text.length()&&(text.charAt(at)==' '||text.charAt(at)=='\t'))at++;}
        private boolean take(char c){spaces();if(at<text.length()&&text.charAt(at)==c){at++;return true;}return false;}
        private Map<String,Object> object()throws Fault{
            if(!take('{'))throw invalid();Map<String,Object> fields=new LinkedHashMap<>();
            if(take('}'))throw invalid();
            do{
                String key=string();if(fields.containsKey(key)||fields.size()>=5||!take(':'))throw invalid();
                spaces();if(at>=text.length())throw invalid();
                Object value=text.charAt(at)=='"'?string():number();fields.put(key,value);
            }while(take(','));
            if(!take('}'))throw invalid();spaces();if(at!=text.length())throw invalid();return fields;
        }
        private Integer number()throws Fault{
            if(at>=text.length()||!digit(text.charAt(at)))throw invalid();
            if(text.charAt(at)=='0'){at++;if(at<text.length()&&digit(text.charAt(at)))throw invalid();return 0;}
            int n=0;
            while(at<text.length()&&digit(text.charAt(at))){n=n*10+text.charAt(at++)-'0';if(n>MAX_FRAMES-1)throw invalid();}
            return n;
        }
        private String string()throws Fault{
            spaces();if(at>=text.length()||text.charAt(at++)!='"')throw invalid();StringBuilder b=new StringBuilder();
            while(at<text.length()){
                char c=text.charAt(at++);
                if(c=='"'){
                    String value=b.toString();
                    for(int i=0;i<value.length();i++){
                        char x=value.charAt(i);
                        if(Character.isHighSurrogate(x)){if(++i>=value.length()||!Character.isLowSurrogate(value.charAt(i)))throw invalid();}
                        else if(Character.isLowSurrogate(x))throw invalid();
                    }
                    return value;
                }
                if(c<32)throw invalid();
                if(c=='\\'){
                    if(at>=text.length())throw invalid();
                    switch(text.charAt(at++)){
                        case '"':c='"';break;case '\\':c='\\';break;case '/':c='/';break;
                        case 'b':c='\b';break;case 'f':c='\f';break;case 'n':c='\n';break;case 'r':c='\r';break;case 't':c='\t';break;
                        case 'u':
                            if(at+4>text.length())throw invalid();int code=0;
                            for(int i=0;i<4;i++){char h=text.charAt(at++);int digit=h<128?Character.digit(h,16):-1;if(digit<0)throw invalid();code=code*16+digit;}
                            c=(char)code;break;
                        default:throw invalid();
                    }
                }
                b.append(c);
            }
            throw invalid();
        }
        private static boolean digit(char c){return c>='0'&&c<='9';}
    }
}
