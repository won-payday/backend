"""#81 기존 CHECK 확장 전용. 최초 적재와 분리하며 자동 실행하지 않는다."""
import argparse

from dev_seed_v21 import ROOT, begin, run_psql, target

OPERATION = "finance_access_request_operation"
CHANGE_SQL = ROOT / "docs/erd/changes/20261202_finance_access_request_operation.sql"


def build_sql(connection, mode):
    # #70 승인 대상/role, 독립 클러스터 ID·DB OID, PostgreSQL 17 Primary 및 시간 제한을 재사용.
    return begin(connection, OPERATION, mode=mode) + CHANGE_SQL.read_text(encoding="utf-8") + "\nCOMMIT;\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=("review", "dev"), required=True)
    args = parser.parse_args()
    connection = target(args.mode, OPERATION)
    run_psql(connection, build_sql(connection, args.mode), show_review_errors=args.mode == "review")
    print("finance_access_request CHECK 확장 또는 이미 적용된 정의 확인 완료. 실제 API 검증은 별도입니다.")


if __name__ == "__main__":
    main()
