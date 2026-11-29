"""Execute production Android outbox DDL on isolated real SQLite."""
import re
import sqlite3
import tempfile
from pathlib import Path

source = Path(__file__).resolve().parents[1] / "app/src/main/java/ph/printshop/pos/SyncOutboxSchema.java"
sql = dict(re.findall(r'static final String (\w+) = """(.*?)""";', source.read_text(), re.S))
checks = 0

def check(value):
    global checks
    checks += 1
    assert value, f"outbox check {checks}"

def reject(db, query, args=()):
    global checks
    checks += 1
    try:
        db.execute(query, args)
    except sqlite3.IntegrityError:
        return
    raise AssertionError(f"unexpected acceptance {checks}")

insert = """INSERT INTO native_sync_outbox(server,owner,mutation_id,item_id,hundredths,note,occurred_at)
VALUES(?,?,?,?,?,?,?)"""
row = ("https://pos.example","owner","m1","sku",125,"","2026-11-28T05:00:00Z")
with tempfile.TemporaryDirectory() as directory:
    path = Path(directory) / "outbox.db"
    db = sqlite3.connect(path)
    with db:
        for key in ("TABLE","INDEX","INSERT_GUARD","UPDATE_GUARD","DELETE_GUARD"):
            db.execute(sql[key])
        db.execute(insert,row)
        reject(db,insert,row)
        reject(db,insert.replace("INSERT","INSERT OR REPLACE"),(*row[:4],999,*row[5:]))
        reject(db,insert.replace("INSERT","INSERT OR REPLACE").replace("(server,","(sequence,server,").replace("VALUES(","VALUES(1,"),(*row[:2],"different",*row[3:]))
        reject(db,insert,(*row[:4],0,*row[5:]))
        reject(db,insert,(*row[:4],1.5,*row[5:]))
        reject(db,insert,(*row[:4],100000000001,*row[5:]))
        db.execute(insert,(row[0],"other",*row[2:]))
        db.execute(insert,("https://other.example",*row[1:]))
        check(len(db.execute(sql["PENDING"],row[:2]).fetchall())==1)
        reject(db,"UPDATE native_sync_outbox SET hundredths=999")
        reject(db,"UPDATE native_sync_outbox SET state='acknowledged'")
        reject(db,"UPDATE native_sync_outbox SET state='acknowledged',version=2,owner='other2'")
        reject(db,"DELETE FROM native_sync_outbox")
        reject(db,insert.replace("occurred_at)","occurred_at,state)").replace("?,?,?,?,?,?,?","?,?,?,?,?,?,?,?"),(*row,"acknowledged"))
    db.close()
    db=sqlite3.connect(path)
    with db:
        pending=db.execute(sql["PENDING"],row[:2]).fetchall()
        check(len(pending)==1 and pending[0][1]=="m1" and pending[0][-1]==1)
        db.execute("UPDATE native_sync_outbox SET state='acknowledged',version=2 WHERE sequence=? AND version=1",(pending[0][0],))
        check(db.execute(sql["PENDING"],row[:2]).fetchall()==[])
        reject(db,"UPDATE native_sync_outbox SET state='pending',version=3 WHERE sequence=?",(pending[0][0],))
        check(len(db.execute(sql["PENDING"],(row[0],"other")).fetchall())==1)
        for n in range(51):
            db.execute(insert,(*row[:2],f"m{n+2}",*row[3:]))
        selected=db.execute(sql["PENDING"],row[:2]).fetchall()
        check(len(selected)==50 and selected[0][1]=="m2" and selected[-1][1]=="m51")
        db.execute("UPDATE native_sync_outbox SET state='conflict',version=2 WHERE sequence=? AND version=1",(selected[0][0],))
        check(db.execute(sql["PENDING"],row[:2]).fetchall()[0][1]=="m3")
    # Exercise the production exact-row SQL and transaction rollback when a later
    # row is stale. Binding strings matches Android rawQuery/SQLiteStatement.
    def args(entry,server,owner):
        seq,mid,item,amount,note,occurred,version=entry
        return tuple(map(str,(seq,server,owner,mid,version,item,amount,note,occurred)))
    entries=db.execute(sql["PENDING"],row[:2]).fetchall()
    a,b=entries[:2]
    aa,bb=args(a,*row[:2]),args(b,*row[:2])
    check(len(db.execute(sql["EXACT"],aa).fetchall())==1)
    wrong=list(aa);wrong[2]="other"
    check(db.execute(sql["EXACT"],wrong).fetchall()==[])
    wrong=list(aa);wrong[6]="999"
    check(db.execute(sql["EXACT"],wrong).fetchall()==[])
    with db:
        check(db.execute(sql["TRANSITION"],("conflict",*bb)).rowcount==1)
    try:
        with db:
            check(db.execute(sql["TRANSITION"],("acknowledged",*aa)).rowcount==1)
            if db.execute(sql["EXACT"],bb).fetchone() is None:
                raise RuntimeError("stale batch")
            raise AssertionError("stale row accepted")
    except RuntimeError:
        pass
    check(db.execute(sql["EXACT"],aa).fetchone() is not None)
    with db:
        check(db.execute(sql["TRANSITION"],("acknowledged",*aa)).rowcount==1)
        check(db.execute(sql["TRANSITION"],("acknowledged",*aa)).rowcount==0)
    check(db.execute(sql["EXACT"],aa).fetchone() is None)
    # Simulate backup snapshot order: copy trusted rows before installing triggers,
    # preserve terminal history, and reject replay/erasure even if no pending rows.
    snapshot=sqlite3.connect(":memory:")
    snapshot.execute(sql["TABLE"])
    check(snapshot.execute(sql["BACKUP_HISTORY"]).fetchone() is None)
    original=db.execute("SELECT * FROM native_sync_outbox ORDER BY sequence").fetchall()
    snapshot.executemany("INSERT INTO native_sync_outbox VALUES(?,?,?,?,?,?,?,?,?,?)",original)
    for key in ("INDEX","INSERT_GUARD","UPDATE_GUARD","DELETE_GUARD"):
        snapshot.execute(sql[key])
    check(snapshot.execute("SELECT * FROM native_sync_outbox ORDER BY sequence").fetchall()==original)
    check(snapshot.execute(sql["BACKUP_INVALID"]).fetchone() is None)
    check(snapshot.execute(sql["BACKUP_HISTORY"]).fetchone() is not None)
    reject(snapshot,"DELETE FROM native_sync_outbox")
    terminal=sqlite3.connect(":memory:")
    terminal.execute(sql["TABLE"])
    terminal.execute("INSERT INTO native_sync_outbox VALUES(?,?,?,?,?,?,?,?,?,?)",original[0])
    check(terminal.execute(sql["BACKUP_HISTORY"]).fetchone() is not None)
    check(terminal.execute(sql["PENDING"],row[:2]).fetchall()==[])
    # Even before triggers exist, impossible version/state combinations are rejected.
    reject(terminal,"UPDATE native_sync_outbox SET version=3")
    reject(terminal,"UPDATE native_sync_outbox SET state='pending'")
    # Defense in depth: simulate a damaged database with ignored CHECK constraints.
    terminal.execute("PRAGMA ignore_check_constraints=ON")
    terminal.execute("UPDATE native_sync_outbox SET version=7")
    check(terminal.execute(sql["BACKUP_INVALID"]).fetchone() is not None)
    terminal.close()
    snapshot.close()
    db.close()
