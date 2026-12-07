package ph.printshop.pos;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

final class SyncInventoryExchangeTest {
    static final Instant NOW=Instant.parse("2026-11-29T00:00:00Z");
    static final String RAW="{\"ownerId\":\"owner\",\"serverTime\":\"2026-11-29T00:00:00Z\",\"items\":[]}";
    static final byte[] BYTES=RAW.getBytes(StandardCharsets.UTF_8);
    static int checks;
    interface Attempt {void run()throws IOException;}
    static void check(boolean ok){checks++;if(!ok)throw new AssertionError("Inventory exchange "+checks);}
    static void reject(Attempt a)throws IOException{checks++;try{a.run();}catch(IllegalArgumentException e){return;}throw new AssertionError("Invalid inventory exchange accepted");}
    public static void main(String[] args)throws IOException{
        var active=new SyncSessionExchange.ActiveSession();
        var session=new SyncSessionExchange.Session(SyncOriginPolicy.parse("https://pos.example"),"owner","synthetic.token",NOW.plusSeconds(60));
        var time=new AtomicReference<>(NOW);var calls=new AtomicInteger();
        SyncSessionExchange.InventoryTransport transport=(origin,bearer)->{
            calls.incrementAndGet();check(origin.identity().equals("https://pos.example"));check(bearer.equals("synthetic.token"));return BYTES;};
        reject(()->SyncSessionExchange.inventory(active,time::get,transport));
        active.replace(session);
        var read=SyncSessionExchange.inventory(active,time::get,transport);
        check(read.current(NOW).items.isEmpty());
        check(read.current(NOW).owner.equals("owner"));
        reject(()->read.current(session.expires));
        active.replace(session);reject(()->read.current(NOW));
        time.set(session.expires);reject(()->SyncSessionExchange.inventory(active,time::get,transport));check(calls.get()==1);
        time.set(NOW);
        reject(()->SyncSessionExchange.inventory(active,time::get,(o,b)->{active.replace(null);return BYTES;}));
        active.replace(session);
        reject(()->SyncSessionExchange.inventory(active,time::get,(o,b)->{active.replace(null);active.replace(session);return BYTES;}));
        reject(()->SyncSessionExchange.inventory(active,time::get,(o,b)->{time.set(session.expires);return BYTES;}));
        time.set(NOW);
        reject(()->SyncSessionExchange.inventory(active,time::get,(o,b)->RAW.replace("\"owner\"","\"other\"").getBytes(StandardCharsets.UTF_8)));
        reject(()->SyncSessionExchange.inventory(active,time::get,(o,b)->new byte[]{1}));
        try{SyncSessionExchange.inventory(active,time::get,(o,b)->{throw new IOException(b);});throw new AssertionError("Accepted failure");}
        catch(IOException e){check(!e.toString().contains("synthetic.token")&&e.getCause()==null);}
        active.replace(session);
        byte[] customerBytes=RAW.replace("items","customers").replace("[]","[{\"id\":\"c-1\",\"name\":\"Synthetic customer\"}]").getBytes(StandardCharsets.UTF_8);
        var directory=SyncSessionExchange.customers(active,time::get,(o,b)->customerBytes);
        check(directory.current(NOW).rows.get(0).id.equals("c-1"));
        active.replace(session);reject(()->directory.current(NOW));
        reject(()->SyncSessionExchange.customers(active,time::get,(o,b)->{active.replace(null);return customerBytes;}));
        active.replace(session);
        reject(()->SyncSessionExchange.customers(active,time::get,(o,b)->new String(customerBytes,StandardCharsets.UTF_8).replace("\"owner\"","\"other\"").getBytes(StandardCharsets.UTF_8)));
        reject(()->SyncSessionExchange.customers(active,time::get,(o,b)->new String(customerBytes,StandardCharsets.UTF_8).replace("\"name\":","\"phone\":").getBytes(StandardCharsets.UTF_8)));
        System.out.println("SyncInventoryExchange: "+checks+" checks PASS");
    }
}
