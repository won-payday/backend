-- #67 검토 후보. 자동 실행 금지. PostgreSQL 17 격리 복원본에서만 먼저 검증.
-- 별도 운영 스키마: 고객별 online fence 및 원본/저널. public 업무 테이블 컬럼 추가 없음.
BEGIN;
CREATE SCHEMA payday_reset;
REVOKE ALL ON SCHEMA payday_reset FROM PUBLIC;

CREATE TABLE payday_reset.baseline (
    owner_id bigint PRIMARY KEY CHECK(owner_id>0),
    login_id varchar(10) NOT NULL,
    user_created_at timestamptz NOT NULL,
    business_date date NOT NULL,
    catalog_version text NOT NULL CHECK(length(catalog_version) BETWEEN 1 AND 160),
    schema_hash text NOT NULL CHECK(schema_hash ~ '^[0-9a-f]{32}$'),
    snapshot jsonb NOT NULL CHECK(jsonb_typeof(snapshot)='object' AND octet_length(snapshot::text)<=8388608),
    generation bigint NOT NULL DEFAULT 0 CHECK(generation>=0),
    captured_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE payday_reset.journal (
    operation_id uuid NOT NULL,
    owner_id bigint NOT NULL REFERENCES payday_reset.baseline(owner_id),
    previous_generation bigint NOT NULL CHECK(previous_generation>=0),
    business_date date NOT NULL,
    baseline_hash text NOT NULL,
    before_state jsonb NOT NULL CHECK(jsonb_typeof(before_state)='object' AND octet_length(before_state::text)<=8388608),
    restored_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(operation_id,owner_id),
    UNIQUE(owner_id,previous_generation)
);
-- 요청/백그라운드 작업의 짧은 DB 기록. TTL로 강제 제거하지 않는다.
-- 프로세스 장애로 남으면 해당 고객의 초기화만 차단; 별도 검증 후 DBA 정리.
CREATE TABLE payday_reset.activity (
    owner_id bigint NOT NULL CHECK(owner_id>0),
    token uuid NOT NULL PRIMARY KEY,
    started_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX activity_owner_idx ON payday_reset.activity(owner_id);
REVOKE ALL ON ALL TABLES IN SCHEMA payday_reset FROM PUBLIC;

CREATE FUNCTION payday_reset.owner_key(p_owner bigint)
RETURNS bigint LANGUAGE sql IMMUTABLE SET search_path=pg_catalog AS $key$
    SELECT hashtextextended('payday-reset-owner-v1:'||p_owner::text,0)
$key$;

-- 트랜잭션의 데이터 쓰기와 활동 등록은 같은 고객의 reset exclusive lock과 상호 배타적.
CREATE FUNCTION payday_reset.guard_writer(p_owner bigint)
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $guard$
BEGIN
    IF p_owner IS NULL OR p_owner<=0 THEN RAISE EXCEPTION 'reset owner unresolved'; END IF;
    IF NOT pg_try_advisory_xact_lock_shared(payday_reset.owner_key(p_owner)) THEN
        RAISE EXCEPTION 'customer reset busy' USING ERRCODE='55P03';
    END IF;
END
$guard$;

CREATE FUNCTION payday_reset.begin_activity(p_owner bigint,p_token uuid)
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $begin$
BEGIN
    PERFORM payday_reset.guard_writer(p_owner);
    IF p_token IS NULL OR NOT EXISTS(SELECT 1 FROM public.users WHERE id=p_owner)
        THEN RAISE EXCEPTION 'reset activity owner invalid'; END IF;
    INSERT INTO payday_reset.activity(owner_id,token) VALUES(p_owner,p_token);
END
$begin$;

CREATE FUNCTION payday_reset.end_activity(p_owner bigint,p_token uuid)
RETURNS void LANGUAGE sql SET search_path=pg_catalog AS $end$
    DELETE FROM payday_reset.activity WHERE owner_id=p_owner AND token=p_token
$end$;

CREATE FUNCTION payday_reset.current_generation(p_owner bigint)
RETURNS bigint LANGUAGE plpgsql SET search_path=pg_catalog AS $generation$
DECLARE value bigint;
BEGIN
    PERFORM payday_reset.guard_writer(p_owner);
    SELECT coalesce((SELECT CASE WHEN b.login_id=u.login_id AND b.user_created_at=u.created_at
                     THEN b.generation ELSE -1 END
                     FROM payday_reset.baseline b JOIN public.users u ON u.id=b.owner_id
                     WHERE b.owner_id=p_owner),0) INTO value;
    IF value<0 THEN RAISE EXCEPTION 'reset identity changed'; END IF;
    RETURN value;
END
$generation$;

-- 고정 allowlist. 요청/파일에서 SQL 또는 테이블명을 받지 않는다.
-- FK 순서에 따라 삽입, 역순 삭제. expense_schedule.origin_cashflow_id 순환은 별도 처리.
CREATE FUNCTION payday_reset.graph()
RETURNS TABLE(ord integer, table_name text, predicate text)
LANGUAGE sql IMMUTABLE SET search_path=pg_catalog AS $graph$
    VALUES
    (1,'finance_sync','x.user_id=$1'),
    (2,'bank_account','x.user_id=$1'),
    (3,'card','x.user_id=$1'),
    (4,'securities_account','x.user_id=$1'),
    (5,'savings_contract','x.user_id=$1'),
    (6,'loan','x.user_id=$1'),
    (7,'expense_schedule','x.user_id=$1'),
    (8,'bank_transaction','x.account_id IN (SELECT id FROM public.bank_account WHERE user_id=$1)'),
    (9,'auto_transfer','x.source_account_id IN (SELECT id FROM public.bank_account WHERE user_id=$1)'),
    (10,'loan_schedule','x.loan_id IN (SELECT id FROM public.loan WHERE user_id=$1)'),
    (11,'loan_repayment_quote','x.loan_id IN (SELECT id FROM public.loan WHERE user_id=$1)'),
    (12,'card_usage','x.card_id IN (SELECT id FROM public.card WHERE user_id=$1)'),
    (13,'card_bill','x.user_id=$1'),
    (14,'card_bill_line','x.bill_id IN (SELECT id FROM public.card_bill WHERE user_id=$1)'),
    (15,'savings_benefit_progress','x.contract_id IN (SELECT id FROM public.savings_contract WHERE user_id=$1)'),
    (16,'savings_deposit','x.contract_id IN (SELECT id FROM public.savings_contract WHERE user_id=$1)'),
    (17,'loan_repayment','x.loan_id IN (SELECT id FROM public.loan WHERE user_id=$1)'),
    (18,'securities_holding','x.account_id IN (SELECT id FROM public.securities_account WHERE user_id=$1)'),
    (19,'securities_transaction','x.account_id IN (SELECT id FROM public.securities_account WHERE user_id=$1)'),
    (20,'planned_cashflow','x.user_id=$1'),
    (21,'transaction_match','x.bank_transaction_id IN (SELECT t.id FROM public.bank_transaction t JOIN public.bank_account a ON a.id=t.account_id WHERE a.user_id=$1)'),
    (22,'payday_setting','x.user_id=$1'),
    (23,'finance_connection','x.user_id=$1'),
    (24,'finance_access_request','x.user_id=$1'),
    (25,'allocation_plan','x.user_id=$1'),
    (26,'allocation_item','x.plan_id IN (SELECT id FROM public.allocation_plan WHERE user_id=$1)'),
    (27,'allocation_approval','x.plan_id IN (SELECT id FROM public.allocation_plan WHERE user_id=$1)'),
    (28,'execution_check','x.plan_id IN (SELECT id FROM public.allocation_plan WHERE user_id=$1)'),
    (29,'allocation_execution','x.plan_id IN (SELECT id FROM public.allocation_plan WHERE user_id=$1)'),
    (30,'analysis_session','x.user_id=$1'),
    (31,'payday_notification','x.user_id=$1'),
    (32,'payroll_event_receipt','x.salary_ref IN (SELECT t.source_row_key FROM public.bank_transaction t JOIN public.bank_account a ON a.id=t.account_id WHERE a.user_id=$1) OR x.salary_ref LIKE (''SG''||$1||''-%'')'),
    (33,'push_device','x.user_id=$1'),
    (34,'push_client','x.device_id IN (SELECT id FROM public.push_device WHERE user_id=$1)'),
    (35,'push_delivery','x.device_id IN (SELECT id FROM public.push_device WHERE user_id=$1)')
$graph$;

CREATE FUNCTION payday_reset.schema_hash()
RETURNS text LANGUAGE sql STABLE SET search_path=pg_catalog AS $hash$
    SELECT md5(string_agg(v,'|' ORDER BY v)) FROM (
      SELECT c.relname||':'||a.attnum||':'||a.attname||':'||format_type(a.atttypid,a.atttypmod)||':'||a.attnotnull||':'||a.attidentity::text||':'||a.attgenerated::text AS v
      FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace JOIN pg_attribute a ON a.attrelid=c.oid
      WHERE n.nspname='public' AND c.relkind IN ('r','p') AND a.attnum>0 AND NOT a.attisdropped
      UNION ALL
      SELECT c.relname||':'||k.conname||':'||pg_get_constraintdef(k.oid) AS v
      FROM pg_constraint k JOIN pg_class c ON c.oid=k.conrelid JOIN pg_namespace n ON n.oid=c.relnamespace
      WHERE n.nspname='public'
    ) h
$hash$;

-- 포함된 모든 FK는 같은 고객의 스냅샷 또는 공유 상품 원천만 참조해야 한다.
CREATE FUNCTION payday_reset.assert_graph(p_owner bigint,p_state jsonb)
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $assert$
DECLARE k record; child jsonb;
BEGIN
    IF p_state IS NULL OR jsonb_typeof(p_state)<>'object'
        OR (SELECT count(*) FROM jsonb_object_keys(p_state))<>(SELECT count(*) FROM payday_reset.graph())
        OR EXISTS(SELECT 1 FROM payday_reset.graph() g WHERE jsonb_typeof(p_state->g.table_name) IS DISTINCT FROM 'array')
        OR octet_length(p_state::text)>8388608 THEN
        RAISE EXCEPTION 'reset graph invalid';
    END IF;
    FOR k IN
        SELECT src.relname AS child_table,dst.relname AS parent_table,sa.attname AS child_col
        FROM pg_constraint c
        JOIN pg_class src ON src.oid=c.conrelid JOIN pg_namespace sn ON sn.oid=src.relnamespace
        JOIN pg_class dst ON dst.oid=c.confrelid JOIN pg_namespace dn ON dn.oid=dst.relnamespace
        CROSS JOIN LATERAL unnest(c.conkey,c.confkey) AS cols(srcnum,dstnum)
        JOIN pg_attribute sa ON sa.attrelid=src.oid AND sa.attnum=cols.srcnum
        JOIN pg_attribute da ON da.attrelid=dst.oid AND da.attnum=cols.dstnum
        WHERE c.contype='f' AND sn.nspname='public' AND dn.nspname='public'
          AND da.attname='id' AND src.relname IN (SELECT table_name FROM payday_reset.graph())
          AND (dst.relname='users' OR dst.relname IN (SELECT table_name FROM payday_reset.graph()))
    LOOP
        FOR child IN SELECT value FROM jsonb_array_elements(p_state->k.child_table)
        LOOP
            IF child->k.child_col IS NULL OR child->k.child_col='null'::jsonb THEN CONTINUE; END IF;
            IF k.parent_table='users' THEN
                IF child->k.child_col IS DISTINCT FROM to_jsonb(p_owner) THEN RAISE EXCEPTION 'reset owner mismatch'; END IF;
            ELSIF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(p_state->k.parent_table) v WHERE v->'id'=child->k.child_col) THEN
                RAISE EXCEPTION 'reset cross owner reference';
            END IF;
        END LOOP;
    END LOOP;
END
$assert$;

CREATE FUNCTION payday_reset.snapshot(p_owner bigint)
RETURNS jsonb LANGUAGE plpgsql SET search_path=pg_catalog AS $snapshot$
DECLARE graph_entry record; rows_json jsonb; result jsonb:='{}'::jsonb;
BEGIN
    IF p_owner<=0 OR NOT EXISTS(SELECT 1 FROM public.users WHERE id=p_owner)
       OR NOT EXISTS(SELECT 1 FROM public.bank_account WHERE user_id=p_owner)
       OR NOT EXISTS(SELECT 1 FROM public.finance_sync WHERE user_id=p_owner)
       OR EXISTS(SELECT 1 FROM public.finance_sync WHERE user_id=p_owner AND
          (source_system IS NULL OR NOT (source_system='MOCK_MYDATA'
           OR (source_system='MOCK_WOORI_CARD' AND institution_code='MOCK:WOORI_CARD' AND endpoint_code='WOORICARD'))))
       OR EXISTS(SELECT 1 FROM public.bank_account WHERE user_id=p_owner AND
          (source_account_key IS NULL OR NOT(source_account_key ~ '^P0[1-5]-' OR source_account_key ~ ('^SG'||p_owner||'-P0[1-5]-'))))
       THEN RAISE EXCEPTION 'reset synthetic source not verified'; END IF;
    -- receipt에는 owner FK가 없으므로 동일 급여 키가 타 고객에도 존재하면 추측하지 않는다.
    IF EXISTS (
      SELECT 1 FROM public.payroll_event_receipt e
      JOIN public.bank_transaction a ON a.source_row_key=e.salary_ref
      JOIN public.bank_account aa ON aa.id=a.account_id AND aa.user_id=p_owner
      JOIN public.bank_transaction b ON b.source_row_key=e.salary_ref
      JOIN public.bank_account bb ON bb.id=b.account_id AND bb.user_id<>p_owner
    ) OR EXISTS (
      SELECT 1 FROM public.payroll_event_receipt e JOIN public.bank_transaction t ON t.source_row_key=e.salary_ref
      JOIN public.bank_account a ON a.id=t.account_id
      WHERE e.salary_ref LIKE ('SG'||p_owner||'-%') AND a.user_id<>p_owner
    ) THEN RAISE EXCEPTION 'reset receipt ownership ambiguous'; END IF;
    FOR graph_entry IN SELECT * FROM payday_reset.graph() ORDER BY ord LOOP
        EXECUTE format('SELECT coalesce(jsonb_agg(to_jsonb(x) ORDER BY x.id),''[]''::jsonb) FROM public.%I x WHERE %s',graph_entry.table_name,graph_entry.predicate)
          INTO rows_json USING p_owner;
        result:=result||jsonb_build_object(graph_entry.table_name,rows_json);
    END LOOP;
    PERFORM payday_reset.assert_graph(p_owner,result);
    RETURN result;
END
$snapshot$;

-- 반드시 신규 가입 복제 트랜잭션 또는 승인된 초기 archive의 격리 복원본에서만 호출.
-- 관리자 HTTP에서 이 함수 호출/기준선 갱신 경로를 제공하지 않는다.
CREATE FUNCTION payday_reset.capture_initial(p_owner bigint,p_date date,p_version text)
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $capture$
DECLARE u public.users%ROWTYPE; s jsonb;
BEGIN
    SELECT * INTO STRICT u FROM public.users WHERE id=p_owner;
    s:=payday_reset.snapshot(p_owner);
    IF jsonb_array_length(s->'analysis_session')<>0 OR jsonb_array_length(s->'allocation_execution')<>0
       OR jsonb_array_length(s->'push_device')<>0 OR jsonb_array_length(s->'finance_access_request')<>0
       THEN RAISE EXCEPTION 'reset initial baseline already used'; END IF;
    INSERT INTO payday_reset.baseline(owner_id,login_id,user_created_at,business_date,catalog_version,schema_hash,snapshot)
    VALUES(p_owner,u.login_id,u.created_at,p_date,p_version,payday_reset.schema_hash(),s);
END
$capture$;

-- 누락/비활성/다른 함수의 fence가 하나라도 있으면 초기화를 실행하지 않는다.
CREATE FUNCTION payday_reset.fences_ready()
RETURNS boolean LANGUAGE sql STABLE SET search_path=pg_catalog AS $ready$
    SELECT current_setting('session_replication_role')='origin' AND NOT EXISTS(
        SELECT name FROM (SELECT table_name AS name FROM payday_reset.graph() UNION ALL SELECT 'users') g
        WHERE NOT EXISTS(SELECT 1 FROM pg_trigger tr
            JOIN pg_class c ON c.oid=tr.tgrelid JOIN pg_namespace n ON n.oid=c.relnamespace
            WHERE n.nspname='public' AND c.relname=g.name AND tr.tgname='payday_reset_owner_fence'
            AND tr.tgenabled IN ('O','A') AND NOT tr.tgisinternal AND tr.tgtype=31
            AND tr.tgfoid=to_regprocedure('payday_reset.guard_graph_write()')))
$ready$;

-- 외부 고객이 소유 그래프에 FK를 걸어둔 상태에서는 복원 금지.
-- 현재 소유 행 잠금 후 실행하므로 FK의 신규 참조 검사와도 경쟁하지 않는다.
CREATE FUNCTION payday_reset.assert_no_external_references(p_state jsonb)
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $external$
DECLARE k record; found_external boolean;
BEGIN
    FOR k IN
        SELECT src.relname AS child_table,dst.relname AS parent_table,
          string_agg(format('x.%I=p.%I',sa.attname,da.attname),' AND ' ORDER BY cols.ord) AS join_condition
        FROM pg_constraint c
        JOIN pg_class src ON src.oid=c.conrelid JOIN pg_namespace sn ON sn.oid=src.relnamespace
        JOIN pg_class dst ON dst.oid=c.confrelid JOIN pg_namespace dn ON dn.oid=dst.relnamespace
        CROSS JOIN LATERAL unnest(c.conkey,c.confkey) WITH ORDINALITY AS cols(srcnum,dstnum,ord)
        JOIN pg_attribute sa ON sa.attrelid=src.oid AND sa.attnum=cols.srcnum
        JOIN pg_attribute da ON da.attrelid=dst.oid AND da.attnum=cols.dstnum
        WHERE c.contype='f' AND sn.nspname='public' AND dn.nspname='public'
            AND dst.relname IN (SELECT table_name FROM payday_reset.graph())
        GROUP BY c.oid,src.relname,dst.relname
    LOOP
        EXECUTE format('SELECT EXISTS(SELECT 1 FROM public.%I x JOIN public.%I p ON %s
            WHERE EXISTS(SELECT 1 FROM jsonb_array_elements($1->%L) v WHERE v->''id''=to_jsonb(p)->''id'')
              AND NOT EXISTS(SELECT 1 FROM jsonb_array_elements(coalesce($1->%L,''[]''::jsonb)) v
                  WHERE v->''id''=to_jsonb(x)->''id''))',
                  k.child_table,k.parent_table,k.join_condition,k.parent_table,k.child_table)
            INTO found_external USING p_state;
        IF found_external THEN RAISE EXCEPTION 'reset external reference'; END IF;
    END LOOP;
