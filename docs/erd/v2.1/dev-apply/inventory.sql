-- #70: read-only inventory. Run only on independently identified DEV or isolated DB.
-- psql -X -v ON_ERROR_STOP=1 -v app_role=... -f inventory.sql
-- Output is private operational evidence; do not publish credentials or business rows.
\set ON_ERROR_STOP on
\pset pager off
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout='120s';
SET LOCAL lock_timeout='5s';
SET LOCAL row_security=off;
SET LOCAL search_path=pg_catalog;
SET LOCAL timezone='Asia/Seoul';

SELECT current_database() AS db, d.oid AS db_oid, current_user AS connected_role,
       session_user, pg_get_userbyid(d.datdba) AS db_owner, d.datacl,
       inet_server_addr() AS server_addr, inet_server_port() AS server_port,
       current_setting('server_version') AS version, pg_is_in_recovery() AS recovery,
       clock_timestamp() AS checked_at, pg_database_size(d.oid) AS db_bytes
FROM pg_database d WHERE d.datname=current_database();
SELECT has_function_privilege(current_user,'pg_catalog.pg_control_system()','EXECUTE') AS can_read_cluster_id \gset
\if :can_read_cluster_id
SELECT system_identifier FROM pg_control_system();
\else
\echo CLUSTER_ID_UNKNOWN: obtain independently from authorized infrastructure administrator.
\endif

SELECT extname,extversion,n.nspname,pg_get_userbyid(extowner) AS owner
FROM pg_extension e JOIN pg_namespace n ON n.oid=e.extnamespace ORDER BY extname;
SELECT nspname,pg_get_userbyid(nspowner) AS owner,nspacl
FROM pg_namespace WHERE nspname !~ '^pg_' AND nspname<>'information_schema' ORDER BY nspname;
SELECT rolname,rolsuper,rolinherit,rolcreaterole,rolcreatedb,rolcanlogin,rolreplication,rolbypassrls
FROM pg_roles WHERE rolname=current_user OR rolname=session_user ORDER BY rolname;
\if :{?app_role}
SELECT rolname,rolcanlogin,rolsuper,rolbypassrls,
       has_database_privilege(rolname,current_database(),'CONNECT') AS db_connect,
       has_schema_privilege(rolname,'public','USAGE') AS public_usage,
       has_schema_privilege(rolname,'public','CREATE') AS public_create
FROM pg_roles WHERE rolname=:'app_role';
SELECT pg_get_userbyid(member) AS member_role,pg_get_userbyid(roleid) AS granted_role,admin_option
FROM pg_auth_members WHERE member=(SELECT oid FROM pg_roles WHERE rolname=:'app_role');
SELECT c.relname, c.relkind,pg_get_userbyid(c.relowner) AS owner,c.relacl,
       CASE WHEN c.relkind IN ('r','p') THEN has_table_privilege(:'app_role',c.oid,'SELECT') END AS can_select,
       CASE WHEN c.relkind IN ('r','p') THEN has_table_privilege(:'app_role',c.oid,'INSERT') END AS can_insert,
       CASE WHEN c.relkind IN ('r','p') THEN has_table_privilege(:'app_role',c.oid,'UPDATE') END AS can_update,
       CASE WHEN c.relkind IN ('r','p') THEN has_table_privilege(:'app_role',c.oid,'DELETE') END AS can_delete,
       CASE WHEN c.relkind='S' THEN has_sequence_privilege(:'app_role',c.oid,'USAGE') END AS seq_usage,
       CASE WHEN c.relkind='S' THEN has_sequence_privilege(:'app_role',c.oid,'SELECT') END AS seq_select,
       CASE WHEN c.relkind='S' THEN has_sequence_privilege(:'app_role',c.oid,'UPDATE') END AS seq_update
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' AND c.relkind IN ('r','p','S') ORDER BY c.relname;
\else
\echo APP_ROLE_UNKNOWN: do not treat missing privilege evidence as approval.
\endif

SELECT n.nspname,c.relname,c.relkind,pg_get_userbyid(c.relowner) AS owner,c.relacl,c.relrowsecurity
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname !~ '^pg_' AND n.nspname<>'information_schema'
AND c.relkind IN ('r','p','v','m','S','f') ORDER BY n.nspname,c.relname;
SELECT format('SELECT %L AS relation,count(*) AS exact_rows FROM %s%I.%I;',
 n.nspname||'.'||c.relname,CASE WHEN c.relkind='r' THEN 'ONLY ' ELSE '' END,n.nspname,c.relname)
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname !~ '^pg_' AND n.nspname<>'information_schema' AND c.relkind IN ('r','m')
ORDER BY n.nspname,c.relname \gexec
SELECT count(*) AS public_tables,
       coalesce(sum((SELECT count(*) FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attnum>0 AND NOT a.attisdropped)),0) AS columns
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND c.relkind IN ('r','p');
SELECT c.relname,a.attnum,a.attname,format_type(a.atttypid,a.atttypmod) AS type,a.attnotnull,
       a.attidentity,a.attgenerated,pg_get_expr(d.adbin,d.adrelid) AS default_expr
