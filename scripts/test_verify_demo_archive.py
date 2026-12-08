import io
import re
import unittest
import zipfile
from pathlib import Path

from verify_demo_archive import SOURCE_GLOBS, data_path, github_path_regex, sha256, verify_zip


class ArchiveSourceTest(unittest.TestCase):
    sha = "a" * 40
    date = "2026-12-08"
    dump = "payday-demo-2026-12-08.dump"

    def archive(self, mutate=None):
        entries = {self.dump: b"PGDMP test fixture", "TOC.txt": b"1; fixture\n",
                   "COMMIT_SHA": f"tested_commit={self.sha}\npr_head={self.sha}\n".encode()}
        entries["SHA256SUMS"] = f"{sha256(entries[self.dump])}  {self.dump}\n".encode()
        if mutate:
            mutate(entries)
        payload = io.BytesIO()
        with zipfile.ZipFile(payload, "w") as z:
            for name, data in entries.items():
                z.writestr(name, data)
        return payload.getvalue()

    def verify(self, payload):
        return verify_zip(payload, "sha256:" + sha256(payload), self.sha, self.date, "standard")

    def test_data_paths(self):
        for path in ("docs/erd/v2.1/schema.sql", "docs/seed/v2.1/customer/customer_seed.json",
                     "src/main/java/com/won/payday/account/domain/BankAccount.java",
                     "src/main/java/com/won/payday/payday/service/PayrollCalendar.java",
                     "src/main/resources/mock/payroll/pending-deposits.json", "build.gradle"):
            self.assertTrue(data_path(path), path)
        for path in ("README.md", "docs/erd/v2.1/dev-apply/README.md",
                     "src/main/resources/prompts/personas-v5/registry.json",
                     "src/main/java/com/won/payday/global/security/JwtAuthenticationFilter.java",
                     "scripts/verify_demo_archive.py"):
            self.assertFalse(data_path(path), path)

    def test_recursive_glob_matches_zero_or_multiple_directories(self):
        for path in ("docs/erd/x.sql", "docs/erd/a/b/x.sql", "docs/erd/schema.json",
                     "docs/seed/source.sql", "docs/seed/source.json", "docs/seed/source.csv",
                     "src/main/java/domain/BankAccount.java",
                     "src/main/java/PayrollCalendar.java",
                     "src/main/java/a/b/CompanyMatchToken.java",
                     "src/main/resources/mock/root.json"):
            with self.subTest(path=path):
                self.assertTrue(data_path(path))

    def test_single_star_does_not_cross_slash(self):
        for path in ("src/main/resources/application-local.yml", "build.gradle.kts"):
            self.assertTrue(data_path(path), path)
        for path in ("src/main/resources/application/local.yml",
                     "build.gradle/child", "docs/erd/x.sql.bak", "other/docs/erd/x.sql",
                     "src/main/java/domainish/BankAccount.java",
                     "src/main/java/a/PayrollCalendar.java.bak"):
            self.assertFalse(data_path(path), path)

    def test_unsupported_patterns_fail_closed(self):
        for glob in ("!docs/**", "docs/[ab].sql", "docs/a?.sql", "docs/ab**cd.sql",
                     "/docs/**", "docs//**", "docs/../**"):
            with self.subTest(glob=glob), self.assertRaisesRegex(ValueError, "Unsupported GitHub path"):
                github_path_regex(glob)

    def test_push_paths_match_source_globs(self):
        root = Path(__file__).resolve().parents[1]
        self.assertEqual(len(SOURCE_GLOBS), len(set(SOURCE_GLOBS)))
        for workflow in ("demo-date-review.yml", "pre-credit-review.yml"):
            with self.subTest(workflow=workflow):
                text = (root / ".github/workflows" / workflow).read_text(encoding="utf-8")
                # Intentionally require the current positive, quoted block-list
                # format. Any structural change needs an explicit test update.
                match = re.search(
                    r"(?m)^  push:\n    branches: \[develop\]\n    paths:\n"
                    r"((?:      - '[^'\n]+'\n)+)(?=  workflow_dispatch:)", text)
                self.assertIsNotNone(match, "Missing or unsupported develop push paths block")
                paths = re.findall(r"(?m)^      - '([^'\n]+)'$", match.group(1))
                self.assertEqual(paths, SOURCE_GLOBS)
                for glob in paths:
                    github_path_regex(glob)

    def test_valid(self):
        entries, name = self.verify(self.archive())
        self.assertEqual(name, self.dump)
        self.assertTrue(entries[name].startswith(b"PGDMP"))

    def test_zip_digest(self):
        with self.assertRaisesRegex(ValueError, "ZIP digest"):
            verify_zip(self.archive(), "sha256:" + "0"*64, self.sha, self.date, "standard")

    def test_payload_checksum(self):
        with self.assertRaisesRegex(ValueError, "checksum"):
            self.verify(self.archive(lambda d: d.update({self.dump: b"PGDMP changed"})))

    def test_source_sha(self):
        with self.assertRaisesRegex(ValueError, "source SHA"):
            self.verify(self.archive(lambda d: d.update({"COMMIT_SHA": b"tested_commit=bad\npr_head=bad\n"})))

    def test_unexpected_member(self):
        with self.assertRaisesRegex(ValueError, "ZIP members"):
            self.verify(self.archive(lambda d: d.update({"../escape": b"bad"})))

    def test_wrong_variant(self):
        with self.assertRaisesRegex(ValueError, "ZIP members"):
            payload = self.archive()
            verify_zip(payload, "sha256:" + sha256(payload), self.sha, self.date, "pre-credit-p02")

if __name__ == "__main__":
    unittest.main()