END
$external$;

-- 기존 고객 그래프만 잠근다. NOWAIT으로 이미 처리 중인 고객을 차단한다.
-- DML guard와 동일한 키를 먼저 획득한다. 활성 요청/큐/작업이 있다면 복원하지 않는다.
-- 실제 소유 행 FOR UPDATE는 교차 FK의 신규 참조도 막는다. CASCADE/SET NULL 등은 허용하지 않는다.
CREATE FUNCTION payday_reset.lock_owner(p_owner bigint)
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $lock$
DECLARE t record;
BEGIN
    IF p_owner IS NULL OR p_owner<=0 THEN RAISE EXCEPTION 'reset owner invalid'; END IF;
    IF NOT payday_reset.fences_ready() THEN RAISE EXCEPTION 'reset fence incomplete'; END IF;
    IF NOT pg_try_advisory_xact_lock(payday_reset.owner_key(p_owner)) THEN
        RAISE EXCEPTION 'customer reset busy' USING ERRCODE='55P03';
    END IF;
    IF EXISTS(SELECT 1 FROM payday_reset.activity WHERE owner_id=p_owner) THEN
        RAISE EXCEPTION 'customer activity unresolved' USING ERRCODE='55P03';
    END IF;
    PERFORM 1 FROM public.users WHERE id=p_owner FOR UPDATE NOWAIT;
    IF NOT FOUND THEN RAISE EXCEPTION 'reset owner missing'; END IF;
    IF EXISTS(SELECT 1 FROM pg_constraint c
        JOIN pg_class dst ON dst.oid=c.confrelid JOIN pg_namespace dn ON dn.oid=dst.relnamespace
        WHERE c.contype='f' AND dn.nspname='public'
          AND dst.relname IN (SELECT table_name FROM payday_reset.graph())
          AND c.confdeltype NOT IN ('a','r')) THEN
        RAISE EXCEPTION 'reset foreign key delete action unsupported';
    END IF;
    FOR t IN SELECT * FROM payday_reset.graph() ORDER BY ord LOOP
        EXECUTE format('SELECT x.id FROM public.%I x WHERE %s ORDER BY x.id FOR UPDATE NOWAIT',
            t.table_name,t.predicate) USING p_owner;
    END LOOP;
