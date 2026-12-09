-- #81: #78의 기존 CHECK만 확장. 기존 데이터/테이블/컬럼/인덱스 유지.
-- 승인된 scripts/expand_finance_access_request_operation.py 경로만 사용.
-- wrapper의 단일 트랜잭션, 대상 확인, 시간 제한을 사용한다. 앱 자동 실행 금지.
\set ON_ERROR_STOP on

DO $guard$ BEGIN
  IF current_setting('payday.seed_operation', true) IS DISTINCT FROM 'finance_access_request_operation'
     OR current_setting('payday.seed_target', true) IS DISTINCT FROM current_database() THEN
    RAISE EXCEPTION 'Use the explicitly confirmed operation upgrade wrapper';
  END IF;
  IF to_regclass('public.finance_access_request') IS NULL THEN
    RAISE EXCEPTION 'finance_access_request is absent; use approved fresh schema path';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_class WHERE oid='public.finance_access_request'::regclass AND relkind='r')
     OR EXISTS (SELECT 1 FROM pg_inherits WHERE inhparent='public.finance_access_request'::regclass
         OR inhrelid='public.finance_access_request'::regclass) THEN
    RAISE EXCEPTION 'Unexpected finance_access_request table shape';
  END IF;
END $guard$;

LOCK TABLE public.finance_access_request IN ACCESS EXCLUSIVE MODE;
-- 이름만 믿지 않고 실제 DB 파서로 기존/신규 정의를 비교한다.
CREATE TEMP TABLE payday_operation_expected (LIKE public.finance_access_request) ON COMMIT DROP;
ALTER TABLE pg_temp.payday_operation_expected ADD CONSTRAINT ck_expected_old CHECK (
    (operation IN ('CONSENT','SYNC')) AND
    ((operation='CONSENT' AND institution_code IS NOT NULL) OR (operation='SYNC' AND institution_code IS NULL)) AND
    (request_key_hash ~ '^[0-9a-f]{64}$') AND
    (request_fingerprint ~ '^[0-9a-f]{64}$') AND
    (jsonb_typeof(payload_json) = 'object'));
ALTER TABLE pg_temp.payday_operation_expected ADD CONSTRAINT ck_expected_new CHECK (
    (operation IN ('CONSENT','SYNC','EXPENSE','ONBOARDING')) AND
    ((operation='CONSENT' AND institution_code IS NOT NULL) OR (operation IN ('SYNC','EXPENSE','ONBOARDING') AND institution_code IS NULL)) AND
    (request_key_hash ~ '^[0-9a-f]{64}$') AND
    (request_fingerprint ~ '^[0-9a-f]{64}$') AND
    (jsonb_typeof(payload_json) = 'object'));

DO $upgrade$
DECLARE
  old_expr text;
  new_expr text;
  actual_expr text;
  original_count bigint;
BEGIN
  SELECT pg_get_expr(conbin, conrelid) INTO STRICT old_expr FROM pg_constraint
    WHERE conrelid='pg_temp.payday_operation_expected'::regclass AND conname='ck_expected_old';
  SELECT pg_get_expr(conbin, conrelid) INTO STRICT new_expr FROM pg_constraint
    WHERE conrelid='pg_temp.payday_operation_expected'::regclass AND conname='ck_expected_new';

  IF (SELECT count(*) FROM pg_constraint
      WHERE conrelid='public.finance_access_request'::regclass AND contype='c') <> 1 THEN
    RAISE EXCEPTION 'Unexpected finance_access_request CHECK count; review manually';
  END IF;
  SELECT pg_get_expr(conbin,conrelid) INTO actual_expr
    FROM pg_constraint
    WHERE conrelid='public.finance_access_request'::regclass
      AND conname='ck_finance_access_request_erd_v21' AND contype='c'
      AND convalidated AND NOT connoinherit AND conislocal AND coninhcount=0 AND conparentid=0;
  IF actual_expr IS NOT DISTINCT FROM new_expr THEN
    RAISE NOTICE 'finance_access_request CHECK already upgraded; unchanged';
    RETURN;
  END IF;
  IF actual_expr IS DISTINCT FROM old_expr THEN
    RAISE EXCEPTION 'Unexpected finance_access_request CHECK definition; review manually';
  END IF;

  SELECT count(*) INTO original_count FROM public.finance_access_request;
  ALTER TABLE public.finance_access_request DROP CONSTRAINT ck_finance_access_request_erd_v21;
  ALTER TABLE public.finance_access_request ADD CONSTRAINT ck_finance_access_request_erd_v21 CHECK (
    (operation IN ('CONSENT','SYNC','EXPENSE','ONBOARDING')) AND
    ((operation='CONSENT' AND institution_code IS NOT NULL) OR (operation IN ('SYNC','EXPENSE','ONBOARDING') AND institution_code IS NULL)) AND
    (request_key_hash ~ '^[0-9a-f]{64}$') AND
    (request_fingerprint ~ '^[0-9a-f]{64}$') AND
    (jsonb_typeof(payload_json) = 'object'));

  IF NOT EXISTS (
      SELECT 1 FROM pg_constraint
      WHERE conrelid='public.finance_access_request'::regclass
        AND conname='ck_finance_access_request_erd_v21' AND contype='c'
        AND convalidated AND NOT connoinherit AND conislocal AND coninhcount=0 AND conparentid=0
        AND pg_get_expr(conbin,conrelid)=new_expr
    ) OR (SELECT count(*) FROM public.finance_access_request) IS DISTINCT FROM original_count THEN
    RAISE EXCEPTION 'finance_access_request upgrade verification failed';
  END IF;
END $upgrade$;
