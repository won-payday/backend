-- #206: additive DEV candidate. Manual execution only AFTER #70 target, backup,
-- isolated restore, baseline model check, all writers/DDL drained, and explicit approval.
-- Never run against PRD or execute from Jenkins/Hibernate. No existing table is modified.
\set ON_ERROR_STOP on
\if :{?expected_db}
\else
  \echo 'Missing required expected_db; no changes'
  SELECT 1/0;
\endif
\if :{?expected_db_oid}
\else
  \echo 'Missing required expected_db_oid; no changes'
  SELECT 1/0;
\endif
\if :{?expected_system_identifier}
\else
  \echo 'Missing required expected_system_identifier; no changes'
  SELECT 1/0;
\endif
\if :{?expected_role}
\else
  \echo 'Missing required expected_role; no changes'
  SELECT 1/0;
\endif
\if :{?app_role}
\else
  \echo 'Missing required app_role; no changes'
  SELECT 1/0;
\endif
\if :{?approval}
\else
  \echo 'Missing required approval; no changes'
  SELECT 1/0;
\endif
BEGIN;
SET LOCAL search_path=pg_catalog,public,pg_temp;
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='30s';
SELECT (
    current_database()=:'expected_db'
    AND current_database() !~* '(prod|prd|production)'
    AND (SELECT oid::text FROM pg_database WHERE datname=current_database())=:'expected_db_oid'
    AND (SELECT system_identifier::text FROM pg_control_system())=:'expected_system_identifier'
    AND current_user=:'expected_role'
    AND :'approval' = 'ADD_PRESENTATION_STATE:' || :'expected_db' || ':' || :'expected_db_oid' || ':' || :'expected_system_identifier'
    AND current_setting('server_version_num')::integer BETWEEN 170000 AND 179999
    AND current_setting('transaction_read_only')='off'
    AND NOT pg_is_in_recovery()
    AND current_user<>:'app_role'
    AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname=:'app_role' AND rolcanlogin AND NOT rolsuper AND NOT rolbypassrls)
    AND has_schema_privilege(:'app_role','public','USAGE')
    AND has_database_privilege(:'app_role',current_database(),'CONNECT')
    AND (SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE')=42
    AND (SELECT count(*) FROM information_schema.columns WHERE table_schema='public')=666
    AND to_regclass('public.presentation_state') IS NULL
) AS target_ok \gset
\if :target_ok
\else
  \echo 'Target/approval/role/baseline mismatch; no changes'
  SELECT 1/0;
\endif

CREATE TABLE public.presentation_state(
  id BIGINT PRIMARY KEY,
  event_id UUID NOT NULL,
  expires_at TIMESTAMPTZ NOT NULL,
  state_json JSONB NOT NULL,
  CONSTRAINT ck_presentation_state_erd_v21 CHECK ((id = 1) AND (jsonb_typeof(state_json) = 'object'))
);
-- Limit changes to the new relation. Review unexpected inherited/default ACLs rather than
-- silently changing other roles or existing tables. No sequence is needed for fixed id=1.
REVOKE ALL ON TABLE public.presentation_state FROM PUBLIC;
GRANT SELECT,INSERT,UPDATE,DELETE ON TABLE public.presentation_state TO :"app_role";
SELECT (
    (SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE')=43
    AND (SELECT count(*) FROM information_schema.columns WHERE table_schema='public')=670
    AND (SELECT count(*) FROM public.presentation_state)=0
    AND has_table_privilege(:'app_role','public.presentation_state','SELECT')
    AND has_table_privilege(:'app_role','public.presentation_state','INSERT')
    AND has_table_privilege(:'app_role','public.presentation_state','UPDATE')
    AND has_table_privilege(:'app_role','public.presentation_state','DELETE')
    AND NOT has_table_privilege(:'app_role','public.presentation_state','TRUNCATE,REFERENCES,TRIGGER,MAINTAIN')
    AND NOT has_table_privilege(:'app_role','public.presentation_state','SELECT WITH GRANT OPTION,INSERT WITH GRANT OPTION,UPDATE WITH GRANT OPTION,DELETE WITH GRANT OPTION')
    AND NOT EXISTS (
        SELECT 1 FROM pg_class c CROSS JOIN LATERAL aclexplode(coalesce(c.relacl,acldefault('r',c.relowner))) a
        WHERE c.oid='public.presentation_state'::regclass
          AND a.grantee<>c.relowner
          AND (a.grantee<>(SELECT oid FROM pg_roles WHERE rolname=:'app_role')
               OR a.is_grantable OR a.privilege_type NOT IN ('SELECT','INSERT','UPDATE','DELETE'))
    )
) AS new_state_ok \gset
\if :new_state_ok
\else
  \echo 'Unexpected new table, row count, or grants; rolling back'
  SELECT 1/0;
\endif
COMMIT;
\echo 'PRESENTATION_STATE_ADDITIVE_COMMITTED: run independent post-checks before deploy'
