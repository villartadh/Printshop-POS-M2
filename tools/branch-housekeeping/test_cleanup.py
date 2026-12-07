import copy
import os
import unittest
from unittest.mock import patch
import cleanup as c

SHA = "a" * 40
TIP = "b" * 40
ITEM = {"name": "feature/native-test", "sha": TIP, "gates": {"software": 3, "android": 4}}
PLAN = {"version": 1, "repository": c.REPO, "apply": True,
        "develop": {"sha": SHA, "gates": {"software": 1, "android": 2}}, "branches": [ITEM]}


class SafetyTest(unittest.TestCase):
    def test_allowlist(self):
        c.validate_plan(PLAN)
        self.assertTrue(c.valid_branch("feature/milestone-4-native-service-pricing"))
        for name in ["main", "develop", "baseline/v0.9.5", "pilot/v0.9.6", "preview/windows-exe", "automation/bridge-cas-pilot", "feature/native-../main", "feature/unreviewed", "feature/milestone-4-future"]:
            p = copy.deepcopy(PLAN)
            p["branches"][0]["name"] = name
            with self.assertRaises(RuntimeError):
                c.validate_plan(p)

    def test_plan_identity(self):
        for field, value in [("repository", "other/repo"), ("apply", False), ("version", 2)]:
            p = {**PLAN, field: value}
            with self.assertRaises(RuntimeError):
                c.validate_plan(p)
        p = copy.deepcopy(PLAN)
        p["branches"][0]["gates"].pop("android")
        with self.assertRaises(RuntimeError):
            c.validate_plan(p)

    def test_preview_never_writes(self):
        with patch.object(c, "check_develop"), patch.object(c, "eligible", return_value=True), patch.object(c, "git") as git, patch.object(c, "audit") as audit, patch.object(c, "record"):
            c.execute(PLAN, apply=False)
            git.assert_not_called()
            audit.assert_not_called()

    def test_apply_needs_explicit_job(self):
        with patch.dict(os.environ, {"HOUSEKEEPING_APPLY": "0"}), patch.object(c, "check_develop"), patch.object(c, "eligible", return_value=True), patch.object(c, "git") as git, patch.object(c, "audit") as audit, patch.object(c, "record"):
            with self.assertRaises(RuntimeError):
                c.execute(PLAN, apply=True)
            git.assert_not_called()
            audit.assert_not_called()

    def test_branch_guards(self):
        good = {"commit": {"sha": TIP}, "protected": False}
        comparison = {"behind_by": 0, "merge_base_commit": {"sha": TIP}, "status": "ahead"}
        with patch.object(c, "branch", return_value=good) as branch, patch.object(c, "tip", return_value=TIP) as tip, patch.object(c, "pages", return_value=[]) as pages, patch.object(c, "api", return_value=comparison) as api, patch.object(c, "check_gates"):
            self.assertTrue(c.eligible(PLAN, ITEM))
            tip.return_value = SHA
            with self.assertRaises(RuntimeError):
                c.eligible(PLAN, ITEM)
            tip.return_value = TIP
            branch.return_value = {**good, "protected": True}
            with self.assertRaises(RuntimeError):
                c.eligible(PLAN, ITEM)
            branch.return_value = good
            pages.return_value = [{"head": {"ref": "other"}, "base": {"ref": ITEM["name"]}, "number": 5}]
            with self.assertRaises(RuntimeError):
                c.eligible(PLAN, ITEM)
            pages.side_effect = [[], [{"id": 9, "status": "in_progress"}]]
            with self.assertRaises(RuntimeError):
                c.eligible(PLAN, ITEM)
            pages.side_effect = None
            pages.return_value = []
            api.return_value = {**comparison, "behind_by": 1}
            with self.assertRaises(RuntimeError):
                c.eligible(PLAN, ITEM)
            branch.return_value = None
            tip.return_value = None
            self.assertFalse(c.eligible(PLAN, ITEM))

    def test_push_and_pr_runs_share_a_commit(self):
        def run(number, event, conclusion="success"):
            return {"id": number, "run_number": number, "head_sha": SHA,
                    "workflow_id": c.GATES["software"], "head_repository": {"full_name": c.REPO},
                    "head_branch": "develop", "event": event, "status": "completed", "conclusion": conclusion}
        push, pr = run(30, "push"), run(31, "pull_request")
        item = {"sha": SHA, "gates": {"software": 30}}
        with patch.object(c, "api", return_value=push), patch.object(c, "pages", return_value=[pr, push]):
            c.check_gates(item, "develop", integration=True)
        with patch.object(c, "api", return_value=push), patch.object(c, "pages", return_value=[run(32, "push", "failure"), pr, push]):
            with self.assertRaises(RuntimeError):
                c.check_gates(item, "develop", integration=True)

    def test_green_gate(self):
        run = {"head_sha": SHA, "workflow_id": c.GATES["software"], "head_repository": {"full_name": c.REPO}, "status": "completed", "conclusion": "success", "head_branch": "develop", "event": "push"}
        self.assertTrue(c.gate_is_green(run, SHA, c.GATES["software"], "develop", True))
        for field, value in [("head_sha", TIP), ("status", "in_progress"), ("conclusion", "failure"), ("head_branch", ITEM["name"]), ("event", "pull_request")]:
            self.assertFalse(c.gate_is_green({**run, field: value}, SHA, c.GATES["software"], "develop", True))


if __name__ == "__main__":
    unittest.main()