END
$lock$;

CREATE FUNCTION payday_reset.eligibility(p_owner bigint,p_date date)
RETURNS text LANGUAGE plpgsql STABLE SET search_path=pg_catalog AS $eligible$
DECLARE b payday_reset.baseline%ROWTYPE; u public.users%ROWTYPE;
BEGIN
    SELECT * INTO u FROM public.users WHERE id=p_owner;
    IF NOT FOUND THEN RETURN 'NO_ACCOUNT'; END IF;
    SELECT * INTO b FROM payday_reset.baseline WHERE owner_id=p_owner;
    IF NOT FOUND THEN RETURN 'NO_BASELINE'; END IF;
    IF b.login_id<>u.login_id OR b.user_created_at<>u.created_at THEN RETURN 'IDENTITY_CHANGED'; END IF;
    IF u.password_hash !~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$' THEN RETURN 'INACTIVE_ACCOUNT'; END IF;
    IF b.business_date<>p_date THEN RETURN 'BASELINE_DATE_MISMATCH'; END IF;
    IF b.schema_hash IS DISTINCT FROM payday_reset.schema_hash() THEN RETURN 'SCHEMA_CHANGED'; END IF;
    IF EXISTS(SELECT 1 FROM payday_reset.activity WHERE owner_id=p_owner) THEN RETURN 'WORK_UNRESOLVED'; END IF;
    IF EXISTS(SELECT 1 FROM public.analysis_session WHERE user_id=p_owner AND
        (status='RUNNING' OR work_token IS NOT NULL OR jsonb_path_exists(session_data,'$.** ? (@.status == "RUNNING" || @.state == "RUNNING" || @.status == "PENDING" || @.state == "PENDING")')))
       OR EXISTS(SELECT 1 FROM public.allocation_execution e JOIN public.allocation_plan p ON p.id=e.plan_id
          WHERE p.user_id=p_owner AND e.status IN ('PENDING','DEFERRED'))
       OR EXISTS(SELECT 1 FROM public.push_delivery d JOIN public.push_device p ON p.id=d.device_id
          WHERE p.user_id=p_owner AND d.state IN ('CLAIMED','SENDING','UNKNOWN'))
       THEN RETURN 'WORK_UNRESOLVED'; END IF;
    RETURN 'READY';
