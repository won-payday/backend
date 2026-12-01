# 데이터 사전 — 우리WON 페이데이 ERD v2.0

> 리뷰용 설계안 | 2026-11-30 | PostgreSQL 17 / JPA | 실제 적용 전 담당자 승인 필요.

모든 금액은 KRW 원 단위 BIGINT(원본 외화 또는 소수 금액은 조용히 반올림하지 않고 별도 미지원 처리). 금리·가산폭·비중은 0.032 = 3.2% 비율 단위 제안, qty는 NUMERIC. NULL은 미확인/미제공이며 0/false와 구분한다. 날짜 DATE, 시각 TIMESTAMPTZ(KST 기준 표시). 실제 금융 개인정보 및 비밀값은 저장하지 않는다. `id`는 내부 BIGINT identity, FK는 기본 NO ACTION. 전 고객 데이터는 모의. 공시·약정은 공식 출처 및 확인 상태로 관리.

## 테이블 목록

| 영역 | 테이블 | 우선순위 | 역할 |
|---|---|---|---|
| 사용자·조회 상태 | `users` | P0 | 로그인 및 고객 소유권의 기준. 실제 고객 개인정보 미사용. |
| 입출금·자동이체 | `bank_account` | P0 | 입출금 및 급여 출금 계좌. 저축계약/대출잔액과 중복 집계하지 않음. |
| 사용자·조회 상태 | `payday_setting` | P0 | 고객 설정. 장기 목표 비중은 이번 배분 수정과 독립. |
| 사용자·조회 상태 | `finance_sync` | P0 | 기관·영역·조회 범위 단위 최신 조회 결과. 고객 미보유와 오류 구분. |
| 입출금·자동이체 | `bank_transaction` | P0 | 입출금 거래 원본 정규화 + 백엔드 분류. 거래 후 잔액은 계좌 현재 잔액이 아님. |
| 사용자·조회 상태 | `expense_schedule` | P0 | 고객 확인 정기·일회성 생활비. 카드대금·대출·적금의 원천 일정과 중복 생성 금지. |
| 입출금·자동이체 | `auto_transfer` | P0 | 은행-014 자동이체 등록 규칙. 다음 처리일은 원본 명세에 없음. |
| 공개 상품·약정 | `financial_product` | P0 | 실제 공개 상품 기본정보. 고객 계좌와 분리. |
| 공개 상품·약정 | `product_code` | P0 | 외부 제공기관별 상품 ID 매핑. 앞자리 0 보존. |
| 공개 상품·약정 | `product_terms` | P0 | 상품 약정 버전. 현재 공시 금리와 고객 적용 약정은 별개. |
| 공개 상품·약정 | `product_rate_option` | P1 | 공시 API의 금리 옵션. 최신 공시값을 기존 고객 금리로 덮지 않음. |
| 예적금 | `savings_contract` | P0 | 고객 예·적금 계약. v0.1 savings_product 대체. |
| 공개 상품·약정 | `savings_benefit` | P0 | 상품 약정에 종속된 개별 우대조건. 기존 고객별 예상이자는 AI 결과로 이동. |
| 예적금 | `savings_benefit_progress` | P0 | 고객 계약별 조건 실적. 조건별 인정과 납입 완료는 서로 다름. |
| 예적금 | `savings_deposit` | P0 | 예적금 거래별 납입·해지·정정 이력; 월별 합계와 납입일 계산 근거. |
| 대출 | `loan` | P0 | 고객 대출 계약 및 실제 적용 조건. 공개 상품금리와 분리. |
| 대출 | `loan_schedule` | P0 | 정기 원리금 납부 예정 회차. 미래 회차는 제공 미확인으로 명시. |
| 대출 | `loan_repayment` | P0 | 실제 모의 대출 거래 이력. 회차 연결은 확인된 경우만. |
| 대출 | `loan_repayment_quote` | P0 | 날짜·원금별 모의 추가상환 견적. 계산 정답이 아니라 금융기관 조회를 대신하는 입력. |
| 카드 | `card` | P0 | 고객 카드. 카드번호 대신 토큰, 결제계좌는 본인 확인 시만 FK. |
| 카드 | `card_bill` | P0 | 카드사·고객 단위 청구서. 복수 카드 포함 가능. 확정 청구와 예상 청구 구분. |
| 카드 | `card_usage` | P0 | 카드 승인·취소 원거래. 원 구매액을 할부 청구액과 구분. |
| 카드 | `card_bill_line` | P0 | 청구 상세/할부 회차. 한 구매가 여러 청구서에 포함 가능. |
| 증권 | `securities_account` | P0 | 증권계좌의 순수 현금 예수금. CMA/MMF 보유 상품 중복 제외. |
| 증권 | `securities_holding` | P0 | 증권 보유자산 평가액. 투자 배분 방향용; 개별 매수 미구현. |
| 증권 | `securities_transaction` | P1 | 증권 거래 확인용. 은행→증권 이체를 실제 투자 체결로 오인 방지. |
| 예정 지출·중복 매칭 | `planned_cashflow` | P0 | 다음 급여일까지의 예정 출금 건. 원천 일정과 단일 대응, 예약액은 allocation_item에서 조회. |
| 예정 지출·중복 매칭 | `transaction_match` | P0 | 중복/결제/취소/내부이체 연결. 금액 배분이 필요한 다대다 관계. |
| 분석·확정·실행 | `allocation_plan` | P0 | 확인된 급여 1건당 하나의 배분 계획. 확정 원금은 신규 월급 범위. |
| 분석·확정·실행 | `analysis_run` | P0 | 공통 분석 기준시점과 필요한 입력 스냅샷, 모드 및 최신 실행 식별. AI 구조 변경 대응. |
| 분석·확정·실행 | `ai_analysis` | P0 | 역할별 최신 결과와 재요청 상태. 원본 출력 중 필요한 마스킹 JSON만 보존. |
| 분석·확정·실행 | `ai_question` | P0 | 고객 사실/선호 확인. 금융사 확인값은 질문하지 않음. |
| 분석·확정·실행 | `allocation_item` | P0 | 확정 계획의 항목. 원금 배분과 기존 재원 연결, 실행 기록과 분리. |
| 분석·확정·실행 | `allocation_execution` | P0 | 모의 실행 요청/승인/결과. 여러 번 부분 실행, 성공액만 합산. |

## A. 사용자·조회 상태

### `users` · P0

로그인 및 고객 소유권의 기준. 실제 고객 개인정보 미사용.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `email` | `VARCHAR(254)` | N | — | 로그인용 합성 이메일 |
| `password_hash` | `VARCHAR(255)` | N | — | 해시된 비밀번호 (평문 금지) |
| `name` | `VARCHAR(100)` | N | — | 화면용 합성 이름; AI 전달 금지 |
| `created_at` | `TIMESTAMPTZ` | N | — | 가입 시각 |

**테이블 제약**

- `UNIQUE (email)`

### `payday_setting` · P0

고객 설정. 장기 목표 비중은 이번 배분 수정과 독립.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → `users.id` | 소유 고객 |
| `salary_account_id` | `BIGINT` | N | FK → `bank_account.id` | 급여 계좌 |
| `company_match_token` | `VARCHAR(128)` | Y | — | 백엔드 급여 식별용 가명 토큰; AI 금지 |
| `payday_day_of_month` | `INTEGER` | N | — | 월 급여일 |
| `payday_shift_rule` | `VARCHAR(32)` | N | — | 휴일 이동 규칙; UNKNOWN 허용 |
| `target_stable_ratio` | `NUMERIC(12,8)` | Y | — | 고객 선택 안정 중심 비중 |
| `target_risk_ratio` | `NUMERIC(12,8)` | Y | — | 고객 선택 위험 비중 |
| `updated_at` | `TIMESTAMPTZ` | N | — | 설정 수정 시각 |

**테이블 제약**

- `UNIQUE (user_id)`
- `CHECK (payday_day_of_month BETWEEN 1 AND 31)`
- `CHECK ((target_stable_ratio IS NULL AND target_risk_ratio IS NULL) OR (target_stable_ratio IS NOT NULL AND target_risk_ratio IS NOT NULL AND target_stable_ratio BETWEEN 0 AND 1 AND target_risk_ratio BETWEEN 0 AND 1 AND target_stable_ratio + target_risk_ratio = 1))`
- `CHECK (payday_shift_rule IN ('PREVIOUS_BUSINESS_DAY', 'NEXT_BUSINESS_DAY', 'CALENDAR_DAY', 'UNKNOWN'))`

### `finance_sync` · P0

기관·영역·조회 범위 단위 최신 조회 결과. 고객 미보유와 오류 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → `users.id` | 소유 고객 |
| `institution_code` | `VARCHAR(64)` | N | — | 조회 대상 기관 |
| `scope` | `VARCHAR(32)` | N | — | BANK_ACCOUNT BANK_TXN AUTO_TRANSFER LOAN LOAN_TXN SAVINGS SAVINGS_TXN CARD CARD_USAGE CARD_BILL SECURITIES SECURITIES_HOLDING SECURITIES_TXN 등 |
| `scope_key` | `VARCHAR(128)` | N | — | 전체 또는 내부 계좌/계약 키; 실제 번호 금지 |
| `source_system` | `VARCHAR(64)` | N | — | MOCK_MYDATA, MOCK_WOORI_CARD 등 |
| `endpoint_code` | `VARCHAR(64)` | N | — | 명세의 API 코드 또는 프로젝트 mock 코드 |
| `lookup_status` | `VARCHAR(32)` | N | — | SUCCESS PARTIAL FAILED NOT_CONNECTED |
| `requested_at` | `TIMESTAMPTZ` | N | — | 조회 요청 시각 |
| `data_as_of` | `TIMESTAMPTZ` | Y | — | 원본 조회 기준시각; 미제공 null |
| `range_start` | `DATE` | Y | — | 거래 조회 시작일 |
| `range_end` | `DATE` | Y | — | 거래 조회 종료일 (포함) |
| `result_count` | `INTEGER` | Y | — | 완전 조회 성공 시 건수; 오류는 null |
| `all_pages_fetched` | `BOOLEAN` | N | — | 페이지네이션 완료 여부 |
| `response_code` | `VARCHAR(64)` | Y | — | 응답 코드 (메시지 개인정보 제거) |
| `error_code` | `VARCHAR(64)` | Y | — | 정규화한 실패 코드 |

