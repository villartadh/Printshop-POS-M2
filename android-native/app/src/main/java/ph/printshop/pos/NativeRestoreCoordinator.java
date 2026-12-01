package ph.printshop.pos;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.IOException;
import java.nio.file.*;
import java.util.Arrays;

/** Explicit scoped restore. New ordinary restores are not exposed by any operator screen.
 * One exclusive lifecycle lease spans proof, recovery, validation, replacement and reopen. */
final class NativeRestoreCoordinator {
    private NativeRestoreCoordinator(){}
    private static Path path(Context context,String fixture){
        StockMath.validateRequestId(fixture);
        return context.getDatabasePath("checkout-fixture-"+fixture+".db").toPath();
    }
    /** Only the ordinary preview database and explicitly named isolated acceptance databases. */
    static Path ordinaryPath(Context context,String filename){
        if(!"preview-catalog.db".equals(filename)){
            if(filename==null||!filename.startsWith("ordinary-restore-")||!filename.endsWith(".db"))
                throw new IllegalArgumentException("Ordinary database required");
            String id=filename.substring("ordinary-restore-".length(),filename.length()-3);
            StockMath.validateRequestId(id);
        }
        return context.getDatabasePath(filename).toPath();
    }
    static boolean hasArtifacts(Path live){
        return RestoreJournal.hasArtifacts(live);
    }
    /** SQLite must checkpoint and switch out of persistent journal mode itself.
     * Never delete journal/WAL/SHM files manually. RestoreJournal rechecks after close. */
    static void checkpoint(SQLiteDatabase db)throws IOException{
        db.disableWriteAheadLogging();
        try(Cursor mode=db.rawQuery("PRAGMA journal_mode=DELETE",null)){
            if(!mode.moveToFirst()||!"delete".equalsIgnoreCase(mode.getString(0)))
                throw new IOException("SQLite could not enter stopped-writer journal mode");
        }
    }
    static Path restoreFixture(Context context,String fixture,String ownerToken,char[] ownerPassword,
                               byte[] archive,char[] archivePassword,char[] recoveryPassword)throws IOException{
        return restoreScoped(context,path(context,fixture),fixture,null,ownerToken,ownerPassword,archive,archivePassword,recoveryPassword);
    }
    static Path restoreOrdinary(Context context,String filename,String ownerToken,char[] ownerPassword,
                               byte[] archive,char[] archivePassword,char[] recoveryPassword,boolean confirmed)throws IOException{
        if(!confirmed)throw new IllegalArgumentException("Explicit restore confirmation required");
        return restoreScoped(context,ordinaryPath(context,filename),null,filename,ownerToken,ownerPassword,archive,archivePassword,recoveryPassword);
    }
    private static Path restoreScoped(Context context,Path live,String fixture,String ordinary,String ownerToken,char[] ownerPassword,
                               byte[] archive,char[] archivePassword,char[] recoveryPassword)throws IOException{
        // Freeze input against concurrent caller mutation, bounded before copying.
        if(archive==null||archive.length==0||archive.length>BackupFileTransfer.MAX_ARCHIVE)
            throw new IllegalArgumentException("Invalid restore archive");
        byte[] frozen=archive.clone();
        try(DatabaseLifecycleLease lease=DatabaseLifecycleLease.open(live,true)){
            Path recovery=ordinary==null?NativePreRestoreRecovery.create(context,fixture,lease,ownerToken,ownerPassword,recoveryPassword):
                NativePreRestoreRecovery.createOrdinary(context,ordinary,lease,ownerToken,ownerPassword,recoveryPassword);
            try(SQLiteDatabase db=SQLiteDatabase.openDatabase(live.toString(),null,SQLiteDatabase.OPEN_READWRITE)){
                db.beginTransaction();
                try{
                    NativeBackupSnapshot.reviewForRestoreLocked(db,context.getCacheDir(),frozen,archivePassword,ownerToken,lease);
                    db.setTransactionSuccessful();
                }finally{db.endTransaction();}
                checkpoint(db);
            }
            RestoreJournal journal=new RestoreJournal(live,lease);
            boolean attempt=false;
            try(BackupEnvelope.Decoded decoded=BackupEnvelope.open(frozen,CatalogStore.SCHEMA_VERSION,archivePassword)){
                if(decoded.schema!=CatalogStore.SCHEMA_VERSION)throw new IllegalArgumentException("Archive schema mismatch");
                attempt=true;
                if(ordinary==null)journal.prepare(decoded.snapshot);else journal.prepareOrdinary(decoded.snapshot);
                journal.replace();
                try(SQLiteDatabase reopened=SQLiteDatabase.openDatabase(live.toString(),null,SQLiteDatabase.OPEN_READONLY)){
                    if(reopened.getVersion()!=CatalogStore.SCHEMA_VERSION)throw new IllegalStateException("Restored schema mismatch");
                    NativeBackupSnapshot.validate(reopened); // Includes session exclusion.
                    lease.requireExclusive(live);
                    Path previous=live.resolveSibling(live.getFileName()+".restore-previous");
                    if(!Files.isRegularFile(previous,LinkOption.NOFOLLOW_LINKS))throw new IOException("Missing rollback history");
                    try(SQLiteDatabase before=SQLiteDatabase.openDatabase(previous.toString(),null,SQLiteDatabase.OPEN_READONLY)){
                        SyncRestoreHistory.requireIdenticalTerminalHistory(before,reopened);
                    }
                }
                if(ordinary==null)journal.accept();else journal.acceptOrdinary();
                return recovery;
            }catch(IOException|RuntimeException ex){
                if(attempt&&hasArtifacts(live))try{if(ordinary==null)journal.recover();else journal.recoverVerifiedOrdinary();}catch(IOException|RuntimeException recoveryFailure){ex.addSuppressed(recoveryFailure);}
                throw ex;
            }
        }finally{Arrays.fill(frozen,(byte)0);}
    }
    /** Explicit rollback-only crash recovery of a previously journaled ordinary restore.
     * Does not authorize a new restore, log in an operator, or promote a candidate.
     */
    static RestoreJournal.OrdinaryRecovery rollbackInterruptedOrdinary(Context context,String filename,boolean confirmed)throws IOException{
        if(!confirmed)throw new IllegalArgumentException("Explicit rollback confirmation required");
        Path live=ordinaryPath(context,filename);
        try(DatabaseLifecycleLease lease=DatabaseLifecycleLease.open(live,true)){
            if(hasArtifacts(live))return new RestoreJournal(live,lease).recoverVerifiedOrdinary();
            return RestoreJournal.OrdinaryRecovery.NO_INTERRUPTION;
        }
    }
    /** Rollback-only recovery, not a way to bypass owner proof for a new restore. */
    static void rollbackInterruptedFixture(Context context,String fixture)throws IOException{
        Path live=path(context,fixture);
        try(DatabaseLifecycleLease lease=DatabaseLifecycleLease.open(live,true)){
            if(hasArtifacts(live))new RestoreJournal(live,lease).recover();
        }
    }
}
