-- #13: actual Hibernate-generated, supplemented, seeded review DB only.
-- Constraint behavior tests with synthetic rows; all test rows roll back.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL search_path TO public, pg_temp;
DO $guard$
BEGIN
  IF current_database() <> 'payday_seed_review' OR
     (SELECT count(*) FROM users WHERE password_hash='!MOCK_FIXTURE_LOGIN_DISABLED!') <> 5 OR
     EXISTS (SELECT 1 FROM allocation_plan) THEN
    RAISE EXCEPTION 'Use only the pristine isolated synthetic review database';
  END IF;
END $guard$;

DO $tests$
DECLARE
  u bigint; account bigint; other_account bigint; salary bigint; salary_amount bigint; salary_date date;
  plan bigint; item bigint; source_item bigint; approval bigint; reservation bigint;
  violated text;
BEGIN
  -- 실제 금리 조건은 PostgreSQL에서 4.5를 거절해야 한다.
  BEGIN
    UPDATE loan SET interest_rate=4.5 WHERE id=(SELECT min(id) FROM loan);
    RAISE EXCEPTION 'FAIL: out-of-range rate accepted';
  EXCEPTION WHEN check_violation THEN
    GET STACKED DIAGNOSTICS violated=CONSTRAINT_NAME;
    IF violated <> 'ck_loan_erd_v21' THEN RAISE; END IF;
    RAISE NOTICE 'PASS: loan rate rejected';
  END;

  SELECT id INTO STRICT u FROM users WHERE login_id='P01';
  SELECT id INTO STRICT account FROM bank_account WHERE user_id=u AND source_account_key='P01-B001';
  SELECT min(a.id) INTO other_account FROM bank_account a WHERE a.user_id<>u;
  IF other_account IS NULL THEN RAISE EXCEPTION 'Missing other-customer account'; END IF;
  BEGIN
    UPDATE payday_setting SET living_account_id=other_account WHERE user_id=u;
    RAISE EXCEPTION 'FAIL: other-customer account accepted';
  EXCEPTION WHEN foreign_key_violation THEN
    RAISE NOTICE 'PASS: composite ownership FK rejected';
  END;

  SELECT id, amount, trans_date INTO STRICT salary,salary_amount,salary_date
    FROM bank_transaction WHERE account_id=account AND source_row_key='P01-SAL-20260825';
  SELECT min(id) INTO reservation FROM fund_reservation WHERE user_id=u AND account_id=account;
  -- 기존 확보금의 실제 연결 계좌가 급여계좌와 다를 수 있으므로 소유 고객 기준으로만 선택한다.
  IF reservation IS NULL THEN SELECT min(id) INTO reservation FROM fund_reservation WHERE user_id=u; END IF;
  IF reservation IS NULL THEN RAISE EXCEPTION 'Missing P01 reservation'; END IF;

  -- 금액은 금융 계산 검산값이 아니라 제약 검증용 합성 값이다.
  INSERT INTO allocation_plan(user_id,deposit_txn_id,deposit_amount,principal_amount,this_payday,next_payday,
    status,confirmed_at,created_at,updated_at,lock_version,selected_at,plan_version,selected_role,applied_at,
    applied_data_version,calculation_policy_version,score_policy_version,applied_session_id,apply_request_fingerprint)
  VALUES(u,salary,salary_amount,2000,salary_date,salary_date+30,'CONFIRMED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,0,CURRENT_TIMESTAMP,1,'pudding',CURRENT_TIMESTAMP,1,'constraint-test','constraint-test',
    '00000000-0000-4000-8000-000000000013',repeat('a',64)) RETURNING id INTO plan;

  INSERT INTO allocation_item(plan_id,payment_account_id,category,purpose,planned_amount,reserved_amount,released_amount,
    execution_timing,status,effect_status,created_at,execution_total_amount,plan_version)
  VALUES(plan,account,'LIVING','LIVING_RESERVE',1000,0,0,'KEEP','PENDING','CONFIRMED',CURRENT_TIMESTAMP,1000,1)
  RETURNING id INTO item;
  INSERT INTO allocation_item(plan_id,payment_account_id,category,purpose,planned_amount,reserved_amount,released_amount,
    execution_timing,status,effect_status,created_at,execution_total_amount,plan_version)
  VALUES(plan,account,'LIVING','LIVING_RESERVE',1000,0,0,'KEEP','PENDING','CONFIRMED',CURRENT_TIMESTAMP,1000,1)
  RETURNING id INTO source_item;

  INSERT INTO allocation_approval(plan_id,plan_version,approval_ref,approved_at,approved_snapshot_json)
  VALUES(plan,1,'constraint-test-active',CURRENT_TIMESTAMP,'{}') RETURNING id INTO approval;
  -- 조건부 유일성은 철회한 승인을 허용하지만 두 번째 유효 승인은 막아야 한다.
  INSERT INTO allocation_approval(plan_id,plan_version,approval_ref,approved_at,approved_snapshot_json,revoked_at,revocation_reason)
  VALUES(plan,1,'constraint-test-revoked',CURRENT_TIMESTAMP,'{}',CURRENT_TIMESTAMP,'TEST');
  BEGIN
    INSERT INTO allocation_approval(plan_id,plan_version,approval_ref,approved_at,approved_snapshot_json)
    VALUES(plan,1,'constraint-test-active-2',CURRENT_TIMESTAMP,'{}');
    RAISE EXCEPTION 'FAIL: duplicate active approval accepted';
  EXCEPTION WHEN unique_violation THEN
    GET STACKED DIAGNOSTICS violated=CONSTRAINT_NAME;
    IF violated <> 'ux_approval_active_plan' THEN RAISE; END IF;
    RAISE NOTICE 'PASS: duplicate active approval rejected';
  END;

  INSERT INTO allocation_execution(item_id,execution_kind,idempotency_key,request_fingerprint,requested_amount,
    available_amount_at_check,status,approved_at,plan_id,plan_version,approval_id,check_ref,accepted_snapshot_json)
  VALUES(item,'MOCK_APPROVED','constraint-test-exec-1',repeat('a',64),1000,1000,'PENDING',CURRENT_TIMESTAMP,
    plan,1,approval,'constraint-test-check-1','{}');
  BEGIN
    INSERT INTO allocation_execution(item_id,execution_kind,idempotency_key,request_fingerprint,requested_amount,
      available_amount_at_check,status,approved_at,plan_id,plan_version,approval_id,check_ref,accepted_snapshot_json)
    VALUES(item,'MOCK_APPROVED','constraint-test-exec-2',repeat('b',64),1000,1000,'PENDING',CURRENT_TIMESTAMP,
      plan,1,approval,'constraint-test-check-2','{}');
    RAISE EXCEPTION 'FAIL: duplicate pending execution accepted';
  EXCEPTION WHEN unique_violation THEN
    GET STACKED DIAGNOSTICS violated=CONSTRAINT_NAME;
    IF violated <> 'ux_execution_pending_item' THEN RAISE; END IF;
    RAISE NOTICE 'PASS: duplicate pending execution rejected';
  END;

  INSERT INTO allocation_item_funding(item_id,reservation_id,amount,created_at)
  VALUES(item,reservation,100,CURRENT_TIMESTAMP);
  BEGIN
    INSERT INTO allocation_item_funding(item_id,reservation_id,amount,created_at)
    VALUES(item,reservation,100,CURRENT_TIMESTAMP);
    RAISE EXCEPTION 'FAIL: duplicate reservation funding accepted';
  EXCEPTION WHEN unique_violation THEN
    GET STACKED DIAGNOSTICS violated=CONSTRAINT_NAME;
    IF violated <> 'ux_funding_reservation' THEN RAISE; END IF;
    RAISE NOTICE 'PASS: duplicate reservation funding rejected';
  END;

  INSERT INTO allocation_item_funding(item_id,source_item_id,amount,created_at)
  VALUES(item,source_item,100,CURRENT_TIMESTAMP);
  BEGIN
    INSERT INTO allocation_item_funding(item_id,source_item_id,amount,created_at)
    VALUES(item,source_item,100,CURRENT_TIMESTAMP);
    RAISE EXCEPTION 'FAIL: duplicate source-item funding accepted';
  EXCEPTION WHEN unique_violation THEN
    GET STACKED DIAGNOSTICS violated=CONSTRAINT_NAME;
    IF violated <> 'ux_funding_source_item' THEN RAISE; END IF;
    RAISE NOTICE 'PASS: duplicate source-item funding rejected';
  END;
END $tests$;
ROLLBACK;
