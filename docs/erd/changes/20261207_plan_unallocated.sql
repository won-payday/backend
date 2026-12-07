-- #152: approved additive upgrade only. No existing row changes or reset.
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
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='120s';
LOCK TABLE public.allocation_plan IN ACCESS EXCLUSIVE MODE;
ALTER TABLE public.allocation_plan ADD COLUMN IF NOT EXISTS unallocated_amount BIGINT;
DO $verify_column$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid='public.allocation_plan'::regclass
      AND attname='unallocated_amount' AND atttypid='bigint'::regtype AND NOT attnotnull AND NOT atthasdef AND NOT attisdropped) THEN
    RAISE EXCEPTION 'Unexpected unallocated_amount type/default/nullability';
  END IF;
END $verify_column$;
CREATE TEMP TABLE plan_remaining_probe (LIKE public.allocation_plan) ON COMMIT DROP;
ALTER TABLE plan_remaining_probe ADD CONSTRAINT ck_old CHECK ((deposit_amount > 0 AND principal_amount > 0 AND principal_amount <= deposit_amount) AND (next_payday > this_payday) AND (lock_version >= 0) AND (status IN ('READY_FOR_CONFIRMATION','CONFIRMED','PARTIALLY_EXECUTED','COMPLETED','CANCELLED')) AND (status NOT IN ('CONFIRMED','PARTIALLY_EXECUTED','COMPLETED') OR confirmed_at IS NOT NULL) AND (status <> 'READY_FOR_CONFIRMATION' OR confirmed_at IS NULL) AND (plan_version > 0 AND applied_data_version > 0) AND (selected_role IN ('pudding','wibee','dooji')) AND (applied_at >= selected_at) AND (confirmed_at IS NULL OR confirmed_at >= applied_at) AND (apply_request_fingerprint ~ '^[0-9a-f]{64}$'));
ALTER TABLE plan_remaining_probe ADD CONSTRAINT ck_new CHECK ((deposit_amount > 0 AND principal_amount > 0 AND principal_amount <= deposit_amount) AND (next_payday > this_payday) AND (lock_version >= 0) AND (status IN ('READY_FOR_CONFIRMATION','CONFIRMED','PARTIALLY_EXECUTED','COMPLETED','CANCELLED')) AND (status NOT IN ('CONFIRMED','PARTIALLY_EXECUTED','COMPLETED') OR confirmed_at IS NOT NULL) AND (status <> 'READY_FOR_CONFIRMATION' OR confirmed_at IS NULL) AND (plan_version > 0 AND applied_data_version > 0) AND (selected_role IN ('pudding','wibee','dooji')) AND (applied_at >= selected_at) AND (confirmed_at IS NULL OR confirmed_at >= applied_at) AND (apply_request_fingerprint ~ '^[0-9a-f]{64}$') AND (unallocated_amount IS NULL OR (unallocated_amount >= 0 AND unallocated_amount <= deposit_amount - principal_amount)));
DO $upgrade$
DECLARE old_expr text; new_expr text; actual_expr text; checked boolean;
BEGIN
  SELECT pg_get_expr(conbin,conrelid) INTO STRICT old_expr FROM pg_constraint WHERE conrelid='pg_temp.plan_remaining_probe'::regclass AND conname='ck_old';
  SELECT pg_get_expr(conbin,conrelid) INTO STRICT new_expr FROM pg_constraint WHERE conrelid='pg_temp.plan_remaining_probe'::regclass AND conname='ck_new';
  SELECT pg_get_expr(conbin,conrelid),convalidated INTO STRICT actual_expr,checked FROM pg_constraint WHERE conrelid='public.allocation_plan'::regclass AND conname='ck_allocation_plan_erd_v21' AND contype='c';
  IF NOT checked OR actual_expr NOT IN (old_expr,new_expr) THEN RAISE EXCEPTION 'Unexpected allocation_plan CHECK; stop without changes'; END IF;
  IF actual_expr = old_expr THEN
    ALTER TABLE public.allocation_plan ADD CONSTRAINT ck_allocation_plan_remaining_new CHECK ((deposit_amount > 0 AND principal_amount > 0 AND principal_amount <= deposit_amount) AND (next_payday > this_payday) AND (lock_version >= 0) AND (status IN ('READY_FOR_CONFIRMATION','CONFIRMED','PARTIALLY_EXECUTED','COMPLETED','CANCELLED')) AND (status NOT IN ('CONFIRMED','PARTIALLY_EXECUTED','COMPLETED') OR confirmed_at IS NOT NULL) AND (status <> 'READY_FOR_CONFIRMATION' OR confirmed_at IS NULL) AND (plan_version > 0 AND applied_data_version > 0) AND (selected_role IN ('pudding','wibee','dooji')) AND (applied_at >= selected_at) AND (confirmed_at IS NULL OR confirmed_at >= applied_at) AND (apply_request_fingerprint ~ '^[0-9a-f]{64}$') AND (unallocated_amount IS NULL OR (unallocated_amount >= 0 AND unallocated_amount <= deposit_amount - principal_amount)));
    ALTER TABLE public.allocation_plan DROP CONSTRAINT ck_allocation_plan_erd_v21;
    ALTER TABLE public.allocation_plan RENAME CONSTRAINT ck_allocation_plan_remaining_new TO ck_allocation_plan_erd_v21;
  END IF;
END $upgrade$;
COMMIT;
