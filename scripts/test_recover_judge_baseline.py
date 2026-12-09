import unittest
from recover_judge_baseline import generate, load, PERSONAS


class RecoveryGenerationTest(unittest.TestCase):
    def test_all_approved_packs(self):
        for persona in PERSONAS:
            with self.subTest(persona=persona):
                catalog, pending = load(persona)
                self.assertEqual("2026-12-10", catalog["date"])
                self.assertEqual(persona, pending["persona"])
                sql = generate(91, "J9ABCDEF12", persona, "payday_seed_review")
                self.assertTrue(sql.endswith("ROLLBACK;\n"))
                self.assertNotIn("__SIGNUP_OWNER__", sql)
                self.assertIn("SG91-" + persona + "-B001", sql)
                self.assertIn("payday_reset.restore_one", sql)
                self.assertIn("payday_reset.assert_no_external_references", sql)
                self.assertIn("EXCEPTION WHEN SQLSTATE 'PZ248'", sql)
                self.assertIn("EXCEPTION WHEN SQLSTATE 'PZ249'", sql)
                self.assertIn("salary_notification_enabled IS NULL", sql)
                # PL/pgSQL 변수와 실제 컬럼명이 같으면 실행 중 ambiguous_column 발생.
                self.assertIn("v_account_id bigint;", sql)
                self.assertIn("INTO STRICT v_account_id FROM", sql)
                self.assertIn("t.account_id=v_account_id", sql)
                self.assertIn("s.salary_account_id=v_account_id", sql)
                self.assertNotIn("t.account_id=account_id", sql)

    def test_rejects_nonreview_database_and_invalid_identity(self):
        for owner, login, persona, db in [
            (0, "J9ABCDEF12", "P01", "payday_seed_review"),
            (1, "STUTEST", "P01", "payday_seed_review"),
            (1, "J9ABCDEF12", "P05", "payday_seed_review"),
            (1, "J9ABCDEF12", "P01", "wlp"),
        ]:
            with self.assertRaises(ValueError):
                generate(owner, login, persona, db)

    def test_explicit_registration_only_registers_baseline(self):
        sql = generate(91, "J9ABCDEF12", "P02", "wlp", True)
        self.assertTrue(sql.endswith("COMMIT;\n"))
        self.assertIn("payday_reset.snapshot(owner_id) IS DISTINCT FROM before_state", sql)
        self.assertIn("payday_reset.current_generation(owner_id)<>0", sql)
        self.assertNotIn("DELETE FROM public.users", sql)


if __name__ == "__main__":
    unittest.main()
