package com.phonei.app;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Foreground-only session. A review is bound to one exact selection and generation. */
final class DevProviderSession implements AutoCloseable {
    interface Result {void done(DevProviderClient.Page page,String answer,String error);}
    interface ExchangeFactory {DevProviderClient.Exchange create();}
    static final class Review {
        final DevProviderClient.Target target;final String model;final long generation;
        Review(DevProviderClient.Target target,String model,long generation){this.target=target;this.model=model;this.generation=generation;}
    }
    private final Runner runner;
    private DevProviderClient.Target target;
    private String model;
    private char[] key;
    private long generation;
    DevProviderSession(Consumer<Runnable> poster){this(poster,DevProviderClient.Network::new);}
    DevProviderSession(Consumer<Runnable> poster,ExchangeFactory factory){runner=new Runner(poster,factory);}
    synchronized boolean enable(DevProviderClient.Target target,String model,char[] credential){
        String id=target==null?null:DevProviderClient.modelId(target.provider,model);
        if(id==null||!DevProviderClient.validKey(credential)||DevProviderClient.containsKey(id,credential))return false;
        disable();this.target=target;this.model=id;this.key=credential.clone();return true;
    }
    synchronized boolean enabled(){return target!=null&&key!=null;}
    synchronized Review review(){return enabled()?new Review(target,model,generation):null;}
    synchronized boolean containsSecret(String value){return key!=null&&DevProviderClient.containsKey(value,key);}
    synchronized String redactDraft(String value){return DevProviderClient.redactDraft(value,key);}
    synchronized boolean stillCurrent(Review r){
        return enabled()&&r!=null&&r.generation==generation&&target.equals(r.target)&&model.equals(r.model);
    }
    synchronized boolean send(Review reviewed,String prompt,String role,Result callback){
        if(!stillCurrent(reviewed)||containsSecret(prompt))return false;
        try{
            DevProviderClient.Spec spec=DevProviderClient.generate(target,model,prompt,role);
            if(!"respond".equals(role)&&!"analyze".equals(role))return false;
            runner.start(spec,null,key,callback);return true;
        }catch(IOException e){return false;}
    }
    synchronized void cancel(){runner.cancel();}
    synchronized void disable(){
        generation++;runner.cancel();if(key!=null)Arrays.fill(key,'\0');
        key=null;target=null;model=null;
    }
    @Override public synchronized void close(){disable();runner.close();}

    /** One explicit request at a time. A cancelled/changed operation cannot deliver callbacks. */
    static final class Runner implements AutoCloseable {
        private final Consumer<Runnable> poster;private final ExchangeFactory factory;
        private final ExecutorService executor=Executors.newSingleThreadExecutor();
        private Job pending;private boolean closed;
        Runner(Consumer<Runnable> poster,ExchangeFactory factory){this.poster=poster;this.factory=factory;}
        synchronized void start(DevProviderClient.Spec spec,String cursor,char[] key,Result callback){
            cancel();if(closed)return;
            Job job=new Job(spec,cursor,key,factory.create());pending=job;
            job.future=executor.submit(()->run(job,callback));
        }
        private void run(Job job,Result callback){
            DevProviderClient.Page page=null;String answer=null,error=null;
            char[] secret=job.claim();
            try{
                if(secret==null||job.stopped.get())return;
                DevProviderClient.Reply reply=job.exchange.exchange(job.spec,secret,job.stopped);
                if(job.stopped.get())return;
                if(reply.status!=200)error=DevProviderClient.error(reply.status);
                else if(job.spec.list)page=DevProviderClient.parsePage(job.spec.target,job.cursor,reply.json,secret);
                else answer=DevProviderClient.parseAnswer(job.spec.target,reply.json,secret);
            }catch(DevProviderClient.OutcomeException e){error=e.getMessage();}
            catch(IOException|RuntimeException e){error="Provider request unavailable or invalid response. If sent, outcome may be uncertain; no automatic retry.";}
            finally{if(secret!=null)Arrays.fill(secret,'\0');}
            final DevProviderClient.Page resultPage=page;final String resultAnswer=answer,resultError=error;
            poster.accept(()->{
                synchronized(this){if(pending!=job||job.stopped.get())return;pending=null;}
                callback.done(resultPage,resultAnswer,resultError);
            });
        }
        synchronized void cancel(){
            Job old=pending;pending=null;if(old!=null)old.cancel();
        }
        @Override public synchronized void close(){closed=true;cancel();executor.shutdownNow();}
        private static final class Job {
            final DevProviderClient.Spec spec;final String cursor;final DevProviderClient.Exchange exchange;
            final AtomicBoolean stopped=new AtomicBoolean();private char[] key;volatile Future<?> future;
            Job(DevProviderClient.Spec spec,String cursor,char[] key,DevProviderClient.Exchange exchange){
                this.spec=spec;this.cursor=cursor;this.key=key.clone();this.exchange=exchange;
            }
            synchronized char[] claim(){char[] result=key;key=null;return result;}
            void cancel(){
                stopped.set(true);char[] secret=claim();if(secret!=null)Arrays.fill(secret,'\0');
                if(exchange instanceof DevProviderClient.Network)((DevProviderClient.Network)exchange).cancel();
                if(future!=null)future.cancel(true);
            }
        }
    }
}