END
$eligible$;

-- 호출자는 동일 트랜잭션에서 대상 lock_owner 및 배치 전체 대상 확인을 선행한다.
CREATE FUNCTION payday_reset.restore_one(p_owner bigint,p_generation bigint,p_date date,p_operation uuid)
RETURNS bigint LANGUAGE plpgsql SET search_path=pg_catalog AS $restore$
DECLARE b payday_reset.baseline%ROWTYPE; t record; before_state jsonb; rows_json jsonb; affected bigint; new_generation bigint;
BEGIN
    IF p_owner IS NULL OR p_owner<=0 OR p_generation IS NULL OR p_generation<0 OR p_date IS NULL OR p_operation IS NULL THEN RAISE EXCEPTION 'reset input invalid'; END IF;
    -- 함수 직접 호출도 잠금 없이 수행할 수 없도록 재확인한다.
    PERFORM payday_reset.lock_owner(p_owner);
    IF payday_reset.eligibility(p_owner,p_date)<>'READY' THEN RAISE EXCEPTION 'reset target not ready'; END IF;
    SELECT * INTO STRICT b FROM payday_reset.baseline WHERE owner_id=p_owner FOR UPDATE;
    IF b.generation<>p_generation THEN RAISE EXCEPTION 'reset confirmation stale'; END IF;
    before_state:=payday_reset.snapshot(p_owner);
    PERFORM payday_reset.assert_no_external_references(before_state);
    PERFORM payday_reset.assert_graph(p_owner,b.snapshot);
    INSERT INTO payday_reset.journal(operation_id,owner_id,previous_generation,business_date,baseline_hash,before_state)
      VALUES(p_operation,p_owner,p_generation,p_date,md5(b.snapshot::text),before_state);
    UPDATE public.expense_schedule SET origin_cashflow_id=NULL WHERE user_id=p_owner AND origin_cashflow_id IS NOT NULL;
    FOR t IN SELECT * FROM payday_reset.graph() ORDER BY ord DESC LOOP
        EXECUTE format('DELETE FROM public.%I x WHERE %s',t.table_name,t.predicate) USING p_owner;
        GET DIAGNOSTICS affected=ROW_COUNT;
        IF affected<>jsonb_array_length(before_state->t.table_name) THEN RAISE EXCEPTION 'reset deletion count mismatch'; END IF;
    END LOOP;
    FOR t IN SELECT * FROM payday_reset.graph() ORDER BY ord LOOP
        rows_json:=b.snapshot->t.table_name;
        IF t.table_name='expense_schedule' THEN
            SELECT coalesce(jsonb_agg(jsonb_set(value,'{origin_cashflow_id}','null'::jsonb,true)),'[]'::jsonb)
              INTO rows_json FROM jsonb_array_elements(rows_json);
        END IF;
        EXECUTE format('INSERT INTO public.%I SELECT * FROM jsonb_populate_recordset(NULL::public.%I,$1)',t.table_name,t.table_name)
          USING rows_json;
        GET DIAGNOSTICS affected=ROW_COUNT;
        IF affected<>jsonb_array_length(rows_json) THEN RAISE EXCEPTION 'reset insertion count mismatch'; END IF;
    END LOOP;
    UPDATE public.expense_schedule x SET origin_cashflow_id=r.origin_cashflow_id
      FROM jsonb_populate_recordset(NULL::public.expense_schedule,b.snapshot->'expense_schedule') r
      WHERE x.id=r.id AND x.user_id=p_owner AND r.origin_cashflow_id IS NOT NULL;
    IF payday_reset.snapshot(p_owner) IS DISTINCT FROM b.snapshot THEN RAISE EXCEPTION 'reset restore mismatch'; END IF;
    UPDATE payday_reset.baseline SET generation=generation+1 WHERE owner_id=p_owner RETURNING generation INTO new_generation;
    RETURN new_generation;
