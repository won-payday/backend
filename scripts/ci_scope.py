"""Select specialist CI suites from the exact tested PR merge tree.
Only explicit, existing, narrow modifications may reduce coverage.
Unknown changes, new/deleted/renamed files, schema changes and release runs use all suites.
"""
import argparse
import os
import re
import subprocess
from pathlib import Path

from verify_demo_archive import data_path

SUITES = ("jpa", "hibernate", "seed", "dated", "pre_credit", "rolling")
ALL = frozenset(SUITES)
FINANCE = frozenset(("jpa", "dated", "pre_credit", "rolling"))
SIGNUP = frozenset(("jpa", "rolling"))
RESULT_KEYS = ("build",) + SUITES

# Human-facing documentation only, not a general Markdown exclusion.
DOCS = frozenset((
    "README.md", "docs/README.md", "docs/api/HOME_ACCOUNTS.md",
    "docs/ci/CI_SCOPE.md", "docs/seed/v2.1/demo-date/ARCHIVE_VERSIONING.md",
))
PACKAGE = "com/won/payday/"
MAIN = "src/main/java/" + PACKAGE
TEST = "src/test/java/" + PACKAGE
READ_ONLY = frozenset((
    MAIN + "account/controller/HomeBankAccountController.java",
    MAIN + "account/service/HomeBankAccountService.java",
    MAIN + "member/controller/AuthProfileController.java",
    TEST + "account/service/HomeBankAccountServiceTest.java",
    TEST + "member/controller/AuthProfileControllerTest.java",
))
SIGNUP_ONLY = frozenset(
    [MAIN + "member/service/" + name + ".java" for name in (
        "RollingSignupPack", "SignupAdmission", "SignupAvailability", "SignupCatalog",
        "SignupProvisioner", "SignupService", "SignupSqlGuard")]
    + [MAIN + "member/controller/" + name + ".java" for name in (
        "SignupAvailabilityController", "SignupController")]
    + [MAIN + "member/dto/SignupInput.java"]
    + [TEST + "member/service/" + name + ".java" for name in (
        "SignupAdmissionTest", "SignupServiceTest", "SignupSqlGuardTest",
        "SignupPostgresIntegrationTest", "RollingSignupRuntimePostgresTest",
        "RollingSignupProvisioningPostgresTest", "RollingSignupFinancialPostgresTest")]
)
FINANCE_PATH = re.compile(
    r"src/(?:main|test)/java/com/won/payday/"
    r"(?:account|ai|allocation|execution|expense|mydata|notification|payday|product|transaction)"
    r"/(?:service|controller|dto)/[A-Za-z0-9_/]+\.java"
)
SHA = re.compile(r"[0-9a-f]{40}")


def select(changes):
    if not changes:
        return ALL, "empty or unknown change set"
    selected = set()
    for status, path in changes:
        # A/D captures both sides of a rename; T/U/other statuses are also full.
        if status != "M" or data_path(path):
            return ALL, "data source or non-modification change"
        if path in DOCS:
            continue
        if path in READ_ONLY:
            selected.add("jpa")
        elif path in SIGNUP_ONLY:
            selected.update(SIGNUP)
        elif FINANCE_PATH.fullmatch(path):
            selected.update(FINANCE)
        else:
            return ALL, "shared or unclassified change"
    return frozenset(selected), "explicit narrow modification scope"


def parse_changes(raw):
    if not raw:
        return []
    if not raw.endswith(b"\0"):
        raise ValueError("Incomplete git diff")
    fields = raw[:-1].split(b"\0")
    if len(fields) % 2:
        raise ValueError("Malformed git diff")
    changes = []
    for i in range(0, len(fields), 2):
        status = fields[i].decode("ascii")
        path = fields[i + 1].decode("utf-8")
        if not re.fullmatch(r"[A-Z]", status) or not path:
            raise ValueError("Unsupported git diff entry")
        changes.append((status, path))
    return changes


def git(*args):
    return subprocess.check_output(["git", *args], stderr=subprocess.DEVNULL)


def plan(event, base_ref, target, base, head):
    if not SHA.fullmatch(target) or git("rev-parse", "HEAD").decode().strip() != target:
        # Never produce a PASS for tests on a different checkout.
        raise ValueError("Target checkout mismatch")
    if event != "pull_request" or base_ref != "develop":
        return ALL, "release or explicitly requested full review"
    try:
        if not SHA.fullmatch(base) or not SHA.fullmatch(head):
            return ALL, "missing PR SHA"
        parents = git("rev-list", "--parents", "-n", "1", target).decode().split()
        if parents != [target, base, head]:
            return ALL, "PR merge parents do not match event"
        raw = git("diff", "--name-status", "-z", "--no-renames", "--no-ext-diff",
                  base, target, "--")
        return select(parse_changes(raw))
    except (OSError, subprocess.SubprocessError, ValueError):
        return ALL, "diff could not be classified; full review"


def verify_gate(plan_result, expected, actual):
    if plan_result != "success":
        raise ValueError("CI planning did not succeed")
    for key in RESULT_KEYS:
        wanted = expected.get(key)
        result = actual.get(key)
        if wanted not in ("true", "false"):
            raise ValueError("Missing/invalid CI scope output: " + key)
        required_result = "success" if wanted == "true" else "skipped"
        if result != required_result:
            raise ValueError(f"Unexpected {key} result: {result}; expected {required_result}")


def write_summary(message):
    print(message)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as summary:
            summary.write(message + "\n")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=("plan", "gate"))
    args = parser.parse_args()
    if args.mode == "gate":
        verify_gate(os.environ.get("PLAN_RESULT"),
                    {key: os.environ.get("EXPECT_" + key.upper()) for key in RESULT_KEYS},
                    {key: os.environ.get("RESULT_" + key.upper()) for key in RESULT_KEYS})
        write_summary("Specialist CI scope gate PASS (required jobs succeeded; excluded jobs skipped)")
        return
    target = os.environ["TARGET_SHA"]
    event = os.environ["GITHUB_EVENT_NAME"]
    selected, reason = plan(event, os.environ.get("BASE_REF", ""), target,
                            os.environ.get("BASE_SHA", ""), os.environ.get("HEAD_SHA", ""))
    selected = set(selected)
    if event == "workflow_dispatch":
        selected.add("build")
    with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as output:
        for key in RESULT_KEYS:
            output.write(f"{key}={'true' if key in selected else 'false'}\n")
    write_summary(f"Tested SHA: {target}\n\nReason: {reason}\n\n"
                  f"Selected: {', '.join(sorted(selected)) or 'none (basic CI remains separate)'}")


if __name__ == "__main__":
    main()
