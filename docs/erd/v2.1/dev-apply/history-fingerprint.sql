-- #70 used-history preservation fingerprint. NOT an initial Seed validator.
-- All writers must already be drained/stopped. Compare source and isolated restore
-- on the same PostgreSQL major version with identical role/extension semantics.
-- psql -X -qAt -v expected_db=... -v expected_db_oid=... -v expected_system_identifier=... -f history-fingerprint.sql
\set ON_ERROR_STOP on
\pset pager off
\if :{?expected_db}
\else
\echo Missing independently confirmed expected_db
SELECT 1/0;
\endif
\if :{?expected_db_oid}
\else
\echo Missing independently confirmed expected_db_oid
SELECT 1/0;
\endif
\if :{?expected_system_identifier}
\else
\echo Missing independently confirmed expected_system_identifier
SELECT 1/0;
\endif
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout='120s';
SET LOCAL lock_timeout='5s';
SET LOCAL row_security=off;
SET LOCAL search_path=pg_catalog;
SET LOCAL timezone='UTC';
SET LOCAL datestyle='ISO, YMD';
SET LOCAL intervalstyle='postgres';
SELECT current_database()=:'expected_db'
 AND (SELECT oid::text FROM pg_database WHERE datname=current_database())=:'expected_db_oid'
 AND (SELECT system_identifier::text FROM pg_control_system())=:'expected_system_identifier' AS target_ok \gset
\if :target_ok
\else
\echo TARGET_MISMATCH
SELECT 1/0;
\endif
-- Unsupported objects must not silently pass a partial comparison.
SELECT NOT EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
 WHERE c.relkind='f' AND n.nspname !~ '^pg_' AND n.nspname<>'information_schema')
 AND NOT EXISTS(SELECT 1 FROM pg_largeobject_metadata) AS supported \gset
\if :supported
\else
\echo FOREIGN_TABLE_OR_LARGE_OBJECT_REQUIRES_SEPARATE_VALIDATION
SELECT 1/0;
\endif

SELECT jsonb_build_array('schema',nspname,pg_get_userbyid(nspowner),nspacl)
FROM pg_namespace WHERE nspname !~ '^pg_' AND nspname<>'information_schema' ORDER BY nspname COLLATE "C";
SELECT jsonb_build_array('extension',e.extname,e.extversion,n.nspname,pg_get_userbyid(e.extowner))
FROM pg_extension e JOIN pg_namespace n ON n.oid=e.extnamespace ORDER BY e.extname COLLATE "C";
SELECT jsonb_build_array('relation',n.nspname,c.relname,c.relkind,pg_get_userbyid(c.relowner),c.relacl,c.relrowsecurity,c.relforcerowsecurity)
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname !~ '^pg_' AND n.nspname<>'information_schema'
AND c.relkind IN ('r','p','v','m','S') ORDER BY n.nspname COLLATE "C",c.relname COLLATE "C";
-- Logical ordinal of surviving columns: pg_dump compacts dropped-column slots.
-- Keep attnum for ordering and catalog joins; never compare old/new fingerprint formats.
SELECT jsonb_build_array('column',n.nspname,c.relname,
 row_number() OVER (PARTITION BY a.attrelid ORDER BY a.attnum),a.attname,format_type(a.atttypid,a.atttypmod),
 a.attnotnull,a.attidentity,a.attgenerated,pg_get_expr(d.adbin,d.adrelid),a.attacl)
FROM pg_attribute a JOIN pg_class c ON c.oid=a.attrelid JOIN pg_namespace n ON n.oid=c.relnamespace
LEFT JOIN pg_attrdef d ON d.adrelid=a.attrelid AND d.adnum=a.attnum
WHERE n.nspname !~ '^pg_' AND n.nspname<>'information_schema' AND c.relkind IN ('r','p','v','m')
AND a.attnum>0 AND NOT a.attisdropped ORDER BY n.nspname COLLATE "C",c.relname COLLATE "C",a.attnum;
SELECT jsonb_build_array('constraint',n.nspname,c.relname,k.conname,k.contype,k.convalidated,k.condeferrable,k.condeferred,pg_get_constraintdef(k.oid))
FROM pg_constraint k JOIN pg_class c ON c.oid=k.conrelid JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname !~ '^pg_' AND n.nspname<>'information_schema'
ORDER BY n.nspname COLLATE "C",c.relname COLLATE "C",k.conname COLLATE "C";
SELECT jsonb_build_array('index',n.nspname,t.relname,c.relname,i.indisvalid,i.indisready,i.indisunique,pg_get_indexdef(c.oid))
FROM pg_index i JOIN pg_class c ON c.oid=i.indexrelid JOIN pg_class t ON t.oid=i.indrelid JOIN pg_namespace n ON n.oid=t.relnamespace
WHERE n.nspname !~ '^pg_' AND n.nspname<>'information_schema'
ORDER BY n.nspname COLLATE "C",t.relname COLLATE "C",c.relname COLLATE "C";
SELECT jsonb_build_array('default_acl',pg_get_userbyid(d.defaclrole),n.nspname,d.defaclobjtype,d.defaclacl)
FROM pg_default_acl d LEFT JOIN pg_namespace n ON n.oid=d.defaclnamespace
ORDER BY pg_get_userbyid(d.defaclrole)::text COLLATE "C",n.nspname COLLATE "C",d.defaclobjtype;
SELECT jsonb_build_array('sequence_definition',n.nspname,c.relname,format_type(s.seqtypid,NULL),s.seqstart,s.seqincrement,s.seqmin,s.seqmax,s.seqcache,s.seqcycle)
FROM pg_sequence s JOIN pg_class c ON c.oid=s.seqrelid JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname !~ '^pg_' AND n.nspname<>'information_schema'
ORDER BY n.nspname COLLATE "C",c.relname COLLATE "C";
SELECT format('SELECT jsonb_build_array(''sequence_state'',%L,%L,last_value,is_called) FROM %I.%I;',
 n.nspname,c.relname,n.nspname,c.relname)
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE c.relkind='S' AND n.nspname !~ '^pg_' AND n.nspname<>'information_schema'
ORDER BY n.nspname COLLATE "C",c.relname COLLATE "C" \gexec
-- Row hashes sorted with C collation: order independent, duplicate sensitive.
-- Small DEV/demo DB only; larger data requires a reviewed streaming alternative.
SELECT format('SELECT jsonb_build_array(''rows'',%L,%L,count(*),encode(sha256(convert_to(coalesce(string_agg(h,'''' ORDER BY h COLLATE "C"),''''),''UTF8'')),''hex'')) FROM (SELECT encode(sha256(convert_to(to_jsonb(t)::text,''UTF8'')),''hex'') AS h FROM %s%I.%I AS t) q;',
 n.nspname,c.relname,CASE WHEN c.relkind='r' THEN 'ONLY ' ELSE '' END,n.nspname,c.relname)
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname !~ '^pg_' AND n.nspname<>'information_schema' AND c.relkind IN ('r','m')
ORDER BY n.nspname COLLATE "C",c.relname COLLATE "C" \gexec
ROLLBACK;
