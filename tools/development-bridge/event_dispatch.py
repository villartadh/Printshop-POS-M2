"""Synthetic checkpoint notification orchestration; no enabled live transport."""
from datetime import datetime, timezone
from checkpoint_validation import validate_checkpoint
from ci_checkpoint import checkpoint, REQUIRED
from consumption_policy import BRIDGE_ID
import hashlib
import json
from event_verification import signed_body


def dispatch_checkpoint(store, ledger, *, principal, identity, generation,
                        raw, sha, observe_github, secret_lookup, transport,
                        occurred_at, signing_time):
    # Trusted host adapters only; observations cannot come from event payloads.
    record = validate_checkpoint(raw, sha)
    observed_head, runs = observe_github()
    # Notifications report terminal results, not permission to advance.
    # Include the bridge attempt in the identity so its reruns are distinct.
    if observed_head != sha or checkpoint(sha, runs) != record:
        return "not_admitted"
    if any(g["state"] not in ("passed", "failed", "blocked")
           for g in record["gates"].values()):
        return "not_admitted"
    terminal = ("success", "failure", "cancelled", "timed_out", "action_required",
                "neutral", "skipped", "stale", "startup_failure")
    conclusions = {}
    for name, gate in record["gates"].items():
        matches = [r for r in runs if r.get("head_sha") == sha
                   and r.get("workflow_id") == REQUIRED[name]
                   and r.get("event") == "pull_request"
                   and r.get("id") == gate["run_id"]
                   and r.get("run_attempt") == gate["attempt"]]
        if not matches or matches[0].get("conclusion") not in terminal:
            return "not_admitted"
        conclusions[name] = matches[0]["conclusion"]
    bridge = [r for r in runs if r.get("head_sha") == sha
              and r.get("workflow_id") == BRIDGE_ID and r.get("event") == "pull_request"]
    if not bridge:
        return "not_admitted"
    if any(type(r.get("id")) is not int or r["id"] <= 0 or
           type(r.get("run_attempt")) is not int or r["run_attempt"] <= 0 for r in bridge):
        raise ValueError("Malformed bridge run")
    latest_key = max((r["id"], r["run_attempt"]) for r in bridge)
    latest = [r for r in bridge if (r["id"], r["run_attempt"]) == latest_key]
    if len({(r.get("status"), r.get("conclusion")) for r in latest}) != 1:
        raise ValueError("Conflicting bridge attempt")
    result = latest[0]
    conclusion = result.get("conclusion")
    if result.get("status") != "completed" or conclusion not in terminal:
        return "not_admitted"
    bridge_gate = {"run_id": latest_key[0], "attempt": latest_key[1],
                   "conclusion": conclusion}
    all_passed = conclusion == "success" and record["decision"] == "review"
    row = store.observe(principal, identity)
    if not row or row["state"] != "verified" or row["generation"] != generation or row["event"] != "ci_completed":
        return "not_subscribed"
    secret = secret_lookup(principal, row["secret_ref"])
    if not isinstance(secret,str) or not secret:
        return "key_unavailable"
    if type(occurred_at) is not int or type(signing_time) is not int or not 0 <= occurred_at <= signing_time:
        raise ValueError("Invalid event time")
    event_id = hashlib.sha256(json.dumps(
        [record["event_key"], conclusions, bridge_gate], sort_keys=True,
        separators=(",", ":")).encode()).hexdigest()
    payload = {"eventId":event_id,"name":"ci_completed",
               "timestamp":datetime.fromtimestamp(occurred_at,timezone.utc).isoformat(),
               "data":{"checkpoint":record,"conclusions":conclusions,"bridge":bridge_gate,
                       "all_passed":all_passed,"authorizes_write":False},"cursor":None}
    body, headers = signed_body(identity,event_id,secret,signing_time,payload)
    claim = ledger.reserve(principal,identity,generation,event_id,body)
    if claim is None:
        return "not_reserved"
    # Best-effort revocation observation, not an atomic network fence.
    latest = store.observe(principal,identity)
    if latest != row:
        ledger.finish(principal,identity,event_id,claim,False)
        return "uncertain"
    try:
        status, _ = transport(row["callback"],body,headers)
        accepted = type(status) is int and 200 <= status < 300
    except Exception:
        accepted = False
    if not ledger.finish(principal,identity,event_id,claim,accepted):
        return "uncertain"
    return "accepted" if accepted else "uncertain"
