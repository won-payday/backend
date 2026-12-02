"""#81 기존 지출 목적·원천 연결 추가. 승인된 DB에서만 명시 실행."""
import argparse

from dev_seed_v21 import ROOT, begin, require, run_psql, schema_checks, target

OPERATION = "expense_schedule_purpose"
CHANGE_SQL = ROOT / "docs/erd/changes/20261202_expense_schedule_purpose.sql"


def build_sql(connection, mode):
    # #78 CHECK 확장을 먼저 적용한 최신 기본 스키마만 승인한다.
    sql = begin(connection, OPERATION, mode=mode) + CHANGE_SQL.read_text(encoding="utf-8")
    sql += schema_checks(full=False)
    sql += require("NOT EXISTS (SELECT 1 FROM public.expense_schedule e "
                   "JOIN public.planned_cashflow p ON p.id=e.origin_cashflow_id "
                   "WHERE e.user_id<>p.user_id OR p.expense_schedule_id IS NOT NULL "
                   "OR p.direction<>'OUT')", "Invalid expense origin ownership")
    return sql + "\nCOMMIT;\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=("review","dev"), required=True)
    args = parser.parse_args()
    connection = target(args.mode, OPERATION)
    run_psql(connection, build_sql(connection,args.mode), show_review_errors=args.mode=="review")
    print("정기지출 목적/원천 연결 변경 및 카탈로그 검증 완료.")


if __name__ == "__main__":
    main()
