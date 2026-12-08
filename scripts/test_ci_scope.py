import subprocess
import unittest
from unittest.mock import patch

from ci_scope import ALL, FINANCE, MAIN, RESULT_KEYS, SIGNUP, TEST, parse_changes, plan, select, verify_gate


class ScopeTest(unittest.TestCase):
    def test_documentation_only(self):
        self.assertEqual(select([("M", "README.md")])[0], set())

    def test_read_only(self):
        self.assertEqual(select([("M", MAIN + "account/service/HomeBankAccountService.java"),
                                 ("M", TEST + "member/controller/AuthProfileControllerTest.java")])[0], {"jpa"})

    def test_signup_only(self):
        self.assertEqual(select([("M", MAIN + "member/service/SignupAdmission.java")])[0], SIGNUP)

    def test_financial_services_keep_all_financial_regressions(self):
        self.assertEqual(select([("M", MAIN + "ai/service/AnalysisWorkflow.java")])[0], FINANCE)

    def test_mixed_scopes_are_union(self):
        changes = [("M", MAIN + "member/service/SignupService.java"),
                   ("M", MAIN + "payday/service/SalaryPrincipalService.java")]
        self.assertEqual(select(changes)[0], FINANCE | SIGNUP)

    def test_schema_shared_and_unknown_are_full(self):
        for path in (MAIN + "global/security/SecurityConfig.java",
                     MAIN + "member/service/AuthService.java", MAIN + "account/domain/BankAccount.java",
                     MAIN + "account/repository/BankAccountRepository.java",
                     MAIN + "payday/service/PayrollCalendar.java", "docs/erd/x.sql",
                     "src/main/resources/prompts/personas-v5/registry.json",
                     "build.gradle", ".github/workflows/jpa-review.yml",
                     "scripts/ci_scope.py", "docs/unknown.md"):
            with self.subTest(path=path):
                self.assertEqual(select([("M", path)])[0], ALL)

    def test_add_delete_rename_and_empty_are_full(self):
        for status in ("A", "D", "T", "R"):
            self.assertEqual(select([(status, MAIN + "account/service/HomeBankAccountService.java")])[0], ALL)
        self.assertEqual(select([])[0], ALL)

    def test_nul_diff_paths(self):
        self.assertEqual(parse_changes(b"M\0docs/read me.md\0D\0old\nfile\0"),
                         [("M", "docs/read me.md"), ("D", "old\nfile")])
        for raw in (b"M\0x", b"M\0", b"R100\0old\0new\0", b"M\0\0", b"M\0\xff\0"):
            with self.subTest(raw=raw), self.assertRaises(ValueError):
                parse_changes(raw)

    def test_main_and_manual_are_full(self):
        sha = "a" * 40
        with patch("ci_scope.git", return_value=sha.encode()):
            self.assertEqual(plan("pull_request", "main", sha, "", "")[0], ALL)
            self.assertEqual(plan("workflow_dispatch", "", sha, "", "")[0], ALL)
            self.assertEqual(plan("push", "", sha, "", "")[0], ALL)

    def test_exact_merge_tree_required(self):
        target, base, head = ("a" * 40, "b" * 40, "c" * 40)
        parents = f"{target} {base} {head}".encode()
        with patch("ci_scope.git", side_effect=[target.encode(), parents, b"M\0README.md\0"]) as run:
            self.assertEqual(plan("pull_request", "develop", target, base, head)[0], set())
            self.assertEqual(run.call_args.args, ("diff", "--name-status", "-z", "--no-renames",
                                                  "--no-ext-diff", base, target, "--"))
        with patch("ci_scope.git", side_effect=[target.encode(), f"{target} {head} {base}".encode()]):
            self.assertEqual(plan("pull_request", "develop", target, base, head)[0], ALL)
        with patch("ci_scope.git", side_effect=[target.encode(), parents, subprocess.CalledProcessError(1, "git")]):
            self.assertEqual(plan("pull_request", "develop", target, base, head)[0], ALL)
        with patch("ci_scope.git", return_value=base.encode()), self.assertRaises(ValueError):
            plan("pull_request", "develop", target, base, head)

    def test_gate(self):
        expected = {key: ("true" if key == "jpa" else "false") for key in RESULT_KEYS}
        actual = {key: ("success" if key == "jpa" else "skipped") for key in RESULT_KEYS}
        verify_gate("success", expected, actual)
        for result in ("failure", "cancelled", "skipped", ""):
            with self.subTest(result=result), self.assertRaises(ValueError):
                verify_gate("success", expected, dict(actual, jpa=result))
        with self.assertRaises(ValueError):
            verify_gate("failure", expected, actual)
        with self.assertRaises(ValueError):
            verify_gate("success", dict(expected, jpa=""), actual)
        with self.assertRaises(ValueError):
            verify_gate("success", expected, dict(actual, seed="success"))


if __name__ == "__main__":
    unittest.main()
