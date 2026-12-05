package ph.printshop.pos;

import android.database.sqlite.SQLiteDatabase;

/** Additive inventory-only outbox schema. Install inside a future app migration
 * and backup contract; this class does not open or modify an existing database. */
final class SyncOutboxSchema {
    private SyncOutboxSchema(){}
    static final String TABLE = """
        CREATE TABLE native_sync_outbox (
          sequence INTEGER PRIMARY KEY AUTOINCREMENT,
          server TEXT NOT NULL CHECK(length(server) BETWEEN 1 AND 200),
          owner TEXT NOT NULL CHECK(length(owner) BETWEEN 1 AND 200),
          mutation_id TEXT NOT NULL CHECK(length(mutation_id) BETWEEN 1 AND 200),
          item_id TEXT NOT NULL CHECK(length(item_id) BETWEEN 1 AND 200),
          hundredths INTEGER NOT NULL CHECK(typeof(hundredths)='integer' AND hundredths BETWEEN -100000000000 AND 100000000000 AND hundredths<>0),
          note TEXT NOT NULL CHECK(length(note)<=500),
          occurred_at TEXT NOT NULL CHECK(length(occurred_at) BETWEEN 1 AND 40),
          state TEXT NOT NULL DEFAULT 'pending' CHECK(state IN ('pending','acknowledged','conflict')),
          version INTEGER NOT NULL DEFAULT 1 CHECK(typeof(version)='integer' AND version>=1),
          CHECK((state='pending' AND version=1) OR (state IN ('acknowledged','conflict') AND version=2)),
          UNIQUE(server,owner,mutation_id)
        )
        """;
    static final String INDEX = """
        CREATE INDEX native_sync_pending ON native_sync_outbox(server,owner,state,sequence)
        """;
    static final String INSERT_GUARD = """
        CREATE TRIGGER native_sync_insert_guard BEFORE INSERT ON native_sync_outbox
        WHEN NEW.state<>'pending' OR NEW.version<>1
          OR EXISTS(SELECT 1 FROM native_sync_outbox WHERE sequence=NEW.sequence
            OR (server=NEW.server AND owner=NEW.owner AND mutation_id=NEW.mutation_id))
        BEGIN SELECT RAISE(ABORT,'Invalid initial sync state'); END
        """;
    static final String UPDATE_GUARD = """
        CREATE TRIGGER native_sync_update_guard BEFORE UPDATE ON native_sync_outbox
        WHEN OLD.sequence<>NEW.sequence OR OLD.server<>NEW.server OR OLD.owner<>NEW.owner
          OR OLD.mutation_id<>NEW.mutation_id OR OLD.item_id<>NEW.item_id
          OR OLD.hundredths<>NEW.hundredths OR OLD.note<>NEW.note OR OLD.occurred_at<>NEW.occurred_at
          OR OLD.state<>'pending' OR NEW.state NOT IN ('acknowledged','conflict')
          OR NEW.version<>OLD.version+1
        BEGIN SELECT RAISE(ABORT,'Invalid sync transition'); END
        """;
    static final String DELETE_GUARD = """
        CREATE TRIGGER native_sync_delete_guard BEFORE DELETE ON native_sync_outbox
        BEGIN SELECT RAISE(ABORT,'Sync history cannot be deleted'); END
        """;
    static final String PENDING = """
        SELECT sequence,mutation_id,item_id,hundredths,note,occurred_at,version
        FROM native_sync_outbox WHERE server=? AND owner=? AND state='pending'
        ORDER BY sequence LIMIT 50
        """;
    static final String EXACT = """
        SELECT sequence FROM native_sync_outbox
        WHERE sequence=? AND server=? AND owner=? AND mutation_id=? AND version=?
          AND state='pending' AND item_id=? AND hundredths=? AND note=? AND occurred_at=?
        """;
    static final String TRANSITION = """
        UPDATE native_sync_outbox SET state=?,version=version+1
        WHERE sequence=? AND server=? AND owner=? AND mutation_id=? AND version=?
          AND state='pending' AND item_id=? AND hundredths=? AND note=? AND occurred_at=?
        """;
    // Backups copy rows before triggers exist: validate the reachable state/version
    // contract independently, and fail closed on restore until reconciliation exists.
    static final String BACKUP_INVALID = """
        SELECT 1 FROM native_sync_outbox WHERE NOT
          ((state='pending' AND version=1) OR (state IN ('acknowledged','conflict') AND version=2))
        LIMIT 1
        """;
    static final String BACKUP_HISTORY = """
        SELECT 1 FROM native_sync_outbox LIMIT 1
        """;
    // Future v24 additive journal: the original conflict remains immutable.
    static final String CONFLICT_REVIEW_TABLE = """
        CREATE TABLE native_sync_conflict_reviews (
          sequence INTEGER PRIMARY KEY REFERENCES native_sync_outbox(sequence),
          note TEXT NOT NULL CHECK(length(trim(note)) BETWEEN 1 AND 500),
          recorded_at TEXT NOT NULL CHECK(length(recorded_at) BETWEEN 1 AND 40)
        )
        """;
    static final String CONFLICT_REVIEW_INSERT = """
        CREATE TRIGGER native_sync_conflict_review_insert BEFORE INSERT ON native_sync_conflict_reviews
        WHEN NOT EXISTS(SELECT 1 FROM native_sync_outbox WHERE sequence=NEW.sequence AND state='conflict' AND version=2)
          OR EXISTS(SELECT 1 FROM native_sync_conflict_reviews WHERE sequence=NEW.sequence)
        BEGIN SELECT RAISE(ABORT,'Invalid conflict review'); END
        """;
    static final String CONFLICT_REVIEW_UPDATE = """
        CREATE TRIGGER native_sync_conflict_review_update BEFORE UPDATE ON native_sync_conflict_reviews
        BEGIN SELECT RAISE(ABORT,'Conflict review is immutable'); END
        """;
    static final String CONFLICT_REVIEW_DELETE = """
        CREATE TRIGGER native_sync_conflict_review_delete BEFORE DELETE ON native_sync_conflict_reviews
        BEGIN SELECT RAISE(ABORT,'Conflict review cannot be deleted'); END
        """;
    static void installConflictJournal(SQLiteDatabase db){
        if(!db.inTransaction())throw new IllegalStateException("Conflict journal migration requires transaction");
        db.execSQL(CONFLICT_REVIEW_TABLE);db.execSQL(CONFLICT_REVIEW_INSERT);
        db.execSQL(CONFLICT_REVIEW_UPDATE);db.execSQL(CONFLICT_REVIEW_DELETE);
    }
    // Future additive disposition journal; closure means abandon the rejected request, not correct desktop stock.
    static final String CONFLICT_CLOSURE_TABLE = """
        CREATE TABLE native_sync_conflict_closures (
          sequence INTEGER PRIMARY KEY REFERENCES native_sync_conflict_reviews(sequence),
          reason TEXT NOT NULL CHECK(length(trim(reason)) BETWEEN 1 AND 500),
          recorded_at TEXT NOT NULL CHECK(length(recorded_at) BETWEEN 1 AND 40)
        )
        """;
    static final String CONFLICT_CLOSURE_INSERT = """
        CREATE TRIGGER native_sync_conflict_closure_insert BEFORE INSERT ON native_sync_conflict_closures
        WHEN NOT EXISTS(SELECT 1 FROM native_sync_conflict_reviews r JOIN native_sync_outbox o ON o.sequence=r.sequence
            WHERE r.sequence=NEW.sequence AND o.state='conflict' AND o.version=2)
          OR EXISTS(SELECT 1 FROM native_sync_conflict_closures WHERE sequence=NEW.sequence)
        BEGIN SELECT RAISE(ABORT,'Invalid conflict closure'); END
        """;
    static final String CONFLICT_CLOSURE_UPDATE = """
        CREATE TRIGGER native_sync_conflict_closure_update BEFORE UPDATE ON native_sync_conflict_closures
        BEGIN SELECT RAISE(ABORT,'Conflict closure is immutable'); END
        """;
    static final String CONFLICT_CLOSURE_DELETE = """
        CREATE TRIGGER native_sync_conflict_closure_delete BEFORE DELETE ON native_sync_conflict_closures
        BEGIN SELECT RAISE(ABORT,'Conflict closure cannot be deleted'); END
        """;
    static void installConflictClosures(SQLiteDatabase db){
        if(!db.inTransaction())throw new IllegalStateException("Conflict closure migration requires transaction");
        db.execSQL(CONFLICT_CLOSURE_TABLE);db.execSQL(CONFLICT_CLOSURE_INSERT);
        db.execSQL(CONFLICT_CLOSURE_UPDATE);db.execSQL(CONFLICT_CLOSURE_DELETE);
    }
    static boolean present(SQLiteDatabase db){
        try(android.database.Cursor c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='native_sync_outbox'",null)){
            return c.moveToFirst();
        }
    }
    static boolean conflictJournalPresent(SQLiteDatabase db){
        try(android.database.Cursor c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='native_sync_conflict_reviews'",null)){return c.moveToFirst();}
    }
    static boolean closureJournalPresent(SQLiteDatabase db){
        try(android.database.Cursor c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='native_sync_conflict_closures'",null)){return c.moveToFirst();}
    }
    static void validateBackup(SQLiteDatabase db){
        if(db.getVersion()>=25&&!closureJournalPresent(db))throw new IllegalStateException("Missing conflict closure journal");
        if(closureJournalPresent(db)){
            try(android.database.Cursor c=db.rawQuery("SELECT c.reason,c.recorded_at,r.recorded_at FROM native_sync_conflict_closures c LEFT JOIN native_sync_conflict_reviews r ON r.sequence=c.sequence",null)){
                while(c.moveToNext()){
                    String reason=c.getString(0);
                    if(reason==null||reason.trim().isEmpty()||reason.length()>500||c.getString(2)==null)throw new IllegalStateException("Invalid conflict closure reference");
                    try{SyncRequestEncoder.quote(reason);if(java.time.Instant.parse(c.getString(1)).isBefore(java.time.Instant.parse(c.getString(2))))throw new IllegalArgumentException("Closure precedes review");}
                    catch(RuntimeException ex){throw new IllegalStateException("Invalid conflict closure record",ex);}
                }
            }
        }
        if(db.getVersion()>=24&&!conflictJournalPresent(db))throw new IllegalStateException("Missing conflict review journal");
        if(conflictJournalPresent(db)){
            try(android.database.Cursor c=db.rawQuery("SELECT r.note,r.recorded_at FROM native_sync_conflict_reviews r LEFT JOIN native_sync_outbox o ON o.sequence=r.sequence WHERE o.sequence IS NULL OR o.state<>'conflict' OR o.version<>2",null)){
                if(c.moveToFirst())throw new IllegalStateException("Invalid conflict review reference");
            }
            try(android.database.Cursor c=db.rawQuery("SELECT note,recorded_at FROM native_sync_conflict_reviews",null)){
                while(c.moveToNext()){
                    String note=c.getString(0);
                    if(note==null||note.trim().isEmpty()||note.length()>500)throw new IllegalStateException("Invalid conflict review note");
                    try{SyncRequestEncoder.quote(note);java.time.Instant.parse(c.getString(1));}catch(RuntimeException ex){throw new IllegalStateException("Invalid conflict review record",ex);}
                }
            }
        }
        if(!present(db))return;
        try(android.database.Cursor c=db.rawQuery(BACKUP_INVALID,null)){
            if(c.moveToFirst())throw new IllegalStateException("Backup sync state is invalid");
        }
    }
    static void requireRestoreReady(SQLiteDatabase db){
        if(!present(db))return;
        try(android.database.Cursor c=db.rawQuery(BACKUP_HISTORY,null)){
            if(c.moveToFirst())throw new IllegalStateException("Sync history requires reconciliation before restore");
        }
    }
    static void install(SQLiteDatabase db){
        if(!db.inTransaction())throw new IllegalStateException("Outbox migration requires transaction");
        db.execSQL(TABLE);db.execSQL(INDEX);db.execSQL(INSERT_GUARD);
        db.execSQL(UPDATE_GUARD);db.execSQL(DELETE_GUARD);
    }
}
