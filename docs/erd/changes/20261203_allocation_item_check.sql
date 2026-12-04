-- 기존 Hibernate DB 전환 전용. 대상 DB·백업 복원 및 영향 건수를 확인한 뒤 실행한다.
-- 충돌 행은 승인·실행 이력과 함께 검토한다. 이 스크립트는 행을 변경하지 않는다.
-- 커밋 전 오류는 전체 롤백된다. 커밋 후 이전 버전 복구는 사전 백업을 사용한다.
BEGIN;
SET LOCAL lock_timeout = '5s';
LOCK TABLE public.allocation_item IN ACCESS EXCLUSIVE MODE;
CREATE TEMP TABLE allocation_check_probe (LIKE public.allocation_item) ON COMMIT DROP;
ALTER TABLE public.allocation_item ADD CONSTRAINT ck_allocation_item_upgrade CHECK (
    (reserved_amount >= 0)
    AND (released_amount >= 0)
    AND (reserved_amount + released_amount <= planned_amount)
    AND (category IN ('LIVING','DEBT','SAVING','INVESTMENT','CASH_HOLD','CASH_BUFFER'))
    AND (purpose <> 'EXTRA_REPAYMENT' OR (loan_id IS NOT NULL AND quote_id IS NOT NULL AND savings_contract_id IS NULL))
    AND (purpose <> 'SAVING_DEPOSIT' OR savings_contract_id IS NOT NULL)
    AND (purpose <> 'REQUIRED_PAYMENT' OR planned_cashflow_id IS NOT NULL)
    AND (num_nonnulls(loan_id,savings_contract_id) <= 1)
    AND (status IN ('PENDING', 'PARTIALLY_EXECUTED', 'EXECUTED', 'DEFERRED', 'FAILED', 'CANCELLED'))
    AND (execution_timing IN ('KEEP', 'WAIT', 'NOW'))
    AND (quote_id IS NULL OR loan_id IS NOT NULL)
    AND (execution_total_amount = planned_amount)
    AND (purpose <> 'EXTRA_CASH_RESERVE' OR (category = 'CASH_BUFFER' AND payment_account_id IS NOT NULL AND execution_timing = 'KEEP'))
    AND (purpose <> 'SECURITIES_DEPOSIT' OR (category = 'INVESTMENT' AND securities_account_id IS NOT NULL AND loan_id IS NULL AND savings_contract_id IS NULL AND quote_id IS NULL))
    AND (planned_amount > 0)
    AND (execution_total_amount > 0)
    AND (purpose IN ('LIVING_RESERVE','REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','EXTRA_CASH_RESERVE','SECURITIES_DEPOSIT','CASH_HOLD'))
    AND (purpose NOT IN ('LIVING_RESERVE','EXTRA_CASH_RESERVE','CASH_HOLD') OR (execution_timing = 'KEEP' AND scheduled_date IS NULL))
    AND (purpose NOT IN ('REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') OR (execution_timing IN ('WAIT','NOW') AND scheduled_date IS NOT NULL))
    AND (plan_version > 0)
) NOT VALID;
ALTER TABLE allocation_check_probe ADD CONSTRAINT expected_old CHECK (
    (reserved_amount >= 0)
    AND (released_amount >= 0)
    AND (reserved_amount + released_amount <= planned_amount)
    AND (category IN ('LIVING','DEBT','SAVING','INVESTMENT','CASH_HOLD','CASH_BUFFER'))
    AND (purpose <> 'EXTRA_REPAYMENT' OR (loan_id IS NOT NULL AND quote_id IS NOT NULL AND savings_contract_id IS NULL))
    AND (purpose <> 'SAVING_DEPOSIT' OR savings_contract_id IS NOT NULL)
    AND (purpose <> 'REQUIRED_PAYMENT' OR planned_cashflow_id IS NOT NULL)
    AND (num_nonnulls(loan_id,savings_contract_id) <= 1)
    AND (status IN ('PENDING', 'PARTIALLY_EXECUTED', 'EXECUTED', 'DEFERRED', 'FAILED', 'CANCELLED'))
    AND (execution_timing IN ('KEEP', 'WAIT', 'NOW'))
    AND (quote_id IS NULL OR loan_id IS NOT NULL)
    AND (execution_total_amount >= planned_amount)
    AND (purpose <> 'EXTRA_CASH_RESERVE' OR (category = 'CASH_BUFFER' AND payment_account_id IS NOT NULL AND execution_timing = 'KEEP'))
    AND (purpose <> 'SECURITIES_DEPOSIT' OR (category = 'INVESTMENT' AND securities_account_id IS NOT NULL AND loan_id IS NULL AND savings_contract_id IS NULL AND quote_id IS NULL))
    AND (planned_amount >= 0 AND (planned_amount > 0 OR purpose = 'REQUIRED_PAYMENT'))
    AND (execution_total_amount > 0)
    AND (purpose IN ('LIVING_RESERVE','REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','EXTRA_CASH_RESERVE','SECURITIES_DEPOSIT','CASH_HOLD'))
    AND (purpose NOT IN ('LIVING_RESERVE','EXTRA_CASH_RESERVE','CASH_HOLD') OR (execution_timing = 'KEEP' AND scheduled_date IS NULL))
    AND (purpose NOT IN ('REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') OR (execution_timing IN ('WAIT','NOW') AND scheduled_date IS NOT NULL))
    AND (plan_version > 0)
);
DO $migration$
DECLARE
    old_expr text;
    new_expr text;
    current_expr text;
    affected bigint;
BEGIN
    SELECT pg_get_expr(conbin, conrelid) INTO STRICT new_expr FROM pg_constraint
      WHERE conrelid='public.allocation_item'::regclass AND conname='ck_allocation_item_upgrade';
    SELECT pg_get_expr(conbin, conrelid) INTO STRICT old_expr FROM pg_constraint
      WHERE conrelid='pg_temp.allocation_check_probe'::regclass AND conname='expected_old';
    SELECT pg_get_expr(conbin, conrelid) INTO STRICT current_expr FROM pg_constraint
      WHERE conrelid='public.allocation_item'::regclass AND conname='ck_allocation_item_erd_v21' AND convalidated;
    IF current_expr = new_expr THEN
        ALTER TABLE public.allocation_item DROP CONSTRAINT ck_allocation_item_upgrade;
        RETURN;
    END IF;
    IF current_expr <> old_expr THEN RAISE EXCEPTION 'Unexpected allocation_item constraint'; END IF;
    SELECT count(*) INTO affected FROM public.allocation_item WHERE planned_amount <= 0 OR execution_total_amount <> planned_amount;
    IF affected > 0 THEN RAISE EXCEPTION 'Historical allocation items requiring review: %', affected; END IF;
    ALTER TABLE public.allocation_item VALIDATE CONSTRAINT ck_allocation_item_upgrade;
    ALTER TABLE public.allocation_item DROP CONSTRAINT ck_allocation_item_erd_v21;
    ALTER TABLE public.allocation_item RENAME CONSTRAINT ck_allocation_item_upgrade TO ck_allocation_item_erd_v21;
END $migration$;
COMMIT;
