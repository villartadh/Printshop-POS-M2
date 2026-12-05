package ph.printshop.pos;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Host JVM integration against the real disposable desktop HTTPS endpoint.
 * Uses production native protocol classes and a per-test truststore, never
 * an Android emulator, real shop database or trust override in app code. */
public final class SyncDesktopHttpsAcceptance {
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static SyncInventorySnapshot inventory(SyncSessionExchange.ActiveSession active)throws IOException{
        return SyncSessionExchange.inventory(active,Instant::now,SyncHttpsTransport::inventory).current(Instant.now());
    }
    private static long quantity(SyncSessionExchange.ActiveSession active,String item)throws IOException{
        return inventory(active).items.stream().filter(x->x.id.equals(item)).findFirst().orElseThrow().onHandHundredths;
    }
    private static SyncRequestEncoder.Prepared prepared(SyncSessionExchange.Session session,SyncRequestEncoder.Adjustment row){
        return SyncRequestEncoder.prepare(session.origin.identity(),session.owner,List.of(row));
    }
    private static SyncBatchPolicy.Resolution send(SyncRequestEncoder.Prepared request,SyncSessionExchange.ActiveSession active)throws IOException{
        return SyncSessionExchange.exchange(request,active::get,Instant::now,SyncHttpsTransport::post).values().iterator().next();
    }
    public static void main(String[] args)throws Exception{
        require(args.length==4,"synthetic endpoint, item and customers required");
        var origin=SyncOriginPolicy.parse(args[0]);
        require(origin.identity().matches("https://127\\.0\\.0\\.1:[0-9]+"),"loopback synthetic endpoint required");
        var session=SyncLoginExchange.login(origin,System.getenv("POS_SYNTHETIC_USER"),System.getenv("POS_SYNTHETIC_PASSWORD"),
            UUID.randomUUID().toString(),"Synthetic native HTTPS",Instant::now);
        var active=new SyncSessionExchange.ActiveSession();active.replace(session);
        var customerRead=SyncSessionExchange.customers(active,Instant::now,SyncHttpsTransport::customers);
        var customers=customerRead.current(Instant.now()).rows;
        require(customers.size()==2,"unexpected directory size");
        require(customers.stream().anyMatch(c->c.id.equals(args[2])&&c.name.equals("Synthetic HTTPS Customer A")),"customer A missing");
        require(customers.stream().anyMatch(c->c.id.equals(args[3])&&c.name.equals("Synthetic HTTPS Customer B")),"customer B missing");
        require(quantity(active,args[1])==2000,"initial synthetic stock");
        var read=SyncSessionExchange.inventory(active,Instant::now,SyncHttpsTransport::inventory);
        var snap=read.current(Instant.now());int index=-1;
        for(int i=0;i<snap.items.size();i++)if(snap.items.get(i).id.equals(args[1]))index=i;
        var draft=read.review(index,"1.25","Synthetic native stock adjustment",Instant.now());
        var row=draft.row;var request=prepared(session,row);
        try{
            SyncSessionExchange.exchange(request,active::get,Instant::now,(o,b,p)->{
                byte[] response=SyncHttpsTransport.post(o,b,p);
                require(response.length>0,"server returned no acknowledgment");
                throw new IOException("Synthetic acknowledgment loss after response");
            });
            throw new AssertionError("lost acknowledgment treated as success");
        }catch(IOException expected){}
        require(quantity(active,args[1])==2125,"desktop did not commit exactly once");
        require(send(request,active)==SyncBatchPolicy.Resolution.ACKNOWLEDGED,"original retry not acknowledged");
        require(quantity(active,args[1])==2125,"duplicate retry changed stock");
        var changed=new SyncRequestEncoder.Adjustment(row.identity,row.itemId,200,row.note,row.occurredAt);
        require(send(prepared(session,changed),active)==SyncBatchPolicy.Resolution.RETAIN_CONFLICT,"altered reference did not conflict");
        var invalid=new SyncRequestEncoder.Adjustment(new SyncBatchPolicy.Mutation(origin.identity(),session.owner,UUID.randomUUID().toString(),
            SyncBatchPolicy.Kind.ADJUST_INVENTORY),row.itemId,-999999,"Synthetic excessive withdrawal",Instant.now().toString());
        require(send(prepared(session,invalid),active)==SyncBatchPolicy.Resolution.RETAIN_CONFLICT,"insufficient stock did not conflict");
        require(quantity(active,args[1])==2125,"conflict changed desktop stock");
        active.replace(null);
        try{customerRead.current(Instant.now());throw new AssertionError("stale customer directory accessible");}
        catch(IllegalArgumentException expected){}
        try{
            SyncSessionExchange.exchange(request,active::get,Instant::now,(o,b,p)->{throw new AssertionError("logged-out session transmitted");});
            throw new AssertionError("logged-out request accepted");
        }catch(IllegalArgumentException expected){}
        System.out.println("Native desktop HTTPS protocol checks passed");
    }
}
