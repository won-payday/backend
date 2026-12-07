-- #155: additive only; execute manually after approval and backup.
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
ALTER TABLE public.payday_setting ADD COLUMN IF NOT EXISTS company_display_name VARCHAR(100);
DO $verify$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_attribute
    WHERE attrelid='public.payday_setting'::regclass
      AND attname='company_display_name' AND NOT attisdropped
      AND format_type(atttypid,atttypmod)='character varying(100)'
      AND NOT attnotnull AND NOT atthasdef
  ) THEN
    RAISE EXCEPTION 'Unexpected company_display_name type/default/nullability';
  END IF;
END $verify$;
COMMIT;
