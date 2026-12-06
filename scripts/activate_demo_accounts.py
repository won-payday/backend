"""전용 검토 DB에서 합성 P01~P05의 동일 내부 ID로 F01 시연 계정을 활성화한다.
기본 비밀번호/해시, 공유 DB 초기화 및 실제 로그인 API 구현은 포함하지 않는다.
Python 3 및 psql이 필요하며 해시는 CLI 인자 대신 COPY 표준 입력으로 전달한다.
"""
import argparse
import os
import re
import sys

# 기본 실행은 #60의 검토 DB 전용이다. DEV는 #13의 명시적 확인 경로만 사용한다.
parser = argparse.ArgumentParser(description=__doc__)
group = parser.add_mutually_exclusive_group()
group.add_argument("--review", action="store_true")
group.add_argument("--dev", action="store_true")
parser.add_argument("--demo-date", choices=("2026-12-06", "2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10"),
                    help="날짜별 복원 직후 비활성 합성 원천을 명시적으로 검증")
parser.add_argument("--pre-credit-p02", action="store_true", help="전용 P02 입금 전 초기 자료")
parser.add_argument("--pre-credit-persona", help="승인된 별도 입금 전 자료 고객 키")
args = parser.parse_args()
if args.pre_credit_p02 and args.pre_credit_persona:
    parser.error("choose one pre-credit variant")
pre_credit = "P02" if args.pre_credit_p02 else args.pre_credit_persona
if pre_credit and not args.demo_date:
    parser.error("pre-credit requires --demo-date")
if pre_credit and args.dev and os.environ.get("PAYDAY_DEMO_PRE_CREDIT_CONFIRM") != pre_credit + ":" + args.demo_date:
    raise SystemExit("별도 입금 전 자료 적용 확인값 필요")
mode = "dev" if args.dev else "review"
if args.demo_date and mode == "dev" and os.environ.get("PAYDAY_DEMO_SEED_DATE_CONFIRM") != args.demo_date:
    raise SystemExit("시연 날짜를 독립 확인하고 PAYDAY_DEMO_SEED_DATE_CONFIRM을 설정하세요.")
from dev_seed_v21 import target, begin, lock_all, schema_checks, verify_seed, demo_date_checks, literal, run_psql
connection = target(mode, "activate")
DB = connection[2]
full_schema = bool(sys.argv[1:])
if mode == "review" and os.environ.get("PAYDAY_DEMO_DB_CONFIRM") != "payday_seed_review":
    raise SystemExit("전용 시연 검토 DB 사용 확인값이 필요합니다.")
credentials = []
for i in range(1, 6):
    persona = f"P{i:02d}"
    login = "PAYDAY" if i == 1 else f"PAYDAY{i:02d}"
    password_hash = os.environ.get(f"PAYDAY_DEMO_PASSWORD_HASH_{persona}", "")
    if not re.fullmatch(r"\$2[aby]\$12\$[./A-Za-z0-9]{53}", password_hash):
        raise SystemExit(f"{persona}: raw BCrypt hash (cost 12) required")
    credentials.append((persona, login, password_hash))
if len({row[2] for row in credentials}) != 5:
    raise SystemExit("Five independently generated hashes required")
sql = """BEGIN;
SET LOCAL search_path TO public, pg_temp;
DO $guard$ BEGIN
  IF current_database() <> 'payday_seed_review' THEN
    RAISE EXCEPTION 'Dedicated demo database required';
  END IF;
  IF (SELECT count(*) FROM users) <> 5 OR
     (SELECT count(*) FROM users WHERE login_id IN ('P01','P02','P03','P04','P05')
       AND email = lower(login_id) || '@example.invalid'
       AND password_hash = '!MOCK_FIXTURE_LOGIN_DISABLED!') <> 5 OR
     EXISTS (SELECT 1 FROM payday_setting WHERE living_account_id IS NOT NULL OR salary_notification_enabled IS NOT NULL) OR
     EXISTS (SELECT 1 FROM finance_connection WHERE status='CONNECTED') OR
     EXISTS (SELECT 1 FROM allocation_plan) OR EXISTS (SELECT 1 FROM analysis_session) OR
     EXISTS (SELECT 1 FROM allocation_approval) OR EXISTS (SELECT 1 FROM allocation_execution) OR
     EXISTS (SELECT 1 FROM execution_check) THEN
    RAISE EXCEPTION 'Expected untouched synthetic seed; no overwrite';
  END IF;
END $guard$;
CREATE TEMP TABLE demo_credentials (persona text PRIMARY KEY, login text UNIQUE, password_hash text NOT NULL) ON COMMIT DROP;
COPY pg_temp.demo_credentials (persona, login, password_hash) FROM STDIN;
""" + "".join("\t".join(row) + "\n" for row in credentials) + "\\.\n" + """DO $activate$
DECLARE changed bigint;
BEGIN
  UPDATE users u SET login_id=c.login, password_hash=c.password_hash
    FROM pg_temp.demo_credentials c WHERE u.login_id=c.persona
    AND u.email=lower(c.persona)||'@example.invalid' AND u.password_hash='!MOCK_FIXTURE_LOGIN_DISABLED!';
  GET DIAGNOSTICS changed = ROW_COUNT;
  IF changed <> 5 THEN RAISE EXCEPTION 'Five-account activation failed'; END IF;
END $activate$;
COMMIT;
"""
# 원본 검토용 계정 변경 본문은 보존한다. 명시적으로 확인한 DB의 전체 초기 상태를
# 같은 트랜잭션에서 검사한 뒤 변경한다. 해시/원본 오류 로그는 출력하지 않는다.
if (sql.count("BEGIN;\n") != 1 or sql.count("\nCOMMIT;\n") != 1
        or sql.count("current_database() <> 'payday_seed_review'") != 1):
    raise SystemExit("활성화 SQL의 외부 트랜잭션 또는 DB 가드가 변경되었습니다.")
body = sql.removeprefix("BEGIN;\n").removesuffix("COMMIT;\n")
body = body.replace("current_database() <> 'payday_seed_review'",
                    "current_database() <> " + literal(DB), 1)
payload = (begin(connection, "activate", mode=mode) + lock_all()
           + (schema_checks(full=True) if full_schema else "")
           + verify_seed(connection, pre_credit)
           + (demo_date_checks(args.demo_date, pre_credit) if args.demo_date else "")
           + body + "\nCOMMIT;\n")
run_psql(connection, payload)
print("시연 계정 5개 활성화 완료 (동일 내부 ID 유지).")
