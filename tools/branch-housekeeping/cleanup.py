"""Owner-approved, exact-SHA branch housekeeping. No development ref writes."""
import json
import os
import re
import subprocess
import sys
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import quote, urlencode
from urllib.request import Request, urlopen

REPO = "villartadh/Printshop-POS-M2"
LANE = "maintenance/branch-housekeeping"
GATES = {"software": 429885109, "android": 431215336, "bridge": 433543295}
REQUIRED = {"software", "android"}

DEC07_FEATURE_ALLOWLIST = frozenset({
    "feature/windows-preview-backup-restore",
    "feature/milestone-4-unified-ui-batch",
    "feature/milestone-5-consolidated-acceptance",
    "fix/pilot-audit-job-financial-integrity",
    "security/portable-startup-integrity",
    "feature/android-paired-collections",
    "feature/android-paired-document-pricing",
    "feature/android-pairing-diagnostics",
    "feature/audit-repairs",
    "feature/catalog-bulk-pricing",
    "feature/catalog-service-copy",
    "feature/date-scoped-sales-overview",
    "feature/document-print-pricing",
    "feature/document-sale-restart",
    "feature/early-inventory-reorder-warnings",
    "feature/equipment-checklist",
    "feature/financial-dashboard-revenue-trend",
    "feature/group-identical-cart-services",
    "feature/inventory-demand",
    "feature/milestone-4-native-android-checkout",
    "feature/milestone-4-native-service-pricing",
    "feature/milestone-4-touch-checkout",
    "feature/multiple-service-consumables",
    "feature/paired-cashier-sale",
    "feature/paired-customer-balance",
    "feature/paired-sale-reconciliation",
    "feature/print-loyalty-card-and-lookup",
    "feature/quick-print-estimate",
    "feature/receipt-reversal-review",
    "feature/sales-ledger-parity",
    "feature/service-custom-options",
    "feature/service-template-starters",
    "feature/supplier-csv-import",
    "feature/weighted-inventory-reorder",
    "feature/windows-android-pairing",
    "feature/windows-clean-header",
    "feature/windows-desktop-window",
    "feature/windows-pairing-preflight",
})


def guard(ok, message):
    if not ok:
        raise RuntimeError(message)


def valid_sha(value):
    return isinstance(value, str) and re.fullmatch(r"[0-9a-f]{40}", value) is not None


def valid_branch(name):
    # Customer sync joined the integrated native product branches.
    return isinstance(name, str) and (name in DEC07_FEATURE_ALLOWLIST or name == "feature/customer-sync" or
                                      re.fullmatch(r"feature/native-[a-z0-9]+(?:-[a-z0-9]+)*", name) is not None)


def validate_plan(plan):
    guard(plan.get("repository") == REPO and plan.get("version") == 1, "Invalid plan identity")
    guard(plan.get("apply") is True, "Explicit apply approval missing")
    guard(isinstance(plan.get("branches"), list) and 0 < len(plan["branches"]) <= 40, "Invalid target count")
    names = set()
    for item in plan["branches"]:
        name = item.get("name")
        guard(valid_branch(name) and name not in names, "Invalid or duplicate target branch")
        names.add(name)
    for item in [plan["develop"], *plan["branches"]]:
        guard(valid_sha(item.get("sha")), "Invalid recovery SHA")
        gates = item.get("gates", {})
        guard(isinstance(gates, dict) and REQUIRED <= set(gates) <= set(GATES), "Missing or unknown acceptance gate")
        guard(all(type(v) is int and v > 0 for v in gates.values()), "Invalid workflow run identity")


def api(path, params=None, body=None, missing=False):
    url = "https://api.github.com/repos/" + REPO + "/" + path
    if params:
        url += "?" + urlencode(params)
    payload = None if body is None else json.dumps(body).encode()
    req = Request(url, data=payload, headers={
        "Authorization": "Bearer " + os.environ["GH_TOKEN"],
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "Printshop-POS-M2-housekeeping",
        "Content-Type": "application/json",
    })
    try:
        with urlopen(req, timeout=30) as response:
            return json.load(response)
    except HTTPError as exc:
        if missing and exc.code == 404:
            return None
        raise RuntimeError(f"GitHub API rejected {path}: HTTP {exc.code}") from None


def pages(path, params, key=None):
    for page in range(1, 11):
        result = api(path, {**params, "per_page": 100, "page": page})
        rows = result if key is None else result[key]
        guard(isinstance(rows, list), "Invalid paginated response")
        yield from rows
        if len(rows) < 100:
            return
    raise RuntimeError("Pagination safety limit reached")


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


def tip(name):
    ref = "refs/heads/" + name
    result = git("ls-remote", "--refs", "origin", ref)
    if not result:
        return None
    parts = result.split()
    guard(len(parts) == 2 and parts[1] == ref and valid_sha(parts[0]), "Ambiguous remote ref")
    return parts[0]


def branch(name):
    return api("branches/" + quote(name, safe=""), missing=True)


def context():
    guard(os.environ.get("GITHUB_REPOSITORY") == REPO, "Unexpected repository")
    guard(os.environ.get("GITHUB_REF") == "refs/heads/" + LANE, "Unexpected execution branch")
    guard(os.environ.get("GITHUB_EVENT_NAME") == "push", "Only trusted push events allowed")
    guard(os.environ.get("GITHUB_API_URL") == "https://api.github.com", "Unexpected API host")
    guard(git("remote", "get-url", "origin") in ("https://github.com/" + REPO, "https://github.com/" + REPO + ".git"), "Unexpected remote URL")
    sha = os.environ.get("GITHUB_SHA")
    guard(valid_sha(sha) and git("rev-parse", "HEAD") == sha and tip(LANE) == sha, "Stale housekeeping workflow")


