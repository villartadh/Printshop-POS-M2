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
    static final class ActiveSession extends SyncSessionExchange.ActiveSession {}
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
    /** Stage only the reviewed exact server item and preserve its immutable request identity.
     * Caller holds the CatalogStore lifecycle lease. Repeated confirmation of
     * the same draft returns the existing row; a conflicting identity fails closed. */
    long enqueueReviewed(ActiveSession active,SyncSessionExchange.InventoryAdjustment draft,Supplier<Instant> clock){
        if(active==null||draft==null||clock==null||db.inTransaction())throw new IllegalArgumentException("Invalid reviewed adjustment");
        synchronized(active){
            var session=draft.requireCurrent(active,clock.get());
            var row=draft.row;
            db.beginTransaction();
            try{
                long sequence;
                try(Cursor c=db.rawQuery("SELECT sequence,item_id,hundredths,note,occurred_at FROM native_sync_outbox WHERE server=? AND owner=? AND mutation_id=?",
                    new String[]{row.identity.server,row.identity.owner,row.identity.id})){
                    if(c.moveToFirst()){
                        sequence=c.getLong(0);
                        if(!row.itemId.equals(c.getString(1))||row.hundredths!=c.getLong(2)||!row.note.equals(c.getString(3))||
                            !row.occurredAt.equals(c.getString(4))||c.moveToNext())throw stale();
                    }else{
                        // A new intent cannot conceal an unresolved earlier adjustment.
                        try(Cursor unresolved=db.rawQuery("SELECT 1 FROM native_sync_outbox o LEFT JOIN native_sync_conflict_closures c ON c.sequence=o.sequence WHERE o.server=? AND o.owner=? AND (o.state='pending' OR (o.state='conflict' AND c.sequence IS NULL)) LIMIT 1",
                            new String[]{row.identity.server,row.identity.owner})){
                            if(unresolved.moveToFirst())throw new IllegalStateException("Earlier adjustment requires reconciliation");
                        }
                        // A new request must use inventory fetched after every closure in this account.
                        try(Cursor closures=db.rawQuery("SELECT c.recorded_at FROM native_sync_conflict_closures c JOIN native_sync_outbox o ON o.sequence=c.sequence WHERE o.server=? AND o.owner=?",new String[]{row.identity.server,row.identity.owner})){
                            while(closures.moveToNext())if(!draft.requestedAt().isAfter(Instant.parse(closures.getString(0))))throw new IllegalStateException("Reload desktop inventory after conflict closure");
                        }
                        sequence=enqueue(session,clock.get(),row);
                    }
                }
                draft.requireCurrent(active,clock.get());
                db.setTransactionSuccessful();
                return sequence;
            }finally{db.endTransaction();}
        }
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

    /** Read-only recovery view. Exact account/server scope and session generation
     * are checked again before displaying the immutable original requests. */
    static final class RecoveryRow {
        final SyncRequestEncoder.Adjustment adjustment;
        final String state,reviewNote,reviewedAt;
        final long sequence,version;
        RecoveryRow(SyncRequestEncoder.Adjustment adjustment,String state,long sequence,long version,String reviewNote,String reviewedAt){
            if(sequence<=0||!("pending".equals(state)&&version==1||"conflict".equals(state)&&version==2))
                throw stale();
            if((reviewNote==null)!=(reviewedAt==null)||reviewNote!=null&&!"conflict".equals(state))throw stale();
            this.adjustment=adjustment;this.state=state;this.sequence=sequence;this.version=version;this.reviewNote=reviewNote;this.reviewedAt=reviewedAt;
        }
    }
    static final class RecoveryRead {
        private final ActiveSession active;
        private final SyncSessionExchange.Session session;
        private final long epoch;
        private final List<RecoveryRow> rows;
        final boolean more;
        private RecoveryRead(ActiveSession active,SyncSessionExchange.Session session,long epoch,List<RecoveryRow> rows,boolean more){
            this.active=active;this.session=session;this.epoch=epoch;
            this.rows=Collections.unmodifiableList(new ArrayList<>(rows));this.more=more;
        }
        List<RecoveryRow> current(Instant now){
            synchronized(active){requireCurrent(active,session,epoch,now);return rows;}
        }
    }
    RecoveryRead recovery(ActiveSession active,Supplier<Instant> clock){
        if(active==null||clock==null)throw new IllegalArgumentException("Invalid recovery context");
        synchronized(active){
            var session=active.get();long epoch=active.epoch();requireCurrent(active,session,epoch,clock.get());
            String origin=session.origin.identity();
            List<RecoveryRow> rows=new ArrayList<>();boolean more=false;
            try(Cursor c=db.rawQuery("SELECT o.mutation_id,o.item_id,o.hundredths,o.note,o.occurred_at,o.state,o.version,o.sequence,r.note,r.recorded_at FROM native_sync_outbox o LEFT JOIN native_sync_conflict_reviews r ON r.sequence=o.sequence LEFT JOIN native_sync_conflict_closures c ON c.sequence=o.sequence WHERE o.server=? AND o.owner=? AND (o.state='pending' OR (o.state='conflict' AND c.sequence IS NULL)) ORDER BY o.sequence LIMIT 51",
                new String[]{origin,session.owner})){
                while(c.moveToNext()){
                    if(rows.size()==50){more=true;break;}
                    var id=new SyncBatchPolicy.Mutation(origin,session.owner,c.getString(0),SyncBatchPolicy.Kind.ADJUST_INVENTORY);
                    var row=new SyncRequestEncoder.Adjustment(id,c.getString(1),c.getLong(2),c.getString(3),c.getString(4));
                    rows.add(new RecoveryRow(row,c.getString(5),c.getLong(7),c.getLong(6),c.getString(8),c.getString(9)));
                }
            }
            requireCurrent(active,session,epoch,clock.get());
            return new RecoveryRead(active,session,epoch,rows,more);
        }
    }
    /** Operator attestation only, not proof of desktop correction. Never modifies
     * the rejected mutation or sends it again. Requires an installed conflict journal. */
    void recordConflictReview(ActiveSession active,RecoveryRead reviewed,int index,String note,Supplier<Instant> clock){
        if(active==null||reviewed==null||reviewed.active!=active||clock==null||db.inTransaction()||
            note==null||note.length()>500||note.trim().isEmpty())throw new IllegalArgumentException("Invalid conflict review");
        SyncRequestEncoder.quote(note);
        synchronized(active){
            Instant now=clock.get();
            List<RecoveryRow> rows=reviewed.current(now);
            if(index<0||index>=rows.size())throw stale();
            RecoveryRow row=rows.get(index);
            if(!"conflict".equals(row.state))throw stale();
            var a=row.adjustment;
            db.beginTransaction();
            try{
                try(Cursor c=db.rawQuery("SELECT sequence FROM native_sync_outbox WHERE sequence=? AND server=? AND owner=? AND mutation_id=? AND version=2 AND state='conflict' AND item_id=? AND hundredths=? AND note=? AND occurred_at=?",
                    new String[]{Long.toString(row.sequence),a.identity.server,a.identity.owner,a.identity.id,a.itemId,Long.toString(a.hundredths),a.note,a.occurredAt})){
                    if(!c.moveToFirst()||c.moveToNext())throw stale();
                }
                try(Cursor c=db.rawQuery("SELECT note FROM native_sync_conflict_reviews WHERE sequence=?",new String[]{Long.toString(row.sequence)})){
                    if(c.moveToFirst()){
                        if(!note.equals(c.getString(0))||c.moveToNext())throw stale();
                    }else{
                        ContentValues values=new ContentValues();values.put("sequence",row.sequence);values.put("note",note);values.put("recorded_at",now.toString());
                        db.insertOrThrow("native_sync_conflict_reviews",null,values);
                    }
                }
                reviewed.current(clock.get());
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
        }
    }
    /** Explicitly abandon an already-reviewed rejected request. This never sends,
     * changes stock, clears restore fences, or certifies a desktop correction.
     * Requires the separate closure journal and exact reviewed session projection. */
    void abandonConflict(ActiveSession active,RecoveryRead reviewed,int index,String reason,Supplier<Instant> clock){
        if(active==null||reviewed==null||reviewed.active!=active||clock==null||db.inTransaction()||
            reason==null||reason.length()>500||reason.trim().isEmpty())throw new IllegalArgumentException("Invalid conflict closure");
        SyncRequestEncoder.quote(reason);
        synchronized(active){
            Instant now=clock.get();
            List<RecoveryRow> rows=reviewed.current(now);
            if(index<0||index>=rows.size())throw stale();
            RecoveryRow row=rows.get(index);
            if(!"conflict".equals(row.state)||row.reviewNote==null||row.reviewedAt==null)throw stale();
            var a=row.adjustment;
            db.beginTransaction();
            try{
                try(Cursor c=db.rawQuery("SELECT o.sequence FROM native_sync_outbox o JOIN native_sync_conflict_reviews r ON r.sequence=o.sequence WHERE o.sequence=? AND o.server=? AND o.owner=? AND o.mutation_id=? AND o.version=2 AND o.state='conflict' AND o.item_id=? AND o.hundredths=? AND o.note=? AND o.occurred_at=? AND r.note=? AND r.recorded_at=?",
                    new String[]{Long.toString(row.sequence),a.identity.server,a.identity.owner,a.identity.id,a.itemId,Long.toString(a.hundredths),a.note,a.occurredAt,row.reviewNote,row.reviewedAt})){
                    if(!c.moveToFirst()||c.moveToNext()||now.isBefore(Instant.parse(row.reviewedAt)))throw stale();
                }
                try(Cursor c=db.rawQuery("SELECT reason FROM native_sync_conflict_closures WHERE sequence=?",new String[]{Long.toString(row.sequence)})){
                    if(c.moveToFirst()){
                        if(!reason.equals(c.getString(0))||c.moveToNext())throw stale();
                    }else{
                        ContentValues values=new ContentValues();values.put("sequence",row.sequence);values.put("reason",reason);values.put("recorded_at",now.toString());
                        db.insertOrThrow("native_sync_conflict_closures",null,values);
                    }
                }
                reviewed.current(clock.get());db.setTransactionSuccessful();
            }finally{db.endTransaction();}
        }
    }
    /** Exchange pending inventory only, then atomically commit exact-row results.
     * No response is applied after session replacement, expiry or stale rows.
     * Caller must also hold the application database lifecycle lease. */
    int synchronize(ActiveSession active,Supplier<Instant> clock,SyncSessionExchange.Transport transport)throws IOException{
        return synchronizeInternal(active,null,clock,transport);
    }
    /** Explicit confirmation is tied to the exact original pending rows shown to the operator.
     * Reject incomplete review, replacement session, or changed batch before any network call. */
    int synchronizeReviewed(ActiveSession active,RecoveryRead reviewed,Supplier<Instant> clock,SyncSessionExchange.Transport transport)throws IOException{
        if(reviewed==null||reviewed.active!=active||reviewed.more)throw stale();
        return synchronizeInternal(active,reviewed,clock,transport);
    }
    private int synchronizeInternal(ActiveSession active,RecoveryRead reviewed,Supplier<Instant> clock,SyncSessionExchange.Transport transport)throws IOException{
        if(active==null||clock==null||transport==null||db.inTransaction())
            throw new IllegalArgumentException("Invalid synchronization context");
        final SyncSessionExchange.Session session;
        final List<Entry> rows;
        final long epoch;
        synchronized(active){
            session=active.get();
            epoch=active.epoch();
            rows=pending(session,clock.get());
            if(reviewed!=null){
                List<RecoveryRow> expected=reviewed.current(clock.get());
                RecoveryRead latest=recovery(active,clock);
                if(latest.more||expected.size()!=latest.rows.size())throw stale();
                int pendingIndex=0;
                for(int i=0;i<expected.size();i++){
                    RecoveryRow a=expected.get(i),b=latest.rows.get(i);
                    if(a.sequence!=b.sequence||a.version!=b.version||!a.state.equals(b.state)||!sameAdjustment(a.adjustment,b.adjustment))throw stale();
                    if("pending".equals(a.state)){
                        if(pendingIndex>=rows.size())throw stale();
                        Entry pending=rows.get(pendingIndex++);
                        if(pending.sequence!=a.sequence||pending.version!=a.version||!sameAdjustment(pending.adjustment,a.adjustment))throw stale();
                    }
                }
                if(pendingIndex!=rows.size()||pendingIndex==0)throw stale();
            }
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
    private static boolean sameAdjustment(SyncRequestEncoder.Adjustment a,SyncRequestEncoder.Adjustment b){
        return a.identity.server.equals(b.identity.server)&&a.identity.owner.equals(b.identity.owner)&&a.identity.id.equals(b.identity.id)&&
            a.itemId.equals(b.itemId)&&a.hundredths==b.hundredths&&a.note.equals(b.note)&&a.occurredAt.equals(b.occurredAt);
    }
    private static String[] exactArgs(Entry entry){
        var r=entry.adjustment;
        return new String[]{Long.toString(entry.sequence),r.identity.server,r.identity.owner,r.identity.id,
            Long.toString(entry.version),r.itemId,Long.toString(r.hundredths),r.note,r.occurredAt};
    }
    private static IllegalStateException stale(){return new IllegalStateException("Synchronization snapshot changed");}
}
