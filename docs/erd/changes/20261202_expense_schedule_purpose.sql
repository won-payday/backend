-- #81: 기존 생활비 일정에 목적과 원천 지급 연결 추가. #17: 세부 항목·거래처 표시 컬럼 추가.
-- 승인된 scripts/expand_expense_schedule.py 경로만 사용. 앱 자동 실행 금지.
\set ON_ERROR_STOP on
DO $guard$ BEGIN
  IF current_setting('payday.seed_operation',true) IS DISTINCT FROM 'expense_schedule_purpose'
     OR current_setting('payday.seed_target',true) IS DISTINCT FROM current_database() THEN
    RAISE EXCEPTION 'Use the explicitly confirmed expense upgrade wrapper';
  END IF;
  IF to_regclass('public.expense_schedule') IS NULL OR to_regclass('public.planned_cashflow') IS NULL THEN
    RAISE EXCEPTION 'Required tables are absent; use approved fresh schema path';
  END IF;
  IF EXISTS (SELECT 1 FROM pg_class WHERE oid IN ('public.expense_schedule'::regclass,'public.planned_cashflow'::regclass) AND relkind<>'r')
     OR EXISTS (SELECT 1 FROM pg_inherits WHERE inhrelid IN ('public.expense_schedule'::regclass,'public.planned_cashflow'::regclass)
         OR inhparent IN ('public.expense_schedule'::regclass,'public.planned_cashflow'::regclass)) THEN
    RAISE EXCEPTION 'Unexpected expense schema shape';
  END IF;
END $guard$;

LOCK TABLE public.expense_schedule, public.planned_cashflow IN ACCESS EXCLUSIVE MODE;
CREATE TEMP TABLE payday_expense_expected (LIKE public.expense_schedule) ON COMMIT DROP;
ALTER TABLE pg_temp.payday_expense_expected ADD COLUMN IF NOT EXISTS purpose varchar(32);
ALTER TABLE pg_temp.payday_expense_expected ADD COLUMN IF NOT EXISTS origin_cashflow_id bigint;
-- #17 후속: 세부 항목·거래처 컬럼이 이미 있는 DB에서도 같은 허용 CHECK를 비교할 수 있게 한다. 없으면 파일 끝에서 추가한다.
ALTER TABLE pg_temp.payday_expense_expected ADD COLUMN IF NOT EXISTS item_type varchar(32);
ALTER TABLE pg_temp.payday_expense_expected ADD COLUMN IF NOT EXISTS counterparty_label varchar(100);
ALTER TABLE pg_temp.payday_expense_expected ADD CONSTRAINT ck_expected_old CHECK (
    (amount >= 0) AND
    (schedule_type IN ('RECURRING', 'ONE_TIME')) AND
    ((schedule_type = 'RECURRING' AND day_of_month IS NOT NULL AND day_of_month BETWEEN 1 AND 31 AND expense_date IS NULL) OR (schedule_type = 'ONE_TIME' AND day_of_month IS NULL AND expense_date IS NOT NULL)) AND
    (end_date >= start_date));
ALTER TABLE pg_temp.payday_expense_expected ADD CONSTRAINT ck_expected_new CHECK (
    (amount >= 0) AND
    (schedule_type IN ('RECURRING', 'ONE_TIME')) AND
    ((schedule_type = 'RECURRING' AND day_of_month IS NOT NULL AND day_of_month BETWEEN 1 AND 31 AND expense_date IS NULL) OR (schedule_type = 'ONE_TIME' AND day_of_month IS NULL AND expense_date IS NOT NULL)) AND
    (end_date >= start_date) AND
    (purpose IN ('LIVING','SAVING_INVESTMENT','DEBT','CARD','OTHER')) AND
    (origin_cashflow_id IS NULL OR schedule_type = 'RECURRING'));

-- Hibernate는 명시적 복합 CHECK 외에 enum 컬럼별 CHECK도 생성할 수 있다.
-- 허용되는 추가 CHECK는 아래 정확한 enum 표현식뿐이다. 예상 밖 제약은 그대로 중단한다.
ALTER TABLE pg_temp.payday_expense_expected
    ADD CHECK (schedule_type IN ('RECURRING','ONE_TIME')),
    ADD CHECK (schedule_type IN ('ONE_TIME','RECURRING')),
    ADD CHECK (payment_method IN ('BANK','CARD','UNKNOWN')),
    ADD CHECK (source_type IN ('USER_INPUT','HISTORY_INFERRED','MOCK')),
    ADD CHECK (source_type IN ('HISTORY_INFERRED','MOCK','USER_INPUT')),
    ADD CHECK (confirmation_status IN ('CONFIRMED','ESTIMATED','UNKNOWN')),
    ADD CHECK (purpose IN ('LIVING','SAVING_INVESTMENT','DEBT','CARD','OTHER')),
    ADD CHECK (purpose IN ('CARD','DEBT','LIVING','OTHER','SAVING_INVESTMENT')),
    -- #17 후속: Hibernate가 item_type enum 컬럼에 만드는 단일 컬럼 CHECK(선언 순서·정렬 순서)만 추가로 허용한다.
    ADD CHECK (item_type IN ('RENT','MAINTENANCE_FEE','GAS','ELECTRICITY','WATER','TELECOM','INSURANCE','LIVING_TRANSFER','LIVING_OTHER','CARD_BILL','SAVINGS_AUTO_DEPOSIT','SECURITIES_TRANSFER','SAVING_INVESTMENT_OTHER','LOAN_INSTALLMENT','DEBT_OTHER','OTHER')),
    ADD CHECK (item_type IN ('CARD_BILL','DEBT_OTHER','ELECTRICITY','GAS','INSURANCE','LIVING_OTHER','LIVING_TRANSFER','LOAN_INSTALLMENT','MAINTENANCE_FEE','OTHER','RENT','SAVINGS_AUTO_DEPOSIT','SAVING_INVESTMENT_OTHER','SECURITIES_TRANSFER','TELECOM','WATER'));