**테이블 제약**

- `CHECK (lookup_status IN ('SUCCESS', 'PARTIAL', 'FAILED', 'NOT_CONNECTED'))`
- `CHECK (lookup_status <> 'FAILED' OR result_count IS NULL)`
- `CHECK (result_count >= 0)`
- `CHECK (lookup_status <> 'SUCCESS' OR (all_pages_fetched AND result_count IS NOT NULL))`
- `CHECK (range_end >= range_start)`

**인덱스**: `ix_sync_scope (user_id, scope, scope_key, requested_at DESC)`

### `expense_schedule` · P0

고객 확인 정기·일회성 생활비. 카드대금·대출·적금의 원천 일정과 중복 생성 금지.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → `users.id` | 소유 고객 |
| `payment_account_id` | `BIGINT` | Y | FK → `bank_account.id` | 출금 계좌 |
| `payment_card_id` | `BIGINT` | Y | FK → `card.id` | 카드 결제수단 (구매 vs 결제 구분) |
| `name` | `VARCHAR(100)` | N | — | PII 없는 지출명 |
| `amount` | `BIGINT` | Y | — | 예상/확정 금액, 미확인 null |
| `schedule_type` | `VARCHAR(32)` | N | — | RECURRING ONE_TIME |
| `day_of_month` | `INTEGER` | Y | — | 반복 지정일 |
| `expense_date` | `DATE` | Y | — | 일회성 날짜 |
| `start_date` | `DATE` | Y | — | 반복 적용 시작일 |
| `end_date` | `DATE` | Y | — | 반복 종료일 |
| `payment_method` | `VARCHAR(32)` | N | — | BANK CARD UNKNOWN |
| `source_type` | `VARCHAR(32)` | N | — | USER_INPUT HISTORY_INFERRED MOCK |
| `confirmation_status` | `VARCHAR(32)` | N | — | CONFIRMED ESTIMATED UNKNOWN |
| `active` | `BOOLEAN` | N | — | 사용 여부 |

**테이블 제약**

- `CHECK (amount >= 0)`
- `CHECK (schedule_type IN ('RECURRING', 'ONE_TIME'))`
- `CHECK ((schedule_type = 'RECURRING' AND day_of_month IS NOT NULL AND day_of_month BETWEEN 1 AND 31 AND expense_date IS NULL) OR (schedule_type = 'ONE_TIME' AND day_of_month IS NULL AND expense_date IS NOT NULL))`
- `CHECK (end_date >= start_date)`

## B. 입출금·자동이체

### `bank_account` · P0

입출금 및 급여 출금 계좌. 저축계약/대출잔액과 중복 집계하지 않음.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → `users.id` | 소유 고객 |
| `institution_code` | `VARCHAR(64)` | N | — | 기관 식별 코드; 문자열 |
| `source_account_key` | `VARCHAR(128)` | N | — | 기관 계좌번호·회차 기반 내부 가명 키 |
| `account_number_masked` | `VARCHAR(100)` | Y | — | 마스킹 표시용 |
| `product_name` | `VARCHAR(100)` | Y | — | 상품명 (개인 식별 제거) |
| `account_type` | `VARCHAR(64)` | Y | — | 원본 계좌 구분 코드 |
| `account_status` | `VARCHAR(64)` | Y | — | 원본 계좌 상태 |
| `is_minus` | `BOOLEAN` | Y | — | 마이너스 약정 여부; 미회신 null |
| `balance` | `BIGINT` | Y | — | 현재 잔액 (음수 가능) |
| `withdrawable_amount` | `BIGINT` | Y | — | 출금 가능액; 대출 한도 포함 여부 미확인 가능 |
| `currency_code` | `CHAR(3)` | N | — | MVP KRW만 |
| `balance_as_of` | `TIMESTAMPTZ` | Y | — | 잔액 기준시각 |
| `sync_id` | `BIGINT` | Y | FK → `finance_sync.id` | 마지막 데이터 조회 근거 |

**테이블 제약**

- `UNIQUE (user_id, institution_code, source_account_key)`
- `CHECK (currency_code = 'KRW')`

### `bank_transaction` · P0

입출금 거래 원본 정규화 + 백엔드 분류. 거래 후 잔액은 계좌 현재 잔액이 아님.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `account_id` | `BIGINT` | N | FK → `bank_account.id` | 거래 계좌 |
| `sync_id` | `BIGINT` | N | FK → `finance_sync.id` | 수집 조회 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | trans_no 원본 식별자 (없으면 null) |
| `source_row_key` | `VARCHAR(128)` | N | — | 모의 안정 ID 또는 검증된 정규화 식별키 |
| `dedup_status` | `VARCHAR(32)` | N | — | CONFIRMED AMBIGUOUS DUPLICATE |
| `trans_date` | `DATE` | N | — | 거래일 (KST) |
| `trans_at` | `TIMESTAMPTZ` | Y | — | 시간 존재할 때만 저장 |
| `raw_trans_type` | `VARCHAR(64)` | Y | — | 원본 거래유형 trans_type |
| `raw_trans_class` | `TEXT` | Y | — | 원본 거래구분 trans_class |
| `direction` | `VARCHAR(32)` | N | — | IN OUT UNKNOWN |
| `amount` | `BIGINT` | N | — | 거래 금액 절댓값 |
| `balance_after` | `BIGINT` | Y | — | 거래 후 잔액 |
| `memo_masked` | `TEXT` | Y | — | PII 제거 적요; 원문 AI 금지 |
| `category` | `VARCHAR(32)` | N | — | 7가지 분류 및 SALARY OTHER_INCOME UNKNOWN |
| `classification_status` | `VARCHAR(32)` | N | — | CONFIRMED CANDIDATE NEEDS_CONFIRMATION UNKNOWN |
| `consumption_included` | `BOOLEAN` | Y | — | 소비 분석 포함 여부; 미확인 null |
| `cashflow_included` | `BOOLEAN` | Y | — | 계좌 현금흐름 포함 여부 |
| `reversal_of_id` | `BIGINT` | Y | FK → `bank_transaction.id` | 검증된 취소/정정 원거래 |
| `expense_schedule_id` | `BIGINT` | Y | FK → `expense_schedule.id` | 확인된 정기지출 연결 |

**테이블 제약**

- `UNIQUE (account_id, source_row_key)`
- `CHECK (amount >= 0)`
- `CHECK (direction IN ('IN', 'OUT', 'UNKNOWN'))`
- `CHECK (dedup_status IN ('CONFIRMED', 'AMBIGUOUS', 'DUPLICATE'))`
- `CHECK (classification_status IN ('CONFIRMED', 'CANDIDATE', 'NEEDS_CONFIRMATION', 'UNKNOWN'))`
- `CHECK (category IN ('SALARY', 'OTHER_INCOME', 'FIXED_LIVING', 'FIXED_SAVING', 'FIXED_DEBT', 'VARIABLE_INCLUDED', 'VARIABLE_EXCLUDED', 'TRANSFER_DUPLICATE', 'NEEDS_CONFIRMATION', 'UNKNOWN'))`

**인덱스**: `ix_bank_txn_date (account_id, trans_date)`

### `auto_transfer` · P0

은행-014 자동이체 등록 규칙. 다음 처리일은 원본 명세에 없음.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `source_account_id` | `BIGINT` | N | FK → `bank_account.id` | 출금 계좌 |
| `sync_id` | `BIGINT` | N | FK → `finance_sync.id` | 수집 근거 |
| `source_key` | `VARCHAR(128)` | N | — | 모의 ID 또는 정규화 키 |
| `scheduled_org_code` | `VARCHAR(64)` | Y | — | 수취 기관 코드 |
| `destination_account_key` | `VARCHAR(128)` | Y | — | 수취 계좌 가명키 |
| `destination_bank_account_id` | `BIGINT` | Y | FK → `bank_account.id` | 확인된 본인 계좌 |
| `amount` | `BIGINT` | N | — | 등록 자동이체 금액 |
| `cycle_code` | `VARCHAR(64)` | N | — | 원본 scheduled_cycle |
| `cycle_detail_code` | `VARCHAR(64)` | Y | — | 원본 scheduled_date (일/요일/말일) |
| `memo_masked` | `TEXT` | Y | — | 비식별 적요 |
| `start_date` | `DATE` | Y | — | 모의/확인된 적용일 |
| `end_date` | `DATE` | Y | — | 모의/확인된 종료일 |
| `status` | `VARCHAR(32)` | N | — | ACTIVE INACTIVE UNKNOWN |
| `rule_status` | `VARCHAR(32)` | N | — | VERIFIED MOCK UNKNOWN |

**테이블 제약**

- `UNIQUE (source_account_id, source_key)`
- `CHECK (amount >= 0)`

## C. 공개 상품·약정

### `financial_product` · P0

실제 공개 상품 기본정보. 고객 계좌와 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `institution_code` | `VARCHAR(64)` | N | — | 금융회사 내부 정규화 코드 |
| `product_name` | `VARCHAR(100)` | N | — | 공식 상품명 |
| `product_type` | `VARCHAR(32)` | N | — | DEPOSIT SAVINGS LOAN FUND OTHER |
| `sale_status` | `VARCHAR(32)` | N | — | ON_SALE CLOSED UNKNOWN |
| `source_url` | `TEXT` | Y | — | 공식 공개 정보 출처 |
| `fetched_at` | `TIMESTAMPTZ` | Y | — | 수집 시각 |
| `verification_status` | `VARCHAR(32)` | N | — | VERIFIED PARTIAL UNKNOWN |

**테이블 제약**

- `CHECK (product_type IN ('DEPOSIT', 'SAVINGS', 'LOAN', 'FUND', 'OTHER'))`

### `product_code` · P0

