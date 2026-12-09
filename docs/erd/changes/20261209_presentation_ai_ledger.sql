-- #197: additive only; manually apply after approval and backup, before WAS validate.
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
CREATE TABLE IF NOT EXISTS public.presentation_ai_ledger (
    event_id UUID PRIMARY KEY,
    records TEXT NOT NULL
);
DO $verify$
BEGIN
  IF (SELECT count(*) FROM pg_attribute WHERE attrelid='public.presentation_ai_ledger'::regclass AND attnum>0 AND NOT attisdropped) <> 2
     OR NOT EXISTS (
       SELECT 1 FROM pg_attribute WHERE attrelid='public.presentation_ai_ledger'::regclass
       AND attname='event_id' AND NOT attisdropped AND atttypid='uuid'::regtype AND attnotnull AND NOT atthasdef
     )
     OR NOT EXISTS (
       SELECT 1 FROM pg_attribute WHERE attrelid='public.presentation_ai_ledger'::regclass
       AND attname='records' AND NOT attisdropped AND atttypid='text'::regtype AND attnotnull AND NOT atthasdef
     )
     OR NOT EXISTS (
       SELECT 1 FROM pg_constraint c JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attname='event_id'
       WHERE c.conrelid='public.presentation_ai_ledger'::regclass AND c.contype='p'
       AND c.conkey=ARRAY[a.attnum]::smallint[] AND c.convalidated AND NOT c.condeferrable
     )
  THEN RAISE EXCEPTION 'Unexpected presentation_ai_ledger schema; review manually';
  END IF;
END $verify$;
COMMIT;
