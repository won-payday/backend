"""Verify an immutable initial demo archive from a successful develop run.
No database access or production credentials. The isolated CI job performs restore/regression.
"""
import argparse
import hashlib
import json
import re
import subprocess
import zipfile
from pathlib import Path

# Keep both archive workflows' develop push paths aligned. Schema/source changes
# require regeneration; this conservative key is not a substitute for restore tests.
SOURCE_GLOBS = [
    ".gitattributes",
    "build.gradle*",
    "settings.gradle*",
    "gradle.properties",
    "gradle/**",
    "docs/erd/**/*.sql",
    "docs/erd/**/*.json",
    "docs/seed/**/*.sql",
    "docs/seed/**/*.json",
    "docs/seed/**/*.csv",
    "scripts/project_demo_date_v21.mjs",
    "scripts/project_seed_v21.py",
    "scripts/dev_seed_v21.py",
    "scripts/verify_demo_date_finance.py",
    "scripts/activate_demo_account.py",
    "scripts/activate_demo_accounts.py",
    "scripts/expand_expense_schedule.py",
    "scripts/expand_finance_access_request_operation.py",
    "src/main/java/**/domain/**",
    "src/main/java/**/config/**",
    "src/main/java/**/PayrollCalendar.java",
    "src/main/java/**/CompanyMatchToken.java",
    "src/main/resources/application*.yml",
    "src/main/resources/application*.yaml",
    "src/main/resources/application*.properties",
    "src/main/resources/db/**",
    "src/main/resources/schema*.sql",
    "src/main/resources/data*.sql",
    "src/main/resources/mock/**",
    "src/test/resources/fixtures/verification/v2.1/**"
]

def require(condition, message):
    if not condition:
        raise ValueError(message)

def github_path_regex(pattern):
    # Support only the positive, root-relative literal/*/** subset used by
    # both workflows. Reject unsupported syntax instead of guessing semantics.
    parts = pattern.split("/")
    require(re.fullmatch(r"[A-Za-z0-9_./*-]+", pattern)
            and all(part not in ("", ".", "..") for part in parts),
            "Unsupported GitHub path pattern: " + pattern)
    fragments = []
    for index, part in enumerate(parts):
        last = index == len(parts) - 1
        if part == "**":
            # **/ includes zero directories (e.g. docs/erd/x.sql).
            fragments.append(r".*" if last else r"(?:[^/]+/)*")
        else:
            require("**" not in part, "Unsupported GitHub path pattern: " + pattern)
            fragments.append(re.escape(part).replace(r"\*", r"[^/]*"))
            if not last:
                fragments.append("/")
    return re.compile("".join(fragments))


SOURCE_PATTERNS = tuple(github_path_regex(glob) for glob in SOURCE_GLOBS)


def data_path(path):
    return any(pattern.fullmatch(path) for pattern in SOURCE_PATTERNS)

def data_key(sha):
    tree = subprocess.check_output(["git", "ls-tree", "-r", "-z", sha])
    rows = [row for row in tree.split(b"\0") if row and data_path(row.split(b"\t", 1)[1].decode("utf-8"))]
    require(rows, "Missing data source tree")
    return hashlib.sha256(b"\0".join(sorted(rows))).hexdigest()

def sha256(payload):
    return hashlib.sha256(payload).hexdigest()

def verify_zip(payload, digest, source_sha, date, variant):
    require(digest == "sha256:" + sha256(payload), "ZIP digest mismatch")
    name = "payday-" + ("demo" if variant == "standard" else variant) + "-" + date + ".dump"
    files = {name, "COMMIT_SHA", "SHA256SUMS", "TOC.txt"}
    if variant == "pre-credit-p02":
        files.add("pending_deposit.json")
    import io
    with zipfile.ZipFile(io.BytesIO(payload)) as archive:
        entries = archive.infolist()
        require(len(entries) == len(files) and {e.filename for e in entries} == files,
                "Unexpected, duplicate or missing ZIP members")
        require(sum(e.file_size for e in entries) <= 128 * 1024 * 1024, "ZIP expanded size exceeds limit")
        content = {name: archive.read(name) for name in files}
    metadata = {"tested_commit": source_sha, "pr_head": source_sha}
    if variant == "pre-credit-p02":
        metadata["variant"] = variant
    lines = content["COMMIT_SHA"].decode("utf-8").splitlines()
    require(len(lines) == len(metadata) and set(lines) == {f"{k}={v}" for k, v in metadata.items()},
            "Archive source SHA/variant mismatch")
    checked = {name}
    if variant == "pre-credit-p02":
        checked.add("pending_deposit.json")
    expected = {f"{sha256(content[k])}  {k}" for k in checked}
    sums = content["SHA256SUMS"].decode("utf-8").splitlines()
    require(len(sums) == len(expected) and set(sums) == expected, "Payload checksum mismatch")
    require(content[name].startswith(b"PGDMP"), "Not a custom PostgreSQL archive")
    require(re.search(rb"(?m)^\d+;", content["TOC.txt"]), "Missing TOC entries")
    if variant == "pre-credit-p02":
        manifest = json.loads(Path("src/main/resources/mock/payroll/pending-deposits.json").read_text(encoding="utf-8"))
        entries = [d for d in manifest["deposits"] if d["persona"] == "P02" and d["date"] == date
                   and d["defaultForDate"] is True]
        require(len(entries) == 1 and entries[0] == json.loads(content["pending_deposit.json"]),
                "Pending deposit differs from target manifest")
    return content, name