END
$restore$;
-- 고정 소유자 매핑. 부모가 없거나 식별할 수 없는 금융 행은 실패로 처리.
-- receipt만 소유자가 없는 UNCONFIRMED/IGNORED 원천을 보존하므로 null을 허용.
CREATE FUNCTION payday_reset.row_owner(p_table text,p_row jsonb)
RETURNS bigint LANGUAGE plpgsql SET search_path=pg_catalog AS $owner$
DECLARE owner bigint; matches bigint; ref text; namespaced bigint;
BEGIN
    IF p_table='users' THEN RETURN (p_row->>'id')::bigint; END IF;
    IF p_row ? 'user_id' THEN RETURN (p_row->>'user_id')::bigint; END IF;
    CASE p_table
      WHEN 'bank_transaction' THEN
        SELECT user_id INTO owner FROM public.bank_account WHERE id=(p_row->>'account_id')::bigint;
      WHEN 'auto_transfer' THEN
        SELECT user_id INTO owner FROM public.bank_account WHERE id=(p_row->>'source_account_id')::bigint;
      WHEN 'loan_schedule','loan_repayment_quote','loan_repayment' THEN
        SELECT user_id INTO owner FROM public.loan WHERE id=(p_row->>'loan_id')::bigint;
      WHEN 'card_usage' THEN
        SELECT user_id INTO owner FROM public.card WHERE id=(p_row->>'card_id')::bigint;
      WHEN 'card_bill_line' THEN
        SELECT user_id INTO owner FROM public.card_bill WHERE id=(p_row->>'bill_id')::bigint;
      WHEN 'savings_benefit_progress','savings_deposit' THEN
        SELECT user_id INTO owner FROM public.savings_contract WHERE id=(p_row->>'contract_id')::bigint;
      WHEN 'securities_holding','securities_transaction' THEN
        SELECT user_id INTO owner FROM public.securities_account WHERE id=(p_row->>'account_id')::bigint;
      WHEN 'transaction_match' THEN
        SELECT a.user_id INTO owner FROM public.bank_transaction t JOIN public.bank_account a ON a.id=t.account_id
            WHERE t.id=(p_row->>'bank_transaction_id')::bigint;
      WHEN 'allocation_item','allocation_approval','execution_check','allocation_execution' THEN
        SELECT user_id INTO owner FROM public.allocation_plan WHERE id=(p_row->>'plan_id')::bigint;
      WHEN 'push_client','push_delivery' THEN
        SELECT user_id INTO owner FROM public.push_device WHERE id=(p_row->>'device_id')::bigint;
      WHEN 'payroll_event_receipt' THEN
        ref:=p_row->>'salary_ref';
        IF ref IS NULL THEN RETURN NULL; END IF;
        SELECT min(a.user_id),count(DISTINCT a.user_id) INTO owner,matches
          FROM public.bank_transaction t JOIN public.bank_account a ON a.id=t.account_id WHERE t.source_row_key=ref;
        IF ref ~ '^SG[1-9][0-9]*-' THEN namespaced:=substring(ref from '^SG([1-9][0-9]*)-')::bigint; END IF;
        IF matches>1 OR (owner IS NOT NULL AND namespaced IS NOT NULL AND owner<>namespaced) THEN
            RAISE EXCEPTION 'reset receipt owner ambiguous';
        END IF;
        RETURN coalesce(owner,namespaced);
      ELSE RAISE EXCEPTION 'reset row owner mapping missing';
    END CASE;
    IF owner IS NULL THEN RAISE EXCEPTION 'reset parent owner missing'; END IF;
    RETURN owner;
