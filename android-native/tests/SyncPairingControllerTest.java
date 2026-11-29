package ph.printshop.pos;

import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

final class SyncPairingControllerTest {
    private static final Instant NOW=Instant.parse("2026-11-29T00:00:00Z");
    private static int checks;
    private static void check(boolean ok){checks++;if(!ok)throw new AssertionError("Pairing check "+checks);}
    interface Action{void run()throws IOException;}
    private static void reject(Action action){
        try{action.run();throw new AssertionError("Unsafe pairing accepted");}
        catch(IOException|IllegalArgumentException expected){checks++;}
    }
    private static SyncSessionExchange.Session result(SyncOriginPolicy origin,Instant expiry){
        return new SyncSessionExchange.Session(origin,"synthetic-owner","synthetic.token",expiry);
    }
    private static void connect(SyncPairingController p)throws IOException{
        p.connect("https://pos.example","synthetic","synthetic-password","device-a","Training tablet");
    }
    public static void main(String[] args)throws Exception{
        var active=new SyncSessionExchange.ActiveSession();
        var now=new AtomicReference<>(NOW);
        var calls=new AtomicInteger();
        var p=new SyncPairingController(active,now::get,(o,u,w,d,n,c)->{
            calls.incrementAndGet();check(o.identity().equals("https://pos.example"));check(d.equals("device-a"));
            check(!Thread.holdsLock(active));return result(o,NOW.plusSeconds(60));
        });
        check(!p.connected());
        connect(p);check(p.connected());check(active.get()!=null);
        long epoch=active.epoch();var first=active.get();
        p.disconnect();check(!p.connected());check(active.match(first,epoch)==null);
        connect(p);check(p.connected());check(active.get()!=first);
        now.set(NOW.plusSeconds(60));check(!p.connected());check(active.get()==null);now.set(NOW);
        reject(()->p.connect("http://pos.example","u","w","d","n"));check(calls.get()==2);
        connect(p);
        var fail=new SyncPairingController(active,now::get,(o,u,w,d,n,c)->{throw new IOException(w);});
        try{connect(fail);throw new AssertionError("Expected failure");}
        catch(IOException e){check(e.getCause()==null&&!e.getMessage().contains("synthetic-password"));}
        check(!p.connected());
        var canceled=new SyncPairingController(active,now::get,(o,u,w,d,n,c)->{
            active.replace(null);return result(o,NOW.plusSeconds(60));
        });
        reject(()->connect(canceled));check(active.get()==null);
        var replaced=new SyncPairingController(active,now::get,(o,u,w,d,n,c)->{
            connect(p);return result(o,NOW.plusSeconds(60));
        });
        reject(()->connect(replaced));check(p.connected());
        var expired=new SyncPairingController(active,now::get,(o,u,w,d,n,c)->result(o,NOW));
        reject(()->connect(expired));check(active.get()==null);
        var wrong=new SyncPairingController(active,now::get,(o,u,w,d,n,c)->result(SyncOriginPolicy.parse("https://wrong.example"),NOW.plusSeconds(60)));
        reject(()->connect(wrong));check(active.get()==null);
        int before=calls.get();
        var queued=p.begin("https://pos.example","synthetic","device-a","Training tablet");
        p.disconnect();
        reject(()->p.finish(queued,"synthetic-password"));check(calls.get()==before);
        var one=p.begin("https://pos.example","synthetic","device-a","Training tablet");
        reject(()->fail.finish(one,"synthetic-password"));check(calls.get()==before);
        p.finish(one,"synthetic-password");check(p.connected());
        reject(()->p.finish(one,"synthetic-password"));check(calls.get()==before+1);
        System.out.println("SyncPairingController: "+checks+" checks PASS");
    }
}