def gate_is_green(run, sha, workflow, name, integration):
    return (run.get("head_sha") == sha and run.get("workflow_id") == workflow
            and run.get("head_repository", {}).get("full_name") == REPO
            and run.get("status") == "completed" and run.get("conclusion") == "success"
            and run.get("head_branch") in (name, "develop")
            and (not integration or (run.get("head_branch") == "develop" and run.get("event") in ("push", "workflow_dispatch"))))


def check_gates(item, name, integration=False):
    for kind, run_id in item["gates"].items():
        workflow = GATES[kind]
        # The exact workflow listing supplies the run identity, current attempt and conclusion.
        matches = list(pages(f"actions/workflows/{workflow}/runs", {"head_sha": item["sha"]}, "workflow_runs"))
        guard(bool(matches), f"{name}: no exact-head workflow runs")
        # A develop push can also trigger a separate PR against main on the same SHA.
        # The integration record must match the newest develop integration run.
        if integration:
            matches = [r for r in matches if r.get("head_branch") == "develop"
                       and r.get("event") in ("push", "workflow_dispatch")]
            guard(bool(matches), "No develop integration run for the expected SHA")
        latest = max(matches, key=lambda x: (x["run_number"], x.get("run_attempt", 1)))
        guard(latest.get("id") == run_id and gate_is_green(latest, item["sha"], workflow, name, integration), f"{name}: newer or non-green {kind} attempt")


def check_develop(plan):
    context()
    expected = plan["develop"]["sha"]
    current = branch("develop")
    guard(current is not None and current["commit"]["sha"] == expected and tip("develop") == expected, "Develop changed; prepare a fresh accepted plan")
    check_gates(plan["develop"], "develop", integration=True)


def eligible(plan, item):
    name, expected = item["name"], item["sha"]
    info, actual = branch(name), tip(name)
    if info is None and actual is None:
        return False  # idempotent: already absent
    guard(info is not None and actual == expected and info["commit"]["sha"] == expected, f"{name}: changed or inconsistent ref")
    guard(info.get("protected") is False, f"{name}: protected or unknown branch protection")
    for pr in pages("pulls", {"state": "open"}):
        guard(name not in (pr["head"]["ref"], pr["base"]["ref"]), f"{name}: open PR dependency #{pr['number']}")
    for run in pages("actions/runs", {"branch": name}, "workflow_runs"):
        guard(run.get("status") == "completed", f"{name}: unfinished workflow {run.get('id')}")
    comparison = api("compare/" + expected + "..." + plan["develop"]["sha"], {"per_page": 1})
    guard(comparison.get("behind_by") == 0 and comparison.get("merge_base_commit", {}).get("sha") == expected and comparison.get("status") in ("ahead", "identical"), f"{name}: unique commits or ancestry unproven")
    check_gates(item, name)
    return True


def record(message):
    print(message, flush=True)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
            out.write(message + "\n\n")


def audit(message):
    response = api("issues/14/comments", body={"body": message})
    guard(isinstance(response.get("id"), int), "Durable audit comment not confirmed")
    record(message)


def execute(plan, apply=False):
    validate_plan(plan)
    check_develop(plan)
    selected = []
    for item in plan["branches"]:
        if eligible(plan, item):
            selected.append(item)
            record(f"Eligible: {item['name']} @ {item['sha']}")
        else:
            record(f"Already absent: {item['name']} @ {item['sha']}")
    if not apply or not selected:
        return
    guard(os.environ.get("HOUSEKEEPING_APPLY") == "1", "Write-job authorization missing")
    run_url = "https://github.com/" + REPO + "/actions/runs/" + os.environ["GITHUB_RUN_ID"]
    recovery = "\n".join(f"- `{i['name']}` `{i['sha']}`" for i in selected)
    audit(f"Branch housekeeping approved exact recovery plan. Verified develop: `{plan['develop']['sha']}`. [CI run]({run_url}).\n{recovery}")
    for item in selected:
        name, expected = item["name"], item["sha"]
        check_develop(plan)
        if not eligible(plan, item):
            record(f"Already absent at final check: {name}")
            continue
        # Explicit lease applies only to this deletion, never to an update or history rewrite.
        ref = "refs/heads/" + name
        git("push", "--porcelain", "--force-with-lease=" + ref + ":" + expected, "origin", ":" + ref)
        guard(tip(name) is None and branch(name) is None, f"{name}: deletion read-back not confirmed; reconcile before retrying")
        audit(f"Deleted and verified absent: `{name}`. Recovery SHA `{expected}`; verified develop `{plan['develop']['sha']}`. [CI run]({run_url}).")
    check_develop(plan)
    guard(all(tip(i["name"]) is None for i in selected), "Cleanup final read-back failed")
    record("HOUSEKEEPING_VERIFIED")


if __name__ == "__main__":
    guard(len(sys.argv) == 2 and sys.argv[1] in ("preview", "apply"), "Specify preview or apply")
    plan_path = Path(__file__).with_name("plan.json")
    execute(json.loads(plan_path.read_text(encoding="utf-8")), apply=sys.argv[1] == "apply")