def api(path):
    return json.loads(subprocess.check_output(["gh", "api", path]))

def main():
    p = argparse.ArgumentParser()
    p.add_argument("--repository", required=True)
    p.add_argument("--source-run", required=True)
    p.add_argument("--target", required=True)
    p.add_argument("--date", required=True, choices=["2026-12-06","2026-12-07","2026-12-08","2026-12-09","2026-12-10"])
    p.add_argument("--variant", required=True, choices=["standard","pre-credit-p02"])
    p.add_argument("--out", type=Path, required=True)
    a = p.parse_args()
    require(re.fullmatch(r"[1-9][0-9]{0,19}", a.source_run), "Invalid source run")
    require(re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", a.repository), "Invalid repository")
    require(re.fullmatch(r"[0-9a-f]{40}", a.target), "Invalid target SHA")
    require(subprocess.check_output(["git","rev-parse","HEAD"], text=True).strip() == a.target, "Target checkout mismatch")
    require(not a.out.exists(), "Output directory already exists")
    pre = a.variant == "pre-credit-p02"
    require(not pre or a.date != "2026-12-06", "No P02 pre-credit archive for this date")
    workflow = ".github/workflows/" + ("pre-credit-review.yml" if pre else "demo-date-review.yml")
    run = api(f"repos/{a.repository}/actions/runs/{a.source_run}")
    source = run["head_sha"]
    require(re.fullmatch(r"[0-9a-f]{40}", source) and str(run["id"]) == a.source_run
            and run["path"] == workflow and run["head_branch"] == "develop"
            and run["head_repository"]["full_name"] == a.repository
            and run["event"] in ("push", "workflow_dispatch") and run["status"] == "completed"
            and run["conclusion"] == "success", "Source must be a successful develop archive generation run")
    subprocess.run(["git","merge-base","--is-ancestor",source,a.target], check=True)
    key = data_key(source)
    require(key == data_key(a.target), "Schema/seed source changed: generate new archives")
    listing = api(f"repos/{a.repository}/actions/runs/{a.source_run}/artifacts?per_page=100")
    require(listing["total_count"] == len(listing["artifacts"]), "Artifact listing incomplete")
    artifact_name = "payday-" + ("pre-credit-p02" if pre else "demo") + "-" + a.date
    choices = [x for x in listing["artifacts"] if x["name"] == artifact_name]
    require(len(choices) == 1, "Expected one source artifact")
    art = choices[0]
    require(not art["expired"] and art["workflow_run"]["head_sha"] == source
            and str(art["workflow_run"]["id"]) == a.source_run
            and 0 < art["size_in_bytes"] <= 128 * 1024 * 1024
            and re.fullmatch(r"sha256:[0-9a-f]{64}", art.get("digest") or ""),
            "Expired or unverifiable artifact")
    payload = subprocess.check_output(["gh","api",f"repos/{a.repository}/actions/artifacts/{int(art['id'])}/zip"])
    require(len(payload) == art["size_in_bytes"], "ZIP size mismatch")
    content, dump = verify_zip(payload, art["digest"], source, a.date, a.variant)
    a.out.mkdir()
    for name, data in content.items():
        (a.out / name).write_bytes(data)
    evidence = {"source_commit": source, "target_commit": a.target, "data_version": key,
                "source_run": int(a.source_run), "artifact_id": art["id"], "artifact_name": artifact_name,
                "zip_digest": art["digest"], "dump_sha256": sha256(content[dump]), "date": a.date, "variant": a.variant}
    (a.out / "source.json").write_text(json.dumps(evidence, indent=2) + "\n", encoding="utf-8")
    print("SOURCE VERIFIED; isolated restore and regression still required")

if __name__ == "__main__":
    main()