외부 제공기관별 상품 ID 매핑. 앞자리 0 보존.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `product_id` | `BIGINT` | N | FK → `financial_product.id` | 내부 상품 |
| `source_system` | `VARCHAR(64)` | N | — | FSS WOORI_BANK FUND_API 등 |
| `source_institution_code` | `VARCHAR(64)` | N | — | 외부 기관 코드; 없을 경우 명시된 namespace |
| `source_product_code` | `VARCHAR(128)` | N | — | 외부 상품 또는 클래스 코드 |
| `code_kind` | `VARCHAR(32)` | N | — | FSS_PRODUCT BANK_PRODUCT FUND_CLASS STANDARD_FUND OTHER |
| `verified_at` | `TIMESTAMPTZ` | Y | — | 코드 확인 시각 |

**테이블 제약**

- `UNIQUE (source_system, source_institution_code, source_product_code, code_kind)`

### `product_terms` · P0

상품 약정 버전. 현재 공시 금리와 고객 적용 약정은 별개.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `product_id` | `BIGINT` | N | FK → `financial_product.id` | 상품 |
| `terms_version` | `VARCHAR(64)` | N | — | 약정 버전 |
| `effective_from` | `DATE` | Y | — | 효력 시작일 |
| `effective_to` | `DATE` | Y | — | 효력 종료일 |
| `applies_to_existing` | `BOOLEAN` | Y | — | 기존 고객 적용 여부 |
| `existing_customer_rule` | `TEXT` | Y | — | 기존 고객 적용 예외 |
| `source_url` | `TEXT` | Y | — | 공식 설명서/특약 URL |
| `source_document` | `VARCHAR(100)` | Y | — | 문서명 |
| `source_clause` | `VARCHAR(100)` | Y | — | 조항·쪽수 |
| `verified_at` | `TIMESTAMPTZ` | Y | — | 확인 시각 |
| `verification_status` | `VARCHAR(32)` | N | — | VERIFIED PARTIAL UNKNOWN |
| `rules_json` | `JSONB` | N | — | 상품별 비정형 확인 조건 및 산식 원문; 키 계약은 README 참고 |

**테이블 제약**

- `UNIQUE (product_id, terms_version)`
- `CHECK (effective_to >= effective_from)`

### `product_rate_option` · P1

공시 API의 금리 옵션. 최신 공시값을 기존 고객 금리로 덮지 않음.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `product_id` | `BIGINT` | N | FK → `financial_product.id` | 상품 |
| `source_system` | `VARCHAR(64)` | N | — | 공시 출처 |
| `source_option_key` | `VARCHAR(128)` | N | — | 옵션 식별키 |
| `disclosure_month` | `CHAR(6)` | N | — | 공시월 YYYYMM |
| `term_months` | `INTEGER` | Y | — | 가입기간 |
| `accumulation_type` | `VARCHAR(32)` | Y | — | 적립방식 |
| `rate_type` | `VARCHAR(64)` | Y | — | 금리유형 |
| `repayment_type` | `VARCHAR(64)` | Y | — | 대출 상환유형 |
| `base_rate` | `NUMERIC(12,8)` | Y | — | 기본 공시 금리 |
| `max_rate` | `NUMERIC(12,8)` | Y | — | 최고 공시 금리 (가산폭 아님) |
| `min_loan_rate` | `NUMERIC(12,8)` | Y | — | 대출 최저 공시 금리 |
| `max_loan_rate` | `NUMERIC(12,8)` | Y | — | 대출 최고 공시 금리 |
| `source_url` | `TEXT` | Y | — | 공시 출처 |
| `fetched_at` | `TIMESTAMPTZ` | N | — | 수집 시각 |

**테이블 제약**

- `UNIQUE (product_id, source_system, disclosure_month, source_option_key)`
- `CHECK (term_months > 0)`

### `savings_benefit` · P0

상품 약정에 종속된 개별 우대조건. 기존 고객별 예상이자는 AI 결과로 이동.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `terms_id` | `BIGINT` | N | FK → `product_terms.id` | 상품 약정 |
| `condition_code` | `VARCHAR(64)` | N | — | 약정 내 조건 ID |
| `condition_name` | `VARCHAR(100)` | N | — | 조건명 |
| `condition_type` | `VARCHAR(32)` | N | — | AMOUNT COUNT SALARY CARD TRANSFER NEW_CUSTOMER OTHER |
| `threshold_amount` | `BIGINT` | Y | — | 필요 금액 |
| `threshold_count` | `INTEGER` | Y | — | 필요 횟수 |
| `minimum_eligible_amount` | `BIGINT` | Y | — | 회당 최소 인정액; 미확인 null |
| `bonus_rate` | `NUMERIC(12,8)` | Y | — | 조건별 가산폭 |
| `bonus_group_code` | `VARCHAR(64)` | Y | — | 그룹 코드 |
| `group_bonus_cap` | `NUMERIC(12,8)` | Y | — | 그룹 가산폭 상한 |
| `total_bonus_cap` | `NUMERIC(12,8)` | Y | — | 상품 전체 가산폭 상한 |
| `performance_period_rule` | `TEXT` | Y | — | 실적 인정기간 원문 |
| `assessment_date_rule` | `TEXT` | Y | — | 실적 판정일 기준 |
| `bonus_principal_scope` | `TEXT` | Y | — | 적용 원금 범위 |
| `bonus_interest_period_rule` | `TEXT` | Y | — | 적용 기간 |
| `maturity_required` | `BOOLEAN` | Y | — | 만기 유지 필요 여부 |
| `verification_status` | `VARCHAR(32)` | N | — | VERIFIED PARTIAL UNKNOWN |
| `source_clause` | `TEXT` | Y | — | 근거 조항 |

**테이블 제약**

- `UNIQUE (terms_id, condition_code)`
- `CHECK (threshold_amount >= 0)`
- `CHECK (threshold_count >= 0)`
- `CHECK (minimum_eligible_amount >= 0)`
- `CHECK (bonus_rate >= 0)`
- `CHECK (group_bonus_cap >= 0)`
- `CHECK (total_bonus_cap >= 0)`

## D. 예적금

### `savings_contract` · P0

고객 예·적금 계약. v0.1 savings_product 대체.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → `users.id` | 고객 |
| `payment_account_id` | `BIGINT` | Y | FK → `bank_account.id` | 납입 출금계좌 |
| `sync_id` | `BIGINT` | Y | FK → `finance_sync.id` | 조회 근거 |
| `applied_terms_id` | `BIGINT` | Y | FK → `product_terms.id` | 실제 적용 약정, 미확인 null |
| `institution_code` | `VARCHAR(64)` | N | — | 기관 |
| `source_account_key` | `VARCHAR(128)` | N | — | 예적금 계좌 가명키 |
| `product_name` | `VARCHAR(100)` | N | — | 고객 계약 상품명 |
| `product_type` | `VARCHAR(32)` | N | — | DEPOSIT SAVINGS |
| `accumulation_type` | `VARCHAR(32)` | N | — | FIXED FLEXIBLE UNKNOWN |
| `subscribed_at` | `DATE` | Y | — | 가입일 |
| `maturity_date` | `DATE` | Y | — | 만기일 |
| `balance` | `BIGINT` | Y | — | 계약 잔액 |
| `withdrawable_amount` | `BIGINT` | Y | — | 출금 가능액 (해지 필요 여부 별도) |
| `balance_as_of` | `TIMESTAMPTZ` | Y | — | 잔액 기준시각 |
| `applied_base_rate` | `NUMERIC(12,8)` | Y | — | 실제 적용 기본금리 (offered_rate와 구분) |
| `reported_offered_rate` | `NUMERIC(12,8)` | Y | — | 원본 제공 금리; 구성 미확인 시 기본금리로 사용 금지 |
| `reported_commit_amount` | `BIGINT` | Y | — | 은행-002 약정액; 월 의무 납입액과 별개 |
| `reported_monthly_amount` | `BIGINT` | Y | — | 은행-002 월 납입 신청액; 당월 실납입 및 의무액과 별개 |
| `required_monthly_amount` | `BIGINT` | Y | — | 약정상 의무 납입액; 자유적립 희망액과 구분 |
| `planned_monthly_amount` | `BIGINT` | Y | — | 고객 유지 희망 납입액 |
| `monthly_deposit_limit` | `BIGINT` | Y | — | 고객 적용 월 한도 |
| `additional_deposit_allowed` | `BOOLEAN` | Y | — | 추가 납입 가능 여부 |
| `catch_up_allowed` | `BOOLEAN` | Y | — | 미납 보충 가능 여부 |
| `last_paid_in_count` | `INTEGER` | Y | — | 최종 납입회차 |
| `missed_count` | `INTEGER` | Y | — | 미납 회차(확인/모의) |
| `tax_type` | `VARCHAR(32)` | Y | — | 과세 유형 |
| `tax_rate` | `NUMERIC(12,8)` | Y | — | 확인된 실제 과세율 |
| `maturity_handling` | `VARCHAR(32)` | Y | — | AUTO_CLOSE RENEW MANUAL UNKNOWN |
| `status` | `VARCHAR(32)` | N | — | ACTIVE CLOSED UNKNOWN |

**테이블 제약**

- `UNIQUE (user_id, institution_code, source_account_key)`
- `CHECK (maturity_date >= subscribed_at)`
- `CHECK (balance >= 0)`
- `CHECK (required_monthly_amount >= 0)`
- `CHECK (planned_monthly_amount >= 0)`
- `CHECK (monthly_deposit_limit >= 0)`
- `CHECK (last_paid_in_count >= 0)`
- `CHECK (missed_count >= 0)`

### `savings_benefit_progress` · P0

