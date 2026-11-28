import tempfile
import unittest
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
from subscription_store import SubscriptionStore
from delivery_ledger import DeliveryLedger


class DeliveryLedgerTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path=Path(tmp.name)/"synthetic.db"
        self.store=SubscriptionStore(self.path)
        self.row=self.store.begin("owner","https://callback.example/cb","ci_completed","ref")
        self.id=self.row["id"]
        self.ledger=DeliveryLedger(self.store)

    def reserve(self, body=b"event", generation=2, principal="owner"):
        return self.ledger.reserve(principal,self.id,generation,"evt_1",body)

    def verify(self):
        self.assertTrue(self.store.record_verified("owner",self.id,1))

    def test_pending_wrong_principal_and_generation(self):
        self.assertIsNone(self.reserve(generation=1))
        self.verify()
        self.assertIsNone(self.reserve(principal="other"))
        self.assertIsNone(self.reserve(generation=1))

    def test_concurrent_reservation(self):
        self.verify()
        with ThreadPoolExecutor(max_workers=4) as pool:
            results=list(pool.map(lambda _:self.reserve(),range(8)))
        self.assertEqual(sum(x is not None for x in results),1)

    def test_restart_no_replay_after_ambiguous_crash(self):
        self.verify()
        self.assertIsNotNone(self.reserve())
        self.ledger=DeliveryLedger(SubscriptionStore(self.path))
        self.assertIsNone(self.reserve())
        with self.assertRaisesRegex(ValueError,"conflict"):
            self.reserve(b"different")

    def test_finish_is_owner_scoped_and_terminal(self):
        self.verify()
        claim=self.reserve()
        self.assertFalse(self.ledger.finish("other",self.id,"evt_1",claim,True))
        self.assertFalse(self.ledger.finish("owner",self.id,"evt_1","bad",True))
        self.assertTrue(self.ledger.finish("owner",self.id,"evt_1",claim,False))
        self.assertFalse(self.ledger.finish("owner",self.id,"evt_1",claim,True))
        self.assertIsNone(self.reserve())

    def test_revoked_subscription_never_reserves(self):
        self.verify()
        self.assertTrue(self.store.revoke("owner",self.id,2))
        self.assertIsNone(self.reserve(generation=3))

    def test_accepted_is_terminal(self):
        self.verify()
        claim=self.reserve()
        self.assertTrue(self.ledger.finish("owner",self.id,"evt_1",claim,True))
        self.assertIsNone(self.reserve())
