"""전용 검토 DB에서 합성 P01의 동일 내부 ID로 F01 시연 계정을 활성화한다.
기본 비밀번호/해시, 공유 DB 초기화 및 실제 로그인 API 구현은 포함하지 않는다.
Python 3 및 psql이 필요하며 해시는 CLI 인자 대신 COPY 표준 입력으로 전달한다.
"""
import os
import re
import shutil
import subprocess
import sys

DB = "payday_seed_review"
if os.environ.get("PAYDAY_DEMO_DB_CONFIRM") != DB:
    raise SystemExit("전용 시연 검토 DB 사용 확인값이 필요합니다.")
if os.environ.get("PGDATABASE") != DB or not os.environ.get("PGHOST") or not os.environ.get("PGUSER"):
    raise SystemExit("승인된 격리 인스턴스의 PGDATABASE=payday_seed_review, PGHOST, PGUSER를 설정하세요.")
hash_value = os.environ.get("PAYDAY_DEMO_PASSWORD_HASH", "")
# Raw BCrypt cost 10~14 (#15 인증 인코더 계약 제안).
if not re.fullmatch(r"\$2[aby]\$(?:10|11|12|13|14)\$[./A-Za-z0-9]{53}", hash_value):
    raise SystemExit("유효한 형식의 raw BCrypt 해시(cost 10~14)가 필요합니다. 평문이나 기본값은 허용하지 않습니다.")
if shutil.which("psql") is None:
    raise SystemExit("PostgreSQL psql 클라이언트를 설치하세요.")
sql = """BEGIN;
SET LOCAL search_path TO public, pg_temp;
SET LOCAL lock_timeout TO '5s';
DO $guard$ BEGIN
  IF current_database() <> 'payday_seed_review' THEN
    RAISE EXCEPTION 'Dedicated demo database required';
  END IF;
END $guard$;
LOCK TABLE users, payday_setting, finance_connection, allocation_plan,
  analysis_session, allocation_approval, allocation_execution, execution_check
  IN SHARE ROW EXCLUSIVE MODE;
DO $guard$ BEGIN
  IF (SELECT count(*) FROM users) <> 5 OR
     (SELECT count(*) FROM users WHERE login_id IN ('P01','P02','P03','P04','P05')
       AND email = lower(login_id) || '@example.invalid'
       AND password_hash = '!MOCK_FIXTURE_LOGIN_DISABLED!') <> 5 OR
     NOT EXISTS (SELECT 1 FROM users WHERE login_id='P01' AND email='p01@example.invalid'
       AND name='Persona-01') OR
     (SELECT count(*) FROM payday_setting) <> 5 OR
     EXISTS (SELECT 1 FROM payday_setting WHERE living_account_id IS NOT NULL OR salary_notification_enabled IS NOT NULL) OR
     EXISTS (SELECT 1 FROM finance_connection WHERE status='CONNECTED' OR consent_scopes IS NOT NULL
       OR consent_expires_at IS NOT NULL OR terms_version IS NOT NULL) OR
     EXISTS (SELECT 1 FROM allocation_plan) OR EXISTS (SELECT 1 FROM analysis_session) OR
     EXISTS (SELECT 1 FROM allocation_approval) OR EXISTS (SELECT 1 FROM allocation_execution) OR
     EXISTS (SELECT 1 FROM execution_check) THEN
    RAISE EXCEPTION 'Expected untouched synthetic seed; no overwrite';
  END IF;
END $guard$;
CREATE TEMP TABLE demo_credential (password_hash text NOT NULL) ON COMMIT DROP;
COPY pg_temp.demo_credential (password_hash) FROM STDIN;
""" + hash_value + "\n\\.\n" + """DO $activate$
DECLARE p01_id bigint; changed bigint;
BEGIN
  SELECT id INTO STRICT p01_id FROM users WHERE login_id='P01' AND email='p01@example.invalid';
  UPDATE users SET login_id='payday',
    password_hash=(SELECT password_hash FROM pg_temp.demo_credential)
    WHERE id=p01_id AND password_hash='!MOCK_FIXTURE_LOGIN_DISABLED!';
  GET DIAGNOSTICS changed = ROW_COUNT;
  IF changed <> 1 OR NOT EXISTS (SELECT 1 FROM users WHERE id=p01_id AND login_id='payday') THEN
    RAISE EXCEPTION 'Demo account activation failed';
  END IF;
END $activate$;
COMMIT;
"""
env = dict(os.environ)
# 하위 프로세스 환경에 인증값을 전달하지 않는다. psql에는 COPY 표준 입력으로 전달한다.
env.pop("PAYDAY_DEMO_PASSWORD_HASH", None)
env.pop("PAYDAY_DEMO_DB_CONFIRM", None)
try:
    result = subprocess.run(
        ["psql", "-X", "-w", "-q", "-v", "ON_ERROR_STOP=1", "-d", DB, "-f", "-"],
        input=sql, text=True, encoding="utf-8", env=env, capture_output=True, timeout=30,
        check=False,
    )
except (OSError, subprocess.TimeoutExpired):
    raise SystemExit("시연 계정 활성화를 확인하지 못했습니다. 인증값을 출력하지 말고 격리 DB 상태를 확인하세요.")
if result.returncode:
    # DB 오류 정보에 COPY 입력이 포함될 수 있으므로 원본 stdout/stderr는 출력하지 않는다.
    raise SystemExit("시연 계정 활성화가 거부되었거나 확인되지 않았습니다. 전용 DB, 초기 Seed 상태와 권한을 확인하세요.")
print("시연 계정 활성화 완료: P01 → payday (동일 내부 ID 유지).")
