package ph.printshop.pos;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

public final class SyncSessionExchangeTest {
    static int checks;
    static final Instant NOW=Instant.parse("2026-11-28T05:00:00Z");
    static final String ORIGIN="https://pos.example",OWNER="server-user",TOKEN="synthetic.token";
    static final byte[] ACK=("{\"results\":[{\"clientMutationId\":\"m1\",\"status\":\"duplicate\"}],"+
        "\"syncedAt\":\"2026-11-28T05:00:00Z\"}").getBytes(StandardCharsets.UTF_8);
    static SyncSessionExchange.Session session(String origin,String owner,Instant expiry){
        return new SyncSessionExchange.Session(SyncOriginPolicy.parse(origin),owner,TOKEN,expiry);
    }
    static final SyncRequestEncoder.Prepared REQUEST=SyncRequestEncoder.prepare(ORIGIN,OWNER,List.of(
        new SyncRequestEncoder.Adjustment(new SyncBatchPolicy.Mutation(ORIGIN,OWNER,"m1",
        SyncBatchPolicy.Kind.ADJUST_INVENTORY),"sku",100,"",NOW.toString())));
    interface Checked {void run() throws IOException;}
    static void check(boolean ok){checks++;if(!ok)throw new AssertionError("exchange "+checks);}
    static void reject(Checked r)throws IOException{checks++;try{r.run();}catch(IllegalArgumentException e){return;}throw new AssertionError("accepted invalid exchange");}
    public static void main(String[] args)throws IOException{
        var original=session(ORIGIN,OWNER,NOW.plusSeconds(60));
        var active=new AtomicReference<>(original);
        var time=new AtomicReference<>(NOW);
        var calls=new AtomicInteger();
        SyncSessionExchange.Transport transport=(origin,bearer,body)->{
            calls.incrementAndGet();check(origin.identity().equals(ORIGIN));
            check(bearer.equals(TOKEN));check(java.util.Arrays.equals(body,REQUEST.bytes()));return ACK;};
        var result=SyncSessionExchange.exchange(REQUEST,active::get,time::get,transport);
        check(result.get("m1")==SyncBatchPolicy.Resolution.ACKNOWLEDGED);
        active.set(session("https://other.example",OWNER,NOW.plusSeconds(1)));
        reject(()->SyncSessionExchange.exchange(REQUEST,active::get,time::get,transport));
        active.set(session(ORIGIN,"other",NOW.plusSeconds(1)));
        reject(()->SyncSessionExchange.exchange(REQUEST,active::get,time::get,transport));
        active.set(null);
        reject(()->SyncSessionExchange.exchange(REQUEST,active::get,time::get,transport));
        active.set(original);time.set(original.expires);
        reject(()->SyncSessionExchange.exchange(REQUEST,active::get,time::get,transport));
        check(calls.get()==1);
        time.set(NOW);
        reject(()->SyncSessionExchange.exchange(REQUEST,active::get,time::get,(o,b,p)->{active.set(null);return ACK;}));
        active.set(original);
        reject(()->SyncSessionExchange.exchange(REQUEST,active::get,time::get,(o,b,p)->{active.set(session(ORIGIN,OWNER,original.expires));return ACK;}));
        active.set(original);
        reject(()->SyncSessionExchange.exchange(REQUEST,active::get,time::get,(o,b,p)->{time.set(original.expires);return ACK;}));
        time.set(NOW);
        reject(()->SyncSessionExchange.exchange(REQUEST,active::get,time::get,(o,b,p)->new byte[]{1}));
        try{
            SyncSessionExchange.exchange(REQUEST,active::get,time::get,(o,b,p)->{throw new IOException(TOKEN);});
            throw new AssertionError("transport failure accepted");
        }catch(IOException e){check(!e.toString().contains(TOKEN)&&e.getCause()==null);}
        reject(()->new SyncSessionExchange.Session(SyncOriginPolicy.parse(ORIGIN),OWNER,"bad token",original.expires));
        System.out.println("SyncSessionExchange: "+checks+" checks PASS");
    }
}
