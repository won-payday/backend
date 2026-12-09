-- 거래 분류 출처(classification_source): additive only, 재실행 안전. 승인·백업 후 수동 실행.
\set ON_ERROR_STOP on
\if :{?expected_db}
\else
  DO $identity$ BEGIN RAISE EXCEPTION 'Missing or mismatched approved database identity'; END $identity$;
\endif
\if :{?expected_db_oid}
\else
  DO $identity$ BEGIN RAISE EXCEPTION 'Missing or mismatched approved database identity'; END $identity$;
\endif
\if :{?expected_system_identifier}
\else
  DO $identity$ BEGIN RAISE EXCEPTION 'Missing or mismatched approved database identity'; END $identity$;
\endif
SELECT current_database() = :'expected_db'
  AND (SELECT oid::text FROM pg_database WHERE datname=current_database()) = :'expected_db_oid'
  AND (SELECT system_identifier::text FROM pg_control_system()) = :'expected_system_identifier'
  AND NOT pg_is_in_recovery() AS target_ok \gset
\if :target_ok
\else
  DO $identity$ BEGIN RAISE EXCEPTION 'Missing or mismatched approved database identity'; END $identity$;
\endif
BEGIN;
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='120s';
ALTER TABLE public.bank_transaction ADD COLUMN IF NOT EXISTS classification_source VARCHAR(32) DEFAULT 'SOURCE' NOT NULL;
ALTER TABLE public.card_usage ADD COLUMN IF NOT EXISTS classification_source VARCHAR(32) DEFAULT 'SOURCE' NOT NULL;
DO $check$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname='ck_bank_transaction_classification_source' AND conrelid='public.bank_transaction'::regclass) THEN
    ALTER TABLE public.bank_transaction ADD CONSTRAINT ck_bank_transaction_classification_source
      CHECK (classification_source IN ('SOURCE', 'RULE', 'PATTERN', 'CUSTOMER'));
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname='ck_card_usage_classification_source' AND conrelid='public.card_usage'::regclass) THEN
    ALTER TABLE public.card_usage ADD CONSTRAINT ck_card_usage_classification_source
      CHECK (classification_source IN ('SOURCE', 'RULE', 'PATTERN', 'CUSTOMER'));
  END IF;
END $check$;
DO $verify$
BEGIN
  IF (SELECT count(*) FROM pg_attribute
      WHERE attrelid IN ('public.bank_transaction'::regclass,'public.card_usage'::regclass)
        AND attname='classification_source' AND NOT attisdropped
        AND format_type(atttypid,atttypmod)='character varying(32)'
        AND attnotnull AND atthasdef) <> 2 THEN
    RAISE EXCEPTION 'Unexpected classification_source type/default/nullability';
  END IF;
END $verify$;
COMMIT;
