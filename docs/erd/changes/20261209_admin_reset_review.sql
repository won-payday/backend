-- #67 검토 후보. 자동 실행 금지. PostgreSQL 17 격리 복원본에서만 먼저 검증.
-- 별도 운영 스키마이며 public JPA 42개 업무 테이블에 컬럼을 추가하지 않는다.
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
REVOKE ALL ON ALL TABLES IN SCHEMA payday_reset FROM PUBLIC;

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

-- 기존 DB의 다른 업무를 잠그는 유지보수 전용 짧은 트랜잭션. 미완료 DML이 있으면 즉시 실패.
CREATE FUNCTION payday_reset.lock_graph()
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $lock$
BEGIN
    LOCK TABLE public.allocation_approval,
    public.allocation_execution,
    public.allocation_item,
    public.allocation_plan,
    public.analysis_session,
    public.auto_transfer,
    public.bank_account,
    public.bank_transaction,
    public.card,
    public.card_bill,
    public.card_bill_line,
    public.card_usage,
    public.execution_check,
    public.expense_schedule,
    public.finance_access_request,
    public.finance_connection,
    public.finance_sync,
    public.financial_product,
    public.loan,
    public.loan_repayment,
    public.loan_repayment_quote,
    public.loan_schedule,
    public.payday_notification,
    public.payday_setting,
    public.payroll_event_receipt,
    public.planned_cashflow,
    public.product_code,
    public.product_rate_option,
    public.product_score_evidence,
    public.product_terms,
    public.push_client,
    public.push_delivery,
    public.push_device,
    public.savings_benefit,
    public.savings_benefit_progress,
    public.savings_contract,
    public.savings_deposit,
    public.securities_account,
    public.securities_holding,
    public.securities_transaction,
    public.transaction_match,
    public.users
    IN SHARE ROW EXCLUSIVE MODE NOWAIT;
    LOCK TABLE payday_reset.baseline,payday_reset.journal IN SHARE ROW EXCLUSIVE MODE NOWAIT;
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

-- 호출자는 동일 트랜잭션에서 lock_graph 및 배치 전체 대상 확인을 선행한다.
CREATE FUNCTION payday_reset.restore_one(p_owner bigint,p_generation bigint,p_date date,p_operation uuid)
RETURNS bigint LANGUAGE plpgsql SET search_path=pg_catalog AS $restore$
DECLARE b payday_reset.baseline%ROWTYPE; t record; before_state jsonb; rows_json jsonb; affected bigint; new_generation bigint;
BEGIN
    IF p_owner IS NULL OR p_owner<=0 OR p_generation IS NULL OR p_generation<0 OR p_date IS NULL OR p_operation IS NULL THEN RAISE EXCEPTION 'reset input invalid'; END IF;
    -- 함수 직접 호출도 잠금 없이 수행할 수 없도록 재확인한다.
    PERFORM payday_reset.lock_graph();
    IF payday_reset.eligibility(p_owner,p_date)<>'READY' THEN RAISE EXCEPTION 'reset target not ready'; END IF;
    SELECT * INTO STRICT b FROM payday_reset.baseline WHERE owner_id=p_owner FOR UPDATE;
    IF b.generation<>p_generation THEN RAISE EXCEPTION 'reset confirmation stale'; END IF;
    before_state:=payday_reset.snapshot(p_owner);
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
REVOKE ALL ON ALL FUNCTIONS IN SCHEMA payday_reset FROM PUBLIC;
COMMIT;
-- 승인 후 권한: 운영 DBA가 별도 앱 역할에 USAGE 및 필요한 SELECT/INSERT/UPDATE/EXECUTE만 검토 부여.
-- baseline DELETE, journal UPDATE/DELETE 및 공용 접근 금지. SQL은 DDL 후보이며 자동 적용하지 않는다.
