-- =====================================================================
-- WON Life Planning - 초기 DB 스키마 (설계 v0.4, 2026-11-24, 테이블 26개)
-- [참고용 DDL] 실행하는 파일이 아니라 설계 기준으로 읽는 파일입니다.
--  실제 테이블은 JPA Entity(ddl-auto)가 만들고, JPA가 못 만드는 것만
--  src/main/resources/db/init/init.sql 에서 만듭니다. 규칙: docs/erd/DB_RULES.md
--  테이블·컬럼을 바꾸면 Entity·이 파일·ERD(db-design.md)를 같은 PR에서 함께 고칩니다.
--  설계 문서·ERD: docs/erd/db-design.md
-- PostgreSQL 17 + pgvector
--  * 금액은 모두 BIGINT(원 단위), 금리/수익률은 NUMERIC(5,2) (%)
--  * 상태/유형 값은 VARCHAR + CHECK (JPA @Enumerated(STRING) 과 맞추기 쉬움)
--  * [MVP] = 1차 개발 필수, [선택] = 시간 되면
--  * 금융 계산(잔액·부족액·대안 금액)은 규칙 엔진이 하고 숫자 컬럼에 저장.
--    LLM 은 설명(ai_summary 등 TEXT)만 쓴다.
--  * data_status: CONFIRMED(확정) / ESTIMATED(추정) / ASSUMED(가정)
--  * source: MYDATA(실제 마이데이터) / MYDATA_MOCK(모의 마이데이터) / MANUAL(직접 입력 = 미연결 자산)
--
-- v0.3 → v0.4 주요 변경 (2026-11-24 테이블 검토표 결정, 28개 → 26개)
--  - report_logs 삭제: 보고서는 서버 미보관 + 저장된 분석 회차로 즉석 생성. 보기·내려받기 기록은 audit_logs 로 통합
--  - agent_tool_calls 삭제: 화면에 쓰이지 않음. 개발 초반엔 애플리케이션 로그로 충분 (필요하면 v0.3 에서 복원)
--  - audit_logs [선택] → [MVP]: PB 의 공유 분석 열람 + 고객의 보고서 보기·내려받기 기록
--  - 나머지 테이블은 그대로 (합치기 없음)
--
-- v0.2 → v0.3 주요 변경
--  - 마이데이터: mydata_consents(전송요구 범위·동의, P02), mydata_sync_logs(불러오기·갱신, P03·P08) 신설
--  - user_profiles 신설 (투자 성향·은퇴 예정 시점, P04). users 에는 초기 설정 완료 시각만
--  - life_goals 를 MVP 로: 단기/장기, 반복 여부, 중요도 (P06)
--  - analysis_goal_results 신설 (목표별 부족 진단, P10)
--  - 대안 그룹에 현상 유지(BASELINE)·생활·목표 조정 코칭(COACHING) 추가 (P11·P12)
--  - action_plans 신설 (선택안 재계산·고객 수정·계획 저장, P13·P14)
--  - agent_tasks 삭제 → product_link_events (가입 페이지 이동 기록. 이동 ≠ 가입 완료, P15)
--  - reports 삭제 → report_logs (보고서 파일은 서버 미보관, 저장된 분석 결과로 즉석 생성, P16·P18)
--  - pb_consultations: 보고서 FK 대신 분석 회차 + 공유 동의 (보고서 없이도 상담, P17)
--  - products 를 금감원 '금융상품 한눈에' API 구조에 맞춤 + product_rate_options 신설
--  - 흐름에 없는 budgets, chat_sessions, chat_messages 삭제 (필요하면 v0.2 에서 복원)
-- =====================================================================

CREATE EXTENSION IF NOT EXISTS vector;

-- ---------------------------------------------------------------------
-- 1. 회원 · 동의 · 마이데이터
-- ---------------------------------------------------------------------

-- [MVP] 회원 (P01 우리WON뱅킹 로그인 사용자)
CREATE TABLE users (
    id                      BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email                   VARCHAR(255) NOT NULL UNIQUE,
    password_hash           VARCHAR(255),               -- 은행 연동 로그인이면 NULL
    name                    VARCHAR(50)  NOT NULL,
    birth_year              SMALLINT,                   -- 최소 수집: 출생연도만
    role                    VARCHAR(10) NOT NULL DEFAULT 'USER' CHECK (role IN ('USER','PB','ADMIN')),
    onboarding_completed_at TIMESTAMPTZ,                -- 초기 설정 완료 시각. NULL 이면 P03~ 초기 설정으로, 있으면 P05 대시보드로
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at              TIMESTAMPTZ                 -- 탈퇴(소프트 삭제)
);