고객 계약별 조건 실적. 조건별 인정과 납입 완료는 서로 다름.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `contract_id` | `BIGINT` | N | FK → `savings_contract.id` | 고객 계약 |
| `benefit_id` | `BIGINT` | N | FK → `savings_benefit.id` | 상품 조건 |
| `recognition_start_date` | `DATE` | Y | — | 인정기간 시작 |
| `recognition_end_date` | `DATE` | Y | — | 인정기간 종료 |
| `deadline` | `DATE` | Y | — | 조건 완료 기한 |
| `assessment_date` | `DATE` | Y | — | 판정일 |
| `recognized_amount` | `BIGINT` | Y | — | 인정 금액 |
| `recognized_count` | `INTEGER` | Y | — | 인정 횟수 |
| `status` | `VARCHAR(32)` | N | — | MET NOT_MET CONDITIONAL UNKNOWN |
| `evidence_json` | `JSONB` | Y | — | 인정 납입/거래 ID 및 실적 출처 |
| `evaluated_at` | `TIMESTAMPTZ` | Y | — | 판정 기준시각 |
| `source_type` | `VARCHAR(32)` | N | — | MOCK CUSTOMER_CONFIRMED DERIVED UNKNOWN |

**테이블 제약**

- `UNIQUE (contract_id, benefit_id)`
- `CHECK (recognition_end_date >= recognition_start_date)`
- `CHECK (recognized_amount >= 0)`
- `CHECK (recognized_count >= 0)`
- `CHECK (status IN ('MET', 'NOT_MET', 'CONDITIONAL', 'UNKNOWN'))`

### `savings_deposit` · P0

예적금 거래별 납입·해지·정정 이력; 월별 합계와 납입일 계산 근거.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `contract_id` | `BIGINT` | N | FK → `savings_contract.id` | 고객 계약 |
| `sync_id` | `BIGINT` | Y | FK → `finance_sync.id` | 조회 근거 |
| `source_row_key` | `VARCHAR(128)` | N | — | 안정된 내부 정규화 키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | 원본 trans_no |
| `bank_transaction_id` | `BIGINT` | Y | FK → `bank_transaction.id` | 확인된 출금 거래 |
| `transaction_date` | `DATE` | N | — | 납입/해지일 |
| `transaction_at` | `TIMESTAMPTZ` | Y | — | 시간 제공 시 |
| `transaction_type` | `VARCHAR(32)` | N | — | DEPOSIT WITHDRAWAL REVERSAL OTHER |
| `amount` | `BIGINT` | N | — | 원금 금액 절댓값 |
| `balance_after` | `BIGINT` | Y | — | 거래 후 계약 잔액 |
| `paid_in_count` | `INTEGER` | Y | — | 납입회차 |
| `transfer_method` | `VARCHAR(32)` | N | — | AUTO_TRANSFER MANUAL UNKNOWN |
| `status` | `VARCHAR(32)` | N | — | COMPLETED CANCELLED UNKNOWN |
| `reversal_of_id` | `BIGINT` | Y | FK → `savings_deposit.id` | 정정 원거래 |

**테이블 제약**

- `UNIQUE (contract_id, source_row_key)`
- `CHECK (amount >= 0)`
- `CHECK (paid_in_count >= 0)`

**인덱스**: `ix_saving_deposit_date (contract_id, transaction_date)`

## E. 대출

### `loan` · P0

고객 대출 계약 및 실제 적용 조건. 공개 상품금리와 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → `users.id` | 고객 |
| `repay_account_id` | `BIGINT` | Y | FK → `bank_account.id` | 상환 출금계좌 |
| `sync_id` | `BIGINT` | Y | FK → `finance_sync.id` | 조회 근거 |
| `applied_terms_id` | `BIGINT` | Y | FK → `product_terms.id` | 실제 적용 약정 |
| `institution_code` | `VARCHAR(64)` | N | — | 기관 |
| `source_account_key` | `VARCHAR(128)` | N | — | 대출 계좌 가명키 |
| `product_name` | `VARCHAR(100)` | N | — | 대출 상품명 |
| `original_loan_date` | `DATE` | Y | — | 최초 대출일 |
| `reported_loan_principal` | `BIGINT` | Y | — | 은행-009 현재 계약의 원금 전부; 최초 계약원금과 구분 |
| `original_loan_amount` | `BIGINT` | Y | — | 최초 원금 |
| `renewed_at` | `DATE` | Y | — | 재약정일 |
| `contract_event_type` | `VARCHAR(32)` | Y | — | NEW INCREASE RENEWAL EXTENSION UNKNOWN |
| `fee_rate_reference_date` | `DATE` | Y | — | 해약금 적용 기준일 |
| `maturity_date` | `DATE` | Y | — | 만기일 |
| `reported_loan_balance` | `BIGINT` | Y | — | 은행-009 원본 대출잔액; 원금 여부 확인 후 remaining_principal에 매핑 |
| `remaining_principal` | `BIGINT` | Y | — | 잔여원금 |
| `balance_as_of` | `TIMESTAMPTZ` | Y | — | 대출 잔액 기준 |
| `interest_rate` | `NUMERIC(12,8)` | Y | — | 계약 적용 금리 |
| `interest_rate_type` | `VARCHAR(32)` | Y | — | FIXED VARIABLE UNKNOWN |
| `repayment_method` | `VARCHAR(64)` | Y | — | 원본 상환방식 |
| `payment_day_of_month` | `INTEGER` | Y | — | 월 상환일 |
| `next_interest_repay_date` | `DATE` | Y | — | 은행-009 다음 이자 상환일; 원리금 확정일 아님 |
| `unredeemed_start_month` | `CHAR(6)` | Y | — | 거치 시작월 |
| `unredeemed_end_month` | `CHAR(6)` | Y | — | 거치 종료월 |
| `overdue_amount` | `BIGINT` | Y | — | 확인된 미납액; 모의/확인값 |
| `partial_repayment_allowed` | `BOOLEAN` | Y | — | 부분상환 가능 여부 |
| `minimum_partial_repayment` | `BIGINT` | Y | — | 최소 부분상환액 |
| `maximum_partial_repayment` | `BIGINT` | Y | — | 최대 부분상환액 |
| `prepayment_fee_rate` | `NUMERIC(12,8)` | Y | — | 실제 적용 해약금율 |
| `fee_exempt_date` | `DATE` | Y | — | 계약상 면제일 (연간 갱신일과 구분) |
| `exemption_period_start` | `DATE` | Y | — | 면제 한도 인정기간 시작 |
| `exemption_period_end` | `DATE` | Y | — | 인정기간 종료 |
| `exemption_limit_total` | `BIGINT` | Y | — | 확인된 총 면제 한도 |
| `exemption_limit_used` | `BIGINT` | Y | — | 기존 사용액 |
| `exemption_remaining_amount` | `BIGINT` | Y | — | 확인/모의 잔여 면제액 |
| `next_exemption_date` | `DATE` | Y | — | 다음 한도 적용일 |
| `exemption_rule_status` | `VARCHAR(32)` | N | — | VERIFIED MOCK UNKNOWN |
| `status` | `VARCHAR(32)` | N | — | ACTIVE CLOSED UNKNOWN |

**테이블 제약**

- `UNIQUE (user_id, institution_code, source_account_key)`
- `CHECK (payment_day_of_month BETWEEN 1 AND 31)`
- `CHECK (exemption_period_end >= exemption_period_start)`
- `CHECK (maximum_partial_repayment >= minimum_partial_repayment)`
- `CHECK (original_loan_amount >= 0)`
- `CHECK (remaining_principal >= 0)`
- `CHECK (overdue_amount >= 0)`
- `CHECK (minimum_partial_repayment >= 0)`
- `CHECK (maximum_partial_repayment >= 0)`
- `CHECK (exemption_limit_total >= 0)`
- `CHECK (exemption_limit_used >= 0)`
- `CHECK (exemption_remaining_amount >= 0)`

### `loan_schedule` · P0

정기 원리금 납부 예정 회차. 미래 회차는 제공 미확인으로 명시.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `loan_id` | `BIGINT` | N | FK → `loan.id` | 대출 계약 |
| `installment_no` | `INTEGER` | N | — | 회차 |
| `due_date` | `DATE` | N | — | 약정 납부일 |
| `principal_due` | `BIGINT` | Y | — | 회차 원금 |
| `interest_due` | `BIGINT` | Y | — | 회차 이자 |
| `other_due` | `BIGINT` | Y | — | 기타 납부 비용 |
| `status` | `VARCHAR(32)` | N | — | SCHEDULED PARTIALLY_PAID PAID OVERDUE UNKNOWN |
| `source_type` | `VARCHAR(32)` | N | — | MOCK CUSTOMER_CONFIRMED UNKNOWN |
| `as_of` | `TIMESTAMPTZ` | N | — | 스케줄 기준시각 |

**테이블 제약**

- `UNIQUE (loan_id, installment_no)`
- `CHECK (installment_no > 0)`
- `CHECK (principal_due >= 0)`
- `CHECK (interest_due >= 0)`
- `CHECK (other_due >= 0)`

**인덱스**: `ix_loan_schedule_due (loan_id, due_date)`

### `loan_repayment` · P0

실제 모의 대출 거래 이력. 회차 연결은 확인된 경우만.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `loan_id` | `BIGINT` | N | FK → `loan.id` | 대출 계약 |
| `schedule_id` | `BIGINT` | Y | FK → `loan_schedule.id` | 확인된 회차 (분할 매칭은 후속) |
| `sync_id` | `BIGINT` | Y | FK → `finance_sync.id` | 조회 근거 |
| `source_row_key` | `VARCHAR(128)` | N | — | 정규화 거래키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | 원본 trans_no |
| `bank_transaction_id` | `BIGINT` | Y | FK → `bank_transaction.id` | 확인된 결제 출금 |
| `trans_date` | `DATE` | N | — | 상환/실행일 |
| `trans_at` | `TIMESTAMPTZ` | Y | — | 원본 시각 |
| `transaction_type` | `VARCHAR(32)` | N | — | DISBURSEMENT REPAYMENT CORRECTION OTHER |
| `amount` | `BIGINT` | N | — | 총 원본 거래액 절댓값 |
| `principal_amount` | `BIGINT` | Y | — | 원금 |
| `interest_amount` | `BIGINT` | Y | — | 이자 |
| `refunded_interest_amount` | `BIGINT` | Y | — | 환출이자 |
| `prepayment_fee_amount` | `BIGINT` | Y | — | 모의/확인된 해약금 |
| `exempt_principal_amount` | `BIGINT` | Y | — | 면제 적용 원금 |
| `balance_after` | `BIGINT` | Y | — | 거래 후 잔여 대출액 |
| `interest_details` | `JSONB` | Y | — | 은행-010 int_list: 적용기간·이율·이자종류 |
| `status` | `VARCHAR(32)` | N | — | COMPLETED CANCELLED UNKNOWN |
| `reversal_of_id` | `BIGINT` | Y | FK → `loan_repayment.id` | 정정 원거래 |

