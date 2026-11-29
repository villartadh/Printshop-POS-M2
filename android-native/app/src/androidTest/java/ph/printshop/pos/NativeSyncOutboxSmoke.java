package ph.printshop.pos;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/** Synthetic installed Android SQLite contract; never opens the application DB. */
final class NativeSyncOutboxSmoke {
    private static final Instant NOW=Instant.parse("2026-11-28T05:00:00Z");
    private static final String ORIGIN="https://pos.example", OWNER="synthetic-owner";
    private static void require(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static SyncSessionExchange.Session session(String owner){
        return new SyncSessionExchange.Session(SyncOriginPolicy.parse(ORIGIN),owner,"synthetic.token",NOW.plusSeconds(60));
    }
    private static SyncRequestEncoder.Adjustment row(String owner,String id){
        return new SyncRequestEncoder.Adjustment(new SyncBatchPolicy.Mutation(ORIGIN,owner,id,
            SyncBatchPolicy.Kind.ADJUST_INVENTORY),"synthetic-sku",125,"fixture",NOW.toString());
    }
    private static byte[] ack(String rows){
        return ("{\"results\":["+rows+"],\"syncedAt\":\""+NOW+"\"}").getBytes(StandardCharsets.UTF_8);
    }
    private static String ok(String id){return "{\"clientMutationId\":\""+id+"\",\"status\":\"duplicate\"}";}
    private static String error(String id,boolean retry){
        return "{\"clientMutationId\":\""+id+"\",\"status\":\"error\",\"retryable\":"+retry+"}";
    }
    private static void state(SQLiteDatabase db,String id,String state,int version){
        try(Cursor c=db.rawQuery("SELECT state,version FROM native_sync_outbox WHERE mutation_id=?",new String[]{id})){
            require(c.moveToFirst()&&state.equals(c.getString(0))&&c.getInt(1)==version&&!c.moveToNext(),"unexpected outbox state");
        }
    }
    interface Checked{void run() throws IOException;}
    private static void reject(Checked run)throws IOException{
        try{run.run();}catch(IllegalArgumentException|IllegalStateException expected){return;}
        throw new AssertionError("unsafe exchange accepted");
    }
    static void verifyMigration(java.io.File privateDirectory)throws IOException{
        byte[] old=null,migrated=null;
        char[] password="Synthetic-Outbox-Archive-01".toCharArray();
        java.io.File decoded=null;
        try(SQLiteDatabase source=SQLiteDatabase.create(null);SQLiteDatabase target=SQLiteDatabase.create(null)){
            source.beginTransaction();
            try{
                CatalogStore.createSchemaThrough21(source);
                QuoteProductionJournal.upgrade(source);
                source.setVersion(22);
                source.execSQL("INSERT INTO catalog VALUES('synthetic-item','MATERIAL','Synthetic paper','sheet',125,1,0)");
                source.execSQL("INSERT INTO catalog_history VALUES('synthetic-item',1,'MATERIAL','Synthetic paper','sheet',125,0,'CREATE')");
                old=NativeBackupSnapshot.create(source,privateDirectory,password);
                source.setTransactionSuccessful();
            }finally{source.endTransaction();}
            target.beginTransaction();
            try{
                CatalogStore.createSchemaThrough21(target);
                QuoteProductionJournal.upgrade(target);
                SyncOutboxSchema.install(target);
                target.setVersion(23);
                migrated=NativeBackupSnapshot.migrateV22(target,privateDirectory,old,password);
                require(NativeBackupSnapshot.review(target,privateDirectory,migrated,password).schema==23,"migration review version");
                final byte[] current=migrated, prior=old;
                reject(()->NativeBackupSnapshot.migrateV22(target,privateDirectory,current,password));
                char[] wrong="Synthetic-Wrong-Archive-01".toCharArray();
                try{reject(()->NativeBackupSnapshot.migrateV22(target,privateDirectory,prior,wrong));}
                finally{java.util.Arrays.fill(wrong,'\0');}
                require(!SyncOutboxSchema.present(source)&&source.getVersion()==22,"source modified");
                try(Cursor c=target.rawQuery("SELECT COUNT(*) FROM catalog",null)){
                    require(c.moveToFirst()&&c.getLong(0)==0,"trusted target modified");
                }
                // Exercise actual backup preservation of a terminal row and restore fencing.
                // The store itself owns transactions; insert the synthetic row using the schema here.
                target.execSQL("INSERT INTO native_sync_outbox(server,owner,mutation_id,item_id,hundredths,note,occurred_at) VALUES(?,?,?,?,?,?,?)",new Object[]{ORIGIN,OWNER,"migration-history","synthetic-item",125,"fixture",NOW.toString()});
                target.execSQL("UPDATE native_sync_outbox SET state='acknowledged',version=2 WHERE mutation_id='migration-history'");
                byte[] history=NativeBackupSnapshot.create(target,privateDirectory,password);
                try{
                    NativeBackupSnapshot.Review review=NativeBackupSnapshot.review(target,privateDirectory,history,password);
                    require(review.syncHistory==1&&review.currentSyncHistory==1,"sync history missing from snapshot review");
                    reject(()->NativeBackupSnapshot.requireRestoreReady(target));
                }finally{java.util.Arrays.fill(history,(byte)0);}
                target.setTransactionSuccessful();
            }finally{target.endTransaction();}
            decoded=java.io.File.createTempFile("synthetic-sync-migration-",".db",privateDirectory);
            try(BackupEnvelope.Decoded result=BackupEnvelope.open(migrated,23,password);
                java.io.FileOutputStream out=new java.io.FileOutputStream(decoded)){
                out.write(result.snapshot);
            }
            try(SQLiteDatabase candidate=SQLiteDatabase.openDatabase(decoded.getPath(),null,SQLiteDatabase.OPEN_READONLY)){
                require(candidate.getVersion()==23&&SyncOutboxSchema.present(candidate),"missing migrated schema");
                NativeBackupSnapshot.validate(candidate);
                SyncOutboxSchema.requireRestoreReady(candidate);
                try(Cursor c=candidate.rawQuery("SELECT centavos FROM catalog WHERE id='synthetic-item'",null)){
                    require(c.moveToFirst()&&c.getLong(0)==125,"original catalog changed");
                }
            }
        }finally{
            if(decoded!=null)SQLiteDatabase.deleteDatabase(decoded);
            if(old!=null)java.util.Arrays.fill(old,(byte)0);
            if(migrated!=null)java.util.Arrays.fill(migrated,(byte)0);
            java.util.Arrays.fill(password,'\0');
        }
    }
    static void verifyV25Migration(java.io.File privateDirectory)throws IOException{
        verifyV25MigrationFrom(privateDirectory,23);verifyV25MigrationFrom(privateDirectory,24);
    }
    private static void verifyV25MigrationFrom(java.io.File privateDirectory,int from)throws IOException{
        char[] password="Synthetic-Conflict-Archive-01".toCharArray();
        byte[] old=null,migrated=null,reviewed=null;
        java.io.File decoded=null;
        try(SQLiteDatabase source=SQLiteDatabase.create(null);SQLiteDatabase target=SQLiteDatabase.create(null)){
            source.beginTransaction();
            try{
                CatalogStore.createSchemaThrough21(source);
                QuoteProductionJournal.upgrade(source);
                SyncOutboxSchema.install(source);
                if(from==24)SyncOutboxSchema.installConflictJournal(source);
                source.setVersion(from);
                source.execSQL("INSERT INTO native_sync_outbox(server,owner,mutation_id,item_id,hundredths,note,occurred_at) VALUES(?,?,?,?,?,?,?)",new Object[]{ORIGIN,OWNER,"v24-conflict","synthetic-item",125,"fixture",NOW.toString()});
                source.execSQL("UPDATE native_sync_outbox SET state='conflict',version=2");
                if(from==24)source.execSQL("INSERT INTO native_sync_conflict_reviews SELECT sequence,'Checked desktop',? FROM native_sync_outbox",new Object[]{NOW.toString()});
                old=NativeBackupSnapshot.create(source,privateDirectory,password);
                source.setTransactionSuccessful();
            }finally{source.endTransaction();}
            target.beginTransaction();
            try{
                CatalogStore.createSchemaThrough21(target);
                QuoteProductionJournal.upgrade(target);
                SyncOutboxSchema.install(target);
                SyncOutboxSchema.installConflictJournal(target);
                SyncOutboxSchema.installConflictClosures(target);
                target.setVersion(25);
                migrated=NativeBackupSnapshot.migrateToCurrent(target,privateDirectory,old,password);
                require(NativeBackupSnapshot.review(target,privateDirectory,migrated,password).syncHistory==1,"history lost during v25 migration");
                require(source.getVersion()==from&&!SyncOutboxSchema.closureJournalPresent(source),"original archive source changed");
                target.setTransactionSuccessful();
            }finally{target.endTransaction();}
            decoded=java.io.File.createTempFile("synthetic-conflict-migration-",".db",privateDirectory);
            try(BackupEnvelope.Decoded result=BackupEnvelope.open(migrated,25,password);
                java.io.FileOutputStream out=new java.io.FileOutputStream(decoded)){out.write(result.snapshot);}
            try(SQLiteDatabase candidate=SQLiteDatabase.openDatabase(decoded.getPath(),null,SQLiteDatabase.OPEN_READWRITE)){
                require(candidate.getVersion()==25&&SyncOutboxSchema.conflictJournalPresent(candidate)&&SyncOutboxSchema.closureJournalPresent(candidate),"missing v25 journal");
                state(candidate,"v24-conflict","conflict",2);
                candidate.beginTransaction();
                try{
                    if(from==23)candidate.execSQL("INSERT INTO native_sync_conflict_reviews SELECT sequence,'Checked desktop',? FROM native_sync_outbox",new Object[]{NOW.toString()});
                    candidate.execSQL("INSERT INTO native_sync_conflict_closures SELECT sequence,'Discard original',? FROM native_sync_conflict_reviews",new Object[]{NOW.toString()});
                    reviewed=NativeBackupSnapshot.create(candidate,privateDirectory,password);
                    reject(()->NativeBackupSnapshot.requireRestoreReady(candidate));
                    candidate.setTransactionSuccessful();
                }finally{candidate.endTransaction();}
                candidate.beginTransaction();
                try{require(NativeBackupSnapshot.review(candidate,privateDirectory,reviewed,password).syncHistory==1,"reviewed archive rejected");candidate.setTransactionSuccessful();}finally{candidate.endTransaction();}
                // Snapshot validation must reject impossible chronology even if rows bypassed insertion guards.
                candidate.beginTransaction();
                try{
                    candidate.execSQL("DROP TRIGGER native_sync_conflict_closure_update");
                    candidate.execSQL("UPDATE native_sync_conflict_closures SET recorded_at='2020-01-01T00:00:00Z'");
                    candidate.execSQL(SyncOutboxSchema.CONFLICT_CLOSURE_UPDATE);
                    reject(()->NativeBackupSnapshot.validate(candidate));
                }finally{candidate.endTransaction();}
            }
        }finally{
            if(decoded!=null)SQLiteDatabase.deleteDatabase(decoded);
            for(byte[] bytes:new byte[][]{old,migrated,reviewed})if(bytes!=null)java.util.Arrays.fill(bytes,(byte)0);
            java.util.Arrays.fill(password,'\0');
        }
    }
    static void verify()throws IOException{
        NativeSyncRestoreHistorySmoke.verify();
        try(SQLiteDatabase db=SQLiteDatabase.create(null)){
            db.beginTransaction();
            try{SyncOutboxSchema.install(db);SyncOutboxSchema.installConflictJournal(db);SyncOutboxSchema.installConflictClosures(db);db.setTransactionSuccessful();}finally{db.endTransaction();}
            var store=new SyncOutboxStore(db);
            var original=session(OWNER);
            var other=session("other-owner");
            var active=new SyncOutboxStore.ActiveSession();
            active.replace(original);
            store.enqueue(original,NOW,row(OWNER,"a"));
            store.enqueue(original,NOW,row(OWNER,"b"));
            store.enqueue(original,NOW,row(OWNER,"c"));
            store.enqueue(other,NOW,row("other-owner","isolated"));
            require(store.pending(original,NOW).size()==3,"scope leak");
            byte[] mixed=ack(ok("a")+","+error("b",true)+","+error("c",false));
            require(store.synchronize(active,()->NOW,(o,b,p)->{
                String body=new String(p,StandardCharsets.UTF_8);
                require(!body.contains("isolated")&&body.contains("1.25"),"incorrect request scope or amount");
                return mixed;
            })==2,"incorrect terminal count");
            state(db,"a","acknowledged",2);state(db,"b","pending",1);
            var recovery=store.recovery(active,()->NOW);
            var outstanding=recovery.current(NOW);
            require(outstanding.size()==2&&!recovery.more&&outstanding.get(0).adjustment.identity.id.equals("b")&&
                outstanding.get(0).state.equals("pending")&&outstanding.get(1).adjustment.identity.id.equals("c")&&
                outstanding.get(1).state.equals("conflict"),"recovery scope, ordering or state incorrect");
            reject(()->recovery.current(original.expires));
            active.replace(other);
            reject(()->recovery.current(NOW));
            require(store.recovery(active,()->NOW).current(NOW).size()==1,"other scope recovery incorrect");
            active.replace(original);
            reject(()->recovery.current(NOW));
            state(db,"c","conflict",2);state(db,"isolated","pending",1);
            reject(()->store.synchronize(active,()->NOW,(o,b,p)->mixed));
            state(db,"b","pending",1);
            reject(()->store.synchronize(active,()->NOW,(o,b,p)->{
                active.replace(null);active.replace(original);return ack(ok("b"));
            }));
            state(db,"b","pending",1);
            var clock=new AtomicReference<>(NOW);
            reject(()->store.synchronize(active,clock::get,(o,b,p)->{
                clock.set(original.expires);return ack(ok("b"));
            }));
            state(db,"b","pending",1);
            store.enqueue(original,NOW,row(OWNER,"d"));
            // Simulate a competing completed exchange while the first response is in flight.
            reject(()->store.synchronize(active,()->NOW,(o,b,p)->{
                require(store.synchronize(active,()->NOW,(oo,bb,pp)->ack(error("b",true)+","+ok("d")))==1,
                    "competing exchange failed");
                return ack(ok("b")+","+ok("d"));
            }));
            state(db,"b","pending",1);state(db,"d","acknowledged",2);
            try{
                store.synchronize(active,()->NOW,(o,b,p)->{throw new IOException("synthetic failure");});
                throw new AssertionError("transport error accepted");
            }catch(IOException expected){state(db,"b","pending",1);}
            require(store.synchronize(active,()->NOW,(o,b,p)->ack(ok("b")))==1,"retry failed");
            state(db,"b","acknowledged",2);
            require(store.synchronize(active,()->NOW,(o,b,p)->{throw new AssertionError("empty batch sent");})==0,"empty queue");
            state(db,"isolated","pending",1);
            active.replace(session("review-owner"));
            var reviewOwner=active.get();
            String payload="{\"ownerId\":\""+reviewOwner.owner+"\",\"serverTime\":\""+NOW+"\",\"items\":[{\"id\":\"server-paper\",\"name\":\"Paper\",\"unit\":\"sheet\",\"onHandHundredths\":500,\"reservedHundredths\":100}]}";
            var read=SyncSessionExchange.inventory(active,()->NOW,(o,b)->payload.getBytes(StandardCharsets.UTF_8));
            var draft=read.review(0,"-4.00","counted stock",NOW);
            long sequence=store.enqueueReviewed(active,draft,()->NOW);
            require(store.enqueueReviewed(active,draft,()->NOW)==sequence,"duplicate reviewed draft inserted");
            require(store.pending(reviewOwner,NOW).size()==1&&store.pending(reviewOwner,NOW).get(0).adjustment.itemId.equals("server-paper"),"review row identity incorrect");
            var second=read.review(0,"1.00","another change",NOW);
            reject(()->store.enqueueReviewed(active,second,()->NOW));
            require(store.pending(reviewOwner,NOW).size()==1,"new intent bypassed unresolved queue");
            active.replace(null);active.replace(reviewOwner);
            reject(()->store.enqueueReviewed(active,draft,()->NOW));
            require(store.pending(reviewOwner,NOW).size()==1,"stale review changed durable queue");
            require(store.synchronize(active,()->NOW,(o,b,p)->ack(error(draft.row.identity.id,false)))==1,"conflict transition failed");
            var fresh=SyncSessionExchange.inventory(active,()->NOW,(o,b)->payload.getBytes(StandardCharsets.UTF_8));
            reject(()->store.enqueueReviewed(active,fresh.review(0,"1.00","new change",NOW),()->NOW));
            state(db,draft.row.identity.id,"conflict",2);
            var reviewRow=store.recovery(active,()->NOW);
            store.recordConflictReview(active,reviewRow,0,"Verified desktop",()->NOW);
            var closureRow=store.recovery(active,()->NOW);
            store.abandonConflict(active,closureRow,0,"Discard original",()->NOW);
            require(store.recovery(active,()->NOW).current(NOW).isEmpty(),"closed conflict still in unfinished queue");
            reject(()->store.enqueueReviewed(active,fresh.review(0,"1.00","old inventory",NOW.plusSeconds(1)),()->NOW.plusSeconds(1)));
            var reread=SyncSessionExchange.inventory(active,()->NOW.plusSeconds(1),(o,b)->payload.getBytes(StandardCharsets.UTF_8));
            var replacement=reread.review(0,"1.00","new independently reviewed change",NOW.plusSeconds(1));
            store.enqueueReviewed(active,replacement,()->NOW.plusSeconds(1));
            require(store.pending(reviewOwner,NOW.plusSeconds(1)).size()==1&&store.pending(reviewOwner,NOW.plusSeconds(1)).get(0).adjustment.identity.id.equals(replacement.row.identity.id),"fresh replacement not isolated");
            state(db,draft.row.identity.id,"conflict",2);
            var sending=session("send-owner");active.replace(sending);
            store.enqueue(sending,NOW,row(sending.owner,"first"));
            var originalReview=store.recovery(active,()->NOW);
            store.enqueue(sending,NOW,row(sending.owner,"second"));
            reject(()->store.synchronizeReviewed(active,originalReview,()->NOW,(o,b,p)->{throw new AssertionError("unreviewed batch sent");}));
            var reviewed=store.recovery(active,()->NOW);
            active.replace(sending);
            reject(()->store.synchronizeReviewed(active,reviewed,()->NOW,(o,b,p)->{throw new AssertionError("stale session sent");}));
            var current=store.recovery(active,()->NOW);
            try{
                store.synchronizeReviewed(active,current,()->NOW,(o,b,p)->{throw new IOException("synthetic timeout");});
                throw new AssertionError("timeout accepted");
            }catch(IOException expected){state(db,"first","pending",1);state(db,"second","pending",1);}
            require(store.synchronizeReviewed(active,current,()->NOW,(o,b,p)->ack(ok("first")+","+error("second",false)))==2,"reviewed exchange failed");
            state(db,"first","acknowledged",2);state(db,"second","conflict",2);
            reject(()->store.synchronizeReviewed(active,current,()->NOW,(o,b,p)->{throw new AssertionError("stale review replayed");}));
            var conflictOnly=store.recovery(active,()->NOW);
            reject(()->store.recordConflictReview(active,conflictOnly,0," ",()->NOW));
            active.replace(sending);
            reject(()->store.recordConflictReview(active,conflictOnly,0,"Checked desktop",()->NOW));
            var conflictReview=store.recovery(active,()->NOW);
            store.recordConflictReview(active,conflictReview,0,"Checked desktop inventory",()->NOW);
            store.recordConflictReview(active,conflictReview,0,"Checked desktop inventory",()->NOW);
            reject(()->store.recordConflictReview(active,conflictReview,0,"Changed note",()->NOW));
            try(Cursor c=db.rawQuery("SELECT note,recorded_at FROM native_sync_conflict_reviews WHERE sequence=(SELECT sequence FROM native_sync_outbox WHERE mutation_id='second')",null)){
                require(c.moveToFirst()&&c.getString(0).equals("Checked desktop inventory")&&c.getString(1).equals(NOW.toString())&&!c.moveToNext(),"conflict review was not immutable and idempotent");
            }
            state(db,"second","conflict",2);
            var conflictAfter=store.recovery(active,()->NOW);
            reject(()->store.abandonConflict(active,conflictReview,0,"Not reviewed in this projection",()->NOW));
            reject(()->store.abandonConflict(active,conflictAfter,0," ",()->NOW));
            store.abandonConflict(active,conflictAfter,0,"Discard rejected request",()->NOW);
            store.abandonConflict(active,conflictAfter,0,"Discard rejected request",()->NOW);
            reject(()->store.abandonConflict(active,conflictAfter,0,"Different reason",()->NOW));
            try(Cursor c=db.rawQuery("SELECT reason,recorded_at FROM native_sync_conflict_closures WHERE sequence=(SELECT sequence FROM native_sync_outbox WHERE mutation_id='second')",null)){
                require(c.moveToFirst()&&"Discard rejected request".equals(c.getString(0))&&NOW.toString().equals(c.getString(1))&&!c.moveToNext(),"closure history missing");
            }
            state(db,"second","conflict",2);
            var recorded=conflictAfter.current(NOW).get(0);
            require("Checked desktop inventory".equals(recorded.reviewNote)&&NOW.toString().equals(recorded.reviewedAt),"review projection missing");
            reject(()->store.synchronizeReviewed(active,conflictAfter,()->NOW,(o,b,p)->{throw new AssertionError("conflict transmitted");}));
            active.replace(sending);
            reject(()->store.abandonConflict(active,conflictAfter,0,"Discard rejected request",()->NOW));
        }
    }
}
