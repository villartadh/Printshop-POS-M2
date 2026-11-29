package ph.printshop.pos;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** Read-only candidate policy. Caller must hold the exclusive restore lifecycle lease
 * across validation and replacement. Not connected to the restore guard yet. */
final class SyncRestoreHistory {
    private SyncRestoreHistory(){}
    static final String UNFINISHED = """
        SELECT 1 FROM native_sync_outbox o
        LEFT JOIN native_sync_conflict_closures c ON c.sequence=o.sequence
        WHERE o.state='pending' OR (o.state='conflict' AND c.sequence IS NULL)
        LIMIT 1
        """;
    static final String HISTORY = """
        SELECT o.sequence,o.server,o.owner,o.mutation_id,o.item_id,o.hundredths,
               o.note,o.occurred_at,o.state,o.version,r.note,r.recorded_at,c.reason,c.recorded_at
        FROM native_sync_outbox o
        LEFT JOIN native_sync_conflict_reviews r ON r.sequence=o.sequence
        LEFT JOIN native_sync_conflict_closures c ON c.sequence=o.sequence
        ORDER BY o.sequence
        """;
    static void requireIdenticalTerminalHistory(SQLiteDatabase current,SQLiteDatabase candidate){
        if(current==null||candidate==null||current==candidate||current.getVersion()!=25||candidate.getVersion()!=25)
            throw rejected();
        requireTerminalHistory(current);
        requireTerminalHistory(candidate);
        try(Cursor a=current.rawQuery(HISTORY,null);Cursor b=candidate.rawQuery(HISTORY,null)){
            while(a.moveToNext()){
                if(!b.moveToNext())throw rejected();
                for(int i=0;i<14;i++){
                    if(!java.util.Objects.equals(a.getString(i),b.getString(i)))throw rejected();
                }
            }
            if(b.moveToNext())throw rejected();
        }
    }
    static void requireTerminalHistory(SQLiteDatabase db){
        if(db==null||db.getVersion()!=25)throw rejected();
        SyncOutboxSchema.validateBackup(db);
        try(Cursor rows=db.rawQuery(UNFINISHED,null)){
            if(rows.moveToFirst())throw rejected();
        }
    }
    private static IllegalStateException rejected(){
        return new IllegalStateException("Synchronization history requires reconciliation before restore");
    }
}