**테이블 제약**

- `UNIQUE (loan_id, source_row_key)`
- `CHECK (amount >= 0)`
- `CHECK (principal_amount >= 0)`
- `CHECK (interest_amount >= 0)`
- `CHECK (prepayment_fee_amount >= 0)`
- `CHECK (exempt_principal_amount >= 0)`

### `loan_repayment_quote` · P0

날짜·원금별 모의 추가상환 견적. 계산 정답이 아니라 금융기관 조회를 대신하는 입력.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `loan_id` | `BIGINT` | N | FK → `loan.id` | 대출 계약 |
| `quote_key` | `VARCHAR(128)` | N | — | 모의 견적 ID |
| `execution_date` | `DATE` | N | — | 상환 가정일 |
| `principal_amount` | `BIGINT` | N | — | 추가상환 원금 |
| `prepayment_fee_amount` | `BIGINT` | Y | — | 해약금 |
| `accrued_interest_amount` | `BIGINT` | Y | — | 발생 이자 (정보용, 중복 합산 금지) |
| `settlement_interest_amount` | `BIGINT` | Y | — | 실제 별도 정산 이자 |
| `other_settlement_amount` | `BIGINT` | Y | — | 기타 별도 정산액 |
| `total_debit_amount` | `BIGINT` | Y | — | 총 출금액 (확인된 경우) |
| `comparison_end_date` | `DATE` | Y | — | 동일 비교 종료일 |
| `comparison_interest_amount` | `BIGINT` | Y | — | 견적 출처 제공 시 비교 이자; 미제공 null |
| `quote_as_of` | `TIMESTAMPTZ` | N | — | 견적 기준시각 |
| `quote_valid_until` | `TIMESTAMPTZ` | Y | — | 유효기한 |
| `quote_source` | `VARCHAR(32)` | N | — | MOCK_BANK (MVP) |
| `verification_status` | `VARCHAR(32)` | N | — | MOCK_CONFIRMED PARTIAL UNKNOWN |
| `assumptions_json` | `JSONB` | Y | — | 대출 잔액/적용 조건/변경 전제 및 확인 필요값 |

**테이블 제약**

- `UNIQUE (loan_id, quote_key)`
- `CHECK (principal_amount > 0)`
- `CHECK (prepayment_fee_amount >= 0)`
- `CHECK (accrued_interest_amount >= 0)`
- `CHECK (settlement_interest_amount >= 0)`
- `CHECK (other_settlement_amount >= 0)`
- `CHECK (total_debit_amount >= 0)`
- `CHECK (comparison_interest_amount >= 0)`
- `CHECK (comparison_end_date >= execution_date)`
- `CHECK (quote_valid_until >= quote_as_of)`
- `CHECK (quote_source = 'MOCK_BANK')`
- `CHECK (verification_status <> 'MOCK_CONFIRMED' OR (prepayment_fee_amount IS NOT NULL AND settlement_interest_amount IS NOT NULL AND other_settlement_amount IS NOT NULL AND total_debit_amount IS NOT NULL AND total_debit_amount = principal_amount + prepayment_fee_amount + settlement_interest_amount + other_settlement_amount))`
- `CHECK (verification_status IN ('MOCK_CONFIRMED', 'PARTIAL', 'UNKNOWN'))`

**인덱스**: `ix_quote_candidates (loan_id, execution_date, principal_amount, quote_as_of DESC)`

## F. 카드

### `card` · P0

고객 카드. 카드번호 대신 토큰, 결제계좌는 본인 확인 시만 FK.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → `users.id` | 고객 |
| `sync_id` | `BIGINT` | Y | FK → `finance_sync.id` | 조회 근거 |
| `institution_code` | `VARCHAR(64)` | N | — | 카드사 |
| `source_card_key` | `VARCHAR(128)` | N | — | 원본 카드 식별 가명키 |
| `card_number_masked` | `VARCHAR(100)` | Y | — | 화면 표시용 마스킹 번호 |
| `card_name` | `VARCHAR(100)` | Y | — | 상품명 |
| `card_type` | `VARCHAR(32)` | N | — | CREDIT DEBIT UNKNOWN |
| `raw_card_status` | `VARCHAR(64)` | Y | — | 원본 카드 상태 |
| `settlement_account_id` | `BIGINT` | Y | FK → `bank_account.id` | 신용 결제계좌 |
| `check_account_id` | `BIGINT` | Y | FK → `bank_account.id` | 체크 출금계좌 |
| `payment_day_of_month` | `INTEGER` | Y | — | 결제 지정일 |
| `billing_cutoff_day` | `INTEGER` | Y | — | 이용기간 마감일; 명세에서 확인되지 않음 |
| `is_dormant` | `BOOLEAN` | Y | — | 휴면 여부 |
| `is_valid` | `BOOLEAN` | Y | — | 유효카드 여부 |
| `third_party_payment_account` | `BOOLEAN` | Y | — | 타인 결제계좌 여부 |
| `overdue_flag` | `BOOLEAN` | Y | — | 카드 고객 연체 플래그; 카드별로 단정하지 않음 |
| `excluded_credit_features` | `BOOLEAN` | Y | — | 카드론/리볼빙 이용 신호, 상세 계산 제외 |

**테이블 제약**

- `UNIQUE (user_id, institution_code, source_card_key)`
- `CHECK (payment_day_of_month BETWEEN 1 AND 31)`
- `CHECK (billing_cutoff_day BETWEEN 1 AND 31)`

### `card_bill` · P0

카드사·고객 단위 청구서. 복수 카드 포함 가능. 확정 청구와 예상 청구 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → `users.id` | 고객 |
| `sync_id` | `BIGINT` | N | FK → `finance_sync.id` | 조회 근거 |
| `institution_code` | `VARCHAR(64)` | N | — | 카드사 |
| `source_bill_key` | `VARCHAR(128)` | N | — | 청구 순번 포함 안정 식별키 |
| `external_seqno` | `VARCHAR(64)` | Y | — | 원본 seqno (선택) |
| `settlement_account_id` | `BIGINT` | Y | FK → `bank_account.id` | 확인된 출금계좌 |
| `bill_month` | `CHAR(6)` | N | — | 청구 기준월 YYYYMM |
| `payment_day_of_month` | `INTEGER` | Y | — | 지정 결제일 |
| `payment_due_date` | `DATE` | Y | — | 실제/예정 출금일; 날짜 출처에 따름 |
| `period_start` | `DATE` | Y | — | 이용기간 시작 (모의/확인) |
| `period_end` | `DATE` | Y | — | 이용기간 종료 (모의/확인) |
| `confirmed_amount` | `BIGINT` | Y | — | 확정 청구액, 부호 가능 |
| `estimated_amount` | `BIGINT` | Y | — | 예상 청구액; 확정과 중복 사용 금지 |
| `principal_amount` | `BIGINT` | Y | — | 청구 원금 |
| `fee_amount` | `BIGINT` | Y | — | 청구 수수료 |
| `paid_amount` | `BIGINT` | Y | — | 확인된 누적 납부액 |
| `unpaid_amount` | `BIGINT` | Y | — | 확인된 미납액 (미확인 null) |
| `status` | `VARCHAR(32)` | N | — | ESTIMATED CONFIRMED PARTIALLY_PAID PAID UNKNOWN |
| `as_of` | `TIMESTAMPTZ` | N | — | 청구 기준시각 |

**테이블 제약**

- `UNIQUE (user_id, institution_code, source_bill_key)`
- `CHECK (payment_day_of_month BETWEEN 1 AND 31)`
- `CHECK (period_end >= period_start)`
- `CHECK (paid_amount >= 0)`
- `CHECK (unpaid_amount >= 0)`

**인덱스**: `ix_card_bill_due (user_id, payment_due_date)`

### `card_usage` · P0

카드 승인·취소 원거래. 원 구매액을 할부 청구액과 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `card_id` | `BIGINT` | N | FK → `card.id` | 카드 |
| `sync_id` | `BIGINT` | N | FK → `finance_sync.id` | 조회 근거 |
| `source_row_key` | `VARCHAR(128)` | N | — | 안정 내부 정규화 키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | 원본 거래/승인번호; 제공 미확인 가능 |
| `dedup_status` | `VARCHAR(32)` | N | — | CONFIRMED AMBIGUOUS DUPLICATE |
| `approval_date` | `DATE` | N | — | 승인일 |
| `approval_at` | `TIMESTAMPTZ` | Y | — | 승인 시각 |
| `canceled_date` | `DATE` | Y | — | 취소일; 원본이 날짜만 제공하면 시각은 null |
| `canceled_at` | `TIMESTAMPTZ` | Y | — | 취소 시각 |
| `amount` | `BIGINT` | N | — | 승인금액 절댓값 |
| `raw_sales_type` | `VARCHAR(64)` | Y | — | 원본 매출 구분 |
| `status` | `VARCHAR(32)` | N | — | APPROVED CANCELLED CORRECTED UNKNOWN |
| `installment_count` | `INTEGER` | Y | — | 전체 할부회차; 원본 미제공 시 null |
| `category` | `VARCHAR(32)` | N | — | 백엔드 분류 |
| `classification_status` | `VARCHAR(32)` | N | — | CONFIRMED CANDIDATE NEEDS_CONFIRMATION UNKNOWN |
| `consumption_included` | `BOOLEAN` | Y | — | 소비 분석 포함 여부 |
| `reversal_of_id` | `BIGINT` | Y | FK → `card_usage.id` | 확인된 취소 원거래 |

**테이블 제약**

- `UNIQUE (card_id, source_row_key)`
- `CHECK (amount >= 0)`
- `CHECK (installment_count >= 0)`

### `card_bill_line` · P0