# An additive migration must leave existing catalog data intact and roll back
# the entire schema change if a later step fails (SQLiteOpenHelper transaction).
with sqlite3.connect(":memory:") as legacy:
    legacy.execute("CREATE TABLE legacy_catalog(id TEXT PRIMARY KEY, centavos INTEGER)")
    legacy.execute("INSERT INTO legacy_catalog VALUES('synthetic',125)")
    legacy.execute("PRAGMA user_version=22")
    legacy.commit()
    try:
        with legacy:
            legacy.execute("BEGIN")
            for key in ("TABLE","INDEX","INSERT_GUARD","UPDATE_GUARD","DELETE_GUARD"):
                legacy.execute(sql[key])
            legacy.execute("PRAGMA user_version=23")
            raise RuntimeError("synthetic migration failure")
    except RuntimeError:
        pass
    check(legacy.execute("PRAGMA user_version").fetchone()==(22,))
    check(legacy.execute("SELECT name FROM sqlite_master WHERE name LIKE 'native_sync_%'").fetchall()==[])
    check(legacy.execute("SELECT * FROM legacy_catalog").fetchall()==[("synthetic",125)])
    with legacy:
        legacy.execute("BEGIN")
        for key in ("TABLE","INDEX","INSERT_GUARD","UPDATE_GUARD","DELETE_GUARD"):
            legacy.execute(sql[key])
        legacy.execute("PRAGMA user_version=23")
    check(legacy.execute("PRAGMA user_version").fetchone()==(23,))
    check(legacy.execute("SELECT * FROM legacy_catalog").fetchall()==[("synthetic",125)])
    check(legacy.execute(sql["BACKUP_HISTORY"]).fetchone() is None)
print(f"SyncOutboxSchema: {checks} SQLite checks PASS")
