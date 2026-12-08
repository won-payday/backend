import io
import unittest
import zipfile

from verify_demo_archive import data_path, sha256, verify_zip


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