청구 상세/할부 회차. 한 구매가 여러 청구서에 포함 가능.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `bill_id` | `BIGINT` | N | FK → `card_bill.id` | 청구서 |
| `card_id` | `BIGINT` | N | FK → `card.id` | 청구 상세의 카드 |
| `card_usage_id` | `BIGINT` | Y | FK → `card_usage.id` | 확인된 원 승인 거래; 미매칭 null |
| `source_row_key` | `VARCHAR(128)` | N | — | 청구서 내 상세 정규화 키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | 원본 trans_no |
| `used_date` | `DATE` | Y | — | 원 사용일 |
| `used_at` | `TIMESTAMPTZ` | Y | — | 원 사용시각 |
| `reported_paid_amount` | `BIGINT` | Y | — | 원본 paid_amt; 음수 취소 가능 |
| `credit_fee_amount` | `BIGINT` | Y | — | 원본 credit_fee_amt |
| `billed_principal_amount` | `BIGINT` | Y | — | 실제 회차 청구 원금이 확인될 때만 |
| `billed_total_amount` | `BIGINT` | Y | — | 실제 회차 청구액이 확인될 때만 |
| `product_type_code` | `VARCHAR(64)` | N | — | 원본 prod_type |
| `installment_total` | `INTEGER` | Y | — | 전체 회차 |
| `installment_current` | `INTEGER` | Y | — | 현재 회차 |
| `remaining_principal` | `BIGINT` | Y | — | 할부 결제 후 잔액 |
| `match_status` | `VARCHAR(32)` | N | — | MATCHED UNMATCHED AMBIGUOUS |
| `excluded_from_strategy` | `BOOLEAN` | N | — | 카드론/리볼빙 상세 전략 제외 |

**테이블 제약**

- `UNIQUE (bill_id, source_row_key)`
- `CHECK (installment_total > 0)`
- `CHECK (installment_current > 0)`
- `CHECK (installment_current <= installment_total)`
- `CHECK (remaining_principal >= 0)`

## G. 증권

### `securities_account` · P0

증권계좌의 순수 현금 예수금. CMA/MMF 보유 상품 중복 제외.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → `users.id` | 고객 |
| `sync_id` | `BIGINT` | Y | FK → `finance_sync.id` | 조회 근거 |
| `institution_code` | `VARCHAR(64)` | N | — | 증권사 |
| `source_account_key` | `VARCHAR(128)` | N | — | 가명 계좌 키 |
| `account_type` | `VARCHAR(64)` | Y | — | 계좌 유형 |
| `is_cma` | `BOOLEAN` | Y | — | CMA 포함 여부 |
| `is_account_link` | `BOOLEAN` | Y | — | 은행예수금 방식 여부 |
| `linked_bank_account_id` | `BIGINT` | Y | FK → `bank_account.id` | 검증된 연계은행 계좌 |
| `cash_balance` | `BIGINT` | Y | — | 순수 예수금 (음수 가능) |
| `withdrawable_amount` | `BIGINT` | Y | — | 출금가능액 |
| `credit_loan_amount` | `BIGINT` | Y | — | 신용융자; 상세 상환 전략 제외 |
| `mortgage_amount` | `BIGINT` | Y | — | 담보 대출; 상세 전략 제외 |
| `base_date` | `DATE` | Y | — | 금투-002 기준일 |
| `valuation_at` | `TIMESTAMPTZ` | Y | — | 조회시각 |
| `currency_code` | `CHAR(3)` | N | — | MVP KRW |

**테이블 제약**

- `UNIQUE (user_id, institution_code, source_account_key)`
- `CHECK (currency_code = 'KRW')`

### `securities_holding` · P0

증권 보유자산 평가액. 투자 배분 방향용; 개별 매수 미구현.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `account_id` | `BIGINT` | N | FK → `securities_account.id` | 증권 계좌 |
| `sync_id` | `BIGINT` | N | FK → `finance_sync.id` | 조회 근거 |
| `applied_terms_id` | `BIGINT` | Y | FK → `product_terms.id` | 펀드 약정 연결 가능 |
| `source_holding_key` | `VARCHAR(128)` | N | — | 종목·계좌·포지션 등 안정 키 |
| `product_code` | `VARCHAR(64)` | N | — | 원본 상품/종목 코드 |
| `product_name` | `VARCHAR(100)` | N | — | 종목명 |
| `product_type` | `VARCHAR(64)` | N | — | 상품 종류 코드 |
| `product_type_detail` | `VARCHAR(100)` | Y | — | CMA/MMF/ETF/펀드 등 |
| `exchange_code` | `VARCHAR(64)` | Y | — | 거래소 코드 |
| `credit_type` | `VARCHAR(64)` | Y | — | 신용구분 코드 |
| `position_type` | `VARCHAR(64)` | Y | — | 포지션 구분 |
| `holding_quantity` | `NUMERIC(30,8)` | Y | — | 보유수량 |
| `quantity_unit` | `VARCHAR(100)` | Y | — | 수량 단위 |
| `acquisition_amount` | `BIGINT` | Y | — | 매입금액 |
| `valuation_amount` | `BIGINT` | Y | — | 평가액 |
| `base_date` | `DATE` | N | — | 금투-004 기준일 |
| `valuation_at` | `TIMESTAMPTZ` | Y | — | 평가 시각 |
| `is_execution` | `BOOLEAN` | Y | — | 체결 기준 여부 |
| `asset_class` | `VARCHAR(32)` | N | — | STABLE RISK UNKNOWN |
| `classification_policy_version` | `VARCHAR(64)` | Y | — | 자산분류 정책 버전 |
| `risk_grade` | `INTEGER` | Y | — | 확인된 위험등급 |
| `risk_grade_source` | `VARCHAR(100)` | Y | — | 운용사/판매사 출처 |
| `principal_guaranteed` | `BOOLEAN` | Y | — | 원금 보장 여부; 안정 중심과 별개 |

**테이블 제약**

- `UNIQUE (account_id, source_holding_key)`
- `CHECK (asset_class IN ('STABLE', 'RISK', 'UNKNOWN'))`

### `securities_transaction` · P1

증권 거래 확인용. 은행→증권 이체를 실제 투자 체결로 오인 방지.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `account_id` | `BIGINT` | N | FK → `securities_account.id` | 증권 계좌 |
| `sync_id` | `BIGINT` | N | FK → `finance_sync.id` | 조회 근거 |
| `source_row_key` | `VARCHAR(128)` | N | — | 정규화 거래키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | 원본 거래번호 |
| `bank_transaction_id` | `BIGINT` | Y | FK → `bank_transaction.id` | 확인된 이체 연결 |
| `product_code` | `VARCHAR(64)` | Y | — | 종목코드 |
| `trans_date` | `DATE` | N | — | 거래일 |
| `trans_at` | `TIMESTAMPTZ` | Y | — | 거래시각 |
| `trans_type` | `VARCHAR(64)` | N | — | 원본 유형 코드 |
| `trans_type_detail` | `VARCHAR(100)` | Y | — | 거래 상세 |
| `quantity` | `NUMERIC(30,8)` | Y | — | 거래 수량 |
| `quantity_unit` | `VARCHAR(100)` | Y | — | 수량 단위 |
| `unit_price` | `NUMERIC(30,8)` | Y | — | 거래 단가 |
| `amount` | `BIGINT` | Y | — | 거래금액 |
| `settlement_amount` | `BIGINT` | Y | — | 정산금액 |
| `balance_after` | `BIGINT` | Y | — | 거래 후 예수금 |
| `status` | `VARCHAR(32)` | N | — | COMPLETED CANCELLED UNKNOWN |

**테이블 제약**

- `UNIQUE (account_id, source_row_key)`

## H. 예정 지출·중복 매칭

### `planned_cashflow` · P0

다음 급여일까지의 예정 출금 건. 원천 일정과 단일 대응, 예약액은 allocation_item에서 조회.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → `users.id` | 고객 |
| `payment_account_id` | `BIGINT` | Y | FK → `bank_account.id` | 출금 계좌 |
| `expense_schedule_id` | `BIGINT` | Y | FK → `expense_schedule.id` | 고객 지출 원천 |
| `auto_transfer_id` | `BIGINT` | Y | FK → `auto_transfer.id` | 자동이체 원천 |
| `loan_schedule_id` | `BIGINT` | Y | FK → `loan_schedule.id` | 정기 대출 회차 원천 |
| `card_bill_id` | `BIGINT` | Y | FK → `card_bill.id` | 카드 청구 원천 |
| `savings_contract_id` | `BIGINT` | Y | FK → `savings_contract.id` | 적금 대상 (자동이체와 함께 가능) |
| `source_kind` | `VARCHAR(32)` | N | — | EXPENSE AUTO_TRANSFER LOAN CARD SAVINGS OTHER |
| `occurrence_key` | `VARCHAR(128)` | N | — | 동일 의무/일정의 내부 고유키 |
| `scheduled_date` | `DATE` | N | — | 지정일 |
| `expected_processing_date` | `DATE` | Y | — | 예상 처리일 (가정/확인) |
| `processed_at` | `TIMESTAMPTZ` | Y | — | 실제 처리시각 |
| `change_deadline` | `TIMESTAMPTZ` | Y | — | 변경 마감; 확인 시 |
| `amount` | `BIGINT` | Y | — | 예정 총액 |
| `status` | `VARCHAR(32)` | N | — | SCHEDULED PARTIALLY_PAID PAID CANCELLED FAILED UNKNOWN |
| `certainty` | `VARCHAR(32)` | N | — | CONFIRMED ESTIMATED UNKNOWN |
| `source_type` | `VARCHAR(32)` | N | — | USER_INPUT MOCK DERIVED |
| `matched_transaction_id` | `BIGINT` | Y | FK → `bank_transaction.id` | 실제 출금 확인 (단일 연결; 분할은 transaction_match) |
| `retry_status` | `VARCHAR(32)` | Y | — | 재처리 상태 |

**테이블 제약**