-- [MVP] 그 외 정보 (P04) - 회원과 1:1
CREATE TABLE user_profiles (
    user_id                 BIGINT PRIMARY KEY REFERENCES users(id),
    job_type                VARCHAR(30),
    risk_profile            VARCHAR(20) CHECK (risk_profile IN ('STABLE','STABLE_PLUS','NEUTRAL','ACTIVE','AGGRESSIVE')), -- 투자 성향
    risk_assessed_at        DATE,                       -- 투자 성향 진단일
    retirement_planned_date DATE,                       -- 은퇴 예정 시점
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- [MVP] 서비스 약관·개인정보 동의 이력
CREATE TABLE user_consents (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES users(id),
    consent_type    VARCHAR(30) NOT NULL CHECK (consent_type IN ('TERMS','PRIVACY','MARKETING')),
    version         VARCHAR(20) NOT NULL,
    agreed          BOOLEAN NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_consents_user ON user_consents(user_id, consent_type, created_at DESC);

-- [MVP] 마이데이터 전송요구 동의 (P02: 기존 동의·범위 확인, 필요 시 추가 동의)
CREATE TABLE mydata_consents (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES users(id),
    org_code        VARCHAR(20) NOT NULL,               -- 정보제공기관 코드 (모의: 'MOCK_BANK')
    org_name        VARCHAR(50) NOT NULL,
    scope           VARCHAR(20) NOT NULL CHECK (scope IN ('ACCOUNT','DEPOSIT','INVEST','LOAN','CARD','INSURANCE','PENSION')), -- 전송요구 범위
    status          VARCHAR(10) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','EXPIRED','REVOKED')),
    agreed_at       TIMESTAMPTZ NOT NULL,
    expires_at      TIMESTAMPTZ,                        -- 전송요구 종료 시점
    is_mock         BOOLEAN NOT NULL DEFAULT TRUE,      -- 실제/모의 마이데이터 미정 → 모의로 시작
    UNIQUE (user_id, org_code, scope)
);

-- [MVP] 마이데이터 불러오기·갱신 이력 (P03 최초 불러오기, P08 최신성 점검·갱신)
CREATE TABLE mydata_sync_logs (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES users(id),
    consent_id      BIGINT REFERENCES mydata_consents(id),
    trigger_type    VARCHAR(10) NOT NULL CHECK (trigger_type IN ('INITIAL','REFRESH','SCHEDULED')),
    status          VARCHAR(10) NOT NULL CHECK (status IN ('SUCCESS','PARTIAL','FAILED')),
    record_count    INT NOT NULL DEFAULT 0,
    error_message   VARCHAR(500),
    synced_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_sync_user ON mydata_sync_logs(user_id, synced_at DESC);

-- [MVP] 개인정보 접근·보고서 이용 기록 (감사 로그)
--  PB 가 공유된 분석 결과를 열람할 때, 고객이 보고서를 보거나 내려받을 때 (P16·P17)
--  v0.4: report_logs 를 여기로 통합 (보고서 회차·템플릿 버전은 run_id, detail 에 기록)
CREATE TABLE audit_logs (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_user_id   BIGINT NOT NULL REFERENCES users(id),   -- 행동한 사람 (고객 본인 또는 PB)
    target_user_id  BIGINT REFERENCES users(id),            -- 정보 주인 (본인 보고서면 actor 와 같음)
    action          VARCHAR(30) NOT NULL CHECK (action IN ('VIEW_SHARED_ANALYSIS','VIEW_REPORT','DOWNLOAD_REPORT')),
    run_id          BIGINT,                                 -- 관련 분석 회차 (FK 는 analysis_runs 생성 후 아래에서 추가)
    detail          JSONB,                                  -- {"templateVersion":"r1","planId":3} 등
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_audit_target ON audit_logs(target_user_id, created_at DESC);

-- ---------------------------------------------------------------------
-- 2. 금융상품 (금감원 '금융상품 한눈에' API 적재 구조)
--    예금 depositProductsSearch / 적금 savingProductsSearch
--    주담대 mortgageLoanProductsSearch / 전세 rentHouseLoanProductsSearch / 신용 creditLoanProductsSearch
--    baseList → products, optionList → product_rate_options
-- ---------------------------------------------------------------------

-- [MVP] 상품 기본 정보 (API baseList 1건 = 1행 + 우리 서비스용 규칙 컬럼)
CREATE TABLE products (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_type          VARCHAR(20) NOT NULL CHECK (product_type IN ('DEPOSIT','SAVINGS','MORTGAGE_LOAN','RENT_LOAN','CREDIT_LOAN','FUND','STOCK','PENSION','INSURANCE')),
    fin_co_no             VARCHAR(20) NOT NULL,         -- API fin_co_no 금융회사 코드 (우리은행 0010001)
    kor_co_nm             VARCHAR(50) NOT NULL,         -- API kor_co_nm 금융회사명
    fin_prdt_cd           VARCHAR(50) NOT NULL,         -- API fin_prdt_cd 상품 코드
    fin_prdt_nm           VARCHAR(200) NOT NULL,        -- API fin_prdt_nm 상품명
    dcls_month            CHAR(6),                      -- API dcls_month 공시 제출월 'YYYYMM' (데이터 기준월)
    join_way              VARCHAR(200),                 -- API join_way 가입 방법
    join_member           VARCHAR(500),                 -- API join_member 가입 대상
    join_deny             SMALLINT CHECK (join_deny IN (1,2,3)), -- API join_deny 1 제한없음 2 서민전용 3 일부제한
    spcl_cnd              TEXT,                         -- API spcl_cnd 우대 조건
    mtrt_int              TEXT,                         -- API mtrt_int 만기 후 이자율 (예적금)
    max_limit             BIGINT,                       -- API max_limit 최고 한도 (예적금)
    loan_inci_expn        TEXT,                         -- API loan_inci_expn 대출 부대비용 (대출)
    erly_rpay_fee         TEXT,                         -- API erly_rpay_fee 중도상환 수수료 (대출)
    dly_rate              TEXT,                         -- API dly_rate 연체 이자율 (대출)
    loan_lmt              VARCHAR(500),                 -- API loan_lmt 대출 한도 (대출)
    etc_note              TEXT,                         -- API etc_note 기타 유의사항
    dcls_strt_day         DATE,                         -- API dcls_strt_day 공시 시작일
    dcls_end_day          DATE,                         -- API dcls_end_day 공시 종료일
    -- 우리 서비스용 (API 에 없음. 규칙 엔진이 사용)
    early_termination_rule JSONB,                       -- 중도해지 이율 규칙 {"tiers":[{"monthsMin":0,"rateRatio":0.1}]}
    settlement_days       SMALLINT,                     -- 매도·환매 후 현금 입금까지 영업일
    withdrawal_restricted BOOLEAN NOT NULL DEFAULT FALSE, -- IRP 등 인출 제한 → 추천 제외
    join_url              VARCHAR(500),                 -- P15 가입 페이지 이동 URL
    data_source           VARCHAR(15) NOT NULL DEFAULT 'FINLIFE_API' CHECK (data_source IN ('FINLIFE_API','MOCK')),
    raw_data              JSONB,                        -- API 원본 응답 (필드 누락 대비)
    is_active             BOOLEAN NOT NULL DEFAULT TRUE,
    fetched_at            TIMESTAMPTZ NOT NULL DEFAULT now(), -- 적재 시각
    UNIQUE (fin_co_no, fin_prdt_cd)
);
CREATE INDEX idx_products_type ON products(product_type) WHERE is_active;

-- [MVP] 상품 금리 옵션 (API optionList 1건 = 1행. 기간·적립방식·상환방식별 금리)
CREATE TABLE product_rate_options (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_id        BIGINT NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    -- 예금·적금
    intr_rate_type    CHAR(1),                          -- API intr_rate_type S 단리 / M 복리
    intr_rate_type_nm VARCHAR(20),
    rsrv_type         CHAR(1),                          -- API rsrv_type S 정액적립 / F 자유적립 (적금만)
    rsrv_type_nm      VARCHAR(20),
    save_trm          SMALLINT,                         -- API save_trm 저축 기간(개월)
    intr_rate         NUMERIC(5,2),                     -- API intr_rate 기본 금리
    intr_rate2        NUMERIC(5,2),                     -- API intr_rate2 최고 우대 금리
    -- 대출
    mrtg_type_nm      VARCHAR(30),                      -- API mrtg_type_nm 담보 유형 (아파트 등)
    rpay_type_nm      VARCHAR(30),                      -- API rpay_type_nm 상환 방식 (분할상환 등)
    lend_rate_type_nm VARCHAR(20),                      -- API lend_rate_type_nm 고정/변동
    lend_rate_min     NUMERIC(5,2),                     -- API lend_rate_min 최저 금리
    lend_rate_max     NUMERIC(5,2),                     -- API lend_rate_max 최고 금리
    lend_rate_avg     NUMERIC(5,2),                     -- API lend_rate_avg 전월 평균 금리
    raw_data          JSONB                             -- 신용대출 등급별 금리(crdt_grad_*) 등 나머지
);
CREATE INDEX idx_rate_opt_product ON product_rate_options(product_id);

-- ---------------------------------------------------------------------
-- 3. 현재 상황 · 목표 (P03 불러오기, P04 미연결 자산, P06 목표, P07 긴급 지출)
-- ---------------------------------------------------------------------

-- [MVP] 자산 (마이데이터 계좌 + 직접 입력한 미연결 자산)
CREATE TABLE assets (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES users(id),
    product_id      BIGINT REFERENCES products(id),     -- 상품 마스터에 있으면 연결 → 해지 규칙 조회
    asset_type      VARCHAR(20) NOT NULL CHECK (asset_type IN ('CASH','DEPOSIT','SAVINGS','STOCK','FUND','PENSION','INSURANCE','REAL_ESTATE','ETC')),
    name            VARCHAR(100) NOT NULL,
    institution     VARCHAR(50),
    account_no_enc  BYTEA,                              -- 계좌번호 암호화 저장
    account_no_mask VARCHAR(30),
    balance         BIGINT NOT NULL DEFAULT 0,          -- 현재 평가액
    principal       BIGINT,                             -- 납입 원금 (원금 손실 계산용)
    interest_rate   NUMERIC(5,2),
    monthly_deposit BIGINT,
    opened_on       DATE,                               -- 가입일 (중도해지 이율 계산)
    maturity_date   DATE,
    source          VARCHAR(12) NOT NULL DEFAULT 'MANUAL' CHECK (source IN ('MYDATA','MYDATA_MOCK','MANUAL')), -- MANUAL = 미연결 자산
    synced_at       TIMESTAMPTZ,                        -- 마이데이터 마지막 동기화 시각 (P08 최신성 판단)
    basis_date      DATE,                               -- 데이터 기준일
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_assets_user ON assets(user_id);

-- [MVP] 부채
CREATE TABLE debts (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES users(id),
    product_id      BIGINT REFERENCES products(id),
    debt_type       VARCHAR(20) NOT NULL CHECK (debt_type IN ('MORTGAGE','JEONSE','CREDIT','STUDENT','CARD','ETC')),
    name            VARCHAR(100) NOT NULL,
    institution     VARCHAR(50),
    principal       BIGINT NOT NULL,
    balance         BIGINT NOT NULL,
    interest_rate   NUMERIC(5,2) NOT NULL,
    monthly_payment BIGINT,
    repay_method    VARCHAR(20) CHECK (repay_method IN ('EQUAL_PAYMENT','EQUAL_PRINCIPAL','BULLET')),
    payment_day     SMALLINT CHECK (payment_day BETWEEN 1 AND 31),
    maturity_date   DATE,
    source          VARCHAR(12) NOT NULL DEFAULT 'MANUAL' CHECK (source IN ('MYDATA','MYDATA_MOCK','MANUAL')),
    synced_at       TIMESTAMPTZ,
    basis_date      DATE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_debts_user ON debts(user_id);

-- [MVP] 수입/지출 카테고리 (2단계 트리)
CREATE TABLE categories (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    parent_id       BIGINT REFERENCES categories(id),
    name            VARCHAR(50) NOT NULL,
    flow_type       VARCHAR(10) NOT NULL CHECK (flow_type IN ('INCOME','EXPENSE')),
    is_fixed        BOOLEAN NOT NULL DEFAULT FALSE,     -- 고정 지출이면 코칭(지출 줄이기) 대상 제외
    sort_order      SMALLINT NOT NULL DEFAULT 0
);

-- [MVP] 거래 내역 (마이데이터 수입·지출. 과거 1년치로 미래 현금흐름 추정)
CREATE TABLE transactions (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES users(id),
    asset_id        BIGINT REFERENCES assets(id),
    category_id     BIGINT REFERENCES categories(id),
    tx_type         VARCHAR(10) NOT NULL CHECK (tx_type IN ('INCOME','EXPENSE','TRANSFER')),
    amount          BIGINT NOT NULL CHECK (amount >= 0),
    merchant        VARCHAR(100),
    memo            VARCHAR(255),
    tx_at           TIMESTAMPTZ NOT NULL,
    source          VARCHAR(12) NOT NULL DEFAULT 'MANUAL' CHECK (source IN ('MYDATA','MYDATA_MOCK','MANUAL')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_tx_user_date ON transactions(user_id, tx_at DESC);

-- [MVP] 정기 수입·지출 계획 (급여·월세·보험료 + P04 향후 소득 변화)
--  거래 내역에서 뽑은 반복 항목(DERIVED) + 고객이 입력한 미래 변화(USER_FORECAST)
CREATE TABLE cashflow_plans (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES users(id),
    category_id     BIGINT REFERENCES categories(id),
    flow_type       VARCHAR(10) NOT NULL CHECK (flow_type IN ('INCOME','EXPENSE')),
    name            VARCHAR(100) NOT NULL,
    amount          BIGINT NOT NULL CHECK (amount >= 0),
    cycle           VARCHAR(10) NOT NULL CHECK (cycle IN ('MONTHLY','YEARLY','ONCE')),
    day_of_month    SMALLINT CHECK (day_of_month BETWEEN 1 AND 31),
    start_date      DATE NOT NULL,
    end_date        DATE,                               -- 은퇴 등으로 끝나는 날
    plan_source     VARCHAR(15) NOT NULL CHECK (plan_source IN ('DERIVED','USER_INPUT','USER_FORECAST')), -- USER_FORECAST = 향후 소득 변화
    data_status     VARCHAR(10) NOT NULL DEFAULT 'ESTIMATED' CHECK (data_status IN ('CONFIRMED','ESTIMATED','ASSUMED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_plans_user ON cashflow_plans(user_id);

-- [MVP] 단기·장기 목표 = 미래 지출 목표 (P04, P06)
CREATE TABLE life_goals (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES users(id),
    goal_term       VARCHAR(5) NOT NULL CHECK (goal_term IN ('SHORT','LONG')), -- 단기 / 장기
    goal_type       VARCHAR(20) NOT NULL CHECK (goal_type IN ('MARRIAGE','HOUSE','CAR','EDUCATION','RETIREMENT','TRAVEL','EVENT','ETC')),
    title           VARCHAR(100) NOT NULL,
    target_amount   BIGINT NOT NULL CHECK (target_amount > 0),
    target_date     DATE NOT NULL,                      -- 필요 시점 (반복이면 첫 회)
    is_recurring    BOOLEAN NOT NULL DEFAULT FALSE,     -- 매년 여행처럼 반복되는 목표
    recur_cycle     VARCHAR(10) CHECK (recur_cycle IN ('MONTHLY','YEARLY')),
    recur_end_date  DATE,
    importance      SMALLINT NOT NULL DEFAULT 3 CHECK (importance BETWEEN 1 AND 5), -- 중요도 (5 가장 중요)
    status          VARCHAR(10) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','ACHIEVED','PAUSED','DROPPED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (NOT is_recurring OR recur_cycle IS NOT NULL)
);
CREATE INDEX idx_goals_user ON life_goals(user_id, status);

-- [MVP] 긴급 지출 (P07) - 초기 설정 완료 사용자만, 일회성
CREATE TABLE emergency_expenses (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES users(id),
    amount          BIGINT NOT NULL CHECK (amount > 0),
    due_date        DATE NOT NULL,                       -- 지출 예정일
    purpose         VARCHAR(100) NOT NULL,               -- 용도
    category_id     BIGINT REFERENCES categories(id),
    overlap_plan_id BIGINT REFERENCES cashflow_plans(id),-- 기존 예정 지출과 겹친다고 판단된 항목
    status          VARCHAR(12) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','DUPLICATE','APPROVED','CANCELLED')),
    approved_at     TIMESTAMPTZ,                         -- 고객이 분석 반영을 승인한 시각
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (status <> 'APPROVED' OR approved_at IS NOT NULL)
);
CREATE INDEX idx_emerg_user ON emergency_expenses(user_id, created_at DESC);

-- ---------------------------------------------------------------------
-- 4. 분석 (P09 조건 → P10 계산·진단 → P18 저장)
--    한 번 저장된 회차는 수정하지 않고, 조건이 바뀌면 새 회차를 만든다
-- ---------------------------------------------------------------------

-- [MVP] 분석 1회 = 1행 (P09 조건 + P10 결과 요약 + P18 버전)
CREATE TABLE analysis_runs (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id             BIGINT NOT NULL REFERENCES users(id),
    version_no          INT NOT NULL,                   -- 사용자별 분석 회차 1, 2, 3 ...
    parent_run_id       BIGINT REFERENCES analysis_runs(id), -- 재분석이면 원래 회차
    trigger_type        VARCHAR(20) NOT NULL CHECK (trigger_type IN ('FIRST','REGULAR','GOAL_CHANGE','EMERGENCY','CONDITION_CHANGE')),
    emergency_expense_id BIGINT REFERENCES emergency_expenses(id),
    -- 분석 조건 (P09)
    history_months      SMALLINT NOT NULL DEFAULT 12,   -- 과거 데이터 기간 (1년 기준, 미확정)
    forecast_start      DATE NOT NULL,                  -- 미래 전망 시작일
    forecast_end        DATE NOT NULL,                  -- 미래 전망 종료일
    min_cash_keep       BIGINT NOT NULL DEFAULT 0 CHECK (min_cash_keep >= 0), -- 유지 현금
    assumptions         JSONB NOT NULL,                 -- {"inflation":2.0,"returnRate":3.0} 가정값
    input_snapshot      JSONB NOT NULL,                 -- 분석 당시 자산·부채·수입·지출·목표 요약 (원본이 바뀌어도 재현)
    data_basis_at       TIMESTAMPTZ NOT NULL,           -- 사용한 데이터의 기준 시각 (P08 최신성)
    engine_version      VARCHAR(20) NOT NULL,           -- 규칙 엔진 버전
    -- 결과 요약 (P10)
    status              VARCHAR(12) NOT NULL DEFAULT 'RUNNING' CHECK (status IN ('RUNNING','COMPLETED','FAILED','BLOCKED')),
    has_shortage        BOOLEAN,
    first_shortage_date DATE,                           -- 최초 부족 시점
    max_shortage_amount BIGINT,                         -- 최대 부족액
    ai_summary          TEXT,                           -- LLM 설명 (숫자는 위 컬럼이 원본)
    verify_status       VARCHAR(10) CHECK (verify_status IN ('PASSED','WARNING','BLOCKED')), -- 금액·일정·규정 재검사
    verify_detail       JSONB,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at        TIMESTAMPTZ,
    UNIQUE (user_id, version_no),
    CHECK (forecast_end > forecast_start),
    CHECK (trigger_type <> 'EMERGENCY' OR emergency_expense_id IS NOT NULL)
);
CREATE INDEX idx_runs_user ON analysis_runs(user_id, created_at DESC);
ALTER TABLE audit_logs ADD CONSTRAINT fk_audit_run FOREIGN KEY (run_id) REFERENCES analysis_runs(id);

-- [MVP] 분석에 사용/제외한 자산 (P09 제외 자산 → 대안에 사용 불가)
CREATE TABLE analysis_run_assets (
    run_id          BIGINT NOT NULL REFERENCES analysis_runs(id) ON DELETE CASCADE,
    asset_id        BIGINT NOT NULL REFERENCES assets(id),
    is_usable       BOOLEAN NOT NULL,                   -- TRUE 사용 가능 / FALSE 고객이 제외
    balance_at_run  BIGINT NOT NULL,                    -- 분석 시점 잔액 스냅샷
    PRIMARY KEY (run_id, asset_id)
);

-- [MVP] 목표별 진단 결과 (P10 현재 정보 ↔ 미래 목표 간극)
CREATE TABLE analysis_goal_results (
    run_id            BIGINT NOT NULL REFERENCES analysis_runs(id) ON DELETE CASCADE,
    goal_id           BIGINT NOT NULL REFERENCES life_goals(id),
    required_amount   BIGINT NOT NULL,                  -- 필요 금액 (물가 반영)
    available_amount  BIGINT NOT NULL,                  -- 필요 시점 예상 가용 금액
    shortage_amount   BIGINT NOT NULL DEFAULT 0,        -- 부족액 (0 이면 달성 가능)
    achievable        BOOLEAN NOT NULL,
    goal_snapshot     JSONB NOT NULL,                   -- 분석 당시 목표 금액·시점·중요도
    PRIMARY KEY (run_id, goal_id)
);

-- [MVP] 날짜별 예상 잔액 (P10 현금흐름 그래프)
CREATE TABLE cashflow_projections (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    run_id          BIGINT NOT NULL REFERENCES analysis_runs(id) ON DELETE CASCADE,
    proj_date       DATE NOT NULL,
    inflow          BIGINT NOT NULL DEFAULT 0,
    outflow         BIGINT NOT NULL DEFAULT 0,
    expected_balance BIGINT NOT NULL,
    is_shortage     BOOLEAN NOT NULL DEFAULT FALSE,     -- expected_balance < min_cash_keep
    data_status     VARCHAR(10) NOT NULL CHECK (data_status IN ('CONFIRMED','ESTIMATED','ASSUMED')),
    UNIQUE (run_id, proj_date)
);

-- ---------------------------------------------------------------------
-- 5. 대안 (P11 생성·검증, P12 비교·설명, P13 선택)
-- ---------------------------------------------------------------------

-- [MVP] 대안 1개 = 1행
CREATE TABLE alternatives (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    run_id              BIGINT NOT NULL REFERENCES analysis_runs(id) ON DELETE CASCADE,
    alt_group           VARCHAR(15) NOT NULL CHECK (alt_group IN ('BASELINE','COACHING','FUNDING','OPTIMIZATION')), -- 현상 유지 / 생활·목표 조정 코칭 / 자금 마련 / 자산 운용
    alt_type            VARCHAR(20) NOT NULL CHECK (alt_type IN ('STATUS_QUO','SPEND_CUT','GOAL_ADJUST','TAX_SAVING','TERMINATE_DEPOSIT','SELL_INVESTMENT','LOAN','COMBINED','SWITCH_PRODUCT','REBALANCE')), -- TAX_SAVING 절세 코칭은 후순위
    title               VARCHAR(100) NOT NULL,
    secured_amount      BIGINT,                         -- 확보(또는 절감) 금액
    cash_ready_date     DATE,                           -- 현금화 완료 예상일
    meets_deadline      BOOLEAN,                        -- 필요 시점까지 확보 가능?
    expected_cost       BIGINT,                         -- 이자 손실·수수료·대출 이자 합계
    principal_loss_risk VARCHAR(10) CHECK (principal_loss_risk IN ('NONE','LOW','MEDIUM','HIGH')),
    loan_monthly_burden BIGINT,
    expected_gain       BIGINT,                         -- 운용 개선 시 기대 추가 수익
    rank_no             SMALLINT,                       -- 그룹 내 추천 순위 (규칙 엔진 산정)
    rationale           TEXT,                           -- P12 근거 (RAG 출처 포함)
    caveats             TEXT,                           -- P12 위험·주의사항
    ai_summary          TEXT,
    verify_status       VARCHAR(10) CHECK (verify_status IN ('PASSED','WARNING','BLOCKED')),
    is_selected         BOOLEAN NOT NULL DEFAULT FALSE, -- P13 고객 선택
    selected_at         TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (NOT is_selected OR selected_at IS NOT NULL)
);
CREATE INDEX idx_alt_run ON alternatives(run_id, alt_group, rank_no);
CREATE UNIQUE INDEX uq_alt_selected ON alternatives(run_id) WHERE is_selected;  -- 회차당 1개만 선택

-- [MVP] 대안을 구성하는 수단 (복합 대안은 최대 3개)
CREATE TABLE alternative_items (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    alternative_id     BIGINT NOT NULL REFERENCES alternatives(id) ON DELETE CASCADE,
    seq_no             SMALLINT NOT NULL CHECK (seq_no BETWEEN 1 AND 3), -- MVP 최대 3개 수단
    item_type          VARCHAR(20) NOT NULL CHECK (item_type IN ('SPEND_CUT','GOAL_AMOUNT','GOAL_DATE','TERMINATE','SELL','LOAN','SWITCH','REBALANCE')),
    category_id        BIGINT REFERENCES categories(id),  -- SPEND_CUT: 줄일 지출 분야
    goal_id            BIGINT REFERENCES life_goals(id),  -- GOAL_*: 조정할 목표
    adjusted_target_date DATE,                            -- GOAL_DATE: 바꾼 목표 시점
    asset_id           BIGINT REFERENCES assets(id),      -- TERMINATE/SELL: 해지·매도할 자산 (사용 가능 자산만)
    product_id         BIGINT REFERENCES products(id),    -- LOAN/SWITCH: 대출·갈아탈 상품
    amount             BIGINT NOT NULL,                   -- 확보·절감·조정 금액 (월 절감이면 월 금액)
    cost               BIGINT NOT NULL DEFAULT 0,
    cash_ready_date    DATE,
    data_status        VARCHAR(10) NOT NULL DEFAULT 'ESTIMATED' CHECK (data_status IN ('CONFIRMED','ESTIMATED','ASSUMED')),
    reason             TEXT,
    source_chunk_ids   UUID[],                            -- 근거 vector_store.id
    UNIQUE (alternative_id, seq_no),
    UNIQUE (alternative_id, asset_id)                     -- 같은 자산 중복 사용 금지
);

-- ---------------------------------------------------------------------
-- 6. 계획 · 실행 · 상담 (P14 ~ P17, 보고서 이용 기록은 audit_logs)
-- ---------------------------------------------------------------------

-- [MVP] 실행 계획 (P13 고객 수정 + P14 선택안 재계산·계획 저장, P05 대시보드의 "선택 대안")
CREATE TABLE action_plans (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id             BIGINT NOT NULL REFERENCES users(id),
    run_id              BIGINT NOT NULL REFERENCES analysis_runs(id),
    alternative_id      BIGINT NOT NULL REFERENCES alternatives(id),
    user_modifications  JSONB,                          -- 고객이 바꾼 금액·시점 {"items":[{"seqNo":1,"amount":3000000}]}
    recalc_result       JSONB NOT NULL,                 -- 재계산 결과 (부족액·예상 잔액 요약)
    final_shortage      BIGINT NOT NULL DEFAULT 0,      -- 재계산 후 남은 부족액
    status              VARCHAR(10) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','REPLACED','DONE','CANCELLED')),
    saved_at            TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_plans_user_status ON action_plans(user_id, status);
CREATE UNIQUE INDEX uq_plan_active ON action_plans(user_id) WHERE status = 'ACTIVE';  -- 진행 중 계획은 1개

-- [MVP] 상품 연결 (P15) - 실제 상품 가입 페이지로 이동만 기록. 이동 ≠ 가입 완료
CREATE TABLE product_link_events (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id             BIGINT NOT NULL REFERENCES users(id),
    plan_id             BIGINT REFERENCES action_plans(id),
    alternative_item_id BIGINT REFERENCES alternative_items(id),
    product_id          BIGINT NOT NULL REFERENCES products(id),
    link_url            VARCHAR(500) NOT NULL,
    status              VARCHAR(15) NOT NULL DEFAULT 'MOVED' CHECK (status IN ('MOVED','USER_JOINED')), -- USER_JOINED 는 고객이 직접 "가입했어요" 표시한 경우만
    moved_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    joined_reported_at  TIMESTAMPTZ
);

-- [MVP] PB 상담 신청 (P17) - 보고서 없이도 신청 가능, 분석 결과 공유는 동의한 경우만
CREATE TABLE pb_consultations (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id             BIGINT NOT NULL REFERENCES users(id),
    run_id              BIGINT REFERENCES analysis_runs(id), -- 공유할 분석 회차 (NULL = 공유 안 함)
    plan_id             BIGINT REFERENCES action_plans(id),
    share_agreed        BOOLEAN NOT NULL DEFAULT FALSE, -- 분석 결과·보고서 PB 공유 동의
    share_agreed_at     TIMESTAMPTZ,
    request_note        VARCHAR(500),                   -- 상담 받고 싶은 내용
    pb_user_id          BIGINT REFERENCES users(id),    -- 실제 배정은 MVP 제외
    status              VARCHAR(12) NOT NULL DEFAULT 'REQUESTED' CHECK (status IN ('REQUESTED','ASSIGNED','SCHEDULED','COMPLETED','CANCELLED')),
    scheduled_at        TIMESTAMPTZ,
    pb_memo             TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (NOT share_agreed OR (run_id IS NOT NULL AND share_agreed_at IS NOT NULL))
);
CREATE INDEX idx_consult_user ON pb_consultations(user_id, created_at DESC);

-- ---------------------------------------------------------------------
-- 7. RAG 지식
-- ---------------------------------------------------------------------

-- [MVP] RAG 원본 문서 (상품설명서·약관·중도해지 규정·IRP 인출 규정·코칭 가이드)
CREATE TABLE knowledge_documents (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_id      BIGINT REFERENCES products(id),
    doc_type        VARCHAR(20) NOT NULL CHECK (doc_type IN ('PRODUCT_GUIDE','TERMS','TERMINATION_RULE','GOV_POLICY','COACHING_GUIDE','FAQ')),
    title           VARCHAR(200) NOT NULL,
    file_path       VARCHAR(500) NOT NULL,
    version         VARCHAR(20) NOT NULL DEFAULT 'v1',
    effective_date  DATE,                               -- 문서 기준일
    chunk_count     INT NOT NULL DEFAULT 0,
    status          VARCHAR(10) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','INGESTED','FAILED','RETIRED')),
    ingested_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- [MVP] 벡터 저장소 - Spring AI PgVectorStore 기본 구조와 동일
--  metadata 예: {"documentId":1,"productId":3,"docType":"TERMS","page":2}
CREATE TABLE vector_store (
    id              UUID DEFAULT gen_random_uuid() PRIMARY KEY,   -- PostgreSQL 기본 함수 (uuid-ossp 확장 불필요)
    content         TEXT,
    metadata        JSON,
    embedding       VECTOR(1536)                        -- TODO 임베딩 모델 미정. 모델 차원 수와 반드시 일치시킬 것
);
CREATE INDEX spring_ai_vector_index ON vector_store USING HNSW (embedding vector_cosine_ops);
