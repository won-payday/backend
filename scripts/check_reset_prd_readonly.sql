-- #67 PRD reset read-only preflight. Run as the approved application DB role.
-- Verify the exact host/database/role independently; do not run against an unapproved DB.
-- No DDL, data change, customer IDs, snapshots, credentials or journal output.
\set ON_ERROR_STOP on
BEGIN READ ONLY;
SET LOCAL statement_timeout = '30s';

-- Use catalog lookups first; never invoke functions if the schema or permissions are missing.
SELECT
    to_regnamespace('payday_reset') IS NOT NULL
    AND to_regclass('payday_reset.baseline') IS NOT NULL
    AND to_regclass('payday_reset.journal') IS NOT NULL
    AND to_regclass('payday_reset.activity') IS NOT NULL
    AND NOT EXISTS (
        SELECT 1 FROM (VALUES
            ('payday_reset.begin_activity(bigint,uuid)'),
            ('payday_reset.end_activity(bigint,uuid)'),
            ('payday_reset.current_generation(bigint)'),
            ('payday_reset.guard_writer(bigint)'),
            ('payday_reset.capture_initial(bigint,date,text)'),
            ('payday_reset.fences_ready()'),
            ('payday_reset.eligibility(bigint,date)'),
            ('payday_reset.lock_owner(bigint)'),
            ('payday_reset.restore_one(bigint,bigint,date,uuid)')
        ) AS required(signature)
        WHERE to_regprocedure(required.signature) IS NULL
    ) AS reset_objects_present
\gset
\if :reset_objects_present
    SELECT
        has_schema_privilege(current_user,'payday_reset','USAGE')
        AND NOT EXISTS (
            SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
            WHERE n.nspname='payday_reset' AND NOT has_function_privilege(current_user,p.oid,'EXECUTE')
        )
        AND has_table_privilege(current_user,'payday_reset.baseline','SELECT')
        AND has_table_privilege(current_user,'payday_reset.baseline','INSERT')
        AND has_column_privilege(current_user,'payday_reset.baseline','generation','UPDATE')
        AND has_table_privilege(current_user,'payday_reset.journal','INSERT')
        AND has_table_privilege(current_user,'payday_reset.activity','SELECT')
        AND has_table_privilege(current_user,'payday_reset.activity','INSERT')
        AND has_table_privilege(current_user,'payday_reset.activity','DELETE')
        AS reset_role_checks
    \gset
    \if :reset_role_checks
        SELECT payday_reset.fences_ready() AS fences_ready;
        SELECT payday_reset.eligibility(id,(clock_timestamp() AT TIME ZONE 'Asia/Seoul')::date) AS state,
               count(*) AS customers
        FROM public.users
        GROUP BY 1 ORDER BY 1;
        SELECT count(*) AS customers_total,
               count(*) FILTER (WHERE b.owner_id IS NOT NULL) AS baselines_present,
               count(*) FILTER (WHERE b.owner_id IS NULL) AS baselines_missing
        FROM public.users u LEFT JOIN payday_reset.baseline b ON b.owner_id=u.id;
    \else
        \echo 'BLOCKED: reset role prerequisites not satisfied'
    \endif
\else
    \echo 'BLOCKED: required reset objects missing'
\endif
ROLLBACK;
-- Presence, privileges and aggregate status are partial evidence, not operational approval.
-- Review exact DDL/function definitions, least privilege, backups, provenance and writer versions separately.
