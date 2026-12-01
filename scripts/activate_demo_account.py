"""Enable F01 on the same synthetic P01 customer: default review-only or explicit #13 DEV path.
No default password/hash; no shared DB reset; no actual login/API implementation.
Requires Python 3 and PostgreSQL psql; hash is sent via COPY stdin, not argv/SQL literal.
"""
import os
import re
import shutil
import subprocess
import sys

# Preserve #60's review-only default; the explicit #13 path also checks the full schema and seed.
if sys.argv[1:] not in ([], ["--review"], ["--dev"]):
    raise SystemExit("Usage: activate_demo_account.py [--review | --dev]")
mode = sys.argv[1][2:] if len(sys.argv) > 1 else None
if mode:
    from dev_seed_v21 import target, begin, lock_all, schema_checks, verify_seed, literal, run_psql
    connection = target(mode)
    DB = connection[2]
else:
    DB = "payday_seed_review"
if mode != "dev":
    if os.environ.get("PAYDAY_DEMO_DB_CONFIRM") != "payday_seed_review":
        raise SystemExit("Explicit confirmation of the dedicated review DB is required.")
    if os.environ.get("PGDATABASE") != "payday_seed_review" or not os.environ.get("PGHOST") or not os.environ.get("PGUSER"):
        raise SystemExit("Set PGDATABASE=payday_seed_review, PGHOST and PGUSER for the approved review instance.")
hash_value = os.environ.get("PAYDAY_DEMO_PASSWORD_HASH", "")
# Raw BCrypt with cost 10-14 (proposed #15 encoder contract).
if not re.fullmatch(r"\$2[aby]\$(?:10|11|12|13|14)\$[./A-Za-z0-9]{53}", hash_value):
    raise SystemExit("A valid-format raw BCrypt hash (cost 10-14) is required; no plaintext/default.")
if shutil.which("psql") is None:
    raise SystemExit("Install the PostgreSQL psql client.")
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
if mode:
    # Compose the same activation SQL with the verified #13 target in one transaction.
    # Keep the reference review guard for the default path.
    if sql.count("BEGIN;\n") != 1 or sql.count("\nCOMMIT;\n") != 1 or sql.count("current_database() <> 'payday_seed_review'") != 1:
        raise SystemExit("Activation SQL wrapper changed; review before using DEV.")
    body = sql.removeprefix("BEGIN;\n").removesuffix("COMMIT;\n")
    body = body.replace("current_database() <> 'payday_seed_review'",
                        "current_database() <> " + literal(DB), 1)
    payload = (begin(connection, "activate") + lock_all() + schema_checks(full=True)
               + verify_seed(connection) + body + "\nCOMMIT;\n")
    run_psql(connection, payload)
    print("Demo account activated: P01 customer -> payday (same internal ID).")
    raise SystemExit(0)

env = dict(os.environ)
# Do not pass the credential to subprocess env; psql receives COPY data over stdin.
env.pop("PAYDAY_DEMO_PASSWORD_HASH", None)
env.pop("PAYDAY_DEMO_DB_CONFIRM", None)
try:
    result = subprocess.run(
        ["psql", "-X", "-w", "-q", "-v", "ON_ERROR_STOP=1", "-d", DB, "-f", "-"],
        input=sql, text=True, encoding="utf-8", env=env, capture_output=True, timeout=30,
        check=False,
    )
except (OSError, subprocess.TimeoutExpired):
    raise SystemExit("Demo activation could not be confirmed; inspect the isolated DB without logging credentials.")
if result.returncode:
    # Database diagnostics could include COPY input; never print raw stdout/stderr.
    raise SystemExit("Demo activation rejected or not confirmed; check dedicated DB, pristine seed, and permissions.")
print("Demo account activated: P01 customer -> payday (same internal ID).")
