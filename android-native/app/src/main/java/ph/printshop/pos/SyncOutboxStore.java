package ph.printshop.pos;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.time.Instant;
import java.io.IOException;
import java.util.Map;
import java.util.function.Supplier;
import android.database.sqlite.SQLiteStatement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Internal pending inventory adapter. No migration, network call, or mutation
 * of the local training catalog occurs here. Caller owns database lifecycle. */
final class SyncOutboxStore {
    private final SQLiteDatabase db;
    SyncOutboxStore(SQLiteDatabase db){
        if(db==null)throw new IllegalArgumentException("Outbox database required");
        this.db=db;
    }
    /** All replacement/logout operations must use this single holder.
     * No network operation holds this lock. */
    static final class ActiveSession {
        private SyncSessionExchange.Session current;
        private long generation;
        synchronized void replace(SyncSessionExchange.Session next){
            generation=Math.addExact(generation,1);
            current=next;
        }
        synchronized SyncSessionExchange.Session match(SyncSessionExchange.Session expected,long epoch){
            return generation==epoch&&current==expected?current:null;
        }
        synchronized SyncSessionExchange.Session get(){return current;}
    }
    static final class Entry {
        final long sequence,version;
        final SyncRequestEncoder.Adjustment adjustment;
        Entry(long sequence,long version,SyncRequestEncoder.Adjustment adjustment){
            if(sequence<=0||version!=1)throw new IllegalStateException("Invalid pending row");
            this.sequence=sequence;this.version=version;this.adjustment=adjustment;
        }
    }
    private static void requireScope(SyncSessionExchange.Session session,Instant now){
        if(session==null||now==null||!now.isBefore(session.expires))
            throw new IllegalArgumentException("Synchronization session unavailable");
    }
    long enqueue(SyncSessionExchange.Session session,Instant now,SyncRequestEncoder.Adjustment row){
        requireScope(session,now);
        if(row==null||!session.origin.identity().equals(row.identity.server)||!session.owner.equals(row.identity.owner))
            throw new IllegalArgumentException("Synchronization scope mismatch");
        ContentValues values=new ContentValues();
        values.put("server",row.identity.server);values.put("owner",row.identity.owner);
        values.put("mutation_id",row.identity.id);values.put("item_id",row.itemId);
        values.put("hundredths",row.hundredths);values.put("note",row.note);values.put("occurred_at",row.occurredAt);
        return db.insertOrThrow("native_sync_outbox",null,values);
    }
    List<Entry> pending(SyncSessionExchange.Session session,Instant now){
        requireScope(session,now);
        List<Entry> result=new ArrayList<>();
        String origin=session.origin.identity();
        try(Cursor c=db.rawQuery(SyncOutboxSchema.PENDING,new String[]{origin,session.owner})){
            while(c.moveToNext()){
                var id=new SyncBatchPolicy.Mutation(origin,session.owner,c.getString(1),SyncBatchPolicy.Kind.ADJUST_INVENTORY);
                var row=new SyncRequestEncoder.Adjustment(id,c.getString(2),c.getLong(3),c.getString(4),c.getString(5));
                result.add(new Entry(c.getLong(0),c.getLong(6),row));
            }
        }
        return Collections.unmodifiableList(result);
    }

    /** Exchange pending inventory only, then atomically commit exact-row results.
     * No response is applied after session replacement, expiry or stale rows.
     * Caller must also hold the application database lifecycle lease. */
    int synchronize(ActiveSession active,Supplier<Instant> clock,SyncSessionExchange.Transport transport)throws IOException{
        if(active==null||clock==null||transport==null||db.inTransaction())
            throw new IllegalArgumentException("Invalid synchronization context");
        final SyncSessionExchange.Session session;
        final List<Entry> rows;
        final long epoch;
        synchronized(active){
            session=active.get();
            epoch=active.generation;
            rows=pending(session,clock.get());
        }
        if(rows.isEmpty())return 0;
        List<SyncRequestEncoder.Adjustment> payload=new ArrayList<>();
        for(Entry row:rows)payload.add(row.adjustment);
        var request=SyncRequestEncoder.prepare(session.origin.identity(),session.owner,payload);
        // Never let the exchange select a newer session, even with identical scope.
        var result=SyncSessionExchange.exchange(request,()->active.match(session,epoch),clock,transport);
        synchronized(active){
            requireCurrent(active,session,epoch,clock.get());
            db.beginTransaction();
            int completed=0;
            try{
                for(Entry row:rows){
                    String[] args=exactArgs(row);
                    try(Cursor c=db.rawQuery(SyncOutboxSchema.EXACT,args)){
                        if(!c.moveToFirst()||c.moveToNext())throw stale();
                    }
                    var resolution=result.get(row.adjustment.identity.id);
                    if(resolution==null)throw stale();
                    if(resolution!=SyncBatchPolicy.Resolution.RETAIN_PENDING){
                        String state=resolution==SyncBatchPolicy.Resolution.ACKNOWLEDGED?"acknowledged":"conflict";
                        try(SQLiteStatement stmt=db.compileStatement(SyncOutboxSchema.TRANSITION)){
                            stmt.bindString(1,state);
                            for(int i=0;i<args.length;i++)stmt.bindString(i+2,args[i]);
                            if(stmt.executeUpdateDelete()!=1)throw stale();
                        }
                        completed++;
                    }
                }
                requireCurrent(active,session,epoch,clock.get());
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
            return completed;
        }
    }
    private static void requireCurrent(ActiveSession active,SyncSessionExchange.Session session,long epoch,Instant now){
        requireScope(session,now);
        if(active.match(session,epoch)!=session)throw stale();
    }
    private static String[] exactArgs(Entry entry){
        var r=entry.adjustment;
        return new String[]{Long.toString(entry.sequence),r.identity.server,r.identity.owner,r.identity.id,
            Long.toString(entry.version),r.itemId,Long.toString(r.hundredths),r.note,r.occurredAt};
    }
    private static IllegalStateException stale(){return new IllegalStateException("Synchronization snapshot changed");}
}