DO $upgrade$
DECLARE old_expr text; new_expr text; actual_expr text; column_count integer; original_count bigint;
BEGIN
  SELECT pg_get_expr(conbin,conrelid) INTO STRICT old_expr FROM pg_constraint
    WHERE conrelid='pg_temp.payday_expense_expected'::regclass AND conname='ck_expected_old';
  SELECT pg_get_expr(conbin,conrelid) INTO STRICT new_expr FROM pg_constraint
    WHERE conrelid='pg_temp.payday_expense_expected'::regclass AND conname='ck_expected_new';
  SELECT count(*) INTO column_count FROM pg_attribute
    WHERE attrelid='public.expense_schedule'::regclass AND attnum>0 AND NOT attisdropped
      AND attname IN ('purpose','origin_cashflow_id');
  IF EXISTS (
    SELECT 1 FROM pg_constraint c
    WHERE c.conrelid='public.expense_schedule'::regclass AND c.contype='c'
      AND c.conname<>'ck_expense_schedule_erd_v21'
      AND (NOT c.convalidated OR c.connoinherit OR NOT c.conislocal OR c.coninhcount<>0 OR c.conparentid<>0
        OR NOT EXISTS (
          SELECT 1 FROM pg_constraint e WHERE e.conrelid='pg_temp.payday_expense_expected'::regclass
            AND e.contype='c' AND e.conname NOT IN ('ck_expected_old','ck_expected_new')
            AND pg_get_expr(c.conbin,c.conrelid)=pg_get_expr(e.conbin,e.conrelid)
        ))
  ) THEN
    RAISE EXCEPTION 'Unexpected expense_schedule CHECK definition; review manually';
  END IF;
  SELECT pg_get_expr(conbin,conrelid) INTO actual_expr FROM pg_constraint
    WHERE conrelid='public.expense_schedule'::regclass AND conname='ck_expense_schedule_erd_v21' AND contype='c'
      AND convalidated AND NOT connoinherit AND conislocal AND coninhcount=0 AND conparentid=0;
  IF column_count=2 AND actual_expr IS NOT DISTINCT FROM new_expr THEN
    RAISE NOTICE 'expense_schedule already upgraded; verify current schema';
    RETURN;
  END IF;
  IF column_count<>0 OR actual_expr IS DISTINCT FROM old_expr THEN
    RAISE EXCEPTION 'Unexpected or partial expense_schedule definition; review manually';
  END IF;
  SELECT count(*) INTO original_count FROM public.expense_schedule;
  ALTER TABLE public.expense_schedule ADD COLUMN purpose varchar(32) NOT NULL DEFAULT 'LIVING';
  ALTER TABLE public.expense_schedule ADD COLUMN origin_cashflow_id bigint;
  ALTER TABLE public.expense_schedule ADD CONSTRAINT uq_expense_schedule_origin UNIQUE(origin_cashflow_id);
  ALTER TABLE public.expense_schedule ADD CONSTRAINT fk_expense_schedule_origin FOREIGN KEY(origin_cashflow_id)
    REFERENCES public.planned_cashflow(id);
  ALTER TABLE public.expense_schedule DROP CONSTRAINT ck_expense_schedule_erd_v21;
  ALTER TABLE public.expense_schedule ADD CONSTRAINT ck_expense_schedule_erd_v21 CHECK (
    (amount >= 0) AND
    (schedule_type IN ('RECURRING', 'ONE_TIME')) AND
    ((schedule_type = 'RECURRING' AND day_of_month IS NOT NULL AND day_of_month BETWEEN 1 AND 31 AND expense_date IS NULL) OR (schedule_type = 'ONE_TIME' AND day_of_month IS NULL AND expense_date IS NOT NULL)) AND
    (end_date >= start_date) AND
    (purpose IN ('LIVING','SAVING_INVESTMENT','DEBT','CARD','OTHER')) AND
    (origin_cashflow_id IS NULL OR schedule_type = 'RECURRING'));
  IF (SELECT count(*) FROM public.expense_schedule) IS DISTINCT FROM original_count
     OR EXISTS (SELECT 1 FROM public.expense_schedule WHERE purpose<>'LIVING' OR origin_cashflow_id IS NOT NULL) THEN
    RAISE EXCEPTION 'Expense schedule upgrade did not preserve old rows';
  END IF;
END $upgrade$;

-- #17 후속: 세부 항목·거래처 표시 컬럼(둘 다 NULL 허용). 기존 행은 NULL로 유지하고, 이미 있으면 변경하지 않는다.
-- item_type CHECK는 Hibernate가 enum 컬럼에 만드는 선언 순서 표현식과 같다. 이후 schema_checks가 최신 기준 전체 컬럼 수로 대조한다.
ALTER TABLE public.expense_schedule
  ADD COLUMN IF NOT EXISTS item_type varchar(32)
    CHECK (item_type IN ('RENT','MAINTENANCE_FEE','GAS','ELECTRICITY','WATER','TELECOM','INSURANCE','LIVING_TRANSFER','LIVING_OTHER','CARD_BILL','SAVINGS_AUTO_DEPOSIT','SECURITIES_TRANSFER','SAVING_INVESTMENT_OTHER','LOAN_INSTALLMENT','DEBT_OTHER','OTHER')),
  ADD COLUMN IF NOT EXISTS counterparty_label varchar(100);
