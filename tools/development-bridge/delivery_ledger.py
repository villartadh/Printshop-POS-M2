"""Synthetic persistent at-most-once reservation; no network dispatch."""
import hashlib
import secrets
from contextlib import closing
from subscription_store import _token


class DeliveryLedger:
    def __init__(self, store):
        self.store = store
        with closing(store._connect()) as db, db:
            db.execute("""CREATE TABLE IF NOT EXISTS delivery_ledger (
                subscription_id TEXT NOT NULL, event_id TEXT NOT NULL,
                generation INTEGER NOT NULL, digest TEXT NOT NULL,
                claim TEXT NOT NULL, state TEXT NOT NULL
                  CHECK(state IN ('reserved','accepted','uncertain')),
                PRIMARY KEY(subscription_id,event_id))""")

    def reserve(self, principal, identity, generation, event_id, body):
        for value in (principal, identity, event_id):
            _token(value)
        if type(generation) is not int or generation < 1:
            raise ValueError("Invalid generation")
        if not isinstance(body, bytes) or not 0 < len(body) <= 262144:
            raise ValueError("Invalid event body")
        digest = hashlib.sha256(body).hexdigest()
        with closing(self.store._connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            sub = db.execute("SELECT state,generation FROM subscriptions WHERE id=? AND principal=?",
                             (identity,principal)).fetchone()
            if sub is None or sub["state"] != "verified" or sub["generation"] != generation:
                return None
            old = db.execute("SELECT digest FROM delivery_ledger WHERE subscription_id=? AND event_id=?",
                             (identity,event_id)).fetchone()
            if old:
                if old["digest"] != digest:
                    raise ValueError("Event identity payload conflict")
                return None
            claim = secrets.token_hex(32)
            db.execute("INSERT INTO delivery_ledger VALUES (?,?,?,?,?,'reserved')",
                       (identity,event_id,generation,digest,claim))
            return claim

    def finish(self, principal, identity, event_id, claim, accepted):
        for value in (principal,identity,event_id,claim):
            _token(value)
        if type(accepted) is not bool:
            raise ValueError("Explicit receipt observation required")
        with closing(self.store._connect()) as db, db:
            return db.execute("""UPDATE delivery_ledger SET state=?
                WHERE subscription_id=? AND event_id=? AND claim=? AND state='reserved'
                AND EXISTS (SELECT 1 FROM subscriptions WHERE id=? AND principal=?)""",
                ("accepted" if accepted else "uncertain",identity,event_id,claim,identity,principal)).rowcount == 1
