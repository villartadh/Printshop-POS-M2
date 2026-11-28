package ph.printshop.pos;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.time.Instant;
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
}
