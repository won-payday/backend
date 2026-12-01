"""#13 접속/승인 가드의 회귀 테스트. 실제 DB나 psql을 호출하지 않는다."""
import os
import unittest
from unittest.mock import patch

from dev_seed_v21 import begin, target


class DevTargetTests(unittest.TestCase):
    def setUp(self):
        self.env = {
            "PGHOST": "db.example.invalid", "PGPORT": "5432",
            "PGDATABASE": "isolated_dev", "PGUSER": "test_role",
            "PAYDAY_DEV_SEED_CONFIRM": "DEV:db.example.invalid:5432/isolated_dev",
            "PAYDAY_DEV_DDL_CONFIRM": "APPROVED:DEV:db.example.invalid:5432/isolated_dev",
            "PAYDAY_DEV_SYSTEM_IDENTIFIER": "123456",
            "PAYDAY_DEV_DATABASE_OID": "16384",
        }

    def call(self, operation="seed"):
        with patch.dict(os.environ, self.env, clear=True), patch("dev_seed_v21.shutil.which", return_value="psql"):
            return target("dev", operation)

    def test_remote_requires_verify_full(self):
        for sslmode in (None, "prefer", "require", "verify-ca", "disable"):
            with self.subTest(sslmode=sslmode):
                if sslmode is None:
                    self.env.pop("PGSSLMODE", None)
                else:
                    self.env["PGSSLMODE"] = sslmode
                with self.assertRaisesRegex(SystemExit, "verify-full"):
                    self.call()
        self.env["PGSSLMODE"] = "verify-full"
        self.assertEqual(self.call(), ("db.example.invalid", "5432", "isolated_dev", "test_role"))

    def test_dev_identity_and_approval_required(self):
        self.env["PGSSLMODE"] = "verify-full"
        for key in ("PAYDAY_DEV_SYSTEM_IDENTIFIER", "PAYDAY_DEV_DATABASE_OID", "PAYDAY_DEV_DDL_CONFIRM"):
            with self.subTest(key=key):
                saved = self.env.pop(key)
                with self.assertRaises(SystemExit):
                    self.call("inspect")
                self.env[key] = saved
        self.env["PAYDAY_DEV_SYSTEM_IDENTIFIER"] = "invalid"
        with self.assertRaises(SystemExit):
            self.call("activate")

    def test_loopback_tunnel_and_inventory(self):
        self.env["PGHOST"] = "127.0.0.1"
        self.env["PGPORT"] = "15432"
        self.env["PAYDAY_DEV_SEED_CONFIRM"] = "DEV:127.0.0.1:15432/isolated_dev"
        self.env["PAYDAY_DEV_DDL_CONFIRM"] = "APPROVED:DEV:127.0.0.1:15432/isolated_dev"
        self.assertEqual(self.call("seed")[1], "15432")
        for key in ("PAYDAY_DEV_DDL_CONFIRM", "PAYDAY_DEV_SYSTEM_IDENTIFIER", "PAYDAY_DEV_DATABASE_OID"):
            self.env.pop(key)
        self.assertEqual(self.call("inventory")[2], "isolated_dev")
        with self.assertRaises(SystemExit):
            self.call("check")

    def test_identity_guard_precedes_work(self):
        self.env["PGSSLMODE"] = "verify-full"
        with patch.dict(os.environ, self.env, clear=True), patch("dev_seed_v21.shutil.which", return_value="psql"):
            conn = target("dev", "seed")
            sql = begin(conn, "seed", mode="dev")
        self.assertIn("pg_catalog.pg_control_system()", sql)
        self.assertIn("pg_catalog.pg_database", sql)
        self.assertIn("Approved DEV database identity mismatch", sql)
        self.assertLess(sql.index("Approved DEV database identity mismatch"), sql.index("payday.seed_operation"))

    def test_review_remains_local(self):
        env = {"PGHOST": "127.0.0.1", "PGPORT": "5432", "PGDATABASE": "payday_seed_review", "PGUSER": "test_role"}
        with patch.dict(os.environ, env, clear=True), patch("dev_seed_v21.shutil.which", return_value="psql"):
            conn = target("review", "inspect")
            self.assertNotIn("pg_control_system()", begin(conn, "inspect"))
            self.assertIn("BEGIN READ ONLY;", begin(conn, "inventory", read_only=True))
            with self.assertRaises(SystemExit):
                target("dev", "seed")


if __name__ == "__main__":
    unittest.main()