- `UNIQUE (user_id, occurrence_key)`
- `CHECK (savings_contract_id IS NULL OR source_kind IN ('SAVINGS','AUTO_TRANSFER'))`
- `CHECK (source_kind <> 'SAVINGS' OR num_nonnulls(expense_schedule_id, auto_transfer_id, loan_schedule_id, card_bill_id) = 0)`
- `CHECK (source_kind <> 'OTHER' OR num_nonnulls(expense_schedule_id, auto_transfer_id, loan_schedule_id, card_bill_id, savings_contract_id) = 0)`
- `CHECK (amount >= 0)`
- `CHECK (num_nonnulls(expense_schedule_id, auto_transfer_id, loan_schedule_id, card_bill_id) <= 1)`
- `CHECK (source_kind IN ('EXPENSE', 'AUTO_TRANSFER', 'LOAN', 'CARD', 'SAVINGS', 'OTHER'))`
- `CHECK ((source_kind = 'EXPENSE' AND expense_schedule_id IS NOT NULL) OR (source_kind = 'AUTO_TRANSFER' AND auto_transfer_id IS NOT NULL) OR (source_kind = 'LOAN' AND loan_schedule_id IS NOT NULL) OR (source_kind = 'CARD' AND card_bill_id IS NOT NULL) OR (source_kind = 'SAVINGS' AND savings_contract_id IS NOT NULL) OR source_kind = 'OTHER')`

**인덱스**: `ix_cashflow_due (user_id, expected_processing_date, scheduled_date)`

### `transaction_match` · P0

중복/결제/취소/내부이체 연결. 금액 배분이 필요한 다대다 관계.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `bank_transaction_id` | `BIGINT` | N | FK → `bank_transaction.id` | 기준 은행 거래 |
| `other_bank_transaction_id` | `BIGINT` | Y | FK → `bank_transaction.id` | 상대 은행 거래 |
| `card_usage_id` | `BIGINT` | Y | FK → `card_usage.id` | 체크/승인 거래 |
| `card_bill_id` | `BIGINT` | Y | FK → `card_bill.id` | 신용카드 청구서 |
| `loan_repayment_id` | `BIGINT` | Y | FK → `loan_repayment.id` | 대출 상환 거래 |
| `savings_deposit_id` | `BIGINT` | Y | FK → `savings_deposit.id` | 적금 거래 |
| `securities_transaction_id` | `BIGINT` | Y | FK → `securities_transaction.id` | 증권 거래 (P1) |
| `planned_cashflow_id` | `BIGINT` | Y | FK → `planned_cashflow.id` | 예정 출금 건 |
| `match_type` | `VARCHAR(32)` | N | — | INTERNAL_TRANSFER CARD_SETTLEMENT DEBIT_CARD LOAN_PAYMENT SAVING_PAYMENT SECURITIES_TRANSFER SCHEDULE_PAYMENT |
| `matched_amount` | `BIGINT` | Y | — | 확인된 연결 금액 |
| `match_status` | `VARCHAR(32)` | N | — | CONFIRMED CANDIDATE REJECTED AMBIGUOUS |
| `matched_at` | `TIMESTAMPTZ` | N | — | 판정 시각 |

**테이블 제약**

- `CHECK (num_nonnulls(other_bank_transaction_id,card_usage_id,card_bill_id,loan_repayment_id,savings_deposit_id,securities_transaction_id,planned_cashflow_id) = 1)`
- `CHECK ((match_type = 'INTERNAL_TRANSFER' AND other_bank_transaction_id IS NOT NULL) OR (match_type = 'CARD_SETTLEMENT' AND card_bill_id IS NOT NULL) OR (match_type = 'DEBIT_CARD' AND card_usage_id IS NOT NULL) OR (match_type = 'LOAN_PAYMENT' AND loan_repayment_id IS NOT NULL) OR (match_type = 'SAVING_PAYMENT' AND savings_deposit_id IS NOT NULL) OR (match_type = 'SECURITIES_TRANSFER' AND securities_transaction_id IS NOT NULL) OR (match_type = 'SCHEDULE_PAYMENT' AND planned_cashflow_id IS NOT NULL))`
- `CHECK (other_bank_transaction_id <> bank_transaction_id)`
- `CHECK (matched_amount >= 0)`

## I. 분석·확정·실행

### `allocation_plan` · P0

확인된 급여 1건당 하나의 배분 계획. 확정 원금은 신규 월급 범위.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → `users.id` | 고객 |
| `deposit_txn_id` | `BIGINT` | N | FK → `bank_transaction.id` | 확인된 SALARY 거래 |
| `deposit_amount` | `BIGINT` | N | — | 급여 입금액 스냅샷 |
| `principal_amount` | `BIGINT` | N | — | 고객 선택 배분 원금 |
| `this_payday` | `DATE` | N | — | 급여일 |
| `next_payday` | `DATE` | N | — | 다음 급여일 |
| `status` | `VARCHAR(32)` | N | — | DRAFT NEEDS_INPUT READY_FOR_CONFIRMATION INSUFFICIENT_FUNDS BLOCKED CONFIRMED PARTIALLY_EXECUTED COMPLETED CANCELLED |
| `confirmed_run_id` | `BIGINT` | Y | FK → `analysis_run.id` | 확정 근거 분석 |
| `initial_proposal_json` | `JSONB` | Y | — | 최초 추천 요약 (수정 비교용, 전체 호출 이력 아님) |
| `confirmed_at` | `TIMESTAMPTZ` | Y | — | 고객 확정 시각 |
| `created_at` | `TIMESTAMPTZ` | N | — | 생성 시각 |
| `updated_at` | `TIMESTAMPTZ` | N | — | 갱신 시각 |
| `lock_version` | `INTEGER` | N | — | 낙관적 락 버전 |

**테이블 제약**

- `UNIQUE (deposit_txn_id)`
- `CHECK (deposit_amount > 0 AND principal_amount > 0 AND principal_amount <= deposit_amount)`
- `CHECK (next_payday > this_payday)`
- `CHECK (lock_version >= 0)`
- `CHECK (status NOT IN ('CONFIRMED','PARTIALLY_EXECUTED','COMPLETED') OR (confirmed_run_id IS NOT NULL AND confirmed_at IS NOT NULL))`
- `CHECK (status IN ('DRAFT', 'NEEDS_INPUT', 'READY_FOR_CONFIRMATION', 'INSUFFICIENT_FUNDS', 'BLOCKED', 'CONFIRMED', 'PARTIALLY_EXECUTED', 'COMPLETED', 'CANCELLED'))`
- `FOREIGN KEY (id, confirmed_run_id) REFERENCES analysis_run (plan_id, id) DEFERRABLE INITIALLY DEFERRED`

### `analysis_run` · P0

공통 분석 기준시점과 필요한 입력 스냅샷, 모드 및 최신 실행 식별. AI 구조 변경 대응.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `plan_id` | `BIGINT` | N | FK → `allocation_plan.id` | 배분 계획 |
| `revision` | `INTEGER` | N | — | 분석 revision |
| `mode` | `VARCHAR(32)` | N | — | INITIAL REANALYSIS USER_EDIT EXECUTION_RECHECK |
| `parent_run_id` | `BIGINT` | Y | FK → `analysis_run.id` | 직전 분석 |
| `data_as_of` | `TIMESTAMPTZ` | N | — | 모든 AI 공통 기준시점 |
| `comparison_end_date` | `DATE` | N | — | 금융효과 공통 비교 종료일 |
| `input_snapshot_json` | `JSONB` | Y | — | 마스킹된 입력·조회 상태·3개 급여주기·자산 정책 및 ID |
| `user_edit_json` | `JSONB` | Y | — | 수정 요청 금액·일자·기존안 참조 |
| `prompt_version` | `VARCHAR(64)` | N | — | 프롬프트 버전 |
| `architecture` | `VARCHAR(32)` | N | — | SPECIALISTS SINGLE PERSONAS |
| `status` | `VARCHAR(32)` | N | — | RUNNING SUCCESS NEEDS_INPUT NEEDS_REANALYSIS BLOCKED FAILED |
| `validation_status` | `VARCHAR(32)` | N | — | NOT_INDEPENDENTLY_VERIFIED |
| `is_current` | `BOOLEAN` | N | — | 현재 분석 여부 |
| `created_at` | `TIMESTAMPTZ` | N | — | 분석 시작 시각 |
| `completed_at` | `TIMESTAMPTZ` | Y | — | 종료 시각 |

**테이블 제약**

- `UNIQUE (plan_id, revision)`
- `UNIQUE (plan_id, id)`
- `CHECK (revision > 0)`
- `CHECK (mode IN ('INITIAL', 'REANALYSIS', 'USER_EDIT', 'EXECUTION_RECHECK'))`
- `CHECK (architecture IN ('SPECIALISTS', 'SINGLE', 'PERSONAS'))`
- `CHECK (validation_status = 'NOT_INDEPENDENTLY_VERIFIED')`
- `CHECK (status IN ('RUNNING', 'SUCCESS', 'NEEDS_INPUT', 'NEEDS_REANALYSIS', 'BLOCKED', 'FAILED'))`
- `CHECK (status NOT IN ('SUCCESS','NEEDS_INPUT','NEEDS_REANALYSIS') OR input_snapshot_json IS NOT NULL)`

**인덱스**: `ux_analysis_current (plan_id) WHERE is_current`

### `ai_analysis` · P0

역할별 최신 결과와 재요청 상태. 원본 출력 중 필요한 마스킹 JSON만 보존.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `run_id` | `BIGINT` | N | FK → `analysis_run.id` | 공통 실행 |
| `agent_type` | `VARCHAR(32)` | N | — | CASHFLOW DEBT SAVING_INVESTMENT SUPERVISOR SINGLE STABLE BALANCED PROACTIVE |
| `attempt_no` | `INTEGER` | N | — | 동일 역할 호출 순서 |
| `model_name` | `VARCHAR(100)` | Y | — | 사용 모델 |
| `status` | `VARCHAR(32)` | N | — | SUCCESS NOT_APPLICABLE NEEDS_INPUT NEEDS_REANALYSIS BLOCKED FAILED |
| `result_json` | `JSONB` | Y | — | 검증된 형식의 응답 및 근거 ID |
| `error_code` | `VARCHAR(64)` | Y | — | 실패 코드 (원문 로그 금지) |
| `one_line_reason` | `TEXT` | Y | — | 간략 근거 |
| `created_at` | `TIMESTAMPTZ` | N | — | 호출 시각 |

