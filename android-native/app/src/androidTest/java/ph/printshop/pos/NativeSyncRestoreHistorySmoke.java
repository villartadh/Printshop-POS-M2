package ph.printshop.pos;

import android.database.sqlite.SQLiteDatabase;

/** Real installed SQLite comparison; no application database or network access. */
final class NativeSyncRestoreHistorySmoke {
    private static SQLiteDatabase fixture(){
        SQLiteDatabase db=SQLiteDatabase.create(null);
        db.beginTransaction();
        try{
            SyncOutboxSchema.install(db);
            SyncOutboxSchema.installConflictJournal(db);
            SyncOutboxSchema.installConflictClosures(db);
            db.setVersion(25);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        return db;
    }
    private static void insert(SQLiteDatabase db,String id,String note,String state){
        db.execSQL("INSERT INTO native_sync_outbox(server,owner,mutation_id,item_id,hundredths,note,occurred_at) VALUES(?,?,?,?,?,?,?)",
            new Object[]{"https://pos.example","synthetic-owner",id,"synthetic-item",125,note,"2026-11-28T05:00:00Z"});
        if(!state.equals("pending"))
            db.execSQL("UPDATE native_sync_outbox SET state=?,version=2 WHERE mutation_id=?",new Object[]{state,id});
    }
    private static void review(SQLiteDatabase db,String note){
        db.execSQL("INSERT INTO native_sync_conflict_reviews SELECT sequence,?,? FROM native_sync_outbox WHERE mutation_id='conflict'",
            new Object[]{note,"2026-11-28T05:00:01Z"});
    }
    private static void close(SQLiteDatabase db,String reason){
        db.execSQL("INSERT INTO native_sync_conflict_closures SELECT sequence,?,? FROM native_sync_outbox WHERE mutation_id='conflict'",
            new Object[]{reason,"2026-11-28T05:00:02Z"});
    }
    private static void reject(SQLiteDatabase a,SQLiteDatabase b){
        try{SyncRestoreHistory.requireIdenticalTerminalHistory(a,b);}
        catch(IllegalStateException expected){return;}
        throw new AssertionError("unsafe restore history accepted");
    }
    static void verify(){
        try(SQLiteDatabase a=fixture();SQLiteDatabase b=fixture()){
            SyncRestoreHistory.requireIdenticalTerminalHistory(a,b);
            reject(a,a);
            insert(a,"ack","original","acknowledged");
            reject(a,b);reject(b,a);
            insert(b,"ack","original","acknowledged");
            SyncRestoreHistory.requireIdenticalTerminalHistory(a,b);
            insert(a,"conflict","original","conflict");insert(b,"conflict","original","conflict");
            reject(a,b);
            review(a,"review");review(b,"review");
            reject(a,b);
            close(a,"closure");
            reject(a,b);
            close(b,"closure");
            SyncRestoreHistory.requireIdenticalTerminalHistory(a,b);
            insert(a,"waiting","original","pending");insert(b,"waiting","original","pending");
            reject(a,b);
        }
        try(SQLiteDatabase a=fixture();SQLiteDatabase b=fixture()){
            insert(a,"ack","original","acknowledged");insert(b,"ack","changed","acknowledged");
            reject(a,b);
        }
        try(SQLiteDatabase a=fixture();SQLiteDatabase b=fixture()){
            insert(a,"conflict","original","conflict");insert(b,"conflict","original","conflict");
            review(a,"review");review(b,"different review");close(a,"closure");close(b,"closure");
            reject(a,b);
        }
        try(SQLiteDatabase a=fixture();SQLiteDatabase b=fixture()){
            insert(a,"conflict","original","conflict");insert(b,"conflict","original","conflict");
            review(a,"review");review(b,"review");close(a,"closure");close(b,"different closure");
            reject(a,b);
        }
    }
}
