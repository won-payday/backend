-- #91: explicit upgrade only; no application to shared DB without approval/backup.
\set ON_ERROR_STOP on
\if :{?approved_db}
\else
  \echo 'approved_db must be supplied after target verification'
  \quit 3
\endif
SELECT current_database() = :'approved_db' AS target_ok \gset
\if :target_ok
\else
  \echo 'Unexpected database'
  \quit 3
\endif
BEGIN;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '120s';
LOCK TABLE public.allocation_plan, public.allocation_item IN ACCESS EXCLUSIVE MODE;
CREATE TEMP TABLE apply_keep_probe (LIKE public.allocation_item) ON COMMIT DROP;
ALTER TABLE apply_keep_probe ADD CONSTRAINT ck_old CHECK ((reserved_amount >= 0) AND (released_amount >= 0) AND (reserved_amount + released_amount <= planned_amount) AND (category IN ('LIVING','DEBT','SAVING','INVESTMENT','CASH_HOLD','CASH_BUFFER')) AND (purpose <> 'EXTRA_REPAYMENT' OR (loan_id IS NOT NULL AND quote_id IS NOT NULL AND savings_contract_id IS NULL)) AND (purpose <> 'SAVING_DEPOSIT' OR savings_contract_id IS NOT NULL) AND (purpose <> 'REQUIRED_PAYMENT' OR planned_cashflow_id IS NOT NULL) AND (num_nonnulls(loan_id,savings_contract_id) <= 1) AND (status IN ('PENDING', 'PARTIALLY_EXECUTED', 'EXECUTED', 'DEFERRED', 'FAILED', 'CANCELLED')) AND (execution_timing IN ('KEEP', 'WAIT', 'NOW')) AND (quote_id IS NULL OR loan_id IS NOT NULL) AND (execution_total_amount = planned_amount) AND (purpose <> 'EXTRA_CASH_RESERVE' OR (category = 'CASH_BUFFER' AND payment_account_id IS NOT NULL AND execution_timing = 'KEEP')) AND (purpose <> 'SECURITIES_DEPOSIT' OR (category = 'INVESTMENT' AND securities_account_id IS NOT NULL AND loan_id IS NULL AND savings_contract_id IS NULL AND quote_id IS NULL)) AND (planned_amount > 0) AND (execution_total_amount > 0) AND (purpose IN ('LIVING_RESERVE','REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','EXTRA_CASH_RESERVE','SECURITIES_DEPOSIT','CASH_HOLD')) AND (purpose NOT IN ('LIVING_RESERVE','EXTRA_CASH_RESERVE','CASH_HOLD') OR (execution_timing = 'KEEP' AND scheduled_date IS NULL)) AND (purpose NOT IN ('REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') OR (execution_timing IN ('WAIT','NOW') AND scheduled_date IS NOT NULL)) AND (plan_version > 0));
ALTER TABLE apply_keep_probe ADD CONSTRAINT ck_new CHECK ((reserved_amount >= 0) AND (released_amount >= 0) AND (reserved_amount + released_amount <= planned_amount) AND (category IN ('LIVING','DEBT','SAVING','INVESTMENT','CASH_HOLD','CASH_BUFFER')) AND (purpose <> 'EXTRA_REPAYMENT' OR (loan_id IS NOT NULL AND quote_id IS NOT NULL AND savings_contract_id IS NULL)) AND (purpose <> 'SAVING_DEPOSIT' OR savings_contract_id IS NOT NULL) AND (purpose <> 'REQUIRED_PAYMENT' OR planned_cashflow_id IS NOT NULL) AND (num_nonnulls(loan_id,savings_contract_id) <= 1) AND (status IN ('PENDING', 'PARTIALLY_EXECUTED', 'EXECUTED', 'DEFERRED', 'FAILED', 'CANCELLED')) AND (execution_timing IN ('KEEP', 'WAIT', 'NOW')) AND (quote_id IS NULL OR loan_id IS NOT NULL) AND (execution_total_amount = planned_amount) AND (purpose <> 'EXTRA_CASH_RESERVE' OR (category = 'CASH_BUFFER' AND payment_account_id IS NOT NULL AND execution_timing = 'KEEP')) AND (purpose <> 'SECURITIES_DEPOSIT' OR (category = 'INVESTMENT' AND securities_account_id IS NOT NULL AND loan_id IS NULL AND savings_contract_id IS NULL AND quote_id IS NULL)) AND (planned_amount > 0) AND (execution_total_amount > 0) AND (purpose IN ('LIVING_RESERVE','REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','EXTRA_CASH_RESERVE','SECURITIES_DEPOSIT','CASH_HOLD')) AND (purpose NOT IN ('LIVING_RESERVE','EXTRA_CASH_RESERVE','CASH_HOLD') OR (execution_timing = 'KEEP' AND scheduled_date IS NULL)) AND (purpose NOT IN ('REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') OR (scheduled_date IS NOT NULL AND (execution_timing IN ('WAIT','NOW') OR (execution_timing = 'KEEP' AND purpose IN ('REQUIRED_PAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') AND planned_cashflow_id IS NOT NULL)))) AND (plan_version > 0));
DO $upgrade$
DECLARE old_expr text; new_expr text; actual_expr text; checked boolean;
BEGIN
  SELECT pg_get_expr(conbin,conrelid) INTO STRICT old_expr FROM pg_constraint
    WHERE conrelid='pg_temp.apply_keep_probe'::regclass AND conname='ck_old';
  SELECT pg_get_expr(conbin,conrelid) INTO STRICT new_expr FROM pg_constraint
    WHERE conrelid='pg_temp.apply_keep_probe'::regclass AND conname='ck_new';
  SELECT pg_get_expr(conbin,conrelid),convalidated INTO STRICT actual_expr,checked FROM pg_constraint
    WHERE conrelid='public.allocation_item'::regclass AND conname='ck_allocation_item_erd_v21' AND contype='c';
  IF NOT checked OR actual_expr NOT IN (old_expr,new_expr) THEN
    RAISE EXCEPTION 'Unexpected allocation_item CHECK; stop without changes';
  END IF;
  IF actual_expr = old_expr THEN
    ALTER TABLE public.allocation_item ADD CONSTRAINT ck_allocation_item_apply_keep_new CHECK ((reserved_amount >= 0) AND (released_amount >= 0) AND (reserved_amount + released_amount <= planned_amount) AND (category IN ('LIVING','DEBT','SAVING','INVESTMENT','CASH_HOLD','CASH_BUFFER')) AND (purpose <> 'EXTRA_REPAYMENT' OR (loan_id IS NOT NULL AND quote_id IS NOT NULL AND savings_contract_id IS NULL)) AND (purpose <> 'SAVING_DEPOSIT' OR savings_contract_id IS NOT NULL) AND (purpose <> 'REQUIRED_PAYMENT' OR planned_cashflow_id IS NOT NULL) AND (num_nonnulls(loan_id,savings_contract_id) <= 1) AND (status IN ('PENDING', 'PARTIALLY_EXECUTED', 'EXECUTED', 'DEFERRED', 'FAILED', 'CANCELLED')) AND (execution_timing IN ('KEEP', 'WAIT', 'NOW')) AND (quote_id IS NULL OR loan_id IS NOT NULL) AND (execution_total_amount = planned_amount) AND (purpose <> 'EXTRA_CASH_RESERVE' OR (category = 'CASH_BUFFER' AND payment_account_id IS NOT NULL AND execution_timing = 'KEEP')) AND (purpose <> 'SECURITIES_DEPOSIT' OR (category = 'INVESTMENT' AND securities_account_id IS NOT NULL AND loan_id IS NULL AND savings_contract_id IS NULL AND quote_id IS NULL)) AND (planned_amount > 0) AND (execution_total_amount > 0) AND (purpose IN ('LIVING_RESERVE','REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','EXTRA_CASH_RESERVE','SECURITIES_DEPOSIT','CASH_HOLD')) AND (purpose NOT IN ('LIVING_RESERVE','EXTRA_CASH_RESERVE','CASH_HOLD') OR (execution_timing = 'KEEP' AND scheduled_date IS NULL)) AND (purpose NOT IN ('REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') OR (scheduled_date IS NOT NULL AND (execution_timing IN ('WAIT','NOW') OR (execution_timing = 'KEEP' AND purpose IN ('REQUIRED_PAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') AND planned_cashflow_id IS NOT NULL)))) AND (plan_version > 0));
    ALTER TABLE public.allocation_item DROP CONSTRAINT ck_allocation_item_erd_v21;
    ALTER TABLE public.allocation_item RENAME CONSTRAINT ck_allocation_item_apply_keep_new TO ck_allocation_item_erd_v21;
  END IF;
END $upgrade$;
ALTER TABLE public.allocation_plan ADD COLUMN IF NOT EXISTS applied_source_as_of TIMESTAMPTZ;
DO $verify$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_attribute a
      WHERE a.attrelid='public.allocation_plan'::regclass AND a.attname='applied_source_as_of'
        AND a.atttypid='timestamptz'::regtype AND NOT a.attnotnull AND NOT a.atthasdef AND NOT a.attisdropped) THEN
    RAISE EXCEPTION 'Unexpected applied_source_as_of type/default/nullability';
  END IF;
END $verify$;
COMMIT;
