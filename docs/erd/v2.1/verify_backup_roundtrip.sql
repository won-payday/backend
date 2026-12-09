-- PostgreSQL 17 합성 CI의 원본/복원 DB 전용. 운영 DB에는 실행하지 않는다.
-- 표현식은 실제 PostgreSQL 파서로 한 번 재구성해 dump/restore 표기 차이와
-- 의미 있는 제약 변경을 구분한다. 원본/복원 비교에 같은 SQL을 사용한다.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL search_path TO pg_catalog, public, pg_temp;
SET LOCAL TIME ZONE 'UTC';
SET LOCAL DateStyle TO 'ISO, YMD';
DO $guard$
BEGIN
  IF current_database() NOT IN ('payday_seed_review', 'payday_seed_recovery_review')
     OR current_setting('server_version_num')::integer NOT BETWEEN 170000 AND 179999
     OR (SELECT count(*) FROM pg_tables WHERE schemaname='public') <> 43
     OR (SELECT count(*) FROM public.users WHERE password_hash='!MOCK_FIXTURE_LOGIN_DISABLED!') <> 5 THEN
    RAISE EXCEPTION '격리 합성 백업 검증 DB만 허용';
  END IF;
END $guard$;

-- 고객 행 자체는 출력하지 않고 PK 순서의 전체 행 비교용 해시만 반환한다.
SELECT format('SELECT %L, count(*), md5(COALESCE(string_agg(to_jsonb(t)::text, ''|'' ORDER BY to_jsonb(t)::text COLLATE "C"), '''')) FROM public.%I t;',
              'DATA:' || tablename, tablename)
FROM pg_tables WHERE schemaname='public' ORDER BY tablename COLLATE "C"
\gexec

SELECT 'COLUMN:' || table_name || '.' || column_name,
       row_number() OVER (PARTITION BY table_name ORDER BY ordinal_position), data_type, udt_name, is_nullable,
       character_maximum_length, numeric_precision, numeric_scale,
       datetime_precision, is_identity, identity_generation, column_default
FROM information_schema.columns WHERE table_schema='public'
ORDER BY table_name COLLATE "C", ordinal_position;

-- CHECK 정의를 PostgreSQL에서 다시 파싱한다. 문자열에서 임의로
-- 캐스트/괄호/조건을 제거하지 않으며 원래 제약 이름 및 상태도 대조한다.
CREATE TEMP TABLE backup_constraint_fingerprint (
    table_name text, constraint_name text, kind text, validated boolean,
    deferrable_flag boolean, deferred_flag boolean, no_inherit boolean,
    definition text
) ON COMMIT DROP;
DO $constraints$
DECLARE r record; normalized text;
BEGIN
  FOR r IN
    SELECT t.relname AS table_name, c.conname, c.contype, c.convalidated,
           c.condeferrable, c.condeferred, c.connoinherit,
           pg_get_constraintdef(c.oid, false) AS definition
    FROM pg_constraint c JOIN pg_class t ON t.oid=c.conrelid
    JOIN pg_namespace n ON n.oid=t.relnamespace
    WHERE n.nspname='public'
  LOOP
    normalized := r.definition;
    IF r.contype='c' THEN
      EXECUTE format('CREATE TEMP TABLE backup_check_probe (LIKE public.%I) ON COMMIT DROP', r.table_name);
      EXECUTE 'ALTER TABLE pg_temp.backup_check_probe ADD CONSTRAINT backup_check_probe_constraint ' || r.definition;
      SELECT pg_get_constraintdef(c.oid, true) INTO STRICT normalized
      FROM pg_constraint c WHERE c.conrelid='pg_temp.backup_check_probe'::regclass
        AND c.conname='backup_check_probe_constraint';
      DROP TABLE pg_temp.backup_check_probe;
    END IF;
    INSERT INTO pg_temp.backup_constraint_fingerprint VALUES (
      r.table_name, r.conname, r.contype::text, r.convalidated,
      r.condeferrable, r.condeferred, r.connoinherit, normalized
    );
  END LOOP;
END $constraints$;
SELECT 'CONSTRAINT:' || table_name || '.' || constraint_name,
       kind, validated, deferrable_flag, deferred_flag, no_inherit, definition
FROM pg_temp.backup_constraint_fingerprint
ORDER BY table_name COLLATE "C", constraint_name COLLATE "C";

SELECT 'INDEX:' || t.relname || '.' || ix.relname,
       i.indisunique, i.indisprimary, i.indisvalid, i.indisready,
       pg_get_indexdef(i.indexrelid, 0, false)
FROM pg_index i JOIN pg_class t ON t.oid=i.indrelid
JOIN pg_class ix ON ix.oid=i.indexrelid
JOIN pg_namespace n ON n.oid=t.relnamespace
WHERE n.nspname='public' ORDER BY t.relname COLLATE "C", ix.relname COLLATE "C";

-- IDENTITY/시퀀스는 nextval을 호출하지 않고 실제 값과 is_called까지 읽는다.
SELECT 'SEQUENCE:' || sequencename, data_type, start_value, min_value, max_value,
       increment_by, cycle, cache_size, last_value
FROM pg_sequences WHERE schemaname='public' ORDER BY sequencename COLLATE "C";
SELECT format('SELECT %L, last_value, is_called FROM public.%I;',
              'SEQUENCE_STATE:' || sequencename, sequencename)
FROM pg_sequences WHERE schemaname='public' ORDER BY sequencename COLLATE "C"
\gexec
ROLLBACK;
