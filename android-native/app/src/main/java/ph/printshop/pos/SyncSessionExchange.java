package ph.printshop.pos;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.function.Supplier;

/** Internal, non-persisting exchange. Trusted authentication must supply a
 * server-issued user ID, bearer, expiry and unique session snapshot.
 * Never derives authority from local training data or a response payload. */
final class SyncSessionExchange {
    private SyncSessionExchange(){}
    static final class Session {
        final SyncOriginPolicy origin;
        final String owner,role;
        final Instant expires;
        private final String bearer;
        Session(SyncOriginPolicy origin,String owner,String bearer,Instant expires){
            this(origin,owner,bearer,expires,"operator");
        }
        Session(SyncOriginPolicy origin,String owner,String bearer,Instant expires,String role){
            if(!java.util.Set.of("admin","manager","cashier","operator").contains(role)||origin==null||owner==null||!owner.matches("[!-~]{1,200}")||
                bearer==null||bearer.length()>2048||!bearer.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")||
                expires==null)throw invalid();
            this.origin=origin;this.owner=owner;this.bearer=bearer;this.expires=expires;this.role=role;
        }
        boolean canCreateCustomer(){return !"operator".equals(role);}
    }
    /** Single in-memory session holder shared by pairing and outbox commit fencing. */
    static class ActiveSession {
        private Session current;
        private long generation;
        synchronized void replace(Session next){
            generation=Math.addExact(generation,1);
            current=next;
        }
        synchronized long epoch(){return generation;}
        synchronized Session match(Session expected,long epoch){
            return generation==epoch&&current==expected?current:null;
        }
        synchronized Session get(){return current;}
        synchronized boolean installIfCurrent(long epoch,Session next){
            if(generation!=epoch||current!=null||next==null)return false;
            replace(next);
            return true;
        }
    }
    interface InventoryTransport {
        byte[] get(SyncOriginPolicy origin,String bearer)throws IOException;
    }
    /** A read result remains provisional until its exact session generation is checked at use. */
    static final class InventoryRead {
        private final ActiveSession active;
        private final Session session;
        private final long epoch;
        private final SyncInventorySnapshot snapshot;
        private final Instant requestedAt;
        private InventoryRead(ActiveSession active,Session session,long epoch,SyncInventorySnapshot snapshot,Instant requestedAt){
            this.active=active;this.session=session;this.epoch=epoch;this.snapshot=snapshot;this.requestedAt=requestedAt;
        }
        /** Bind an explicit review to this exact session and selected server item. */
        InventoryAdjustment review(int index,String delta,String note,Instant now){
            synchronized(active){
                var current=current(now);
                if(index<0||index>=current.items.size())throw invalid();
                var item=current.items.get(index);
                if(delta==null||delta.length()>16||!delta.matches("-?(?:0|[1-9][0-9]{0,9})(?:\\.[0-9]{1,2})?"))throw invalid();
                final long amount;
                try{amount=new java.math.BigDecimal(delta).movePointRight(2).longValueExact();}
                catch(ArithmeticException ex){throw invalid();}
                if(amount==0||amount< -item.availableHundredths()||amount>100000000000L||
                    item.onHandHundredths+amount>100000000000L)throw invalid();
                if(note==null||note.trim().isEmpty())throw invalid();
                var id=new SyncBatchPolicy.Mutation(current.server,current.owner,java.util.UUID.randomUUID().toString(),
                    SyncBatchPolicy.Kind.ADJUST_INVENTORY);
                return new InventoryAdjustment(this,new SyncRequestEncoder.Adjustment(id,item.id,amount,note,now.toString()));
            }
        }
        SyncInventorySnapshot current(Instant now){
            synchronized(active){
                requireInventory(active.match(session,epoch),now);
                return snapshot;
            }
        }
    }
    static final class InventoryAdjustment {
        private final InventoryRead read;
        final SyncRequestEncoder.Adjustment row;
        private InventoryAdjustment(InventoryRead read,SyncRequestEncoder.Adjustment row){this.read=read;this.row=row;}
        Instant requestedAt(){return read.requestedAt;}
        Session requireCurrent(ActiveSession expected,Instant now){
            if(expected!=read.active)throw invalid();
            synchronized(expected){
                read.current(now);
                return read.session;
            }
        }
    }
    static InventoryRead inventory(ActiveSession active,Supplier<Instant> clock,InventoryTransport transport)throws IOException{
        if(active==null||clock==null||transport==null)throw invalid();
        Session session;long epoch;Instant requestedAt;
        synchronized(active){
            session=active.get();epoch=active.epoch();
            requestedAt=clock.get();requireInventory(session,requestedAt);
        }
        byte[] bytes;
        try{bytes=transport.get(session.origin,session.bearer);}
        catch(IOException|RuntimeException e){throw new IOException("Synchronization inventory exchange failed");}
        synchronized(active){
            requireInventory(active.match(session,epoch),clock.get());
            SyncInventorySnapshot snapshot=SyncInventorySnapshot.decode(bytes,session,clock.get());
            requireInventory(active.match(session,epoch),clock.get());
            return new InventoryRead(active,session,epoch,snapshot,requestedAt);
        }
    }
    static final class CustomerRead {
        private final ActiveSession active;private final Session session;private final long epoch;
        private final SyncInventorySnapshot.Customers snapshot;
        private CustomerRead(ActiveSession active,Session session,long epoch,SyncInventorySnapshot.Customers snapshot){
            this.active=active;this.session=session;this.epoch=epoch;this.snapshot=snapshot;
        }
        SyncInventorySnapshot.Customers current(Instant now){
            synchronized(active){requireInventory(active.match(session,epoch),now);return snapshot;}
        }
    }
    static CustomerRead customers(ActiveSession active,Supplier<Instant> clock,InventoryTransport transport)throws IOException{
        if(active==null||clock==null||transport==null)throw invalid();
        Session session;long epoch;
        synchronized(active){session=active.get();epoch=active.epoch();requireInventory(session,clock.get());}
        byte[] bytes;
        try{bytes=transport.get(session.origin,session.bearer);}
        catch(IOException|RuntimeException e){throw new IOException("Synchronization customer exchange failed");}
        synchronized(active){
            requireInventory(active.match(session,epoch),clock.get());
            var snapshot=SyncInventorySnapshot.Customers.decode(bytes,session,clock.get());
            requireInventory(active.match(session,epoch),clock.get());
            return new CustomerRead(active,session,epoch,snapshot);
        }
    }
    static String createCustomer(ActiveSession active,Session expected,long epoch,Supplier<Instant> clock,SyncCustomerRequest request,Transport transport)throws IOException{
        synchronized(active){requireInventory(active.match(expected,epoch),clock.get());if(!expected.canCreateCustomer())throw invalid();}
        byte[] bytes;
        try{bytes=transport.post(expected.origin,expected.bearer,request.bytes());}
        catch(IOException|RuntimeException e){throw new IOException("Customer creation unconfirmed");}
        synchronized(active){
            requireInventory(active.match(expected,epoch),clock.get());
            return request.acknowledge(bytes);
        }
    }
    static byte[] cashierExchange(ActiveSession active,Session session,long generation,byte[] request,Transport transport)throws IOException{
        synchronized(active){requireInventory(active.match(session,generation),Instant.now());if(!session.canCreateCustomer())throw invalid();}
        byte[] reply=transport.post(session.origin,session.bearer,request);
        synchronized(active){requireInventory(active.match(session,generation),Instant.now());}
        return reply;
    }
    private static void requireInventory(Session session,Instant now){
        if(session==null||now==null||!now.isBefore(session.expires))throw invalid();
    }
    interface Transport {
        byte[] post(SyncOriginPolicy origin,String bearer,byte[] body) throws IOException;
    }
    /** Only a provisional acknowledgment. The future durable outbox must
     * atomically recheck session and exact row versions before persisting it. */
    static Map<String,SyncBatchPolicy.Resolution> exchange(
            SyncRequestEncoder.Prepared request,Supplier<Session> sessionSource,
            Supplier<Instant> clock,Transport transport) throws IOException {
        if(request==null||sessionSource==null||clock==null||transport==null)throw invalid();
        Session session=sessionSource.get();
        requireCurrent(request,session,session,clock.get());
        byte[] response;
        try{
            response=transport.post(session.origin,session.bearer,request.bytes());
        }catch(IOException|RuntimeException e){
            // Never expose bearer, URL, arbitrary response or adapter exception.
            throw new IOException("Synchronization exchange failed");
        }
        requireCurrent(request,session,sessionSource.get(),clock.get());
        Map<String,SyncBatchPolicy.Resolution> result=SyncAckDecoder.decode(
            response,request.batch,session.origin.identity(),session.owner);
        requireCurrent(request,session,sessionSource.get(),clock.get());
        return result;
    }
    private static void requireCurrent(SyncRequestEncoder.Prepared request,Session captured,
            Session current,Instant now){
        // Snapshot object identity is intentionally strict: replacement,
        // logout or reauthentication invalidates even an otherwise equal session.
        if(captured==null||current!=captured||now==null||!now.isBefore(captured.expires)||
            !captured.origin.identity().equals(request.batch.server)||
            !captured.owner.equals(request.batch.owner))throw invalid();
    }
    private static IllegalArgumentException invalid(){
        return new IllegalArgumentException("Synchronization session unavailable or changed");
    }
}