**테이블 제약**

- `UNIQUE (run_id, agent_type, attempt_no)`
- `CHECK (attempt_no > 0)`
- `CHECK (status IN ('SUCCESS', 'NOT_APPLICABLE', 'NEEDS_INPUT', 'NEEDS_REANALYSIS', 'BLOCKED', 'FAILED'))`

### `ai_question` · P0

고객 사실/선호 확인. 금융사 확인값은 질문하지 않음.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `run_id` | `BIGINT` | N | FK → `analysis_run.id` | 질문 발생 분석 |
| `plan_id` | `BIGINT` | N | FK → `allocation_plan.id` | 계획; 이전 답변 재사용 기준 |
| `asked_by` | `VARCHAR(32)` | N | — | 질문 역할 |
| `question_key` | `VARCHAR(128)` | N | — | 의미 기준 중복 질문 방지 키 |
| `question_text` | `TEXT` | N | — | 비식별 질문 |
| `answer_json` | `JSONB` | Y | — | 고객 응답 및 선택지 코드 |
| `status` | `VARCHAR(32)` | N | — | OPEN ANSWERED SKIPPED UNKNOWN |
| `asked_at` | `TIMESTAMPTZ` | N | — | 질문 생성 시각 |
| `answered_at` | `TIMESTAMPTZ` | Y | — | 답변 시각 |

**테이블 제약**

- `UNIQUE (plan_id, question_key)`
- `CHECK (status IN ('OPEN', 'ANSWERED', 'SKIPPED', 'UNKNOWN'))`
- `FOREIGN KEY (plan_id, run_id) REFERENCES analysis_run (plan_id, id)`

### `allocation_item` · P0

확정 계획의 항목. 원금 배분과 기존 재원 연결, 실행 기록과 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `plan_id` | `BIGINT` | N | FK → `allocation_plan.id` | 확정 계획 |
| `payment_account_id` | `BIGINT` | Y | FK → `bank_account.id` | 출금/유지 계좌 |
| `planned_cashflow_id` | `BIGINT` | Y | FK → `planned_cashflow.id` | 정기 납부/예정 지출 대상 |
| `loan_id` | `BIGINT` | Y | FK → `loan.id` | 추가 상환 대상 |
| `savings_contract_id` | `BIGINT` | Y | FK → `savings_contract.id` | 추가 적금 대상 |
| `securities_account_id` | `BIGINT` | Y | FK → `securities_account.id` | 투자 배분 방향/모의 이체 목적 증권계좌; 매수 대상 아님 |
| `quote_id` | `BIGINT` | Y | FK → `loan_repayment_quote.id` | 추가 상환 견적 |
| `category` | `VARCHAR(32)` | N | — | LIVING DEBT SAVING INVESTMENT CASH_HOLD |
| `purpose` | `VARCHAR(32)` | N | — | LIVING_RESERVE REQUIRED_PAYMENT EXTRA_REPAYMENT SAVING_DEPOSIT INVESTMENT_DIRECTION CASH_HOLD |
| `planned_amount` | `BIGINT` | N | — | 이번 월급 신규 배정액 (추가상환은 총출금액) |
| `reserved_amount` | `BIGINT` | N | — | 실제로 확보되어 아직 사용하지 않은 이번 계획 재원 (계획액 이하) |
| `released_amount` | `BIGINT` | N | — | 미실행 중 고객 해제된 금액; 타 계획에 재사용하지 않음 |
| `execution_timing` | `VARCHAR(32)` | N | — | KEEP WAIT NOW |
| `scheduled_date` | `DATE` | Y | — | 예정 실행일 |
| `status` | `VARCHAR(32)` | N | — | PENDING PARTIALLY_EXECUTED EXECUTED DEFERRED FAILED CANCELLED |
| `reason` | `TEXT` | Y | — | 고객 확정 시 설명 |
| `effect_status` | `VARCHAR(32)` | N | — | CONFIRMED ESTIMATED CONDITIONAL UNKNOWN |
| `created_at` | `TIMESTAMPTZ` | N | — | 확정 항목 생성 시각 |

**테이블 제약**

- `CHECK (planned_amount >= 0)`
- `CHECK (reserved_amount >= 0)`
- `CHECK (released_amount >= 0)`
- `CHECK (reserved_amount + released_amount <= planned_amount)`
- `CHECK (category IN ('LIVING', 'DEBT', 'SAVING', 'INVESTMENT', 'CASH_HOLD'))`
- `CHECK (purpose IN ('LIVING_RESERVE', 'REQUIRED_PAYMENT', 'EXTRA_REPAYMENT', 'SAVING_DEPOSIT', 'INVESTMENT_DIRECTION', 'CASH_HOLD'))`
- `CHECK (purpose <> 'EXTRA_REPAYMENT' OR (loan_id IS NOT NULL AND quote_id IS NOT NULL AND savings_contract_id IS NULL))`
- `CHECK (purpose <> 'SAVING_DEPOSIT' OR savings_contract_id IS NOT NULL)`
- `CHECK (purpose <> 'REQUIRED_PAYMENT' OR planned_cashflow_id IS NOT NULL)`
- `CHECK (num_nonnulls(loan_id,savings_contract_id) <= 1)`
- `CHECK (status IN ('PENDING', 'PARTIALLY_EXECUTED', 'EXECUTED', 'DEFERRED', 'FAILED', 'CANCELLED'))`
- `CHECK (execution_timing IN ('KEEP', 'WAIT', 'NOW'))`
- `CHECK (purpose <> 'INVESTMENT_DIRECTION' OR (loan_id IS NULL AND savings_contract_id IS NULL AND quote_id IS NULL))`
- `CHECK (quote_id IS NULL OR loan_id IS NOT NULL)`

### `allocation_execution` · P0

모의 실행 요청/승인/결과. 여러 번 부분 실행, 성공액만 합산.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | 키/제약 | 의미 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | 내부 식별자 (Long) |
| `item_id` | `BIGINT` | N | FK → `allocation_item.id` | 확정 배분 항목 |
| `execution_kind` | `VARCHAR(32)` | N | — | MOCK_APPROVED: 승인 모의 실행 / OBSERVED_SETTLEMENT: 모의 원본 출금 관측 |
| `recheck_run_id` | `BIGINT` | Y | FK → `analysis_run.id` | 실행 직전 재분석 |
| `quote_id` | `BIGINT` | Y | FK → `loan_repayment_quote.id` | 실행 시 실제 모의 견적 (초기 견적과 다를 수 있음) |
| `idempotency_key` | `VARCHAR(128)` | N | — | 중복 요청 방지 키 |
| `requested_amount` | `BIGINT` | N | — | 고객 승인 요청 총액 |
| `available_amount_at_check` | `BIGINT` | Y | — | 실행 전 실제 출금 가능 재원 |
| `executed_amount` | `BIGINT` | Y | — | 성공한 총 출금액; 실패/대기 null |
| `principal_amount` | `BIGINT` | Y | — | 상환 원금 또는 적금 납입액 |
| `fee_amount` | `BIGINT` | Y | — | 실행 수수료 |
| `settlement_interest_amount` | `BIGINT` | Y | — | 별도 정산 이자 |
| `other_settlement_amount` | `BIGINT` | Y | — | 기타 비용 |
| `status` | `VARCHAR(32)` | N | — | PENDING EXECUTED PARTIALLY_EXECUTED DEFERRED FAILED |
| `mock_transaction_id` | `BIGINT` | Y | FK → `bank_transaction.id` | 모의 성공 출금 거래 (있을 때) |
| `mock_result_key` | `VARCHAR(128)` | Y | — | 모의 실행 결과 ID |
| `approved_at` | `TIMESTAMPTZ` | Y | — | 고객 실행 승인 시각 |
| `checked_at` | `TIMESTAMPTZ` | Y | — | 잔액/조건 재확인 시각 |
| `executed_at` | `TIMESTAMPTZ` | Y | — | 성공 처리 시각 |
| `failure_code` | `VARCHAR(64)` | Y | — | 실패/보류 이유 |

**테이블 제약**

- `UNIQUE (idempotency_key)`
- `UNIQUE (mock_result_key)`
- `CHECK (requested_amount > 0)`
- `CHECK (available_amount_at_check >= 0)`
- `CHECK (executed_amount >= 0)`
- `CHECK (principal_amount >= 0)`
- `CHECK (fee_amount >= 0)`
- `CHECK (settlement_interest_amount >= 0)`
- `CHECK (other_settlement_amount >= 0)`
- `CHECK (executed_amount <= requested_amount)`
- `CHECK (execution_kind = 'OBSERVED_SETTLEMENT' OR executed_amount <= available_amount_at_check)`
- `CHECK ((status IN ('EXECUTED','PARTIALLY_EXECUTED') AND executed_amount IS NOT NULL AND executed_amount > 0 AND executed_at IS NOT NULL AND (execution_kind = 'OBSERVED_SETTLEMENT' OR (checked_at IS NOT NULL AND available_amount_at_check IS NOT NULL)) AND mock_result_key IS NOT NULL) OR (status IN ('PENDING','DEFERRED','FAILED') AND executed_amount IS NULL))`
- `CHECK (status <> 'EXECUTED' OR executed_amount = requested_amount)`
- `CHECK (status <> 'PARTIALLY_EXECUTED' OR executed_amount < requested_amount)`
- `CHECK (execution_kind IN ('MOCK_APPROVED', 'OBSERVED_SETTLEMENT'))`
- `CHECK (execution_kind <> 'MOCK_APPROVED' OR approved_at IS NOT NULL)`
- `CHECK (execution_kind <> 'OBSERVED_SETTLEMENT' OR mock_transaction_id IS NOT NULL)`
- `UNIQUE (item_id, mock_transaction_id)`

**인덱스**: `ix_execution_item (item_id, status)`
