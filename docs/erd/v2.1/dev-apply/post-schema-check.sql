-- #70 supplementary post-migration read-only inspection; exact model check is separate.
\set ON_ERROR_STOP on
BEGIN READ ONLY;
SET LOCAL statement_timeout='30s';
SET LOCAL search_path=pg_catalog;
SELECT current_database(),current_user,pg_is_in_recovery();
SELECT a.attname,format_type(a.atttypid,a.atttypmod),a.attnotnull,pg_get_expr(d.adbin,d.adrelid) AS default_expr
FROM pg_attribute a LEFT JOIN pg_attrdef d ON d.adrelid=a.attrelid AND d.adnum=a.attnum
WHERE a.attrelid=to_regclass('public.allocation_plan') AND a.attname IN ('applied_source_as_of','unallocated_amount') AND NOT a.attisdropped;
SELECT k.conname,k.convalidated,pg_get_constraintdef(k.oid)
FROM pg_constraint k WHERE k.conrelid=to_regclass('public.allocation_item') AND k.contype='c' ORDER BY k.conname;
SELECT c.relname,i.indisvalid,i.indisready,pg_get_indexdef(c.oid)
FROM pg_index i JOIN pg_class c ON c.oid=i.indexrelid JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' AND c.relname IN ('ux_execution_pending_item','ux_approval_active_plan');
SELECT count(*) AS invalid_constraints FROM pg_constraint k JOIN pg_class c ON c.oid=k.conrelid
JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND NOT k.convalidated;
SELECT count(*) AS invalid_indexes FROM pg_index i JOIN pg_class c ON c.oid=i.indrelid
JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND (NOT i.indisvalid OR NOT i.indisready);
ROLLBACK;
