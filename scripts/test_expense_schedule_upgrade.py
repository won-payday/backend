"""격리 CI: 구 expense_schedule 정의와 기존 15행을 복원하여 실제 업그레이드 검증."""
import os
from dev_seed_v21 import begin, require, run_psql, target
from expand_expense_schedule import build_sql

OLD_CHECK = """(amount >= 0) AND
    (schedule_type IN ('RECURRING', 'ONE_TIME')) AND
    ((schedule_type = 'RECURRING' AND day_of_month IS NOT NULL AND day_of_month BETWEEN 1 AND 31 AND expense_date IS NULL) OR (schedule_type = 'ONE_TIME' AND day_of_month IS NULL AND expense_date IS NOT NULL)) AND
    (end_date >= start_date)"""


def main():
    conn = target("review", "check")
    if conn[:3] != ("127.0.0.1","5432","payday_seed_review") or os.getenv("PAYDAY_DEMO_DB_CONFIRM") != conn[2]:
        raise SystemExit("격리 JPA Seed CI 전용 테스트")
    header = begin(conn, "check")

    def run(sql, commit=False):
        return run_psql(conn, header + sql + ("\nCOMMIT;\n" if commit else "\nROLLBACK;\n"), show_review_errors=True)

    def apply():
        run_psql(conn, build_sql(conn,"review"), show_review_errors=True)

    def reject():
        try:
            apply()
        except SystemExit:
            return
        raise AssertionError("잘못된 이전 정의를 허용함")

    def catalog():
        return run("SELECT oid,convalidated,pg_get_expr(conbin,conrelid) FROM pg_constraint "
                   "WHERE conrelid='public.expense_schedule'::regclass AND conname='ck_expense_schedule_erd_v21';")

    run(require("(SELECT count(*) FROM public.expense_schedule)=15 AND "
                "NOT EXISTS (SELECT 1 FROM public.expense_schedule WHERE purpose<>'LIVING' OR origin_cashflow_id IS NOT NULL)",
                "Expected unmodified seeded schedules"))
    digest = ("SELECT count(*),md5(jsonb_agg(to_jsonb(e)-'purpose'-'origin_cashflow_id'-'item_type'-'counterparty_label' ORDER BY id)::text) "
              "FROM public.expense_schedule e;")
    original = run(digest)
    fresh = catalog()
    # Hibernate 자동 enum CHECK와 별개로 예상 밖의 추가 CHECK는 거절해야 한다.
    run("ALTER TABLE public.expense_schedule ADD CONSTRAINT ck_unexpected_review CHECK (amount < 999999999);", True)
    reject()
    run("ALTER TABLE public.expense_schedule DROP CONSTRAINT ck_unexpected_review;", True)
    apply()
    assert catalog() == fresh and run(digest) == original
    # 아래 DROP COLUMN은 격리 CI에서 구 정의를 재현하는 용도이며 실제 변경 SQL에는 없다.
    run("ALTER TABLE public.expense_schedule DROP CONSTRAINT ck_expense_schedule_erd_v21;"
        "ALTER TABLE public.expense_schedule DROP COLUMN origin_cashflow_id,DROP COLUMN purpose,"
        "DROP COLUMN item_type,DROP COLUMN counterparty_label;"
        "ALTER TABLE public.expense_schedule ADD CONSTRAINT ck_expense_schedule_erd_v21 CHECK(true);", True)
    unexpected = catalog()
    reject()
    assert catalog() == unexpected and run(digest) == original
    run("ALTER TABLE public.expense_schedule DROP CONSTRAINT ck_expense_schedule_erd_v21;"
        f"ALTER TABLE public.expense_schedule ADD CONSTRAINT ck_expense_schedule_erd_v21 CHECK ({OLD_CHECK});",True)
    apply()
    assert run(digest) == original
    run(require("NOT EXISTS (SELECT 1 FROM public.expense_schedule WHERE purpose<>'LIVING' OR origin_cashflow_id IS NOT NULL "
                "OR item_type IS NOT NULL OR counterparty_label IS NOT NULL)",
                "Old rows must default to LIVING with empty item labels"))
    upgraded = catalog()
    apply()
    assert catalog() == upgraded and run(digest) == original
    run("""
        DO $check$ BEGIN
          BEGIN
            UPDATE public.expense_schedule SET purpose='INVALID' WHERE id=(SELECT min(id) FROM public.expense_schedule);
            RAISE EXCEPTION 'invalid purpose accepted';
          EXCEPTION WHEN check_violation THEN NULL;
          END;
          BEGIN
            UPDATE public.expense_schedule SET origin_cashflow_id=-1 WHERE schedule_type='RECURRING' AND id=(SELECT min(id) FROM public.expense_schedule WHERE schedule_type='RECURRING');
            RAISE EXCEPTION 'unknown origin accepted';
          EXCEPTION WHEN foreign_key_violation THEN NULL;
          END;
          BEGIN
            UPDATE public.expense_schedule SET item_type='INVALID' WHERE id=(SELECT min(id) FROM public.expense_schedule);
            RAISE EXCEPTION 'invalid item type accepted';
          EXCEPTION WHEN check_violation THEN NULL;
          END;
        END $check$;
    """)
    print("기존 15행 보존, 목적 기본값, 세부 항목·거래처 추가, 예상 밖 CHECK 거부, FK 및 재실행 검증 완료.")


if __name__ == "__main__":
    main()
