"""Synthetic checkpoint notification orchestration; no enabled live transport."""
from datetime import datetime, timezone
from checkpoint_validation import validate_checkpoint
from consumption_policy import assess
from event_verification import signed_body


def dispatch_checkpoint(store, ledger, *, principal, identity, generation,
                        raw, sha, observe_github, secret_lookup, transport,
                        occurred_at, signing_time):
    # Trusted host adapters only; observations cannot come from event payloads.
    record = validate_checkpoint(raw, sha)
    observed_head, runs = observe_github()
    admission = assess(raw, sha, observed_head, runs, require_bridge=True)
    if admission != "review_candidate":
        return "not_admitted"
    row = store.observe(principal, identity)
    if not row or row["state"] != "verified" or row["generation"] != generation or row["event"] != "ci_completed":
        return "not_subscribed"
    secret = secret_lookup(principal, row["secret_ref"])
    if not isinstance(secret,str) or not secret:
        return "key_unavailable"
    if type(occurred_at) is not int or type(signing_time) is not int or not 0 <= occurred_at <= signing_time:
        raise ValueError("Invalid event time")
    event_id = record["event_key"]
    payload = {"eventId":event_id,"name":"ci_completed",
               "timestamp":datetime.fromtimestamp(occurred_at,timezone.utc).isoformat(),
               "data":record,"cursor":None}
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
