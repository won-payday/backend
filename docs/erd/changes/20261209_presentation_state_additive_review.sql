-- #206 REVIEW ONLY. 기존 42/666 고객·금융 자료를 변경하지 않는 별도 상태 테이블.
-- Hibernate Entity가 기준. 실제 DEV 실행/자동 실행 금지. 이 스크립트는 격리 PostgreSQL 검토 전용.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL search_path TO pg_catalog,public,pg_temp;
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='30s';
DO $guard$
BEGIN
  IF current_database() <> 'payday_seed_review' OR current_setting('server_version_num')::int / 10000 <> 17
     OR (SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE') <> 42
     OR (SELECT count(*) FROM information_schema.columns WHERE table_schema='public') <> 666
     OR to_regclass('public.presentation_state') IS NOT NULL THEN
     RAISE EXCEPTION 'Isolated 42/666 review baseline required';
  END IF;
END $guard$;
CREATE TABLE public.presentation_state(
  id BIGINT PRIMARY KEY,
  event_id UUID NOT NULL,
  expires_at TIMESTAMPTZ NOT NULL,
  state_json JSONB NOT NULL,
  CONSTRAINT ck_presentation_state_erd_v21 CHECK ((id = 1) AND (jsonb_typeof(state_json) = 'object'))
);
COMMIT;