FROM pg_attribute a JOIN pg_class c ON c.oid=a.attrelid JOIN pg_namespace n ON n.oid=c.relnamespace
LEFT JOIN pg_attrdef d ON d.adrelid=a.attrelid AND d.adnum=a.attnum
WHERE n.nspname='public' AND c.relkind IN ('r','p') AND a.attnum>0 AND NOT a.attisdropped ORDER BY c.relname,a.attnum;
SELECT c.relname,k.conname,k.contype,k.convalidated,k.condeferrable,k.condeferred,pg_get_constraintdef(k.oid) AS definition
FROM pg_constraint k JOIN pg_class c ON c.oid=k.conrelid JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' ORDER BY c.relname,k.conname;
SELECT t.relname AS table_name,c.relname AS index_name,i.indisvalid,i.indisready,i.indisunique,pg_get_indexdef(c.oid) AS definition
FROM pg_index i JOIN pg_class c ON c.oid=i.indexrelid JOIN pg_class t ON t.oid=i.indrelid
JOIN pg_namespace n ON n.oid=t.relnamespace WHERE n.nspname='public' ORDER BY t.relname,c.relname;

-- No query text, session token, password hash, or request payload.
SELECT usename,application_name,backend_type,state,wait_event_type,count(*) AS sessions
FROM pg_stat_activity WHERE datname=current_database() AND pid<>pg_backend_pid()
GROUP BY 1,2,3,4,5 ORDER BY 1,2,3,4,5;
SELECT count(*) AS prepared_transactions FROM pg_prepared_xacts WHERE database=current_database();

SELECT count(*)=5 AS has_work FROM pg_attribute WHERE attrelid=to_regclass('public.analysis_session')
AND attnum>0 AND NOT attisdropped AND attname IN ('status','work_token','work_expires_at','expires_at','absolute_expires_at') \gset
\if :has_work
SELECT status,count(*) AS sessions,
 count(*) FILTER(WHERE expires_at>clock_timestamp() AND absolute_expires_at>clock_timestamp()) AS live,
 count(*) FILTER(WHERE work_token IS NOT NULL AND work_expires_at>clock_timestamp()) AS active_work_rights
FROM public.analysis_session GROUP BY status ORDER BY status;
\else
\echo ANALYSIS_SESSION_SCHEMA_UNKNOWN
\endif
SELECT to_regclass('public.finance_access_request') IS NOT NULL AS has_evidence \gset
\if :has_evidence
SELECT count(*) AS finance_access_evidence_rows FROM public.finance_access_request;
\endif
SELECT to_regclass('public.allocation_plan') IS NOT NULL AS has_plan \gset
\if :has_plan
SELECT count(*) AS permanent_plan_rows FROM public.allocation_plan;
\endif
SELECT count(*)=1 AS has_revoke FROM pg_attribute WHERE attrelid=to_regclass('public.allocation_approval') AND attname='revoked_at' AND NOT attisdropped \gset
\if :has_revoke
SELECT count(*) AS approvals,count(*) FILTER(WHERE revoked_at IS NULL) AS non_revoked FROM public.allocation_approval;
\endif
SELECT count(*)=1 AS has_exec FROM pg_attribute WHERE attrelid=to_regclass('public.allocation_execution') AND attname='status' AND NOT attisdropped \gset
\if :has_exec
SELECT status,count(*) AS executions FROM public.allocation_execution GROUP BY status ORDER BY status;
\else
\echo EXECUTION_SCHEMA_UNKNOWN
\endif
SELECT count(*)=3 AS has_sync FROM pg_attribute WHERE attrelid=to_regclass('public.finance_sync')
AND attname IN ('user_id','requested_at','data_as_of') AND NOT attisdropped \gset
\if :has_sync
SELECT user_id,count(*) AS rows,min(requested_at),max(requested_at),min(data_as_of),max(data_as_of)
FROM public.finance_sync GROUP BY user_id ORDER BY user_id;
\endif
SELECT count(*)=2 AS has_users FROM pg_attribute WHERE attrelid=to_regclass('public.users')
AND attname IN ('login_id','password_hash') AND NOT attisdropped \gset
\if :has_users
SELECT count(*) AS accounts,
 count(*) FILTER(WHERE login_id IN ('PAYDAY','PAYDAY02','PAYDAY03','PAYDAY04','PAYDAY05')) AS demo_accounts,
 count(*) FILTER(WHERE login_id IN ('PAYDAY','PAYDAY02','PAYDAY03','PAYDAY04','PAYDAY05')
  AND left(password_hash,4) IN ('$2a$','$2b$','$2y$') AND substring(password_hash from 5 for 3)='12$') AS demo_bcrypt12
FROM public.users;
\endif
ROLLBACK;