END
$owner$;

CREATE FUNCTION payday_reset.guard_graph_write()
RETURNS trigger LANGUAGE plpgsql SET search_path=pg_catalog AS $trigger$
DECLARE old_owner bigint; new_owner bigint;
BEGIN
    IF TG_OP<>'INSERT' THEN old_owner:=payday_reset.row_owner(TG_TABLE_NAME,to_jsonb(OLD)); END IF;
    IF TG_OP<>'DELETE' THEN new_owner:=payday_reset.row_owner(TG_TABLE_NAME,to_jsonb(NEW)); END IF;
    IF old_owner IS NOT NULL THEN PERFORM payday_reset.guard_writer(old_owner); END IF;
    IF new_owner IS NOT NULL AND new_owner IS DISTINCT FROM old_owner THEN
        PERFORM payday_reset.guard_writer(new_owner);
    END IF;
    IF TG_TABLE_NAME<>'payroll_event_receipt' AND old_owner IS NULL AND new_owner IS NULL THEN
        RAISE EXCEPTION 'reset graph owner missing';
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END
$trigger$;

-- 모든 35개 그래프 + users. 복원 자신의 트랜잭션은 exclusive/shared를 함께 보유 가능.
-- 다른 고객에 대한 쓰기는 다른 키로 진행; 잠긴 고객만 실패한다.
DO $install$
DECLARE t record;
BEGIN
    FOR t IN SELECT table_name FROM payday_reset.graph() UNION ALL SELECT 'users' LOOP
        EXECUTE format('CREATE TRIGGER payday_reset_owner_fence BEFORE INSERT OR UPDATE OR DELETE ON public.%I FOR EACH ROW EXECUTE FUNCTION payday_reset.guard_graph_write()',t.table_name);
    END LOOP;
END
$install$;
REVOKE ALL ON ALL FUNCTIONS IN SCHEMA payday_reset FROM PUBLIC;
COMMIT;
-- 승인 후 권한: 운영 DBA가 별도 앱 역할에 USAGE 및 필요한 SELECT/INSERT/UPDATE/EXECUTE만 검토 부여.
-- baseline DELETE, journal UPDATE/DELETE 및 공용 접근 금지. activity의 SELECT/INSERT/DELETE 및 필요한 함수 EXECUTE를 최소 권한 검토.
-- 외부 DML/trigger disable/TRUNCATE는 승인 운영 역할에 허용하지 않는다. SQL은 DDL 후보이며 자동 적용하지 않는다.
