package com.phonei.app;
import java.util.UUID;
public final class GatewayBearerIntegrationTest {
    static int count;
    static void check(boolean b,String label){count++;if(!b)throw new AssertionError(label);}
    static final String TOKEN="SYNTHETIC_ONLY-A.B_0123";
    public static void main(String[] args)throws Exception{
        GatewaySession session=new GatewaySession();
        check(!session.containsActiveBearer("any"),"blank");
        session.set("https://fixture.example",TOKEN);
        check(session.containsActiveBearer("pasted "+TOKEN),"active bearer found before chat");
        check(!session.containsActiveBearer("similar "+TOKEN.toLowerCase(java.util.Locale.ROOT)),"case-sensitive");
        session.set("https://next.example","SYNTHETIC_ONLY_NEW");
        check(!session.containsActiveBearer(TOKEN)&&session.containsActiveBearer("SYNTHETIC_ONLY_NEW"),"old credential revocation");
        ConversationReplyUiTest.Owner owner=new ConversationReplyUiTest.Owner();
        ConversationReplyUi replies=new ConversationReplyUi(owner);
        UUID conv=UUID.randomUUID();
        ConversationReplyUiTest.Source source=new ConversationReplyUiTest.Source();
        ConversationReplyUiTest.FakeSink sink=new ConversationReplyUiTest.FakeSink();
        replies.begin(conv,UUID.randomUUID(),source,sink,new GatewayBearerGuard(TOKEN));
        source.delta(0,"safe sentence. SYNTHETIC");owner.flush();
        check("safe sentence. ".equals(sink.provisional)&&sink.commits==0,"withhold first possible prefix");
        source.delta(1,"_ONLY-A.B_");owner.flush();
        check("safe sentence. ".equals(sink.provisional)&&sink.provisionalCalls==1,"no token fragments emitted as independent captions");
        source.delta(2,"0123");owner.flush();
        check(sink.provisional.isEmpty()&&sink.error==ConversationChunkQueue.Failure.INVALID&&sink.commits==0,"exact split matches, aborts and clears");
        check(source.cancels==1&&source.queue.stats().activeRequests==0,"transport cancelled and ticket retired");

        ConversationReplyUiTest.Source next=new ConversationReplyUiTest.Source();
        ConversationReplyUiTest.FakeSink nextSink=new ConversationReplyUiTest.FakeSink();
        replies.begin(conv,UUID.randomUUID(),next,nextSink,new GatewayBearerGuard(TOKEN));
        next.delta(0,"visible SYNTHETIC");owner.flush();
        check("visible ".equals(nextSink.provisional),"prefix stays provisional");
        next.done(1);owner.flush();
        check("visible SYNTHETIC".equals(nextSink.finalText)&&nextSink.commits==1,"incomplete prefix released only after terminal");

        ConversationReplyUiTest.Source cancelled=new ConversationReplyUiTest.Source();
        ConversationReplyUiTest.FakeSink cancelSink=new ConversationReplyUiTest.FakeSink();
        GatewayBearerGuard g=new GatewayBearerGuard(TOKEN);
        ConversationChunkQueue.Ticket ticket=replies.begin(conv,UUID.randomUUID(),cancelled,cancelSink,g).ticket;
        cancelled.delta(0,"cancelled SYNTHETIC");owner.flush();
        check(replies.cancel(ticket)&&cancelSink.commits==0&&cancelSink.provisional.isEmpty(),"cancel drops withheld text");
        try{g.finish();throw new AssertionError("cancelled guard must close");}
        catch(GatewayBearerGuard.Blocked expected){check(true,"guard closed");}
        replies.close();
        System.out.println("GatewayBearerIntegration: "+count+" assertions passed");
    }
}
