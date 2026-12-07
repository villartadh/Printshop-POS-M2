import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock
from ci_checkpoint import checkpoint, REQUIRED
from consumption_policy import BRIDGE_ID
from subscription_store import SubscriptionStore
from delivery_ledger import DeliveryLedger
from event_dispatch import dispatch_checkpoint


class DispatchTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.store=SubscriptionStore(Path(tmp.name)/"test.db")
        self.row=self.store.begin("owner","https://callback.example/cb","ci_completed","ref")
        self.store.record_verified("owner",self.row["id"],1)
        self.ledger=DeliveryLedger(self.store)
        self.sha="a"*40
        self.runs=[{"head_sha":self.sha,"workflow_id":wid,"event":"pull_request",
                    "id":wid,"run_attempt":1,"status":"completed","conclusion":"success"}
                   for wid in list(REQUIRED.values())+[BRIDGE_ID]]
        self.raw=json.dumps(checkpoint(self.sha,self.runs)).encode()
        self.observe=Mock(return_value=(self.sha,self.runs))
        self.keys=Mock(return_value="whsec_c3ludGhldGlj")
        self.transport=Mock(return_value=(200,b"{}"))

    def dispatch(self,**overrides):
        args=dict(principal="owner",identity=self.row["id"],generation=2,
                  raw=self.raw,sha=self.sha,observe_github=self.observe,
                  secret_lookup=self.keys,transport=self.transport,
                  occurred_at=100,signing_time=101)
        args.update(overrides)
        return dispatch_checkpoint(self.store,self.ledger,**args)

    def test_signed_notification_and_replay(self):
        self.assertEqual(self.dispatch(),"accepted")
        self.assertEqual(self.dispatch(signing_time=102),"not_reserved")
        self.transport.assert_called_once()
        _,body,headers=self.transport.call_args.args
        event=json.loads(body)
        self.assertEqual(event["eventId"],headers["webhook-id"])
        self.assertEqual(event["data"]["checkpoint"],json.loads(self.raw))
        self.assertTrue(event["data"]["all_passed"])
        self.assertFalse(event["data"]["authorizes_write"])
        self.assertEqual(event["name"],"ci_completed")

    def test_stale_head_never_dispatches(self):
        self.observe.return_value=("b"*40,self.runs)
        self.assertEqual(self.dispatch(),"not_admitted")
        self.transport.assert_not_called()

    def test_missing_bridge_never_dispatches(self):
        self.observe.return_value=(self.sha,[r for r in self.runs if r["workflow_id"]!=BRIDGE_ID])
        self.assertEqual(self.dispatch(),"not_admitted")
        self.transport.assert_not_called()

    def test_wrong_principal_never_dispatches(self):
        self.assertEqual(self.dispatch(principal="other"),"not_subscribed")
        self.keys.assert_not_called()

    def test_ambiguous_delivery_never_replays(self):
        self.transport.side_effect=TimeoutError()
        self.assertEqual(self.dispatch(),"uncertain")
        self.assertEqual(self.dispatch(),"not_reserved")
        self.transport.assert_called_once()

    def test_non_success_is_uncertain(self):
        self.transport.return_value=(503,b"")
        self.assertEqual(self.dispatch(),"uncertain")
        self.assertEqual(self.dispatch(),"not_reserved")

    def test_terminal_failure_is_reported_without_write_authority(self):
        self.runs[0]["conclusion"]="failure"
        self.raw=json.dumps(checkpoint(self.sha,self.runs)).encode()
        self.assertEqual(self.dispatch(),"accepted")
        data=json.loads(self.transport.call_args.args[1])["data"]
        self.assertFalse(data["all_passed"])
        self.assertFalse(data["authorizes_write"])
        self.assertEqual(data["checkpoint"]["decision"],"diagnose")

    def test_bridge_failure_and_retry_have_distinct_event_ids(self):
        self.runs[-1]["conclusion"]="failure"
        self.assertEqual(self.dispatch(),"accepted")
        first=json.loads(self.transport.call_args.args[1])
        self.assertFalse(first["data"]["all_passed"])
        self.runs[-1].update(run_attempt=2,conclusion="success")
        self.assertEqual(self.dispatch(),"accepted")
        second=json.loads(self.transport.call_args.args[1])
        self.assertNotEqual(first["eventId"],second["eventId"])
        self.assertTrue(second["data"]["all_passed"])

    def test_cancelled_gate_is_reported_not_passed(self):
        self.runs[0]["conclusion"]="cancelled"
        self.raw=json.dumps(checkpoint(self.sha,self.runs)).encode()
        self.assertEqual(self.dispatch(),"accepted")
        self.assertFalse(json.loads(self.transport.call_args.args[1])["data"]["all_passed"])

    def test_pending_gate_suppresses_notification(self):
        self.runs[0].update(status="in_progress",conclusion=None)
        self.raw=json.dumps(checkpoint(self.sha,self.runs)).encode()
        self.assertEqual(self.dispatch(),"not_admitted")
        self.transport.assert_not_called()

    def test_pending_bridge_suppresses_notification(self):
        self.runs[-1].update(status="in_progress",conclusion=None)
        self.assertEqual(self.dispatch(),"not_admitted")
        self.transport.assert_not_called()

    def test_conflicting_bridge_attempt_rejected(self):
        self.runs.append(dict(self.runs[-1],conclusion="failure"))
        with self.assertRaises(ValueError):
            self.dispatch()
        self.transport.assert_not_called()

    def test_unknown_conclusion_suppresses_notification(self):
        self.runs[0]["conclusion"]=None
        self.raw=json.dumps(checkpoint(self.sha,self.runs)).encode()
        self.assertEqual(self.dispatch(),"not_admitted")
        self.transport.assert_not_called()
