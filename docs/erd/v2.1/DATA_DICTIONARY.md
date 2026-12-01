# DB 명세서 · 데이터 사전 v2.1

> 리뷰용 설계안 · 2026-12-01 11:17 · PostgreSQL 17 / JPA. 41개 테이블, 669개 컬럼. 실제 Entity 변경·DB 실행 전 팀 승인 필요.

원화 BIGINT(원), 금리·비율 NUMERIC(기존 비율 단위), 내부 점수 1~6, DATE/KST 업무일, TIMESTAMPTZ 시각. NULL=미확인/미제공, 0/false와 구분. 내부 BIGINT identity PK, FK 기본 NO ACTION. JSONB는 마스킹된 구조화 데이터만; 원본 식별정보·내부 추론 전문 금지. 새 필드는 기존 데이터 보존을 위해 대부분 nullable. 구버전 필드는 호환용이며 새 분석에서 사용 금지.

## 테이블 목록

| 영역 | 테이블 | 우선순위 | 설명 |
|---|---|---|---|
| 사용자·조회 상태 | `users` | P0 | ID·비밀번호 로그인 및 고객 소유권의 기준. 실제 고객 개인정보 미사용. |
| 입출금·자동이체 | `bank_account` | P0 | 입출금 및 급여 출금 계좌. 저축계약/대출잔액과 중복 집계하지 않음. |
| 사용자·조회 상태 | `payday_setting` | P0 | 급여계좌·회사 식별·알림 및 장기 목표 자산 구성 점수. 이번 월급 선택/수정과 독립. |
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
| 분석·확정·실행 | `allocation_plan` | P0 | 확인된 급여 거래 1건당 배분 계획. 최초 고객 선택 원안과 수정·확정안을 구분. |
| 분석·확정·실행 | `analysis_run` | P0 | 분석 기준시점·자료 revision·단계·현재 실행. 공통 fact_pack 및 검증 계산 결과를 구조화해 저장. |
| 분석·확정·실행 | `ai_analysis` | P0 | 공통 분석·캐릭터별 단계 호출 결과. 공개용 요약과 내부 처리용 구조화 결과 분리; 추론 전문 저장 금지. |
| 분석·확정·실행 | `ai_question` | P0 | 공통 분석/캐릭터 준비 중 한 논점씩 질문. 사실·공통 조건과 캐릭터 개인 선호·조건 분리. |
| 분석·확정·실행 | `allocation_item` | P0 | 선택·승인한 하나의 계획의 실행 항목만 저장. 신규 배정액과 기존 확보 재원, 실행 총액 분리. |
| 분석·확정·실행 | `allocation_execution` | P0 | 모의 실행 요청/승인/결과. 여러 번 부분 실행, 성공액만 합산. |
| 사용자·조회 상태 | `finance_connection` | P0 | 고객의 기관 연결 동의 및 철회 상태. finance_sync 조회 성공/실패와 구분. |
| 사용자·조회 상태 | `payday_notification` | P0 | 등록 회사·급여일 대조 후 급여로 확인된 입금 거래의 모의 알림. 출장비·성과급·일반송금 제외. |
| 공개 상품·약정 | `product_score_evidence` | P0 | 종목별 공식 등급·시연 분류 가정 및 내부점수의 버전별 근거. 고객 보유 평가액과 분리. |
| 예정 지출·중복 매칭 | `fund_reservation` | P0 | 기존 목적성 확보금. 실제 계좌 재원 및 예정 납부와 연결. 이전 확정 배분 항목과 중복 등록하지 않음. |
| 분석·확정·실행 | `allocation_candidate` | P0 | 캐릭터별 준비 본안 1개 및 실제 선택지 존재 시 조정 후보 1~2개. 후보는 독립된 전체 월급 대안이며 합산 금지. |
| 분석·확정·실행 | `ai_meeting_message` | P0 | 공개 입장·상호 검토·최종 입장. 공개 발언 순서와 응답 대상 및 검증된 자기 후보를 연결. 비공개 답변과 내부 추론 제외. |
| 분석·확정·실행 | `allocation_item_funding` | P0 | 확정 항목이 사용하는 이전 확보금의 원천 연결. 신규 배정액과 별도이며, 원천별 사용 합계를 동시성 제어로 검사. |

## 사용자·조회 상태

### `users` · P0

ID·비밀번호 로그인 및 고객 소유권의 기준. 실제 고객 개인정보 미사용.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `login_id` | `VARCHAR(10)` | N | — | — | 고객 로그인 ID. 영문·숫자 1~10자, 중복 금지. 이메일 로그인 미지원. 내부 고객 식별자 id와 구분. |
| `email` | `VARCHAR(254)` | Y | — | — | 기존 합성 이메일 보존용 선택 정보. 로그인에 사용하지 않음. |
| `password_hash` | `VARCHAR(255)` | N | — | — | 해시된 비밀번호 (평문 금지) |
| `name` | `VARCHAR(100)` | N | — | — | 화면용 합성 이름; AI 전달 금지 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 가입 시각 |

**제약조건**
- `UNIQUE (email)`
- `UNIQUE (login_id)`
- `CHECK (login_id ~ '^[A-Za-z0-9]{1,10}

### `payday_setting` · P0

급여계좌·회사 식별·알림 및 장기 목표 자산 구성 점수. 이번 월급 선택/수정과 독립.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 소유 고객 |
| `salary_account_id` | `BIGINT` | N | FK → bank_account.id | — | 급여 계좌 |
| `company_match_token` | `VARCHAR(128)` | Y | — | — | 백엔드 급여 식별용 가명 토큰; AI 금지 |
| `payday_day_of_month` | `INTEGER` | N | — | — | 월 급여일 |
| `payday_shift_rule` | `VARCHAR(32)` | N | — | — | 휴일 이동 규칙; UNKNOWN 허용 |
| `target_stable_ratio` | `NUMERIC(12,8)` | Y | — | — | v2.0 비중 데이터 보존용. v2.1 목표 점수로 임의 변환하지 않음. |
| `target_risk_ratio` | `NUMERIC(12,8)` | Y | — | — | v2.0 비중 데이터 보존용. v2.1 목표 점수로 임의 변환하지 않음. |
| `updated_at` | `TIMESTAMPTZ` | N | — | — | 설정 수정 시각 |
| `target_asset_score` | `NUMERIC(6,4)` | Y | — | — | 고객 직접 선택 목표 점수 1~6; 미설정 NULL |
| `score_policy_version` | `VARCHAR(128)` | Y | — | — | 목표 점수 분류표 버전 |
| `salary_notification_enabled` | `BOOLEAN` | Y | — | — | 급여 알림 동의 여부; 명시 동의만 발송 |

**제약조건**
- `UNIQUE (user_id)`
- `CHECK (payday_day_of_month BETWEEN 1 AND 31)`
- `CHECK ((target_stable_ratio IS NULL AND target_risk_ratio IS NULL) OR (target_stable_ratio IS NOT NULL AND target_risk_ratio IS NOT NULL AND target_stable_ratio BETWEEN 0 AND 1 AND target_risk_ratio BETWEEN 0 AND 1 AND target_stable_ratio + target_risk_ratio = 1))`
- `CHECK (payday_shift_rule IN ('PREVIOUS_BUSINESS_DAY', 'NEXT_BUSINESS_DAY', 'CALENDAR_DAY', 'UNKNOWN'))`
- `CHECK (target_asset_score BETWEEN 1 AND 6)`
- `CHECK (target_asset_score IS NULL OR score_policy_version IS NOT NULL)`

### `finance_sync` · P0

기관·영역·조회 범위 단위 최신 조회 결과. 고객 미보유와 오류 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 소유 고객 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 조회 대상 기관 |
| `scope` | `VARCHAR(32)` | N | — | — | BANK_ACCOUNT BANK_TXN AUTO_TRANSFER LOAN LOAN_TXN SAVINGS SAVINGS_TXN CARD CARD_USAGE CARD_BILL SECURITIES SECURITIES_HOLDING SECURITIES_TXN 등 |
| `scope_key` | `VARCHAR(128)` | N | — | — | 전체 또는 내부 계좌/계약 키; 실제 번호 금지 |
| `source_system` | `VARCHAR(64)` | N | — | — | MOCK_MYDATA, MOCK_WOORI_CARD 등 |
| `endpoint_code` | `VARCHAR(64)` | N | — | — | 명세의 API 코드 또는 프로젝트 mock 코드 |
| `lookup_status` | `VARCHAR(32)` | N | — | — | SUCCESS PARTIAL FAILED NOT_CONNECTED |
| `requested_at` | `TIMESTAMPTZ` | N | — | — | 조회 요청 시각 |
| `data_as_of` | `TIMESTAMPTZ` | Y | — | — | 원본 조회 기준시각; 미제공 null |
| `range_start` | `DATE` | Y | — | — | 거래 조회 시작일 |
| `range_end` | `DATE` | Y | — | — | 거래 조회 종료일 (포함) |
| `result_count` | `INTEGER` | Y | — | — | 완전 조회 성공 시 건수; 오류는 null |
| `all_pages_fetched` | `BOOLEAN` | N | — | — | 페이지네이션 완료 여부 |
| `response_code` | `VARCHAR(64)` | Y | — | — | 응답 코드 (메시지 개인정보 제거) |
| `error_code` | `VARCHAR(64)` | Y | — | — | 정규화한 실패 코드 |

**제약조건**
- `CHECK (lookup_status IN ('SUCCESS', 'PARTIAL', 'FAILED', 'NOT_CONNECTED'))`
- `CHECK (result_count >= 0)`
- `CHECK (lookup_status <> 'SUCCESS' OR (all_pages_fetched AND result_count IS NOT NULL))`
- `CHECK (range_end >= range_start)`

### `expense_schedule` · P0

고객 확인 정기·일회성 생활비. 카드대금·대출·적금의 원천 일정과 중복 생성 금지.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 소유 고객 |
| `payment_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 출금 계좌 |
| `payment_card_id` | `BIGINT` | Y | FK → card.id | — | 카드 결제수단 (구매 vs 결제 구분) |
| `name` | `VARCHAR(100)` | N | — | — | PII 없는 지출명 |
| `amount` | `BIGINT` | Y | — | — | 예상/확정 금액, 미확인 null |
| `schedule_type` | `VARCHAR(32)` | N | — | — | RECURRING / ONE_TIME; 별도 특별지출 입력 단계 제외. ONE_TIME은 이미 확인된 기존 지출 기록 호환. |
| `day_of_month` | `INTEGER` | Y | — | — | 반복 지정일 |
| `expense_date` | `DATE` | Y | — | — | 일회성 날짜 |
| `start_date` | `DATE` | Y | — | — | 반복 적용 시작일 |
| `end_date` | `DATE` | Y | — | — | 반복 종료일 |
| `payment_method` | `VARCHAR(32)` | N | — | — | BANK CARD UNKNOWN |
| `source_type` | `VARCHAR(32)` | N | — | — | USER_INPUT HISTORY_INFERRED MOCK |
| `confirmation_status` | `VARCHAR(32)` | N | — | — | CONFIRMED ESTIMATED UNKNOWN |
| `active` | `BOOLEAN` | N | — | — | 사용 여부 |

**제약조건**
- `CHECK (amount >= 0)`
- `CHECK (schedule_type IN ('RECURRING', 'ONE_TIME'))`
- `CHECK ((schedule_type = 'RECURRING' AND day_of_month IS NOT NULL AND day_of_month BETWEEN 1 AND 31 AND expense_date IS NULL) OR (schedule_type = 'ONE_TIME' AND day_of_month IS NULL AND expense_date IS NOT NULL))`
- `CHECK (end_date >= start_date)`

### `finance_connection` · P0

고객의 기관 연결 동의 및 철회 상태. finance_sync 조회 성공/실패와 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 기관 코드 |
| `status` | `VARCHAR(32)` | N | — | — | CONNECTED / NOT_CONNECTED / REVOKED / UNKNOWN |
| `consented_at` | `TIMESTAMPTZ` | Y | — | — | 동의 시각 |
| `revoked_at` | `TIMESTAMPTZ` | Y | — | — | 철회 시각 |
| `updated_at` | `TIMESTAMPTZ` | N | — | — | 갱신 시각 |

**제약조건**
- `UNIQUE (user_id, institution_code)`
- `CHECK (status IN ('CONNECTED','NOT_CONNECTED','REVOKED','UNKNOWN'))`
- `CHECK (status <> 'CONNECTED' OR consented_at IS NOT NULL)`
- `CHECK (status <> 'REVOKED' OR revoked_at IS NOT NULL)`

### `payday_notification` · P0

등록 회사·급여일 대조 후 급여로 확인된 입금 거래의 모의 알림. 출장비·성과급·일반송금 제외.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `deposit_txn_id` | `BIGINT` | N | FK → bank_transaction.id | — | 급여 입금 거래 |
| `status` | `VARCHAR(32)` | N | — | — | PENDING / SENT / FAILED / SUPPRESSED |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 생성 시각 |
| `sent_at` | `TIMESTAMPTZ` | Y | — | — | 전송 시각 |

**제약조건**
- `UNIQUE (deposit_txn_id)`
- `CHECK (status IN ('PENDING','SENT','FAILED','SUPPRESSED'))`
- `CHECK (status <> 'SENT' OR sent_at IS NOT NULL)`

## 입출금·자동이체

### `bank_account` · P0

입출금 및 급여 출금 계좌. 저축계약/대출잔액과 중복 집계하지 않음.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 소유 고객 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 기관 식별 코드; 문자열 |
| `source_account_key` | `VARCHAR(128)` | N | — | — | 기관 계좌번호·회차 기반 내부 가명 키 |
| `account_number_masked` | `VARCHAR(100)` | Y | — | — | 마스킹 표시용 |
| `product_name` | `VARCHAR(100)` | Y | — | — | 상품명 (개인 식별 제거) |
| `account_type` | `VARCHAR(64)` | Y | — | — | 원본 계좌 구분 코드 |
| `account_status` | `VARCHAR(64)` | Y | — | — | 원본 계좌 상태 |
| `is_minus` | `BOOLEAN` | Y | — | — | 마이너스 약정 여부; 미회신 null |
| `balance` | `BIGINT` | Y | — | — | 현재 잔액 (음수 가능) |
| `withdrawable_amount` | `BIGINT` | Y | — | — | 출금 가능액; 대출 한도 포함 여부 미확인 가능 |
| `currency_code` | `CHAR(3)` | N | — | — | MVP KRW만 |
| `balance_as_of` | `TIMESTAMPTZ` | Y | — | — | 잔액 기준시각 |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 마지막 데이터 조회 근거 |
| `is_living_account` | `BOOLEAN` | Y | — | — | 고객이 확인한 생활비 계좌; 급여 계좌 겸용 가능, 미확인 NULL |

**제약조건**
- `UNIQUE (user_id, institution_code, source_account_key)`
- `CHECK (currency_code = 'KRW')`

### `bank_transaction` · P0

입출금 거래 원본 정규화 + 백엔드 분류. 거래 후 잔액은 계좌 현재 잔액이 아님.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `account_id` | `BIGINT` | N | FK → bank_account.id | — | 거래 계좌 |
| `sync_id` | `BIGINT` | N | FK → finance_sync.id | — | 수집 조회 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | — | trans_no 원본 식별자 (없으면 null) |
| `source_row_key` | `VARCHAR(128)` | N | — | — | 모의 안정 ID 또는 검증된 정규화 식별키 |
| `dedup_status` | `VARCHAR(32)` | N | — | — | CONFIRMED AMBIGUOUS DUPLICATE |
| `trans_date` | `DATE` | N | — | — | 거래일 (KST) |
| `trans_at` | `TIMESTAMPTZ` | Y | — | — | 시간 존재할 때만 저장 |
| `raw_trans_type` | `VARCHAR(64)` | Y | — | — | 원본 거래유형 trans_type |
| `raw_trans_class` | `TEXT` | Y | — | — | 원본 거래구분 trans_class |
| `direction` | `VARCHAR(32)` | N | — | — | IN OUT UNKNOWN |
| `amount` | `BIGINT` | N | — | — | 거래 금액 절댓값 |
| `balance_after` | `BIGINT` | Y | — | — | 거래 후 잔액 |
| `memo_masked` | `TEXT` | Y | — | — | PII 제거 적요; 원문 AI 금지 |
| `category` | `VARCHAR(32)` | N | — | — | 7가지 분류 및 SALARY OTHER_INCOME UNKNOWN |
| `classification_status` | `VARCHAR(32)` | N | — | — | CONFIRMED CANDIDATE NEEDS_CONFIRMATION UNKNOWN |
| `consumption_included` | `BOOLEAN` | Y | — | — | 소비 분석 포함 여부; 미확인 null |
| `cashflow_included` | `BOOLEAN` | Y | — | — | 계좌 현금흐름 포함 여부 |
| `reversal_of_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 검증된 취소/정정 원거래 |
| `expense_schedule_id` | `BIGINT` | Y | FK → expense_schedule.id | — | 확인된 정기지출 연결 |
| `counterparty_token` | `VARCHAR(128)` | Y | — | — | 거래 상대 반복 식별용 가명 키; AI에 원문 미전송 |

**제약조건**
- `UNIQUE (account_id, source_row_key)`
- `CHECK (amount >= 0)`
- `CHECK (direction IN ('IN', 'OUT', 'UNKNOWN'))`
- `CHECK (dedup_status IN ('CONFIRMED', 'AMBIGUOUS', 'DUPLICATE'))`
- `CHECK (classification_status IN ('CONFIRMED', 'CANDIDATE', 'NEEDS_CONFIRMATION', 'UNKNOWN'))`
- `CHECK (category IN ('SALARY', 'OTHER_INCOME', 'FIXED_LIVING', 'FIXED_SAVING', 'FIXED_DEBT', 'VARIABLE_INCLUDED', 'VARIABLE_EXCLUDED', 'TRANSFER_DUPLICATE', 'NEEDS_CONFIRMATION', 'UNKNOWN'))`

### `auto_transfer` · P0

은행-014 자동이체 등록 규칙. 다음 처리일은 원본 명세에 없음.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `source_account_id` | `BIGINT` | N | FK → bank_account.id | — | 출금 계좌 |
| `sync_id` | `BIGINT` | N | FK → finance_sync.id | — | 수집 근거 |
| `source_key` | `VARCHAR(128)` | N | — | — | 모의 ID 또는 정규화 키 |
| `scheduled_org_code` | `VARCHAR(64)` | Y | — | — | 수취 기관 코드 |
| `destination_account_key` | `VARCHAR(128)` | Y | — | — | 수취 계좌 가명키 |
| `destination_bank_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 확인된 본인 계좌 |
| `amount` | `BIGINT` | N | — | — | 등록 자동이체 금액 |
| `cycle_code` | `VARCHAR(64)` | N | — | — | 원본 scheduled_cycle |
| `cycle_detail_code` | `VARCHAR(64)` | Y | — | — | 원본 scheduled_date (일/요일/말일) |
| `memo_masked` | `TEXT` | Y | — | — | 비식별 적요 |
| `start_date` | `DATE` | Y | — | — | 모의/확인된 적용일 |
| `end_date` | `DATE` | Y | — | — | 모의/확인된 종료일 |
| `status` | `VARCHAR(32)` | N | — | — | ACTIVE INACTIVE UNKNOWN |
| `rule_status` | `VARCHAR(32)` | N | — | — | VERIFIED MOCK UNKNOWN |

**제약조건**
- `UNIQUE (source_account_id, source_key)`
- `CHECK (amount >= 0)`

## 공개 상품·약정

### `financial_product` · P0

실제 공개 상품 기본정보. 고객 계좌와 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `institution_code` | `VARCHAR(64)` | N | — | — | 금융회사 내부 정규화 코드 |
| `product_name` | `VARCHAR(100)` | N | — | — | 공식 상품명 |
| `product_type` | `VARCHAR(32)` | N | — | — | DEPOSIT SAVINGS LOAN FUND OTHER |
| `sale_status` | `VARCHAR(32)` | N | — | — | ON_SALE CLOSED UNKNOWN |
| `source_url` | `TEXT` | Y | — | — | 공식 공개 정보 출처 |
| `fetched_at` | `TIMESTAMPTZ` | Y | — | — | 수집 시각 |
| `verification_status` | `VARCHAR(32)` | N | — | — | VERIFIED PARTIAL UNKNOWN |

**제약조건**
- `CHECK (product_type IN ('DEPOSIT','SAVINGS','LOAN','FUND','ETF','STOCK','BOND','OTHER'))`

### `product_code` · P0

외부 제공기관별 상품 ID 매핑. 앞자리 0 보존.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `product_id` | `BIGINT` | N | FK → financial_product.id | — | 내부 상품 |
| `source_system` | `VARCHAR(64)` | N | — | — | FSS WOORI_BANK FUND_API 등 |
| `source_institution_code` | `VARCHAR(64)` | N | — | — | 외부 기관 코드; 없을 경우 명시된 namespace |
| `source_product_code` | `VARCHAR(128)` | N | — | — | 외부 상품 또는 클래스 코드 |
| `code_kind` | `VARCHAR(32)` | N | — | — | FSS_PRODUCT BANK_PRODUCT FUND_CLASS STANDARD_FUND OTHER |
| `verified_at` | `TIMESTAMPTZ` | Y | — | — | 코드 확인 시각 |

**제약조건**
- `UNIQUE (source_system, source_institution_code, source_product_code, code_kind)`

### `product_terms` · P0

상품 약정 버전. 현재 공시 금리와 고객 적용 약정은 별개.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `product_id` | `BIGINT` | N | FK → financial_product.id | — | 상품 |
| `terms_version` | `VARCHAR(64)` | N | — | — | 약정 버전 |
| `effective_from` | `DATE` | Y | — | — | 효력 시작일 |
| `effective_to` | `DATE` | Y | — | — | 효력 종료일 |
| `applies_to_existing` | `BOOLEAN` | Y | — | — | 기존 고객 적용 여부 |
| `existing_customer_rule` | `TEXT` | Y | — | — | 기존 고객 적용 예외 |
| `source_url` | `TEXT` | Y | — | — | 공식 설명서/특약 URL |
| `source_document` | `VARCHAR(100)` | Y | — | — | 문서명 |
| `source_clause` | `VARCHAR(100)` | Y | — | — | 조항·쪽수 |
| `verified_at` | `TIMESTAMPTZ` | Y | — | — | 확인 시각 |
| `verification_status` | `VARCHAR(32)` | N | — | — | VERIFIED PARTIAL UNKNOWN |
| `rules_json` | `JSONB` | N | — | — | 상품별 비정형 확인 조건 및 산식 원문; 키 계약은 README 참고 |

**제약조건**
- `UNIQUE (product_id, terms_version)`
- `CHECK (effective_to >= effective_from)`

### `product_rate_option` · P1

공시 API의 금리 옵션. 최신 공시값을 기존 고객 금리로 덮지 않음.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `product_id` | `BIGINT` | N | FK → financial_product.id | — | 상품 |
| `source_system` | `VARCHAR(64)` | N | — | — | 공시 출처 |
| `source_option_key` | `VARCHAR(128)` | N | — | — | 옵션 식별키 |
| `disclosure_month` | `CHAR(6)` | N | — | — | 공시월 YYYYMM |
| `term_months` | `INTEGER` | Y | — | — | 가입기간 |
| `accumulation_type` | `VARCHAR(32)` | Y | — | — | 적립방식 |
| `rate_type` | `VARCHAR(64)` | Y | — | — | 금리유형 |
| `repayment_type` | `VARCHAR(64)` | Y | — | — | 대출 상환유형 |
| `base_rate` | `NUMERIC(12,8)` | Y | — | — | 기본 공시 금리 |
| `max_rate` | `NUMERIC(12,8)` | Y | — | — | 최고 공시 금리 (가산폭 아님) |
| `min_loan_rate` | `NUMERIC(12,8)` | Y | — | — | 대출 최저 공시 금리 |
| `max_loan_rate` | `NUMERIC(12,8)` | Y | — | — | 대출 최고 공시 금리 |
| `source_url` | `TEXT` | Y | — | — | 공시 출처 |
| `fetched_at` | `TIMESTAMPTZ` | N | — | — | 수집 시각 |

**제약조건**
- `UNIQUE (product_id, source_system, disclosure_month, source_option_key)`
- `CHECK (term_months > 0)`

### `savings_benefit` · P0

상품 약정에 종속된 개별 우대조건. 기존 고객별 예상이자는 AI 결과로 이동.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `terms_id` | `BIGINT` | N | FK → product_terms.id | — | 상품 약정 |
| `condition_code` | `VARCHAR(64)` | N | — | — | 약정 내 조건 ID |
| `condition_name` | `VARCHAR(100)` | N | — | — | 조건명 |
| `condition_type` | `VARCHAR(32)` | N | — | — | AMOUNT COUNT SALARY CARD TRANSFER NEW_CUSTOMER OTHER |
| `threshold_amount` | `BIGINT` | Y | — | — | 필요 금액 |
| `threshold_count` | `INTEGER` | Y | — | — | 필요 횟수 |
| `minimum_eligible_amount` | `BIGINT` | Y | — | — | 회당 최소 인정액; 미확인 null |
| `bonus_rate` | `NUMERIC(12,8)` | Y | — | — | 조건별 가산폭 |
| `bonus_group_code` | `VARCHAR(64)` | Y | — | — | 그룹 코드 |
| `group_bonus_cap` | `NUMERIC(12,8)` | Y | — | — | 그룹 가산폭 상한 |
| `total_bonus_cap` | `NUMERIC(12,8)` | Y | — | — | 상품 전체 가산폭 상한 |
| `performance_period_rule` | `TEXT` | Y | — | — | 실적 인정기간 원문 |
| `assessment_date_rule` | `TEXT` | Y | — | — | 실적 판정일 기준 |
| `bonus_principal_scope` | `TEXT` | Y | — | — | 적용 원금 범위 |
| `bonus_interest_period_rule` | `TEXT` | Y | — | — | 적용 기간 |
| `maturity_required` | `BOOLEAN` | Y | — | — | 만기 유지 필요 여부 |
| `verification_status` | `VARCHAR(32)` | N | — | — | VERIFIED PARTIAL UNKNOWN |
| `source_clause` | `TEXT` | Y | — | — | 근거 조항 |

**제약조건**
- `UNIQUE (terms_id, condition_code)`
- `CHECK (threshold_amount >= 0)`
- `CHECK (threshold_count >= 0)`
- `CHECK (minimum_eligible_amount >= 0)`
- `CHECK (bonus_rate >= 0)`
- `CHECK (group_bonus_cap >= 0)`
- `CHECK (total_bonus_cap >= 0)`

### `product_score_evidence` · P0

종목별 공식 등급·시연 분류 가정 및 내부점수의 버전별 근거. 고객 보유 평가액과 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `product_id` | `BIGINT` | N | FK → financial_product.id | — | 상품 마스터 |
| `policy_version` | `VARCHAR(64)` | N | — | — | 분류표 버전 |
| `instrument_kind` | `VARCHAR(32)` | N | — | — | DEPOSIT_CASH / FUND_ETF / DOMESTIC_STOCK / FOREIGN_STOCK / DOMESTIC_BOND / GOVERNMENT_BOND / OTHER |
| `isin` | `VARCHAR(64)` | Y | — | — | ISIN |
| `bond_issue_no` | `VARCHAR(64)` | Y | — | — | 채권 회차 |
| `official_risk_grade` | `INTEGER` | Y | — | — | 확인된 상품 위험등급 1~6 |
| `credit_rating` | `VARCHAR(32)` | Y | — | — | 공식 장기 신용등급 |
| `rating_agency` | `VARCHAR(100)` | Y | — | — | 평가기관 |
| `rating_status` | `VARCHAR(32)` | N | — | — | RATED / OFFICIALLY_UNRATED / NOT_FOUND / NOT_APPLICABLE / UNKNOWN |
| `internal_score` | `SMALLINT` | Y | — | — | 내부점수 1~6; 미분류 NULL |
| `score_status` | `VARCHAR(32)` | N | — | — | CLASSIFIED / UNCLASSIFIED |
| `basis_type` | `VARCHAR(32)` | N | — | — | OFFICIAL / SERVICE_ASSUMPTION / UNKNOWN |
| `source_url` | `TEXT` | Y | — | — | 공식 공시 또는 분류 근거 |
| `source_as_of` | `DATE` | Y | — | — | 근거 기준일 |
| `evidence_key` | `VARCHAR(128)` | N | — | — | 근거 고유 키 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 등록 시각 |

**제약조건**
- `UNIQUE (product_id, policy_version, evidence_key)`
- `CHECK (instrument_kind IN ('DEPOSIT_CASH','FUND_ETF','DOMESTIC_STOCK','FOREIGN_STOCK','DOMESTIC_BOND','GOVERNMENT_BOND','OTHER'))`
- `CHECK (rating_status IN ('RATED','OFFICIALLY_UNRATED','NOT_FOUND','NOT_APPLICABLE','UNKNOWN'))`
- `CHECK (basis_type IN ('OFFICIAL','SERVICE_ASSUMPTION','UNKNOWN'))`
- `CHECK (official_risk_grade BETWEEN 1 AND 6)`
- `CHECK (internal_score BETWEEN 1 AND 6)`
- `CHECK ((score_status = 'CLASSIFIED' AND internal_score IS NOT NULL AND basis_type <> 'UNKNOWN') OR (score_status = 'UNCLASSIFIED' AND internal_score IS NULL))`
- `CHECK (instrument_kind <> 'FUND_ETF' OR score_status <> 'CLASSIFIED' OR (official_risk_grade IS NOT NULL AND internal_score = 7 - official_risk_grade))`
- `CHECK (rating_status <> 'RATED' OR credit_rating IS NOT NULL)`
- `CHECK (rating_status <> 'OFFICIALLY_UNRATED' OR credit_rating IS NULL)`
- `CHECK (instrument_kind <> 'DOMESTIC_BOND' OR score_status <> 'CLASSIFIED' OR (isin IS NOT NULL AND bond_issue_no IS NOT NULL AND source_as_of IS NOT NULL AND source_url IS NOT NULL AND ((rating_status = 'RATED' AND rating_agency IS NOT NULL) OR rating_status = 'OFFICIALLY_UNRATED')))`

## 예적금

### `savings_contract` · P0

고객 예·적금 계약. v0.1 savings_product 대체.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `payment_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 납입 출금계좌 |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 조회 근거 |
| `applied_terms_id` | `BIGINT` | Y | FK → product_terms.id | — | 실제 적용 약정, 미확인 null |
| `institution_code` | `VARCHAR(64)` | N | — | — | 기관 |
| `source_account_key` | `VARCHAR(128)` | N | — | — | 예적금 계좌 가명키 |
| `product_name` | `VARCHAR(100)` | N | — | — | 고객 계약 상품명 |
| `product_type` | `VARCHAR(32)` | N | — | — | DEPOSIT SAVINGS |
| `accumulation_type` | `VARCHAR(32)` | N | — | — | FIXED FLEXIBLE UNKNOWN |
| `subscribed_at` | `DATE` | Y | — | — | 가입일 |
| `maturity_date` | `DATE` | Y | — | — | 만기일 |
| `balance` | `BIGINT` | Y | — | — | 계약 잔액 |
| `withdrawable_amount` | `BIGINT` | Y | — | — | 출금 가능액 (해지 필요 여부 별도) |
| `balance_as_of` | `TIMESTAMPTZ` | Y | — | — | 잔액 기준시각 |
| `applied_base_rate` | `NUMERIC(12,8)` | Y | — | — | 실제 적용 기본금리 (offered_rate와 구분) |
| `reported_offered_rate` | `NUMERIC(12,8)` | Y | — | — | 원본 제공 금리; 구성 미확인 시 기본금리로 사용 금지 |
| `reported_commit_amount` | `BIGINT` | Y | — | — | 은행-002 약정액; 월 의무 납입액과 별개 |
| `reported_monthly_amount` | `BIGINT` | Y | — | — | 은행-002 월 납입 신청액; 당월 실납입 및 의무액과 별개 |
| `required_monthly_amount` | `BIGINT` | Y | — | — | 약정상 의무 납입액; 자유적립 희망액과 구분 |
| `planned_monthly_amount` | `BIGINT` | Y | — | — | 고객 유지 희망 납입액 |
| `monthly_deposit_limit` | `BIGINT` | Y | — | — | 고객 적용 월 한도 |
| `additional_deposit_allowed` | `BOOLEAN` | Y | — | — | 추가 납입 가능 여부 |
| `catch_up_allowed` | `BOOLEAN` | Y | — | — | 미납 보충 가능 여부 |
| `last_paid_in_count` | `INTEGER` | Y | — | — | 최종 납입회차 |
| `missed_count` | `INTEGER` | Y | — | — | 미납 회차(확인/모의) |
| `tax_type` | `VARCHAR(32)` | Y | — | — | 과세 유형 |
| `tax_rate` | `NUMERIC(12,8)` | Y | — | — | 확인된 실제 과세율 |
| `maturity_handling` | `VARCHAR(32)` | Y | — | — | AUTO_CLOSE RENEW MANUAL UNKNOWN |
| `status` | `VARCHAR(32)` | N | — | — | ACTIVE CLOSED UNKNOWN |
| `maturity_payout_amount` | `BIGINT` | Y | — | — | 확정 가용 만기 지급액; 미확인 NULL |
| `maturity_payout_date` | `DATE` | Y | — | — | 실제 가용 지급일 |
| `maturity_payout_status` | `VARCHAR(32)` | Y | — | — | CONFIRMED / CONDITIONAL / UNKNOWN |

**제약조건**
- `UNIQUE (user_id, institution_code, source_account_key)`
- `CHECK (maturity_date >= subscribed_at)`
- `CHECK (balance >= 0)`
- `CHECK (required_monthly_amount >= 0)`
- `CHECK (planned_monthly_amount >= 0)`
- `CHECK (monthly_deposit_limit >= 0)`
- `CHECK (last_paid_in_count >= 0)`
- `CHECK (missed_count >= 0)`
- `CHECK (maturity_payout_amount >= 0)`
- `CHECK (maturity_payout_status IN ('CONFIRMED','CONDITIONAL','UNKNOWN'))`
- `CHECK (maturity_payout_status IS DISTINCT FROM 'CONFIRMED' OR (maturity_payout_amount IS NOT NULL AND maturity_payout_date IS NOT NULL))`

### `savings_benefit_progress` · P0

고객 계약별 조건 실적. 조건별 인정과 납입 완료는 서로 다름.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `contract_id` | `BIGINT` | N | FK → savings_contract.id | — | 고객 계약 |
| `benefit_id` | `BIGINT` | N | FK → savings_benefit.id | — | 상품 조건 |
| `recognition_start_date` | `DATE` | Y | — | — | 인정기간 시작 |
| `recognition_end_date` | `DATE` | Y | — | — | 인정기간 종료 |
| `deadline` | `DATE` | Y | — | — | 조건 완료 기한 |
| `assessment_date` | `DATE` | Y | — | — | 판정일 |
| `recognized_amount` | `BIGINT` | Y | — | — | 인정 금액 |
| `recognized_count` | `INTEGER` | Y | — | — | 인정 횟수 |
| `status` | `VARCHAR(32)` | N | — | — | MET NOT_MET CONDITIONAL UNKNOWN |
| `evidence_json` | `JSONB` | Y | — | — | 인정 납입/거래 ID 및 실적 출처 |
| `evaluated_at` | `TIMESTAMPTZ` | Y | — | — | 판정 기준시각 |
| `source_type` | `VARCHAR(32)` | N | — | — | MOCK CUSTOMER_CONFIRMED DERIVED UNKNOWN |

**제약조건**
- `UNIQUE (contract_id, benefit_id)`
- `CHECK (recognition_end_date >= recognition_start_date)`
- `CHECK (recognized_amount >= 0)`
- `CHECK (recognized_count >= 0)`
- `CHECK (status IN ('MET', 'NOT_MET', 'CONDITIONAL', 'UNKNOWN'))`

### `savings_deposit` · P0

예적금 거래별 납입·해지·정정 이력; 월별 합계와 납입일 계산 근거.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `contract_id` | `BIGINT` | N | FK → savings_contract.id | — | 고객 계약 |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 조회 근거 |
| `source_row_key` | `VARCHAR(128)` | N | — | — | 안정된 내부 정규화 키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | — | 원본 trans_no |
| `bank_transaction_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 확인된 출금 거래 |
| `transaction_date` | `DATE` | N | — | — | 납입/해지일 |
| `transaction_at` | `TIMESTAMPTZ` | Y | — | — | 시간 제공 시 |
| `transaction_type` | `VARCHAR(32)` | N | — | — | DEPOSIT WITHDRAWAL REVERSAL OTHER |
| `amount` | `BIGINT` | N | — | — | 원금 금액 절댓값 |
| `balance_after` | `BIGINT` | Y | — | — | 거래 후 계약 잔액 |
| `paid_in_count` | `INTEGER` | Y | — | — | 납입회차 |
| `transfer_method` | `VARCHAR(32)` | N | — | — | AUTO_TRANSFER MANUAL UNKNOWN |
| `status` | `VARCHAR(32)` | N | — | — | COMPLETED CANCELLED UNKNOWN |
| `reversal_of_id` | `BIGINT` | Y | FK → savings_deposit.id | — | 정정 원거래 |

**제약조건**
- `UNIQUE (contract_id, source_row_key)`
- `CHECK (amount >= 0)`
- `CHECK (paid_in_count >= 0)`

## 대출

### `loan` · P0

고객 대출 계약 및 실제 적용 조건. 공개 상품금리와 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `repay_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 상환 출금계좌 |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 조회 근거 |
| `applied_terms_id` | `BIGINT` | Y | FK → product_terms.id | — | 실제 적용 약정 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 기관 |
| `source_account_key` | `VARCHAR(128)` | N | — | — | 대출 계좌 가명키 |
| `product_name` | `VARCHAR(100)` | N | — | — | 대출 상품명 |
| `original_loan_date` | `DATE` | Y | — | — | 최초 대출일 |
| `reported_loan_principal` | `BIGINT` | Y | — | — | 은행-009 현재 계약의 원금 전부; 최초 계약원금과 구분 |
| `original_loan_amount` | `BIGINT` | Y | — | — | 최초 원금 |
| `renewed_at` | `DATE` | Y | — | — | 재약정일 |
| `contract_event_type` | `VARCHAR(32)` | Y | — | — | NEW INCREASE RENEWAL EXTENSION UNKNOWN |
| `fee_rate_reference_date` | `DATE` | Y | — | — | 해약금 적용 기준일 |
| `maturity_date` | `DATE` | Y | — | — | 만기일 |
| `reported_loan_balance` | `BIGINT` | Y | — | — | 은행-009 원본 대출잔액; 원금 여부 확인 후 remaining_principal에 매핑 |
| `remaining_principal` | `BIGINT` | Y | — | — | 잔여원금 |
| `balance_as_of` | `TIMESTAMPTZ` | Y | — | — | 대출 잔액 기준 |
| `interest_rate` | `NUMERIC(12,8)` | Y | — | — | 계약 적용 금리 |
| `interest_rate_type` | `VARCHAR(32)` | Y | — | — | FIXED VARIABLE UNKNOWN |
| `repayment_method` | `VARCHAR(64)` | Y | — | — | 원본 상환방식 |
| `payment_day_of_month` | `INTEGER` | Y | — | — | 월 상환일 |
| `next_interest_repay_date` | `DATE` | Y | — | — | 은행-009 다음 이자 상환일; 원리금 확정일 아님 |
| `unredeemed_start_month` | `CHAR(6)` | Y | — | — | 거치 시작월 |
| `unredeemed_end_month` | `CHAR(6)` | Y | — | — | 거치 종료월 |
| `overdue_amount` | `BIGINT` | Y | — | — | 확인된 미납액; 모의/확인값 |
| `partial_repayment_allowed` | `BOOLEAN` | Y | — | — | 부분상환 가능 여부 |
| `minimum_partial_repayment` | `BIGINT` | Y | — | — | 최소 부분상환액 |
| `maximum_partial_repayment` | `BIGINT` | Y | — | — | 최대 부분상환액 |
| `prepayment_fee_rate` | `NUMERIC(12,8)` | Y | — | — | 실제 적용 해약금율 |
| `fee_exempt_date` | `DATE` | Y | — | — | 계약상 면제일 (연간 갱신일과 구분) |
| `exemption_period_start` | `DATE` | Y | — | — | 면제 한도 인정기간 시작 |
| `exemption_period_end` | `DATE` | Y | — | — | 인정기간 종료 |
| `exemption_limit_total` | `BIGINT` | Y | — | — | 확인된 총 면제 한도 |
| `exemption_limit_used` | `BIGINT` | Y | — | — | 기존 사용액 |
| `exemption_remaining_amount` | `BIGINT` | Y | — | — | 확인/모의 잔여 면제액 |
| `next_exemption_date` | `DATE` | Y | — | — | 다음 한도 적용일 |
| `exemption_rule_status` | `VARCHAR(32)` | N | — | — | VERIFIED MOCK UNKNOWN |
| `status` | `VARCHAR(32)` | N | — | — | ACTIVE CLOSED UNKNOWN |
| `interest_rate_effective_from` | `DATE` | Y | — | — | 현재 적용금리 시작일 |
| `interest_rate_effective_to` | `DATE` | Y | — | — | 현재 적용금리 종료일 |
| `overdue_principal` | `BIGINT` | Y | — | — | 미납 원금 |
| `overdue_interest` | `BIGINT` | Y | — | — | 미납 이자 |
| `overdue_fee` | `BIGINT` | Y | — | — | 연체비용 |
| `overdue_in_scheduled_amount` | `BOOLEAN` | Y | — | — | 미납액이 정기 상환예정액에 포함되는지 |

**제약조건**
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
- `CHECK (interest_rate_effective_to >= interest_rate_effective_from)`
- `CHECK (overdue_principal >= 0)`
- `CHECK (overdue_interest >= 0)`
- `CHECK (overdue_fee >= 0)`

### `loan_schedule` · P0

정기 원리금 납부 예정 회차. 미래 회차는 제공 미확인으로 명시.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `loan_id` | `BIGINT` | N | FK → loan.id | — | 대출 계약 |
| `installment_no` | `INTEGER` | N | — | — | 회차 |
| `due_date` | `DATE` | N | — | — | 약정 납부일 |
| `principal_due` | `BIGINT` | Y | — | — | 회차 원금 |
| `interest_due` | `BIGINT` | Y | — | — | 회차 이자 |
| `other_due` | `BIGINT` | Y | — | — | 기타 납부 비용 |
| `status` | `VARCHAR(32)` | N | — | — | SCHEDULED PARTIALLY_PAID PAID OVERDUE UNKNOWN |
| `source_type` | `VARCHAR(32)` | N | — | — | MOCK CUSTOMER_CONFIRMED UNKNOWN |
| `as_of` | `TIMESTAMPTZ` | N | — | — | 스케줄 기준시각 |

**제약조건**
- `UNIQUE (loan_id, installment_no)`
- `CHECK (installment_no > 0)`
- `CHECK (principal_due >= 0)`
- `CHECK (interest_due >= 0)`
- `CHECK (other_due >= 0)`

### `loan_repayment` · P0

실제 모의 대출 거래 이력. 회차 연결은 확인된 경우만.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `loan_id` | `BIGINT` | N | FK → loan.id | — | 대출 계약 |
| `schedule_id` | `BIGINT` | Y | FK → loan_schedule.id | — | 확인된 회차 (분할 매칭은 후속) |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 조회 근거 |
| `source_row_key` | `VARCHAR(128)` | N | — | — | 정규화 거래키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | — | 원본 trans_no |
| `bank_transaction_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 확인된 결제 출금 |
| `trans_date` | `DATE` | N | — | — | 상환/실행일 |
| `trans_at` | `TIMESTAMPTZ` | Y | — | — | 원본 시각 |
| `transaction_type` | `VARCHAR(32)` | N | — | — | DISBURSEMENT REPAYMENT CORRECTION OTHER |
| `amount` | `BIGINT` | N | — | — | 총 원본 거래액 절댓값 |
| `principal_amount` | `BIGINT` | Y | — | — | 원금 |
| `interest_amount` | `BIGINT` | Y | — | — | 이자 |
| `refunded_interest_amount` | `BIGINT` | Y | — | — | 환출이자 |
| `prepayment_fee_amount` | `BIGINT` | Y | — | — | 모의/확인된 해약금 |
| `exempt_principal_amount` | `BIGINT` | Y | — | — | 면제 적용 원금 |
| `balance_after` | `BIGINT` | Y | — | — | 거래 후 잔여 대출액 |
| `interest_details` | `JSONB` | Y | — | — | 은행-010 int_list: 적용기간·이율·이자종류 |
| `status` | `VARCHAR(32)` | N | — | — | COMPLETED CANCELLED UNKNOWN |
| `reversal_of_id` | `BIGINT` | Y | FK → loan_repayment.id | — | 정정 원거래 |

**제약조건**
- `UNIQUE (loan_id, source_row_key)`
- `CHECK (amount >= 0)`
- `CHECK (principal_amount >= 0)`
- `CHECK (interest_amount >= 0)`
- `CHECK (prepayment_fee_amount >= 0)`
- `CHECK (exempt_principal_amount >= 0)`

### `loan_repayment_quote` · P0

날짜·원금별 모의 추가상환 견적. 계산 정답이 아니라 금융기관 조회를 대신하는 입력.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `loan_id` | `BIGINT` | N | FK → loan.id | — | 대출 계약 |
| `quote_key` | `VARCHAR(128)` | N | — | — | 모의 견적 ID |
| `execution_date` | `DATE` | N | — | — | 상환 가정일 |
| `principal_amount` | `BIGINT` | N | — | — | 추가상환 원금 |
| `prepayment_fee_amount` | `BIGINT` | Y | — | — | 해약금 |
| `accrued_interest_amount` | `BIGINT` | Y | — | — | 발생 이자 (정보용, 중복 합산 금지) |
| `settlement_interest_amount` | `BIGINT` | Y | — | — | 실제 별도 정산 이자 |
| `other_settlement_amount` | `BIGINT` | Y | — | — | 기타 별도 정산액 |
| `total_debit_amount` | `BIGINT` | Y | — | — | 총 출금액 (확인된 경우) |
| `comparison_end_date` | `DATE` | Y | — | — | 동일 비교 종료일 |
| `comparison_interest_amount` | `BIGINT` | Y | — | — | 견적 출처 제공 시 비교 이자; 미제공 null |
| `quote_as_of` | `TIMESTAMPTZ` | N | — | — | 견적 기준시각 |
| `quote_valid_until` | `TIMESTAMPTZ` | Y | — | — | 유효기한 |
| `quote_source` | `VARCHAR(32)` | N | — | — | MOCK_BANK (MVP) |
| `verification_status` | `VARCHAR(32)` | N | — | — | MOCK_CONFIRMED PARTIAL UNKNOWN |
| `assumptions_json` | `JSONB` | Y | — | — | 대출 잔액/적용 조건/변경 전제 및 확인 필요값 |

**제약조건**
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

## 카드

### `card` · P0

고객 카드. 카드번호 대신 토큰, 결제계좌는 본인 확인 시만 FK.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 조회 근거 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 카드사 |
| `source_card_key` | `VARCHAR(128)` | N | — | — | 원본 카드 식별 가명키 |
| `card_number_masked` | `VARCHAR(100)` | Y | — | — | 화면 표시용 마스킹 번호 |
| `card_name` | `VARCHAR(100)` | Y | — | — | 상품명 |
| `card_type` | `VARCHAR(32)` | N | — | — | CREDIT DEBIT UNKNOWN |
| `raw_card_status` | `VARCHAR(64)` | Y | — | — | 원본 카드 상태 |
| `settlement_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 신용 결제계좌 |
| `check_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 체크 출금계좌 |
| `payment_day_of_month` | `INTEGER` | Y | — | — | 결제 지정일 |
| `billing_cutoff_day` | `INTEGER` | Y | — | — | 이용기간 마감일; 명세에서 확인되지 않음 |
| `is_dormant` | `BOOLEAN` | Y | — | — | 휴면 여부 |
| `is_valid` | `BOOLEAN` | Y | — | — | 유효카드 여부 |
| `third_party_payment_account` | `BOOLEAN` | Y | — | — | 타인 결제계좌 여부 |
| `overdue_flag` | `BOOLEAN` | Y | — | — | 카드 고객 연체 플래그; 카드별로 단정하지 않음 |
| `excluded_credit_features` | `BOOLEAN` | Y | — | — | 카드론/리볼빙 이용 신호, 상세 계산 제외 |

**제약조건**
- `UNIQUE (user_id, institution_code, source_card_key)`
- `CHECK (payment_day_of_month BETWEEN 1 AND 31)`
- `CHECK (billing_cutoff_day BETWEEN 1 AND 31)`

### `card_bill` · P0

카드사·고객 단위 청구서. 복수 카드 포함 가능. 확정 청구와 예상 청구 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `sync_id` | `BIGINT` | N | FK → finance_sync.id | — | 조회 근거 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 카드사 |
| `source_bill_key` | `VARCHAR(128)` | N | — | — | 청구 순번 포함 안정 식별키 |
| `external_seqno` | `VARCHAR(64)` | Y | — | — | 원본 seqno (선택) |
| `settlement_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 확인된 출금계좌 |
| `bill_month` | `CHAR(6)` | N | — | — | 청구 기준월 YYYYMM |
| `payment_day_of_month` | `INTEGER` | Y | — | — | 지정 결제일 |
| `payment_due_date` | `DATE` | Y | — | — | 실제/예정 출금일; 날짜 출처에 따름 |
| `period_start` | `DATE` | Y | — | — | 이용기간 시작 (모의/확인) |
| `period_end` | `DATE` | Y | — | — | 이용기간 종료 (모의/확인) |
| `confirmed_amount` | `BIGINT` | Y | — | — | 확정 청구액, 부호 가능 |
| `estimated_amount` | `BIGINT` | Y | — | — | 예상 청구액; 확정과 중복 사용 금지 |
| `principal_amount` | `BIGINT` | Y | — | — | 청구 원금 |
| `fee_amount` | `BIGINT` | Y | — | — | 청구 수수료 |
| `paid_amount` | `BIGINT` | Y | — | — | 확인된 누적 납부액 |
| `unpaid_amount` | `BIGINT` | Y | — | — | 확인된 미납액 (미확인 null) |
| `status` | `VARCHAR(32)` | N | — | — | ESTIMATED CONFIRMED PARTIALLY_PAID PAID UNKNOWN |
| `as_of` | `TIMESTAMPTZ` | N | — | — | 청구 기준시각 |
| `unpaid_in_confirmed_amount` | `BOOLEAN` | Y | — | — | 확정 청구액에 미납액이 포함되었는지; 미확인 NULL |

**제약조건**
- `UNIQUE (user_id, institution_code, source_bill_key)`
- `CHECK (payment_day_of_month BETWEEN 1 AND 31)`
- `CHECK (period_end >= period_start)`
- `CHECK (paid_amount >= 0)`
- `CHECK (unpaid_amount >= 0)`

### `card_usage` · P0

카드 승인·취소 원거래. 원 구매액을 할부 청구액과 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `card_id` | `BIGINT` | N | FK → card.id | — | 카드 |
| `sync_id` | `BIGINT` | N | FK → finance_sync.id | — | 조회 근거 |
| `source_row_key` | `VARCHAR(128)` | N | — | — | 안정 내부 정규화 키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | — | 원본 거래/승인번호; 제공 미확인 가능 |
| `dedup_status` | `VARCHAR(32)` | N | — | — | CONFIRMED AMBIGUOUS DUPLICATE |
| `approval_date` | `DATE` | N | — | — | 승인일 |
| `approval_at` | `TIMESTAMPTZ` | Y | — | — | 승인 시각 |
| `canceled_date` | `DATE` | Y | — | — | 취소일; 원본이 날짜만 제공하면 시각은 null |
| `canceled_at` | `TIMESTAMPTZ` | Y | — | — | 취소 시각 |
| `amount` | `BIGINT` | N | — | — | 승인금액 절댓값 |
| `raw_sales_type` | `VARCHAR(64)` | Y | — | — | 원본 매출 구분 |
| `status` | `VARCHAR(32)` | N | — | — | APPROVED CANCELLED CORRECTED UNKNOWN |
| `installment_count` | `INTEGER` | Y | — | — | 전체 할부회차; 원본 미제공 시 null |
| `category` | `VARCHAR(32)` | N | — | — | 백엔드 분류 |
| `classification_status` | `VARCHAR(32)` | N | — | — | CONFIRMED CANDIDATE NEEDS_CONFIRMATION UNKNOWN |
| `consumption_included` | `BOOLEAN` | Y | — | — | 소비 분석 포함 여부 |
| `reversal_of_id` | `BIGINT` | Y | FK → card_usage.id | — | 확인된 취소 원거래 |
| `merchant_token` | `VARCHAR(128)` | Y | — | — | 반복 거래 식별용 가명 가맹점 키 |
| `unbilled_amount` | `BIGINT` | Y | — | — | 미청구 잔액; 미확인 NULL |
| `expected_payment_date` | `DATE` | Y | — | — | 미청구분 예상 결제일 |

**제약조건**
- `UNIQUE (card_id, source_row_key)`
- `CHECK (amount >= 0)`
- `CHECK (installment_count >= 0)`
- `CHECK (unbilled_amount >= 0)`

### `card_bill_line` · P0

청구 상세/할부 회차. 한 구매가 여러 청구서에 포함 가능.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `bill_id` | `BIGINT` | N | FK → card_bill.id | — | 청구서 |
| `card_id` | `BIGINT` | N | FK → card.id | — | 청구 상세의 카드 |
| `card_usage_id` | `BIGINT` | Y | FK → card_usage.id | — | 확인된 원 승인 거래; 미매칭 null |
| `source_row_key` | `VARCHAR(128)` | N | — | — | 청구서 내 상세 정규화 키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | — | 원본 trans_no |
| `used_date` | `DATE` | Y | — | — | 원 사용일 |
| `used_at` | `TIMESTAMPTZ` | Y | — | — | 원 사용시각 |
| `reported_paid_amount` | `BIGINT` | Y | — | — | 원본 paid_amt; 음수 취소 가능 |
| `credit_fee_amount` | `BIGINT` | Y | — | — | 원본 credit_fee_amt |
| `billed_principal_amount` | `BIGINT` | Y | — | — | 실제 회차 청구 원금이 확인될 때만 |
| `billed_total_amount` | `BIGINT` | Y | — | — | 실제 회차 청구액이 확인될 때만 |
| `product_type_code` | `VARCHAR(64)` | N | — | — | 원본 prod_type |
| `installment_total` | `INTEGER` | Y | — | — | 전체 회차 |
| `installment_current` | `INTEGER` | Y | — | — | 현재 회차 |
| `remaining_principal` | `BIGINT` | Y | — | — | 할부 결제 후 잔액 |
| `match_status` | `VARCHAR(32)` | N | — | — | MATCHED UNMATCHED AMBIGUOUS |
| `excluded_from_strategy` | `BOOLEAN` | N | — | — | 카드론/리볼빙 상세 전략 제외 |

**제약조건**
- `UNIQUE (bill_id, source_row_key)`
- `CHECK (installment_total > 0)`
- `CHECK (installment_current > 0)`
- `CHECK (installment_current <= installment_total)`
- `CHECK (remaining_principal >= 0)`

## 증권

### `securities_account` · P0

증권계좌의 순수 현금 예수금. CMA/MMF 보유 상품 중복 제외.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 조회 근거 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 증권사 |
| `source_account_key` | `VARCHAR(128)` | N | — | — | 가명 계좌 키 |
| `account_type` | `VARCHAR(64)` | Y | — | — | 계좌 유형 |
| `is_cma` | `BOOLEAN` | Y | — | — | CMA 포함 여부 |
| `is_account_link` | `BOOLEAN` | Y | — | — | 은행예수금 방식 여부 |
| `linked_bank_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 검증된 연계은행 계좌 |
| `cash_balance` | `BIGINT` | Y | — | — | 순수 예수금 (음수 가능) |
| `withdrawable_amount` | `BIGINT` | Y | — | — | 출금가능액 |
| `credit_loan_amount` | `BIGINT` | Y | — | — | 신용융자; 상세 상환 전략 제외 |
| `mortgage_amount` | `BIGINT` | Y | — | — | 담보 대출; 상세 전략 제외 |
| `base_date` | `DATE` | Y | — | — | 금투-002 기준일 |
| `valuation_at` | `TIMESTAMPTZ` | Y | — | — | 조회시각 |
| `currency_code` | `CHAR(3)` | N | — | — | MVP KRW |

**제약조건**
- `UNIQUE (user_id, institution_code, source_account_key)`
- `CHECK (currency_code = 'KRW')`

### `securities_holding` · P0

증권 보유자산 평가액. 투자 배분 방향용; 개별 매수 미구현.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `account_id` | `BIGINT` | N | FK → securities_account.id | — | 증권 계좌 |
| `sync_id` | `BIGINT` | N | FK → finance_sync.id | — | 조회 근거 |
| `applied_terms_id` | `BIGINT` | Y | FK → product_terms.id | — | 펀드 약정 연결 가능 |
| `source_holding_key` | `VARCHAR(128)` | N | — | — | 종목·계좌·포지션 등 안정 키 |
| `product_code` | `VARCHAR(64)` | N | — | — | 원본 상품/종목 코드 |
| `product_name` | `VARCHAR(100)` | N | — | — | 종목명 |
| `product_type` | `VARCHAR(64)` | N | — | — | 상품 종류 코드 |
| `product_type_detail` | `VARCHAR(100)` | Y | — | — | CMA/MMF/ETF/펀드 등 |
| `exchange_code` | `VARCHAR(64)` | Y | — | — | 거래소 코드 |
| `credit_type` | `VARCHAR(64)` | Y | — | — | 신용구분 코드 |
| `position_type` | `VARCHAR(64)` | Y | — | — | 포지션 구분 |
| `holding_quantity` | `NUMERIC(30,8)` | Y | — | — | 보유수량 |
| `quantity_unit` | `VARCHAR(100)` | Y | — | — | 수량 단위 |
| `acquisition_amount` | `BIGINT` | Y | — | — | 매입금액 |
| `valuation_amount` | `BIGINT` | Y | — | — | 평가액 |
| `base_date` | `DATE` | N | — | — | 금투-004 기준일 |
| `valuation_at` | `TIMESTAMPTZ` | Y | — | — | 평가 시각 |
| `is_execution` | `BOOLEAN` | Y | — | — | 체결 기준 여부 |
| `asset_class` | `VARCHAR(32)` | N | — | — | 구버전 STABLE/RISK/UNKNOWN 보존용; 새 점수 산출에 사용하지 않음. |
| `classification_policy_version` | `VARCHAR(64)` | Y | — | — | 자산분류 정책 버전 |
| `risk_grade` | `INTEGER` | Y | — | — | 확인된 위험등급 |
| `risk_grade_source` | `VARCHAR(100)` | Y | — | — | 운용사/판매사 출처 |
| `principal_guaranteed` | `BOOLEAN` | Y | — | — | 원금 보장 여부; 안정 중심과 별개 |
| `score_evidence_id` | `BIGINT` | Y | FK → product_score_evidence.id | — | 해당 종목·기준일에 확인한 점수 근거; 미확인 NULL |
| `historical_return_ratio` | `NUMERIC(16,8)` | Y | — | — | 과거 수익률 비율; 미래 확정 수익 아님 |

**제약조건**
- `UNIQUE (account_id, source_holding_key)`
- `CHECK (asset_class IN ('STABLE', 'RISK', 'UNKNOWN'))`

### `securities_transaction` · P1

증권 거래 확인용. 은행→증권 이체를 실제 투자 체결로 오인 방지.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `account_id` | `BIGINT` | N | FK → securities_account.id | — | 증권 계좌 |
| `sync_id` | `BIGINT` | N | FK → finance_sync.id | — | 조회 근거 |
| `source_row_key` | `VARCHAR(128)` | N | — | — | 정규화 거래키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | — | 원본 거래번호 |
| `bank_transaction_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 확인된 이체 연결 |
| `product_code` | `VARCHAR(64)` | Y | — | — | 종목코드 |
| `trans_date` | `DATE` | N | — | — | 거래일 |
| `trans_at` | `TIMESTAMPTZ` | Y | — | — | 거래시각 |
| `trans_type` | `VARCHAR(64)` | N | — | — | 원본 유형 코드 |
| `trans_type_detail` | `VARCHAR(100)` | Y | — | — | 거래 상세 |
| `quantity` | `NUMERIC(30,8)` | Y | — | — | 거래 수량 |
| `quantity_unit` | `VARCHAR(100)` | Y | — | — | 수량 단위 |
| `unit_price` | `NUMERIC(30,8)` | Y | — | — | 거래 단가 |
| `amount` | `BIGINT` | Y | — | — | 거래금액 |
| `settlement_amount` | `BIGINT` | Y | — | — | 정산금액 |
| `balance_after` | `BIGINT` | Y | — | — | 거래 후 예수금 |
| `status` | `VARCHAR(32)` | N | — | — | COMPLETED CANCELLED UNKNOWN |

**제약조건**
- `UNIQUE (account_id, source_row_key)`

## 예정 지출·중복 매칭

### `planned_cashflow` · P0

다음 급여일까지의 예정 출금 건. 원천 일정과 단일 대응, 예약액은 allocation_item에서 조회.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `payment_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 출금 계좌 |
| `expense_schedule_id` | `BIGINT` | Y | FK → expense_schedule.id | — | 고객 지출 원천 |
| `auto_transfer_id` | `BIGINT` | Y | FK → auto_transfer.id | — | 자동이체 원천 |
| `loan_schedule_id` | `BIGINT` | Y | FK → loan_schedule.id | — | 정기 대출 회차 원천 |
| `card_bill_id` | `BIGINT` | Y | FK → card_bill.id | — | 카드 청구 원천 |
| `savings_contract_id` | `BIGINT` | Y | FK → savings_contract.id | — | 적금 대상 (자동이체와 함께 가능) |
| `source_kind` | `VARCHAR(32)` | N | — | — | EXPENSE AUTO_TRANSFER LOAN CARD SAVINGS OTHER |
| `occurrence_key` | `VARCHAR(128)` | N | — | — | 동일 의무/일정의 내부 고유키 |
| `scheduled_date` | `DATE` | N | — | — | 지정일 |
| `expected_processing_date` | `DATE` | Y | — | — | 예상 처리일 (가정/확인) |
| `processed_at` | `TIMESTAMPTZ` | Y | — | — | 실제 처리시각 |
| `change_deadline` | `TIMESTAMPTZ` | Y | — | — | 변경 마감; 확인 시 |
| `amount` | `BIGINT` | Y | — | — | 예정 총액 |
| `status` | `VARCHAR(32)` | N | — | — | SCHEDULED PARTIALLY_PAID PAID CANCELLED FAILED UNKNOWN |
| `certainty` | `VARCHAR(32)` | N | — | — | CONFIRMED ESTIMATED UNKNOWN |
| `source_type` | `VARCHAR(32)` | N | — | — | USER_INPUT MOCK DERIVED |
| `matched_transaction_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 실제 출금 확인 (단일 연결; 분할은 transaction_match) |
| `retry_status` | `VARCHAR(32)` | Y | — | — | 재처리 상태 |
| `direction` | `VARCHAR(8)` | N | — | 'OUT' | OUT 예정 출금 / IN 확정 가용 유입 |

**제약조건**
- `UNIQUE (user_id, occurrence_key)`
- `CHECK (amount >= 0)`
- `CHECK (num_nonnulls(expense_schedule_id, auto_transfer_id, loan_schedule_id, card_bill_id) <= 1)`
- `CHECK (source_kind IN ('EXPENSE','AUTO_TRANSFER','LOAN','CARD','SAVINGS','SAVINGS_MATURITY','OTHER'))`
- `CHECK ((source_kind = 'EXPENSE' AND expense_schedule_id IS NOT NULL) OR (source_kind = 'AUTO_TRANSFER' AND auto_transfer_id IS NOT NULL) OR (source_kind = 'LOAN' AND loan_schedule_id IS NOT NULL) OR (source_kind = 'CARD' AND card_bill_id IS NOT NULL) OR (source_kind IN ('SAVINGS','SAVINGS_MATURITY') AND savings_contract_id IS NOT NULL) OR source_kind = 'OTHER')`
- `CHECK (direction IN ('IN','OUT'))`
- `CHECK (source_kind <> 'SAVINGS_MATURITY' OR direction = 'IN')`

### `transaction_match` · P0

중복/결제/취소/내부이체 연결. 금액 배분이 필요한 다대다 관계.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `bank_transaction_id` | `BIGINT` | N | FK → bank_transaction.id | — | 기준 은행 거래 |
| `other_bank_transaction_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 상대 은행 거래 |
| `card_usage_id` | `BIGINT` | Y | FK → card_usage.id | — | 체크/승인 거래 |
| `card_bill_id` | `BIGINT` | Y | FK → card_bill.id | — | 신용카드 청구서 |
| `loan_repayment_id` | `BIGINT` | Y | FK → loan_repayment.id | — | 대출 상환 거래 |
| `savings_deposit_id` | `BIGINT` | Y | FK → savings_deposit.id | — | 적금 거래 |
| `securities_transaction_id` | `BIGINT` | Y | FK → securities_transaction.id | — | 증권 거래 (P1) |
| `planned_cashflow_id` | `BIGINT` | Y | FK → planned_cashflow.id | — | 예정 출금 건 |
| `match_type` | `VARCHAR(32)` | N | — | — | INTERNAL_TRANSFER CARD_SETTLEMENT DEBIT_CARD LOAN_PAYMENT SAVING_PAYMENT SECURITIES_TRANSFER SCHEDULE_PAYMENT |
| `matched_amount` | `BIGINT` | Y | — | — | 확인된 연결 금액 |
| `match_status` | `VARCHAR(32)` | N | — | — | CONFIRMED CANDIDATE REJECTED AMBIGUOUS |
| `matched_at` | `TIMESTAMPTZ` | N | — | — | 판정 시각 |

**제약조건**
- `CHECK (num_nonnulls(other_bank_transaction_id,card_usage_id,card_bill_id,loan_repayment_id,savings_deposit_id,securities_transaction_id,planned_cashflow_id) = 1)`
- `CHECK (other_bank_transaction_id <> bank_transaction_id)`
- `CHECK (matched_amount >= 0)`

### `fund_reservation` · P0

기존 목적성 확보금. 실제 계좌 재원 및 예정 납부와 연결. 이전 확정 배분 항목과 중복 등록하지 않음.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `account_id` | `BIGINT` | N | FK → bank_account.id | — | 실제 확보 계좌 |
| `planned_cashflow_id` | `BIGINT` | Y | FK → planned_cashflow.id | — | 예정 납부 대상 |
| `reservation_key` | `VARCHAR(128)` | N | — | — | 원천 고유 키 |
| `purpose` | `VARCHAR(32)` | N | — | — | LIVING / EXTRA_CASH / DEBT / SAVING / OTHER |
| `reserved_amount` | `BIGINT` | N | — | — | 확보 원금 |
| `remaining_amount` | `BIGINT` | Y | — | — | 미사용 확보금; 미확인 NULL |
| `status` | `VARCHAR(32)` | N | — | — | ACTIVE / RELEASED / USED / UNKNOWN |
| `source_type` | `VARCHAR(32)` | N | — | — | CUSTOMER_CONFIRMED / MOCK_BANK / UNKNOWN |
| `evidence_json` | `JSONB` | Y | — | — | 마스킹한 계좌·일정 확인 근거 |
| `as_of` | `TIMESTAMPTZ` | N | — | — | 확인 시각 |

**제약조건**
- `UNIQUE (user_id, reservation_key)`
- `CHECK (reserved_amount >= 0)`
- `CHECK (remaining_amount BETWEEN 0 AND reserved_amount)`
- `CHECK (purpose IN ('LIVING','EXTRA_CASH','DEBT','SAVING','OTHER'))`
- `CHECK (status IN ('ACTIVE','RELEASED','USED','UNKNOWN'))`
- `CHECK (source_type IN ('CUSTOMER_CONFIRMED','MOCK_BANK','UNKNOWN'))`
- `CHECK (status <> 'ACTIVE' OR remaining_amount IS NOT NULL)`

## 분석·확정·실행

### `allocation_plan` · P0

확인된 급여 거래 1건당 배분 계획. 최초 고객 선택 원안과 수정·확정안을 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `deposit_txn_id` | `BIGINT` | N | FK → bank_transaction.id | — | 확인된 SALARY 거래 |
| `deposit_amount` | `BIGINT` | N | — | — | 급여 입금액 스냅샷 |
| `principal_amount` | `BIGINT` | N | — | — | 이번 신규 배분 원금. 실제 입금액 및 최신 가용재원 이하. 제외한 월급은 자유재원에 한 번만 반영. |
| `this_payday` | `DATE` | N | — | — | 급여일 |
| `next_payday` | `DATE` | N | — | — | 다음 급여일 |
| `status` | `VARCHAR(32)` | N | — | — | DRAFT NEEDS_INPUT READY_FOR_CONFIRMATION INSUFFICIENT_FUNDS BLOCKED CONFIRMED PARTIALLY_EXECUTED COMPLETED CANCELLED |
| `confirmed_run_id` | `BIGINT` | Y | FK → analysis_run.id | — | 확정 근거 분석 |
| `initial_proposal_json` | `JSONB` | Y | — | — | 고객이 최초 선택한 불변 원안(마스킹); 반복 수정에도 덮어쓰지 않음. |
| `confirmed_at` | `TIMESTAMPTZ` | Y | — | — | 고객 확정 시각 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 생성 시각 |
| `updated_at` | `TIMESTAMPTZ` | N | — | — | 갱신 시각 |
| `lock_version` | `INTEGER` | N | — | — | 낙관적 락 버전 |
| `selected_candidate_id` | `BIGINT` | Y | FK → allocation_candidate.id | — | 최초 선택한 성향별 최종 후보 |
| `selected_at` | `TIMESTAMPTZ` | Y | — | — | 최초 선택 시각 |
| `current_edit_json` | `JSONB` | Y | — | — | 현재 고객 수정안 및 검증 비교 결과; 확정 항목과 구분 |

**제약조건**
- `UNIQUE (deposit_txn_id)`
- `CHECK (deposit_amount > 0 AND principal_amount > 0 AND principal_amount <= deposit_amount)`
- `CHECK (next_payday > this_payday)`
- `CHECK (lock_version >= 0)`
- `CHECK (status NOT IN ('CONFIRMED','PARTIALLY_EXECUTED','COMPLETED') OR (confirmed_run_id IS NOT NULL AND confirmed_at IS NOT NULL))`
- `CHECK (status IN ('DRAFT', 'NEEDS_INPUT', 'READY_FOR_CONFIRMATION', 'INSUFFICIENT_FUNDS', 'BLOCKED', 'CONFIRMED', 'PARTIALLY_EXECUTED', 'COMPLETED', 'CANCELLED'))`
- `FOREIGN KEY (id, confirmed_run_id) REFERENCES analysis_run (plan_id, id) DEFERRABLE INITIALLY DEFERRED`
- `CHECK ((selected_candidate_id IS NULL AND selected_at IS NULL) OR (selected_candidate_id IS NOT NULL AND selected_at IS NOT NULL AND initial_proposal_json IS NOT NULL))`
- `FOREIGN KEY (id, selected_candidate_id) REFERENCES allocation_candidate (plan_id, id) DEFERRABLE INITIALLY DEFERRED`

### `analysis_run` · P0

분석 기준시점·자료 revision·단계·현재 실행. 공통 fact_pack 및 검증 계산 결과를 구조화해 저장.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `plan_id` | `BIGINT` | N | FK → allocation_plan.id | — | 배분 계획 |
| `revision` | `INTEGER` | N | — | — | 분석 revision |
| `mode` | `VARCHAR(32)` | N | — | — | INITIAL REANALYSIS USER_EDIT EXECUTION_RECHECK |
| `parent_run_id` | `BIGINT` | Y | FK → analysis_run.id | — | 직전 분석 |
| `data_as_of` | `TIMESTAMPTZ` | N | — | — | 모든 AI 공통 기준시점 |
| `comparison_end_date` | `DATE` | N | — | — | 금융효과 공통 비교 종료일 |
| `input_snapshot_json` | `JSONB` | Y | — | — | 마스킹된 입력·조회 상태·3개 급여주기·자산 정책 및 ID |
| `user_edit_json` | `JSONB` | Y | — | — | 수정 요청 금액·일자·기존안 참조 |
| `prompt_version` | `VARCHAR(64)` | N | — | — | 프롬프트 버전 |
| `architecture` | `VARCHAR(32)` | N | — | — | PERSONAS = 공통 분석+세 캐릭터. SPECIALISTS/SINGLE은 구버전·비교 실험용; 별도 총괄 없음. |
| `status` | `VARCHAR(32)` | N | — | — | RUNNING SUCCESS NEEDS_INPUT NEEDS_REANALYSIS BLOCKED FAILED |
| `validation_status` | `VARCHAR(32)` | N | — | — | NOT_INDEPENDENTLY_VERIFIED |
| `is_current` | `BOOLEAN` | N | — | — | 현재 분석 여부 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 분석 시작 시각 |
| `completed_at` | `TIMESTAMPTZ` | Y | — | — | 종료 시각 |
| `snapshot_key` | `VARCHAR(128)` | Y | — | — | 동일 기준시각 자료 가명 ID |
| `fact_pack_version` | `INTEGER` | Y | — | — | 공통 자료 버전 |
| `fact_pack_json` | `JSONB` | Y | — | — | cashflow/debt/saving_investment의 fact_pack: optional_budget_krw, baseline_cash_need_krw, mandatory_obligations, earmarks, options, constraints, target_score, forecast_scenarios, evidence |
| `stage` | `VARCHAR(32)` | Y | — | — | ANALYZE / PREPARE / RESPOND / FINALIZE / COMPARE / USER_EDIT / EXECUTION_RECHECK / COMPLETE |
| `calculation_policy_version` | `VARCHAR(64)` | Y | — | — | 예측·검증 계산 정책 버전 |
| `calculation_state_json` | `JSONB` | Y | — | — | 요청 ID·요청 금액/일자·scenario ID·검증 결과·근거·상태·버전; 미완료 계산은 verified 금지 |
| `validation_summary_json` | `JSONB` | Y | — | — | 업무 검증 결과·오류·조건; 독립 금융 검산 PASS와 구분 |

**제약조건**
- `UNIQUE (plan_id, revision)`
- `UNIQUE (plan_id, id)`
- `CHECK (revision > 0)`
- `CHECK (mode IN ('INITIAL', 'REANALYSIS', 'USER_EDIT', 'EXECUTION_RECHECK'))`
- `CHECK (architecture IN ('SPECIALISTS', 'SINGLE', 'PERSONAS'))`
- `CHECK (validation_status = 'NOT_INDEPENDENTLY_VERIFIED')`
- `CHECK (status IN ('RUNNING','SUCCESS','NEEDS_INPUT','NEEDS_CALCULATION','NEEDS_REANALYSIS','BLOCKED','FAILED'))`
- `CHECK (status NOT IN ('SUCCESS','NEEDS_INPUT','NEEDS_REANALYSIS') OR input_snapshot_json IS NOT NULL)`
- `UNIQUE (id, fact_pack_version)`
- `CHECK (fact_pack_version > 0)`
- `CHECK (stage IN ('ANALYZE','PREPARE','RESPOND','FINALIZE','COMPARE','USER_EDIT','EXECUTION_RECHECK','COMPLETE'))`
- `CHECK (fact_pack_json IS NULL OR (fact_pack_version IS NOT NULL AND snapshot_key IS NOT NULL AND jsonb_typeof(fact_pack_json) = 'object'))`

### `ai_analysis` · P0

공통 분석·캐릭터별 단계 호출 결과. 공개용 요약과 내부 처리용 구조화 결과 분리; 추론 전문 저장 금지.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `run_id` | `BIGINT` | N | FK → analysis_run.id | — | 공통 실행 |
| `agent_type` | `VARCHAR(32)` | N | — | — | COMMON / PUDDING / WIBI / DUJI; 기존 역할은 LEGACY에서만 호환. |
| `attempt_no` | `INTEGER` | N | — | — | 동일 역할 호출 순서 |
| `model_name` | `VARCHAR(100)` | Y | — | — | 사용 모델 |
| `status` | `VARCHAR(32)` | N | — | — | SUCCESS NOT_APPLICABLE NEEDS_INPUT NEEDS_REANALYSIS BLOCKED FAILED |
| `result_json` | `JSONB` | Y | — | — | 단계별 마스킹된 구조화 결과; PREPARE interpretation/priority_order/preferred_candidate_id/candidates/review_triggers/open_issues; private_answers 다른 캐릭터 전송 금지. |
| `error_code` | `VARCHAR(64)` | Y | — | — | 실패 코드 (원문 로그 금지) |
| `one_line_reason` | `TEXT` | Y | — | — | 간략 근거 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 호출 시각 |
| `phase` | `VARCHAR(32)` | N | — | 'LEGACY' | ANALYZE / PREPARE / RESPOND / FINALIZE / USER_EDIT / EXECUTION_RECHECK / LEGACY |
| `fact_pack_version` | `INTEGER` | Y | — | — | 호출이 참조한 자료 버전 |
| `public_result_json` | `JSONB` | Y | — | — | 고객 공개 결론·근거·장단점; 비공개 원문 제외 |

**제약조건**
- `UNIQUE (run_id, agent_type, phase, attempt_no)`
- `CHECK (attempt_no > 0)`
- `CHECK (status IN ('SUCCESS','NOT_APPLICABLE','NEEDS_INPUT','NEEDS_CALCULATION','NEEDS_REANALYSIS','BLOCKED','FAILED'))`
- `CHECK (phase IN ('ANALYZE','PREPARE','RESPOND','FINALIZE','USER_EDIT','EXECUTION_RECHECK','LEGACY'))`
- `CHECK (phase = 'LEGACY' OR ((agent_type = 'COMMON' AND phase IN ('ANALYZE','USER_EDIT','EXECUTION_RECHECK')) OR (agent_type IN ('PUDDING','WIBI','DUJI') AND phase IN ('PREPARE','RESPOND','FINALIZE'))))`
- `CHECK (fact_pack_version > 0)`
- `FOREIGN KEY (run_id, fact_pack_version) REFERENCES analysis_run (id, fact_pack_version)`

### `ai_question` · P0

공통 분석/캐릭터 준비 중 한 논점씩 질문. 사실·공통 조건과 캐릭터 개인 선호·조건 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `run_id` | `BIGINT` | N | FK → analysis_run.id | — | 질문 발생 분석 |
| `plan_id` | `BIGINT` | N | FK → allocation_plan.id | — | 계획; 이전 답변 재사용 기준 |
| `asked_by` | `VARCHAR(32)` | N | — | — | 질문 역할 |
| `question_key` | `VARCHAR(128)` | N | — | — | 의미 기준 중복 질문 방지 키 |
| `question_text` | `TEXT` | N | — | — | 비식별 질문 |
| `answer_json` | `JSONB` | Y | — | — | 마스킹된 답변; 로컬 원문은 해당 캐릭터만 전달. 공개 카드에 필요한 전제만 노출. |
| `status` | `VARCHAR(32)` | N | — | — | OPEN ANSWERED SKIPPED UNKNOWN |
| `asked_at` | `TIMESTAMPTZ` | N | — | — | 질문 생성 시각 |
| `answered_at` | `TIMESTAMPTZ` | Y | — | — | 답변 시각 |
| `phase` | `VARCHAR(32)` | N | — | 'LEGACY' | ANALYZE / PREPARE / LEGACY |
| `answer_scope` | `VARCHAR(32)` | Y | — | — | FACT / GLOBAL_CONSTRAINT / LOCAL_PREFERENCE / LOCAL_CONDITION |
| `owner_agent` | `VARCHAR(32)` | Y | — | — | 로컬 답변 소유 캐릭터; 공통 답변 NULL |
| `options_json` | `JSONB` | Y | — | — | 선택지·직접 입력·스킵 |
| `affects_json` | `JSONB` | Y | — | — | 답변으로 달라지는 금액·일정·전제 |
| `applied_fact_version` | `INTEGER` | Y | — | — | 공통 답변 반영 자료 버전; 새 revision 연결 검증 |

**제약조건**
- `UNIQUE (plan_id, question_key)`
- `CHECK (status IN ('OPEN', 'ANSWERED', 'SKIPPED', 'UNKNOWN'))`
- `FOREIGN KEY (plan_id, run_id) REFERENCES analysis_run (plan_id, id)`
- `CHECK (phase IN ('ANALYZE','PREPARE','LEGACY'))`
- `CHECK (phase = 'LEGACY' OR (answer_scope IS NOT NULL AND ((phase = 'ANALYZE' AND asked_by = 'COMMON' AND answer_scope IN ('FACT','GLOBAL_CONSTRAINT')) OR (phase = 'PREPARE' AND asked_by IN ('PUDDING','WIBI','DUJI')))))`
- `CHECK (answer_scope IS NULL OR ((answer_scope IN ('FACT','GLOBAL_CONSTRAINT') AND owner_agent IS NULL) OR (answer_scope IN ('LOCAL_PREFERENCE','LOCAL_CONDITION') AND owner_agent IS NOT NULL AND owner_agent = asked_by AND owner_agent IN ('PUDDING','WIBI','DUJI'))))`
- `CHECK (applied_fact_version > 0)`

### `allocation_item` · P0

선택·승인한 하나의 계획의 실행 항목만 저장. 신규 배정액과 기존 확보 재원, 실행 총액 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `plan_id` | `BIGINT` | N | FK → allocation_plan.id | — | 확정 계획 |
| `payment_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 출금/유지 계좌 |
| `planned_cashflow_id` | `BIGINT` | Y | FK → planned_cashflow.id | — | 정기 납부/예정 지출 대상 |
| `loan_id` | `BIGINT` | Y | FK → loan.id | — | 추가 상환 대상 |
| `savings_contract_id` | `BIGINT` | Y | FK → savings_contract.id | — | 추가 적금 대상 |
| `securities_account_id` | `BIGINT` | Y | FK → securities_account.id | — | 증권계좌 입금 대상; 매수 아님. |
| `quote_id` | `BIGINT` | Y | FK → loan_repayment_quote.id | — | 추가 상환 견적 |
| `category` | `VARCHAR(32)` | N | — | — | LIVING DEBT SAVING INVESTMENT CASH_HOLD |
| `purpose` | `VARCHAR(32)` | N | — | — | 기존 목적 + EXTRA_CASH_RESERVE(별도 여유금), SECURITIES_DEPOSIT(증권 입금). INVESTMENT_DIRECTION/CASH_HOLD 구버전 호환. |
| `planned_amount` | `BIGINT` | N | — | — | 이번 월급에서 신규 배정한 금액; 추가상환 신규 재원은 총출금액 중 신규 충당분. |
| `reserved_amount` | `BIGINT` | N | — | — | 이번 월급 신규 배정액 중 아직 사용하지 않은 확보액. 기존 확보금은 funding으로 구분. |
| `released_amount` | `BIGINT` | N | — | — | 미실행 중 고객 해제된 금액; 타 계획에 재사용하지 않음 |
| `execution_timing` | `VARCHAR(32)` | N | — | — | KEEP WAIT NOW |
| `scheduled_date` | `DATE` | Y | — | — | 예정 실행일 |
| `status` | `VARCHAR(32)` | N | — | — | PENDING PARTIALLY_EXECUTED EXECUTED DEFERRED FAILED CANCELLED |
| `reason` | `TEXT` | Y | — | — | 고객 확정 시 설명 |
| `effect_status` | `VARCHAR(32)` | N | — | — | CONFIRMED ESTIMATED CONDITIONAL UNKNOWN |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 확정 항목 생성 시각 |
| `execution_total_amount` | `BIGINT` | Y | — | — | 승인된 실제 실행 총액; 신규 배정액 + 해당 항목에 연결한 기존 확보금. 구버전 NULL; 생활비·여유금은 통장 유지. |

**제약조건**
- `CHECK (planned_amount >= 0)`
- `CHECK (reserved_amount >= 0)`
- `CHECK (released_amount >= 0)`
- `CHECK (reserved_amount + released_amount <= planned_amount)`
- `CHECK (category IN ('LIVING','DEBT','SAVING','INVESTMENT','CASH_HOLD','CASH_BUFFER'))`
- `CHECK (purpose IN ('LIVING_RESERVE','REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','INVESTMENT_DIRECTION','CASH_HOLD','EXTRA_CASH_RESERVE','SECURITIES_DEPOSIT'))`
- `CHECK (purpose <> 'EXTRA_REPAYMENT' OR (loan_id IS NOT NULL AND quote_id IS NOT NULL AND savings_contract_id IS NULL))`
- `CHECK (purpose <> 'SAVING_DEPOSIT' OR savings_contract_id IS NOT NULL)`
- `CHECK (purpose <> 'REQUIRED_PAYMENT' OR planned_cashflow_id IS NOT NULL)`
- `CHECK (num_nonnulls(loan_id,savings_contract_id) <= 1)`
- `CHECK (status IN ('PENDING', 'PARTIALLY_EXECUTED', 'EXECUTED', 'DEFERRED', 'FAILED', 'CANCELLED'))`
- `CHECK (execution_timing IN ('KEEP', 'WAIT', 'NOW'))`
- `CHECK (purpose <> 'INVESTMENT_DIRECTION' OR (loan_id IS NULL AND savings_contract_id IS NULL AND quote_id IS NULL))`
- `CHECK (quote_id IS NULL OR loan_id IS NOT NULL)`
- `CHECK (execution_total_amount >= planned_amount)`
- `CHECK (purpose <> 'EXTRA_CASH_RESERVE' OR (category = 'CASH_BUFFER' AND payment_account_id IS NOT NULL AND execution_timing = 'KEEP'))`
- `CHECK (purpose <> 'SECURITIES_DEPOSIT' OR (category = 'INVESTMENT' AND securities_account_id IS NOT NULL AND loan_id IS NULL AND savings_contract_id IS NULL AND quote_id IS NULL))`

### `allocation_execution` · P0

모의 실행 요청/승인/결과. 여러 번 부분 실행, 성공액만 합산.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `item_id` | `BIGINT` | N | FK → allocation_item.id | — | 확정 배분 항목 |
| `execution_kind` | `VARCHAR(32)` | N | — | — | MOCK_APPROVED: 승인 모의 실행 / OBSERVED_SETTLEMENT: 모의 원본 출금 관측 |
| `recheck_run_id` | `BIGINT` | Y | FK → analysis_run.id | — | 실행 직전 재분석 |
| `quote_id` | `BIGINT` | Y | FK → loan_repayment_quote.id | — | 실행 시 실제 모의 견적 (초기 견적과 다를 수 있음) |
| `idempotency_key` | `VARCHAR(128)` | N | — | — | 중복 요청 방지 키 |
| `requested_amount` | `BIGINT` | N | — | — | 고객 승인 요청 총액 |
| `available_amount_at_check` | `BIGINT` | Y | — | — | 실행 전 실제 출금 가능 재원 |
| `executed_amount` | `BIGINT` | Y | — | — | 실제로 성공한 모의 총 출금액(신규 및 연결된 기존 재원); 실패는 NULL. 증권 입금은 매수 완료 아님. |
| `principal_amount` | `BIGINT` | Y | — | — | 상환 원금 또는 적금 납입액 |
| `fee_amount` | `BIGINT` | Y | — | — | 실행 수수료 |
| `settlement_interest_amount` | `BIGINT` | Y | — | — | 별도 정산 이자 |
| `other_settlement_amount` | `BIGINT` | Y | — | — | 기타 비용 |
| `status` | `VARCHAR(32)` | N | — | — | PENDING EXECUTED PARTIALLY_EXECUTED DEFERRED FAILED |
| `mock_transaction_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 모의 성공 출금 거래 (있을 때) |
| `mock_result_key` | `VARCHAR(128)` | Y | — | — | 모의 실행 결과 ID |
| `approved_at` | `TIMESTAMPTZ` | Y | — | — | 고객 실행 승인 시각 |
| `checked_at` | `TIMESTAMPTZ` | Y | — | — | 잔액/조건 재확인 시각 |
| `executed_at` | `TIMESTAMPTZ` | Y | — | — | 성공 처리 시각 |
| `failure_code` | `VARCHAR(64)` | Y | — | — | 실패/보류 이유 |

**제약조건**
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

### `allocation_candidate` · P0

캐릭터별 준비 본안 1개 및 실제 선택지 존재 시 조정 후보 1~2개. 후보는 독립된 전체 월급 대안이며 합산 금지.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `plan_id` | `BIGINT` | N | FK → allocation_plan.id | — | 배분 계획 |
| `run_id` | `BIGINT` | N | FK → analysis_run.id | — | 동일 분석 실행 |
| `fact_pack_version` | `INTEGER` | N | — | — | 공통 자료 버전 |
| `agent_type` | `VARCHAR(32)` | N | — | — | PUDDING / WIBI / DUJI |
| `candidate_key` | `VARCHAR(128)` | N | — | — | 해당 run·캐릭터의 후보 ID |
| `total_amount` | `BIGINT` | N | — | — | 신규 배정 원금 합계 |
| `candidate_json` | `JSONB` | N | — | — | 항목별 신규 배정액·기존 확보재원·실행 총액·대상·일자·전제·효과·점수·근거 ID·alternative_group |
| `validation_status` | `VARCHAR(32)` | N | — | — | PENDING / VALID / INVALID / CONDITIONAL |
| `validation_json` | `JSONB` | Y | — | — | 검증 계산값 ID·오류·조건; 독립 검산과 구분 |
| `is_preferred` | `BOOLEAN` | N | — | FALSE | 회의 전 본안 |
| `is_final` | `BOOLEAN` | N | — | FALSE | 회의 후 최종 후보 |
| `final_reason` | `TEXT` | Y | — | — | 유지/변경 이유 공개 요약 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 생성 시각 |

**제약조건**
- `UNIQUE (run_id, agent_type, candidate_key)`
- `UNIQUE (plan_id, id)`
- `UNIQUE (run_id, agent_type, id)`
- `FOREIGN KEY (plan_id, run_id) REFERENCES analysis_run (plan_id, id)`
- `FOREIGN KEY (run_id, fact_pack_version) REFERENCES analysis_run (id, fact_pack_version)`
- `CHECK (agent_type IN ('PUDDING','WIBI','DUJI'))`
- `CHECK (fact_pack_version > 0)`
- `CHECK (total_amount > 0)`
- `CHECK (jsonb_typeof(candidate_json) = 'object')`
- `CHECK (validation_status IN ('PENDING','VALID','INVALID','CONDITIONAL'))`
- `CHECK (NOT is_final OR (validation_status = 'VALID' AND final_reason IS NOT NULL))`

### `ai_meeting_message` · P0

공개 입장·상호 검토·최종 입장. 공개 발언 순서와 응답 대상 및 검증된 자기 후보를 연결. 비공개 답변과 내부 추론 제외.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `run_id` | `BIGINT` | N | FK → analysis_run.id | — | 회의 실행 |
| `fact_pack_version` | `INTEGER` | N | — | — | 자료 버전 |
| `agent_type` | `VARCHAR(32)` | N | — | — | PUDDING / WIBI / DUJI |
| `phase` | `VARCHAR(32)` | N | — | — | OPENING / RESPONSE / FINAL |
| `sequence_no` | `INTEGER` | N | — | — | 공개 순번 |
| `reply_to_message_id` | `BIGINT` | Y | FK → ai_meeting_message.id | — | 이전 공개 발언 ID |
| `candidate_id` | `BIGINT` | Y | FK → allocation_candidate.id | — | 언급한 검증된 자기 후보 |
| `message_text` | `TEXT` | N | — | — | 공개 결론·근거·쟁점·장단점 |
| `evidence_refs_json` | `JSONB` | Y | — | — | 공개 가능한 근거 ID |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 생성 시각 |

**제약조건**
- `UNIQUE (run_id, sequence_no)`
- `UNIQUE (run_id, id)`
- `FOREIGN KEY (run_id, fact_pack_version) REFERENCES analysis_run (id, fact_pack_version)`
- `FOREIGN KEY (run_id, reply_to_message_id) REFERENCES ai_meeting_message (run_id, id)`
- `FOREIGN KEY (run_id, agent_type, candidate_id) REFERENCES allocation_candidate (run_id, agent_type, id)`
- `CHECK (agent_type IN ('PUDDING','WIBI','DUJI'))`
- `CHECK (phase IN ('OPENING','RESPONSE','FINAL'))`
- `CHECK (sequence_no > 0)`
- `CHECK (reply_to_message_id <> id)`

### `allocation_item_funding` · P0

확정 항목이 사용하는 이전 확보금의 원천 연결. 신규 배정액과 별도이며, 원천별 사용 합계를 동시성 제어로 검사.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `item_id` | `BIGINT` | N | FK → allocation_item.id | — | 이번 확정 배분 항목 |
| `reservation_id` | `BIGINT` | Y | FK → fund_reservation.id | — | 외부/기존 고객 확인 확보금 |
| `source_item_id` | `BIGINT` | Y | FK → allocation_item.id | — | 이전 확정 계획의 미사용 확보 항목 |
| `amount` | `BIGINT` | N | — | — | 연결한 기존 확보 재원 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 연결 시각 |

**제약조건**
- `CHECK (num_nonnulls(reservation_id, source_item_id) = 1)`
- `CHECK (source_item_id <> item_id)`
- `CHECK (amount > 0)`

## 인덱스

- `CREATE UNIQUE INDEX ux_analysis_current ON analysis_run (plan_id) WHERE is_current;`
- `CREATE INDEX ix_bank_txn_date ON bank_transaction (account_id, trans_date);`
- `CREATE INDEX ix_sync_scope ON finance_sync (user_id, scope, scope_key, requested_at DESC);`
- `CREATE INDEX ix_card_bill_due ON card_bill (user_id, payment_due_date);`
- `CREATE INDEX ix_cashflow_due ON planned_cashflow (user_id, expected_processing_date, scheduled_date);`
- `CREATE INDEX ix_saving_deposit_date ON savings_deposit (contract_id, transaction_date);`
- `CREATE INDEX ix_loan_schedule_due ON loan_schedule (loan_id, due_date);`
- `CREATE INDEX ix_quote_candidates ON loan_repayment_quote (loan_id, execution_date, principal_amount, quote_as_of DESC);`
- `CREATE INDEX ix_execution_item ON allocation_execution (item_id, status);`
- `CREATE UNIQUE INDEX ux_candidate_preferred ON allocation_candidate (run_id, agent_type) WHERE is_preferred;`
- `CREATE UNIQUE INDEX ux_candidate_final ON allocation_candidate (run_id, agent_type) WHERE is_final;`
- `CREATE UNIQUE INDEX ux_funding_reservation ON allocation_item_funding (item_id, reservation_id) WHERE reservation_id IS NOT NULL;`
- `CREATE UNIQUE INDEX ux_funding_source_item ON allocation_item_funding (item_id, source_item_id) WHERE source_item_id IS NOT NULL;`

## 저장·갱신·출처 기준

- 고객 및 설정: 고객 입력/동의 시 갱신; 기관 조회는 finance_sync 기준일과 상태 유지.
- 금융 원천: 모의 기관 응답; 상품 마스터/약정/점수 근거는 공식 자료 또는 명시한 시연 가정, 출처·기준일·버전 유지.
- 분석: 공통 자료 revision 변경 시 새 run; 동일 버전에서 검증된 후보만 사용. 질문·계산 결과는 필요한 데이터만 저장.
- 최초 선택 원안 불변, 현재 수정안과 승인 항목 분리. 완료 거래와 승인/미실행 기록 유지. 미선택 후보는 실제 계좌·캘린더에 반영하지 않음.
- 기존 확정 계획이 참조하는 run·후보 및 실행 근거는 보존. 미선택 분석 중간 이력의 장기 보관 기간은 팀 확인 필요.
- 서비스 검증: 동일 고객 소유권, 선택 후보가 현재 동일 run/version의 VALID 최종 후보, 필수 납부/현금/한도/견적/전제, 후보별 신규 배정 합계=원금, 기존 확보금 연결과 사용 한도, 승인과 실행의 중복 방지. SQL CHECK만으로 다중 행 합계·불변성·권한·발언 순서를 보장하지 않음.

[변경 이유·프롬프트 매핑·구현 영향](README.md)
)`

### `payday_setting` · P0

급여계좌·회사 식별·알림 및 장기 목표 자산 구성 점수. 이번 월급 선택/수정과 독립.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 소유 고객 |
| `salary_account_id` | `BIGINT` | N | FK → bank_account.id | — | 급여 계좌 |
| `company_match_token` | `VARCHAR(128)` | Y | — | — | 백엔드 급여 식별용 가명 토큰; AI 금지 |
| `payday_day_of_month` | `INTEGER` | N | — | — | 월 급여일 |
| `payday_shift_rule` | `VARCHAR(32)` | N | — | — | 휴일 이동 규칙; UNKNOWN 허용 |
| `target_stable_ratio` | `NUMERIC(12,8)` | Y | — | — | v2.0 비중 데이터 보존용. v2.1 목표 점수로 임의 변환하지 않음. |
| `target_risk_ratio` | `NUMERIC(12,8)` | Y | — | — | v2.0 비중 데이터 보존용. v2.1 목표 점수로 임의 변환하지 않음. |
| `updated_at` | `TIMESTAMPTZ` | N | — | — | 설정 수정 시각 |
| `target_asset_score` | `NUMERIC(6,4)` | Y | — | — | 고객 직접 선택 목표 점수 1~6; 미설정 NULL |
| `score_policy_version` | `VARCHAR(128)` | Y | — | — | 목표 점수 분류표 버전 |
| `salary_notification_enabled` | `BOOLEAN` | Y | — | — | 급여 알림 동의 여부; 명시 동의만 발송 |

**제약조건**
- `UNIQUE (user_id)`
- `CHECK (payday_day_of_month BETWEEN 1 AND 31)`
- `CHECK ((target_stable_ratio IS NULL AND target_risk_ratio IS NULL) OR (target_stable_ratio IS NOT NULL AND target_risk_ratio IS NOT NULL AND target_stable_ratio BETWEEN 0 AND 1 AND target_risk_ratio BETWEEN 0 AND 1 AND target_stable_ratio + target_risk_ratio = 1))`
- `CHECK (payday_shift_rule IN ('PREVIOUS_BUSINESS_DAY', 'NEXT_BUSINESS_DAY', 'CALENDAR_DAY', 'UNKNOWN'))`
- `CHECK (target_asset_score BETWEEN 1 AND 6)`
- `CHECK (target_asset_score IS NULL OR score_policy_version IS NOT NULL)`

### `finance_sync` · P0

기관·영역·조회 범위 단위 최신 조회 결과. 고객 미보유와 오류 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 소유 고객 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 조회 대상 기관 |
| `scope` | `VARCHAR(32)` | N | — | — | BANK_ACCOUNT BANK_TXN AUTO_TRANSFER LOAN LOAN_TXN SAVINGS SAVINGS_TXN CARD CARD_USAGE CARD_BILL SECURITIES SECURITIES_HOLDING SECURITIES_TXN 등 |
| `scope_key` | `VARCHAR(128)` | N | — | — | 전체 또는 내부 계좌/계약 키; 실제 번호 금지 |
| `source_system` | `VARCHAR(64)` | N | — | — | MOCK_MYDATA, MOCK_WOORI_CARD 등 |
| `endpoint_code` | `VARCHAR(64)` | N | — | — | 명세의 API 코드 또는 프로젝트 mock 코드 |
| `lookup_status` | `VARCHAR(32)` | N | — | — | SUCCESS PARTIAL FAILED NOT_CONNECTED |
| `requested_at` | `TIMESTAMPTZ` | N | — | — | 조회 요청 시각 |
| `data_as_of` | `TIMESTAMPTZ` | Y | — | — | 원본 조회 기준시각; 미제공 null |
| `range_start` | `DATE` | Y | — | — | 거래 조회 시작일 |
| `range_end` | `DATE` | Y | — | — | 거래 조회 종료일 (포함) |
| `result_count` | `INTEGER` | Y | — | — | 완전 조회 성공 시 건수; 오류는 null |
| `all_pages_fetched` | `BOOLEAN` | N | — | — | 페이지네이션 완료 여부 |
| `response_code` | `VARCHAR(64)` | Y | — | — | 응답 코드 (메시지 개인정보 제거) |
| `error_code` | `VARCHAR(64)` | Y | — | — | 정규화한 실패 코드 |

**제약조건**
- `CHECK (lookup_status IN ('SUCCESS', 'PARTIAL', 'FAILED', 'NOT_CONNECTED'))`
- `CHECK (result_count >= 0)`
- `CHECK (lookup_status <> 'SUCCESS' OR (all_pages_fetched AND result_count IS NOT NULL))`
- `CHECK (range_end >= range_start)`

### `expense_schedule` · P0

고객 확인 정기·일회성 생활비. 카드대금·대출·적금의 원천 일정과 중복 생성 금지.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 소유 고객 |
| `payment_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 출금 계좌 |
| `payment_card_id` | `BIGINT` | Y | FK → card.id | — | 카드 결제수단 (구매 vs 결제 구분) |
| `name` | `VARCHAR(100)` | N | — | — | PII 없는 지출명 |
| `amount` | `BIGINT` | Y | — | — | 예상/확정 금액, 미확인 null |
| `schedule_type` | `VARCHAR(32)` | N | — | — | RECURRING / ONE_TIME; 별도 특별지출 입력 단계 제외. ONE_TIME은 이미 확인된 기존 지출 기록 호환. |
| `day_of_month` | `INTEGER` | Y | — | — | 반복 지정일 |
| `expense_date` | `DATE` | Y | — | — | 일회성 날짜 |
| `start_date` | `DATE` | Y | — | — | 반복 적용 시작일 |
| `end_date` | `DATE` | Y | — | — | 반복 종료일 |
| `payment_method` | `VARCHAR(32)` | N | — | — | BANK CARD UNKNOWN |
| `source_type` | `VARCHAR(32)` | N | — | — | USER_INPUT HISTORY_INFERRED MOCK |
| `confirmation_status` | `VARCHAR(32)` | N | — | — | CONFIRMED ESTIMATED UNKNOWN |
| `active` | `BOOLEAN` | N | — | — | 사용 여부 |

**제약조건**
- `CHECK (amount >= 0)`
- `CHECK (schedule_type IN ('RECURRING', 'ONE_TIME'))`
- `CHECK ((schedule_type = 'RECURRING' AND day_of_month IS NOT NULL AND day_of_month BETWEEN 1 AND 31 AND expense_date IS NULL) OR (schedule_type = 'ONE_TIME' AND day_of_month IS NULL AND expense_date IS NOT NULL))`
- `CHECK (end_date >= start_date)`

### `finance_connection` · P0

고객의 기관 연결 동의 및 철회 상태. finance_sync 조회 성공/실패와 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 기관 코드 |
| `status` | `VARCHAR(32)` | N | — | — | CONNECTED / NOT_CONNECTED / REVOKED / UNKNOWN |
| `consented_at` | `TIMESTAMPTZ` | Y | — | — | 동의 시각 |
| `revoked_at` | `TIMESTAMPTZ` | Y | — | — | 철회 시각 |
| `updated_at` | `TIMESTAMPTZ` | N | — | — | 갱신 시각 |

**제약조건**
- `UNIQUE (user_id, institution_code)`
- `CHECK (status IN ('CONNECTED','NOT_CONNECTED','REVOKED','UNKNOWN'))`
- `CHECK (status <> 'CONNECTED' OR consented_at IS NOT NULL)`
- `CHECK (status <> 'REVOKED' OR revoked_at IS NOT NULL)`

### `payday_notification` · P0

등록 회사·급여일 대조 후 급여로 확인된 입금 거래의 모의 알림. 출장비·성과급·일반송금 제외.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `deposit_txn_id` | `BIGINT` | N | FK → bank_transaction.id | — | 급여 입금 거래 |
| `status` | `VARCHAR(32)` | N | — | — | PENDING / SENT / FAILED / SUPPRESSED |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 생성 시각 |
| `sent_at` | `TIMESTAMPTZ` | Y | — | — | 전송 시각 |

**제약조건**
- `UNIQUE (deposit_txn_id)`
- `CHECK (status IN ('PENDING','SENT','FAILED','SUPPRESSED'))`
- `CHECK (status <> 'SENT' OR sent_at IS NOT NULL)`

## 입출금·자동이체

### `bank_account` · P0

입출금 및 급여 출금 계좌. 저축계약/대출잔액과 중복 집계하지 않음.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 소유 고객 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 기관 식별 코드; 문자열 |
| `source_account_key` | `VARCHAR(128)` | N | — | — | 기관 계좌번호·회차 기반 내부 가명 키 |
| `account_number_masked` | `VARCHAR(100)` | Y | — | — | 마스킹 표시용 |
| `product_name` | `VARCHAR(100)` | Y | — | — | 상품명 (개인 식별 제거) |
| `account_type` | `VARCHAR(64)` | Y | — | — | 원본 계좌 구분 코드 |
| `account_status` | `VARCHAR(64)` | Y | — | — | 원본 계좌 상태 |
| `is_minus` | `BOOLEAN` | Y | — | — | 마이너스 약정 여부; 미회신 null |
| `balance` | `BIGINT` | Y | — | — | 현재 잔액 (음수 가능) |
| `withdrawable_amount` | `BIGINT` | Y | — | — | 출금 가능액; 대출 한도 포함 여부 미확인 가능 |
| `currency_code` | `CHAR(3)` | N | — | — | MVP KRW만 |
| `balance_as_of` | `TIMESTAMPTZ` | Y | — | — | 잔액 기준시각 |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 마지막 데이터 조회 근거 |
| `is_living_account` | `BOOLEAN` | Y | — | — | 고객이 확인한 생활비 계좌; 급여 계좌 겸용 가능, 미확인 NULL |

**제약조건**
- `UNIQUE (user_id, institution_code, source_account_key)`
- `CHECK (currency_code = 'KRW')`

### `bank_transaction` · P0

입출금 거래 원본 정규화 + 백엔드 분류. 거래 후 잔액은 계좌 현재 잔액이 아님.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `account_id` | `BIGINT` | N | FK → bank_account.id | — | 거래 계좌 |
| `sync_id` | `BIGINT` | N | FK → finance_sync.id | — | 수집 조회 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | — | trans_no 원본 식별자 (없으면 null) |
| `source_row_key` | `VARCHAR(128)` | N | — | — | 모의 안정 ID 또는 검증된 정규화 식별키 |
| `dedup_status` | `VARCHAR(32)` | N | — | — | CONFIRMED AMBIGUOUS DUPLICATE |
| `trans_date` | `DATE` | N | — | — | 거래일 (KST) |
| `trans_at` | `TIMESTAMPTZ` | Y | — | — | 시간 존재할 때만 저장 |
| `raw_trans_type` | `VARCHAR(64)` | Y | — | — | 원본 거래유형 trans_type |
| `raw_trans_class` | `TEXT` | Y | — | — | 원본 거래구분 trans_class |
| `direction` | `VARCHAR(32)` | N | — | — | IN OUT UNKNOWN |
| `amount` | `BIGINT` | N | — | — | 거래 금액 절댓값 |
| `balance_after` | `BIGINT` | Y | — | — | 거래 후 잔액 |
| `memo_masked` | `TEXT` | Y | — | — | PII 제거 적요; 원문 AI 금지 |
| `category` | `VARCHAR(32)` | N | — | — | 7가지 분류 및 SALARY OTHER_INCOME UNKNOWN |
| `classification_status` | `VARCHAR(32)` | N | — | — | CONFIRMED CANDIDATE NEEDS_CONFIRMATION UNKNOWN |
| `consumption_included` | `BOOLEAN` | Y | — | — | 소비 분석 포함 여부; 미확인 null |
| `cashflow_included` | `BOOLEAN` | Y | — | — | 계좌 현금흐름 포함 여부 |
| `reversal_of_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 검증된 취소/정정 원거래 |
| `expense_schedule_id` | `BIGINT` | Y | FK → expense_schedule.id | — | 확인된 정기지출 연결 |
| `counterparty_token` | `VARCHAR(128)` | Y | — | — | 거래 상대 반복 식별용 가명 키; AI에 원문 미전송 |

**제약조건**
- `UNIQUE (account_id, source_row_key)`
- `CHECK (amount >= 0)`
- `CHECK (direction IN ('IN', 'OUT', 'UNKNOWN'))`
- `CHECK (dedup_status IN ('CONFIRMED', 'AMBIGUOUS', 'DUPLICATE'))`
- `CHECK (classification_status IN ('CONFIRMED', 'CANDIDATE', 'NEEDS_CONFIRMATION', 'UNKNOWN'))`
- `CHECK (category IN ('SALARY', 'OTHER_INCOME', 'FIXED_LIVING', 'FIXED_SAVING', 'FIXED_DEBT', 'VARIABLE_INCLUDED', 'VARIABLE_EXCLUDED', 'TRANSFER_DUPLICATE', 'NEEDS_CONFIRMATION', 'UNKNOWN'))`

### `auto_transfer` · P0

은행-014 자동이체 등록 규칙. 다음 처리일은 원본 명세에 없음.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `source_account_id` | `BIGINT` | N | FK → bank_account.id | — | 출금 계좌 |
| `sync_id` | `BIGINT` | N | FK → finance_sync.id | — | 수집 근거 |
| `source_key` | `VARCHAR(128)` | N | — | — | 모의 ID 또는 정규화 키 |
| `scheduled_org_code` | `VARCHAR(64)` | Y | — | — | 수취 기관 코드 |
| `destination_account_key` | `VARCHAR(128)` | Y | — | — | 수취 계좌 가명키 |
| `destination_bank_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 확인된 본인 계좌 |
| `amount` | `BIGINT` | N | — | — | 등록 자동이체 금액 |
| `cycle_code` | `VARCHAR(64)` | N | — | — | 원본 scheduled_cycle |
| `cycle_detail_code` | `VARCHAR(64)` | Y | — | — | 원본 scheduled_date (일/요일/말일) |
| `memo_masked` | `TEXT` | Y | — | — | 비식별 적요 |
| `start_date` | `DATE` | Y | — | — | 모의/확인된 적용일 |
| `end_date` | `DATE` | Y | — | — | 모의/확인된 종료일 |
| `status` | `VARCHAR(32)` | N | — | — | ACTIVE INACTIVE UNKNOWN |
| `rule_status` | `VARCHAR(32)` | N | — | — | VERIFIED MOCK UNKNOWN |

**제약조건**
- `UNIQUE (source_account_id, source_key)`
- `CHECK (amount >= 0)`

## 공개 상품·약정

### `financial_product` · P0

실제 공개 상품 기본정보. 고객 계좌와 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `institution_code` | `VARCHAR(64)` | N | — | — | 금융회사 내부 정규화 코드 |
| `product_name` | `VARCHAR(100)` | N | — | — | 공식 상품명 |
| `product_type` | `VARCHAR(32)` | N | — | — | DEPOSIT SAVINGS LOAN FUND OTHER |
| `sale_status` | `VARCHAR(32)` | N | — | — | ON_SALE CLOSED UNKNOWN |
| `source_url` | `TEXT` | Y | — | — | 공식 공개 정보 출처 |
| `fetched_at` | `TIMESTAMPTZ` | Y | — | — | 수집 시각 |
| `verification_status` | `VARCHAR(32)` | N | — | — | VERIFIED PARTIAL UNKNOWN |

**제약조건**
- `CHECK (product_type IN ('DEPOSIT','SAVINGS','LOAN','FUND','ETF','STOCK','BOND','OTHER'))`

### `product_code` · P0

외부 제공기관별 상품 ID 매핑. 앞자리 0 보존.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `product_id` | `BIGINT` | N | FK → financial_product.id | — | 내부 상품 |
| `source_system` | `VARCHAR(64)` | N | — | — | FSS WOORI_BANK FUND_API 등 |
| `source_institution_code` | `VARCHAR(64)` | N | — | — | 외부 기관 코드; 없을 경우 명시된 namespace |
| `source_product_code` | `VARCHAR(128)` | N | — | — | 외부 상품 또는 클래스 코드 |
| `code_kind` | `VARCHAR(32)` | N | — | — | FSS_PRODUCT BANK_PRODUCT FUND_CLASS STANDARD_FUND OTHER |
| `verified_at` | `TIMESTAMPTZ` | Y | — | — | 코드 확인 시각 |

**제약조건**
- `UNIQUE (source_system, source_institution_code, source_product_code, code_kind)`

### `product_terms` · P0

상품 약정 버전. 현재 공시 금리와 고객 적용 약정은 별개.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `product_id` | `BIGINT` | N | FK → financial_product.id | — | 상품 |
| `terms_version` | `VARCHAR(64)` | N | — | — | 약정 버전 |
| `effective_from` | `DATE` | Y | — | — | 효력 시작일 |
| `effective_to` | `DATE` | Y | — | — | 효력 종료일 |
| `applies_to_existing` | `BOOLEAN` | Y | — | — | 기존 고객 적용 여부 |
| `existing_customer_rule` | `TEXT` | Y | — | — | 기존 고객 적용 예외 |
| `source_url` | `TEXT` | Y | — | — | 공식 설명서/특약 URL |
| `source_document` | `VARCHAR(100)` | Y | — | — | 문서명 |
| `source_clause` | `VARCHAR(100)` | Y | — | — | 조항·쪽수 |
| `verified_at` | `TIMESTAMPTZ` | Y | — | — | 확인 시각 |
| `verification_status` | `VARCHAR(32)` | N | — | — | VERIFIED PARTIAL UNKNOWN |
| `rules_json` | `JSONB` | N | — | — | 상품별 비정형 확인 조건 및 산식 원문; 키 계약은 README 참고 |

**제약조건**
- `UNIQUE (product_id, terms_version)`
- `CHECK (effective_to >= effective_from)`

### `product_rate_option` · P1

공시 API의 금리 옵션. 최신 공시값을 기존 고객 금리로 덮지 않음.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `product_id` | `BIGINT` | N | FK → financial_product.id | — | 상품 |
| `source_system` | `VARCHAR(64)` | N | — | — | 공시 출처 |
| `source_option_key` | `VARCHAR(128)` | N | — | — | 옵션 식별키 |
| `disclosure_month` | `CHAR(6)` | N | — | — | 공시월 YYYYMM |
| `term_months` | `INTEGER` | Y | — | — | 가입기간 |
| `accumulation_type` | `VARCHAR(32)` | Y | — | — | 적립방식 |
| `rate_type` | `VARCHAR(64)` | Y | — | — | 금리유형 |
| `repayment_type` | `VARCHAR(64)` | Y | — | — | 대출 상환유형 |
| `base_rate` | `NUMERIC(12,8)` | Y | — | — | 기본 공시 금리 |
| `max_rate` | `NUMERIC(12,8)` | Y | — | — | 최고 공시 금리 (가산폭 아님) |
| `min_loan_rate` | `NUMERIC(12,8)` | Y | — | — | 대출 최저 공시 금리 |
| `max_loan_rate` | `NUMERIC(12,8)` | Y | — | — | 대출 최고 공시 금리 |
| `source_url` | `TEXT` | Y | — | — | 공시 출처 |
| `fetched_at` | `TIMESTAMPTZ` | N | — | — | 수집 시각 |

**제약조건**
- `UNIQUE (product_id, source_system, disclosure_month, source_option_key)`
- `CHECK (term_months > 0)`

### `savings_benefit` · P0

상품 약정에 종속된 개별 우대조건. 기존 고객별 예상이자는 AI 결과로 이동.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `terms_id` | `BIGINT` | N | FK → product_terms.id | — | 상품 약정 |
| `condition_code` | `VARCHAR(64)` | N | — | — | 약정 내 조건 ID |
| `condition_name` | `VARCHAR(100)` | N | — | — | 조건명 |
| `condition_type` | `VARCHAR(32)` | N | — | — | AMOUNT COUNT SALARY CARD TRANSFER NEW_CUSTOMER OTHER |
| `threshold_amount` | `BIGINT` | Y | — | — | 필요 금액 |
| `threshold_count` | `INTEGER` | Y | — | — | 필요 횟수 |
| `minimum_eligible_amount` | `BIGINT` | Y | — | — | 회당 최소 인정액; 미확인 null |
| `bonus_rate` | `NUMERIC(12,8)` | Y | — | — | 조건별 가산폭 |
| `bonus_group_code` | `VARCHAR(64)` | Y | — | — | 그룹 코드 |
| `group_bonus_cap` | `NUMERIC(12,8)` | Y | — | — | 그룹 가산폭 상한 |
| `total_bonus_cap` | `NUMERIC(12,8)` | Y | — | — | 상품 전체 가산폭 상한 |
| `performance_period_rule` | `TEXT` | Y | — | — | 실적 인정기간 원문 |
| `assessment_date_rule` | `TEXT` | Y | — | — | 실적 판정일 기준 |
| `bonus_principal_scope` | `TEXT` | Y | — | — | 적용 원금 범위 |
| `bonus_interest_period_rule` | `TEXT` | Y | — | — | 적용 기간 |
| `maturity_required` | `BOOLEAN` | Y | — | — | 만기 유지 필요 여부 |
| `verification_status` | `VARCHAR(32)` | N | — | — | VERIFIED PARTIAL UNKNOWN |
| `source_clause` | `TEXT` | Y | — | — | 근거 조항 |

**제약조건**
- `UNIQUE (terms_id, condition_code)`
- `CHECK (threshold_amount >= 0)`
- `CHECK (threshold_count >= 0)`
- `CHECK (minimum_eligible_amount >= 0)`
- `CHECK (bonus_rate >= 0)`
- `CHECK (group_bonus_cap >= 0)`
- `CHECK (total_bonus_cap >= 0)`

### `product_score_evidence` · P0

종목별 공식 등급·시연 분류 가정 및 내부점수의 버전별 근거. 고객 보유 평가액과 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `product_id` | `BIGINT` | N | FK → financial_product.id | — | 상품 마스터 |
| `policy_version` | `VARCHAR(64)` | N | — | — | 분류표 버전 |
| `instrument_kind` | `VARCHAR(32)` | N | — | — | DEPOSIT_CASH / FUND_ETF / DOMESTIC_STOCK / FOREIGN_STOCK / DOMESTIC_BOND / GOVERNMENT_BOND / OTHER |
| `isin` | `VARCHAR(64)` | Y | — | — | ISIN |
| `bond_issue_no` | `VARCHAR(64)` | Y | — | — | 채권 회차 |
| `official_risk_grade` | `INTEGER` | Y | — | — | 확인된 상품 위험등급 1~6 |
| `credit_rating` | `VARCHAR(32)` | Y | — | — | 공식 장기 신용등급 |
| `rating_agency` | `VARCHAR(100)` | Y | — | — | 평가기관 |
| `rating_status` | `VARCHAR(32)` | N | — | — | RATED / OFFICIALLY_UNRATED / NOT_FOUND / NOT_APPLICABLE / UNKNOWN |
| `internal_score` | `SMALLINT` | Y | — | — | 내부점수 1~6; 미분류 NULL |
| `score_status` | `VARCHAR(32)` | N | — | — | CLASSIFIED / UNCLASSIFIED |
| `basis_type` | `VARCHAR(32)` | N | — | — | OFFICIAL / SERVICE_ASSUMPTION / UNKNOWN |
| `source_url` | `TEXT` | Y | — | — | 공식 공시 또는 분류 근거 |
| `source_as_of` | `DATE` | Y | — | — | 근거 기준일 |
| `evidence_key` | `VARCHAR(128)` | N | — | — | 근거 고유 키 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 등록 시각 |

**제약조건**
- `UNIQUE (product_id, policy_version, evidence_key)`
- `CHECK (instrument_kind IN ('DEPOSIT_CASH','FUND_ETF','DOMESTIC_STOCK','FOREIGN_STOCK','DOMESTIC_BOND','GOVERNMENT_BOND','OTHER'))`
- `CHECK (rating_status IN ('RATED','OFFICIALLY_UNRATED','NOT_FOUND','NOT_APPLICABLE','UNKNOWN'))`
- `CHECK (basis_type IN ('OFFICIAL','SERVICE_ASSUMPTION','UNKNOWN'))`
- `CHECK (official_risk_grade BETWEEN 1 AND 6)`
- `CHECK (internal_score BETWEEN 1 AND 6)`
- `CHECK ((score_status = 'CLASSIFIED' AND internal_score IS NOT NULL AND basis_type <> 'UNKNOWN') OR (score_status = 'UNCLASSIFIED' AND internal_score IS NULL))`
- `CHECK (instrument_kind <> 'FUND_ETF' OR score_status <> 'CLASSIFIED' OR (official_risk_grade IS NOT NULL AND internal_score = 7 - official_risk_grade))`
- `CHECK (rating_status <> 'RATED' OR credit_rating IS NOT NULL)`
- `CHECK (rating_status <> 'OFFICIALLY_UNRATED' OR credit_rating IS NULL)`
- `CHECK (instrument_kind <> 'DOMESTIC_BOND' OR score_status <> 'CLASSIFIED' OR (isin IS NOT NULL AND bond_issue_no IS NOT NULL AND source_as_of IS NOT NULL AND source_url IS NOT NULL AND ((rating_status = 'RATED' AND rating_agency IS NOT NULL) OR rating_status = 'OFFICIALLY_UNRATED')))`

## 예적금

### `savings_contract` · P0

고객 예·적금 계약. v0.1 savings_product 대체.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `payment_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 납입 출금계좌 |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 조회 근거 |
| `applied_terms_id` | `BIGINT` | Y | FK → product_terms.id | — | 실제 적용 약정, 미확인 null |
| `institution_code` | `VARCHAR(64)` | N | — | — | 기관 |
| `source_account_key` | `VARCHAR(128)` | N | — | — | 예적금 계좌 가명키 |
| `product_name` | `VARCHAR(100)` | N | — | — | 고객 계약 상품명 |
| `product_type` | `VARCHAR(32)` | N | — | — | DEPOSIT SAVINGS |
| `accumulation_type` | `VARCHAR(32)` | N | — | — | FIXED FLEXIBLE UNKNOWN |
| `subscribed_at` | `DATE` | Y | — | — | 가입일 |
| `maturity_date` | `DATE` | Y | — | — | 만기일 |
| `balance` | `BIGINT` | Y | — | — | 계약 잔액 |
| `withdrawable_amount` | `BIGINT` | Y | — | — | 출금 가능액 (해지 필요 여부 별도) |
| `balance_as_of` | `TIMESTAMPTZ` | Y | — | — | 잔액 기준시각 |
| `applied_base_rate` | `NUMERIC(12,8)` | Y | — | — | 실제 적용 기본금리 (offered_rate와 구분) |
| `reported_offered_rate` | `NUMERIC(12,8)` | Y | — | — | 원본 제공 금리; 구성 미확인 시 기본금리로 사용 금지 |
| `reported_commit_amount` | `BIGINT` | Y | — | — | 은행-002 약정액; 월 의무 납입액과 별개 |
| `reported_monthly_amount` | `BIGINT` | Y | — | — | 은행-002 월 납입 신청액; 당월 실납입 및 의무액과 별개 |
| `required_monthly_amount` | `BIGINT` | Y | — | — | 약정상 의무 납입액; 자유적립 희망액과 구분 |
| `planned_monthly_amount` | `BIGINT` | Y | — | — | 고객 유지 희망 납입액 |
| `monthly_deposit_limit` | `BIGINT` | Y | — | — | 고객 적용 월 한도 |
| `additional_deposit_allowed` | `BOOLEAN` | Y | — | — | 추가 납입 가능 여부 |
| `catch_up_allowed` | `BOOLEAN` | Y | — | — | 미납 보충 가능 여부 |
| `last_paid_in_count` | `INTEGER` | Y | — | — | 최종 납입회차 |
| `missed_count` | `INTEGER` | Y | — | — | 미납 회차(확인/모의) |
| `tax_type` | `VARCHAR(32)` | Y | — | — | 과세 유형 |
| `tax_rate` | `NUMERIC(12,8)` | Y | — | — | 확인된 실제 과세율 |
| `maturity_handling` | `VARCHAR(32)` | Y | — | — | AUTO_CLOSE RENEW MANUAL UNKNOWN |
| `status` | `VARCHAR(32)` | N | — | — | ACTIVE CLOSED UNKNOWN |
| `maturity_payout_amount` | `BIGINT` | Y | — | — | 확정 가용 만기 지급액; 미확인 NULL |
| `maturity_payout_date` | `DATE` | Y | — | — | 실제 가용 지급일 |
| `maturity_payout_status` | `VARCHAR(32)` | Y | — | — | CONFIRMED / CONDITIONAL / UNKNOWN |

**제약조건**
- `UNIQUE (user_id, institution_code, source_account_key)`
- `CHECK (maturity_date >= subscribed_at)`
- `CHECK (balance >= 0)`
- `CHECK (required_monthly_amount >= 0)`
- `CHECK (planned_monthly_amount >= 0)`
- `CHECK (monthly_deposit_limit >= 0)`
- `CHECK (last_paid_in_count >= 0)`
- `CHECK (missed_count >= 0)`
- `CHECK (maturity_payout_amount >= 0)`
- `CHECK (maturity_payout_status IN ('CONFIRMED','CONDITIONAL','UNKNOWN'))`
- `CHECK (maturity_payout_status IS DISTINCT FROM 'CONFIRMED' OR (maturity_payout_amount IS NOT NULL AND maturity_payout_date IS NOT NULL))`

### `savings_benefit_progress` · P0

고객 계약별 조건 실적. 조건별 인정과 납입 완료는 서로 다름.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `contract_id` | `BIGINT` | N | FK → savings_contract.id | — | 고객 계약 |
| `benefit_id` | `BIGINT` | N | FK → savings_benefit.id | — | 상품 조건 |
| `recognition_start_date` | `DATE` | Y | — | — | 인정기간 시작 |
| `recognition_end_date` | `DATE` | Y | — | — | 인정기간 종료 |
| `deadline` | `DATE` | Y | — | — | 조건 완료 기한 |
| `assessment_date` | `DATE` | Y | — | — | 판정일 |
| `recognized_amount` | `BIGINT` | Y | — | — | 인정 금액 |
| `recognized_count` | `INTEGER` | Y | — | — | 인정 횟수 |
| `status` | `VARCHAR(32)` | N | — | — | MET NOT_MET CONDITIONAL UNKNOWN |
| `evidence_json` | `JSONB` | Y | — | — | 인정 납입/거래 ID 및 실적 출처 |
| `evaluated_at` | `TIMESTAMPTZ` | Y | — | — | 판정 기준시각 |
| `source_type` | `VARCHAR(32)` | N | — | — | MOCK CUSTOMER_CONFIRMED DERIVED UNKNOWN |

**제약조건**
- `UNIQUE (contract_id, benefit_id)`
- `CHECK (recognition_end_date >= recognition_start_date)`
- `CHECK (recognized_amount >= 0)`
- `CHECK (recognized_count >= 0)`
- `CHECK (status IN ('MET', 'NOT_MET', 'CONDITIONAL', 'UNKNOWN'))`

### `savings_deposit` · P0

예적금 거래별 납입·해지·정정 이력; 월별 합계와 납입일 계산 근거.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `contract_id` | `BIGINT` | N | FK → savings_contract.id | — | 고객 계약 |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 조회 근거 |
| `source_row_key` | `VARCHAR(128)` | N | — | — | 안정된 내부 정규화 키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | — | 원본 trans_no |
| `bank_transaction_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 확인된 출금 거래 |
| `transaction_date` | `DATE` | N | — | — | 납입/해지일 |
| `transaction_at` | `TIMESTAMPTZ` | Y | — | — | 시간 제공 시 |
| `transaction_type` | `VARCHAR(32)` | N | — | — | DEPOSIT WITHDRAWAL REVERSAL OTHER |
| `amount` | `BIGINT` | N | — | — | 원금 금액 절댓값 |
| `balance_after` | `BIGINT` | Y | — | — | 거래 후 계약 잔액 |
| `paid_in_count` | `INTEGER` | Y | — | — | 납입회차 |
| `transfer_method` | `VARCHAR(32)` | N | — | — | AUTO_TRANSFER MANUAL UNKNOWN |
| `status` | `VARCHAR(32)` | N | — | — | COMPLETED CANCELLED UNKNOWN |
| `reversal_of_id` | `BIGINT` | Y | FK → savings_deposit.id | — | 정정 원거래 |

**제약조건**
- `UNIQUE (contract_id, source_row_key)`
- `CHECK (amount >= 0)`
- `CHECK (paid_in_count >= 0)`

## 대출

### `loan` · P0

고객 대출 계약 및 실제 적용 조건. 공개 상품금리와 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `repay_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 상환 출금계좌 |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 조회 근거 |
| `applied_terms_id` | `BIGINT` | Y | FK → product_terms.id | — | 실제 적용 약정 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 기관 |
| `source_account_key` | `VARCHAR(128)` | N | — | — | 대출 계좌 가명키 |
| `product_name` | `VARCHAR(100)` | N | — | — | 대출 상품명 |
| `original_loan_date` | `DATE` | Y | — | — | 최초 대출일 |
| `reported_loan_principal` | `BIGINT` | Y | — | — | 은행-009 현재 계약의 원금 전부; 최초 계약원금과 구분 |
| `original_loan_amount` | `BIGINT` | Y | — | — | 최초 원금 |
| `renewed_at` | `DATE` | Y | — | — | 재약정일 |
| `contract_event_type` | `VARCHAR(32)` | Y | — | — | NEW INCREASE RENEWAL EXTENSION UNKNOWN |
| `fee_rate_reference_date` | `DATE` | Y | — | — | 해약금 적용 기준일 |
| `maturity_date` | `DATE` | Y | — | — | 만기일 |
| `reported_loan_balance` | `BIGINT` | Y | — | — | 은행-009 원본 대출잔액; 원금 여부 확인 후 remaining_principal에 매핑 |
| `remaining_principal` | `BIGINT` | Y | — | — | 잔여원금 |
| `balance_as_of` | `TIMESTAMPTZ` | Y | — | — | 대출 잔액 기준 |
| `interest_rate` | `NUMERIC(12,8)` | Y | — | — | 계약 적용 금리 |
| `interest_rate_type` | `VARCHAR(32)` | Y | — | — | FIXED VARIABLE UNKNOWN |
| `repayment_method` | `VARCHAR(64)` | Y | — | — | 원본 상환방식 |
| `payment_day_of_month` | `INTEGER` | Y | — | — | 월 상환일 |
| `next_interest_repay_date` | `DATE` | Y | — | — | 은행-009 다음 이자 상환일; 원리금 확정일 아님 |
| `unredeemed_start_month` | `CHAR(6)` | Y | — | — | 거치 시작월 |
| `unredeemed_end_month` | `CHAR(6)` | Y | — | — | 거치 종료월 |
| `overdue_amount` | `BIGINT` | Y | — | — | 확인된 미납액; 모의/확인값 |
| `partial_repayment_allowed` | `BOOLEAN` | Y | — | — | 부분상환 가능 여부 |
| `minimum_partial_repayment` | `BIGINT` | Y | — | — | 최소 부분상환액 |
| `maximum_partial_repayment` | `BIGINT` | Y | — | — | 최대 부분상환액 |
| `prepayment_fee_rate` | `NUMERIC(12,8)` | Y | — | — | 실제 적용 해약금율 |
| `fee_exempt_date` | `DATE` | Y | — | — | 계약상 면제일 (연간 갱신일과 구분) |
| `exemption_period_start` | `DATE` | Y | — | — | 면제 한도 인정기간 시작 |
| `exemption_period_end` | `DATE` | Y | — | — | 인정기간 종료 |
| `exemption_limit_total` | `BIGINT` | Y | — | — | 확인된 총 면제 한도 |
| `exemption_limit_used` | `BIGINT` | Y | — | — | 기존 사용액 |
| `exemption_remaining_amount` | `BIGINT` | Y | — | — | 확인/모의 잔여 면제액 |
| `next_exemption_date` | `DATE` | Y | — | — | 다음 한도 적용일 |
| `exemption_rule_status` | `VARCHAR(32)` | N | — | — | VERIFIED MOCK UNKNOWN |
| `status` | `VARCHAR(32)` | N | — | — | ACTIVE CLOSED UNKNOWN |
| `interest_rate_effective_from` | `DATE` | Y | — | — | 현재 적용금리 시작일 |
| `interest_rate_effective_to` | `DATE` | Y | — | — | 현재 적용금리 종료일 |
| `overdue_principal` | `BIGINT` | Y | — | — | 미납 원금 |
| `overdue_interest` | `BIGINT` | Y | — | — | 미납 이자 |
| `overdue_fee` | `BIGINT` | Y | — | — | 연체비용 |
| `overdue_in_scheduled_amount` | `BOOLEAN` | Y | — | — | 미납액이 정기 상환예정액에 포함되는지 |

**제약조건**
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
- `CHECK (interest_rate_effective_to >= interest_rate_effective_from)`
- `CHECK (overdue_principal >= 0)`
- `CHECK (overdue_interest >= 0)`
- `CHECK (overdue_fee >= 0)`

### `loan_schedule` · P0

정기 원리금 납부 예정 회차. 미래 회차는 제공 미확인으로 명시.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `loan_id` | `BIGINT` | N | FK → loan.id | — | 대출 계약 |
| `installment_no` | `INTEGER` | N | — | — | 회차 |
| `due_date` | `DATE` | N | — | — | 약정 납부일 |
| `principal_due` | `BIGINT` | Y | — | — | 회차 원금 |
| `interest_due` | `BIGINT` | Y | — | — | 회차 이자 |
| `other_due` | `BIGINT` | Y | — | — | 기타 납부 비용 |
| `status` | `VARCHAR(32)` | N | — | — | SCHEDULED PARTIALLY_PAID PAID OVERDUE UNKNOWN |
| `source_type` | `VARCHAR(32)` | N | — | — | MOCK CUSTOMER_CONFIRMED UNKNOWN |
| `as_of` | `TIMESTAMPTZ` | N | — | — | 스케줄 기준시각 |

**제약조건**
- `UNIQUE (loan_id, installment_no)`
- `CHECK (installment_no > 0)`
- `CHECK (principal_due >= 0)`
- `CHECK (interest_due >= 0)`
- `CHECK (other_due >= 0)`

### `loan_repayment` · P0

실제 모의 대출 거래 이력. 회차 연결은 확인된 경우만.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `loan_id` | `BIGINT` | N | FK → loan.id | — | 대출 계약 |
| `schedule_id` | `BIGINT` | Y | FK → loan_schedule.id | — | 확인된 회차 (분할 매칭은 후속) |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 조회 근거 |
| `source_row_key` | `VARCHAR(128)` | N | — | — | 정규화 거래키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | — | 원본 trans_no |
| `bank_transaction_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 확인된 결제 출금 |
| `trans_date` | `DATE` | N | — | — | 상환/실행일 |
| `trans_at` | `TIMESTAMPTZ` | Y | — | — | 원본 시각 |
| `transaction_type` | `VARCHAR(32)` | N | — | — | DISBURSEMENT REPAYMENT CORRECTION OTHER |
| `amount` | `BIGINT` | N | — | — | 총 원본 거래액 절댓값 |
| `principal_amount` | `BIGINT` | Y | — | — | 원금 |
| `interest_amount` | `BIGINT` | Y | — | — | 이자 |
| `refunded_interest_amount` | `BIGINT` | Y | — | — | 환출이자 |
| `prepayment_fee_amount` | `BIGINT` | Y | — | — | 모의/확인된 해약금 |
| `exempt_principal_amount` | `BIGINT` | Y | — | — | 면제 적용 원금 |
| `balance_after` | `BIGINT` | Y | — | — | 거래 후 잔여 대출액 |
| `interest_details` | `JSONB` | Y | — | — | 은행-010 int_list: 적용기간·이율·이자종류 |
| `status` | `VARCHAR(32)` | N | — | — | COMPLETED CANCELLED UNKNOWN |
| `reversal_of_id` | `BIGINT` | Y | FK → loan_repayment.id | — | 정정 원거래 |

**제약조건**
- `UNIQUE (loan_id, source_row_key)`
- `CHECK (amount >= 0)`
- `CHECK (principal_amount >= 0)`
- `CHECK (interest_amount >= 0)`
- `CHECK (prepayment_fee_amount >= 0)`
- `CHECK (exempt_principal_amount >= 0)`

### `loan_repayment_quote` · P0

날짜·원금별 모의 추가상환 견적. 계산 정답이 아니라 금융기관 조회를 대신하는 입력.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `loan_id` | `BIGINT` | N | FK → loan.id | — | 대출 계약 |
| `quote_key` | `VARCHAR(128)` | N | — | — | 모의 견적 ID |
| `execution_date` | `DATE` | N | — | — | 상환 가정일 |
| `principal_amount` | `BIGINT` | N | — | — | 추가상환 원금 |
| `prepayment_fee_amount` | `BIGINT` | Y | — | — | 해약금 |
| `accrued_interest_amount` | `BIGINT` | Y | — | — | 발생 이자 (정보용, 중복 합산 금지) |
| `settlement_interest_amount` | `BIGINT` | Y | — | — | 실제 별도 정산 이자 |
| `other_settlement_amount` | `BIGINT` | Y | — | — | 기타 별도 정산액 |
| `total_debit_amount` | `BIGINT` | Y | — | — | 총 출금액 (확인된 경우) |
| `comparison_end_date` | `DATE` | Y | — | — | 동일 비교 종료일 |
| `comparison_interest_amount` | `BIGINT` | Y | — | — | 견적 출처 제공 시 비교 이자; 미제공 null |
| `quote_as_of` | `TIMESTAMPTZ` | N | — | — | 견적 기준시각 |
| `quote_valid_until` | `TIMESTAMPTZ` | Y | — | — | 유효기한 |
| `quote_source` | `VARCHAR(32)` | N | — | — | MOCK_BANK (MVP) |
| `verification_status` | `VARCHAR(32)` | N | — | — | MOCK_CONFIRMED PARTIAL UNKNOWN |
| `assumptions_json` | `JSONB` | Y | — | — | 대출 잔액/적용 조건/변경 전제 및 확인 필요값 |

**제약조건**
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

## 카드

### `card` · P0

고객 카드. 카드번호 대신 토큰, 결제계좌는 본인 확인 시만 FK.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 조회 근거 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 카드사 |
| `source_card_key` | `VARCHAR(128)` | N | — | — | 원본 카드 식별 가명키 |
| `card_number_masked` | `VARCHAR(100)` | Y | — | — | 화면 표시용 마스킹 번호 |
| `card_name` | `VARCHAR(100)` | Y | — | — | 상품명 |
| `card_type` | `VARCHAR(32)` | N | — | — | CREDIT DEBIT UNKNOWN |
| `raw_card_status` | `VARCHAR(64)` | Y | — | — | 원본 카드 상태 |
| `settlement_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 신용 결제계좌 |
| `check_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 체크 출금계좌 |
| `payment_day_of_month` | `INTEGER` | Y | — | — | 결제 지정일 |
| `billing_cutoff_day` | `INTEGER` | Y | — | — | 이용기간 마감일; 명세에서 확인되지 않음 |
| `is_dormant` | `BOOLEAN` | Y | — | — | 휴면 여부 |
| `is_valid` | `BOOLEAN` | Y | — | — | 유효카드 여부 |
| `third_party_payment_account` | `BOOLEAN` | Y | — | — | 타인 결제계좌 여부 |
| `overdue_flag` | `BOOLEAN` | Y | — | — | 카드 고객 연체 플래그; 카드별로 단정하지 않음 |
| `excluded_credit_features` | `BOOLEAN` | Y | — | — | 카드론/리볼빙 이용 신호, 상세 계산 제외 |

**제약조건**
- `UNIQUE (user_id, institution_code, source_card_key)`
- `CHECK (payment_day_of_month BETWEEN 1 AND 31)`
- `CHECK (billing_cutoff_day BETWEEN 1 AND 31)`

### `card_bill` · P0

카드사·고객 단위 청구서. 복수 카드 포함 가능. 확정 청구와 예상 청구 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `sync_id` | `BIGINT` | N | FK → finance_sync.id | — | 조회 근거 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 카드사 |
| `source_bill_key` | `VARCHAR(128)` | N | — | — | 청구 순번 포함 안정 식별키 |
| `external_seqno` | `VARCHAR(64)` | Y | — | — | 원본 seqno (선택) |
| `settlement_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 확인된 출금계좌 |
| `bill_month` | `CHAR(6)` | N | — | — | 청구 기준월 YYYYMM |
| `payment_day_of_month` | `INTEGER` | Y | — | — | 지정 결제일 |
| `payment_due_date` | `DATE` | Y | — | — | 실제/예정 출금일; 날짜 출처에 따름 |
| `period_start` | `DATE` | Y | — | — | 이용기간 시작 (모의/확인) |
| `period_end` | `DATE` | Y | — | — | 이용기간 종료 (모의/확인) |
| `confirmed_amount` | `BIGINT` | Y | — | — | 확정 청구액, 부호 가능 |
| `estimated_amount` | `BIGINT` | Y | — | — | 예상 청구액; 확정과 중복 사용 금지 |
| `principal_amount` | `BIGINT` | Y | — | — | 청구 원금 |
| `fee_amount` | `BIGINT` | Y | — | — | 청구 수수료 |
| `paid_amount` | `BIGINT` | Y | — | — | 확인된 누적 납부액 |
| `unpaid_amount` | `BIGINT` | Y | — | — | 확인된 미납액 (미확인 null) |
| `status` | `VARCHAR(32)` | N | — | — | ESTIMATED CONFIRMED PARTIALLY_PAID PAID UNKNOWN |
| `as_of` | `TIMESTAMPTZ` | N | — | — | 청구 기준시각 |
| `unpaid_in_confirmed_amount` | `BOOLEAN` | Y | — | — | 확정 청구액에 미납액이 포함되었는지; 미확인 NULL |

**제약조건**
- `UNIQUE (user_id, institution_code, source_bill_key)`
- `CHECK (payment_day_of_month BETWEEN 1 AND 31)`
- `CHECK (period_end >= period_start)`
- `CHECK (paid_amount >= 0)`
- `CHECK (unpaid_amount >= 0)`

### `card_usage` · P0

카드 승인·취소 원거래. 원 구매액을 할부 청구액과 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `card_id` | `BIGINT` | N | FK → card.id | — | 카드 |
| `sync_id` | `BIGINT` | N | FK → finance_sync.id | — | 조회 근거 |
| `source_row_key` | `VARCHAR(128)` | N | — | — | 안정 내부 정규화 키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | — | 원본 거래/승인번호; 제공 미확인 가능 |
| `dedup_status` | `VARCHAR(32)` | N | — | — | CONFIRMED AMBIGUOUS DUPLICATE |
| `approval_date` | `DATE` | N | — | — | 승인일 |
| `approval_at` | `TIMESTAMPTZ` | Y | — | — | 승인 시각 |
| `canceled_date` | `DATE` | Y | — | — | 취소일; 원본이 날짜만 제공하면 시각은 null |
| `canceled_at` | `TIMESTAMPTZ` | Y | — | — | 취소 시각 |
| `amount` | `BIGINT` | N | — | — | 승인금액 절댓값 |
| `raw_sales_type` | `VARCHAR(64)` | Y | — | — | 원본 매출 구분 |
| `status` | `VARCHAR(32)` | N | — | — | APPROVED CANCELLED CORRECTED UNKNOWN |
| `installment_count` | `INTEGER` | Y | — | — | 전체 할부회차; 원본 미제공 시 null |
| `category` | `VARCHAR(32)` | N | — | — | 백엔드 분류 |
| `classification_status` | `VARCHAR(32)` | N | — | — | CONFIRMED CANDIDATE NEEDS_CONFIRMATION UNKNOWN |
| `consumption_included` | `BOOLEAN` | Y | — | — | 소비 분석 포함 여부 |
| `reversal_of_id` | `BIGINT` | Y | FK → card_usage.id | — | 확인된 취소 원거래 |
| `merchant_token` | `VARCHAR(128)` | Y | — | — | 반복 거래 식별용 가명 가맹점 키 |
| `unbilled_amount` | `BIGINT` | Y | — | — | 미청구 잔액; 미확인 NULL |
| `expected_payment_date` | `DATE` | Y | — | — | 미청구분 예상 결제일 |

**제약조건**
- `UNIQUE (card_id, source_row_key)`
- `CHECK (amount >= 0)`
- `CHECK (installment_count >= 0)`
- `CHECK (unbilled_amount >= 0)`

### `card_bill_line` · P0

청구 상세/할부 회차. 한 구매가 여러 청구서에 포함 가능.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `bill_id` | `BIGINT` | N | FK → card_bill.id | — | 청구서 |
| `card_id` | `BIGINT` | N | FK → card.id | — | 청구 상세의 카드 |
| `card_usage_id` | `BIGINT` | Y | FK → card_usage.id | — | 확인된 원 승인 거래; 미매칭 null |
| `source_row_key` | `VARCHAR(128)` | N | — | — | 청구서 내 상세 정규화 키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | — | 원본 trans_no |
| `used_date` | `DATE` | Y | — | — | 원 사용일 |
| `used_at` | `TIMESTAMPTZ` | Y | — | — | 원 사용시각 |
| `reported_paid_amount` | `BIGINT` | Y | — | — | 원본 paid_amt; 음수 취소 가능 |
| `credit_fee_amount` | `BIGINT` | Y | — | — | 원본 credit_fee_amt |
| `billed_principal_amount` | `BIGINT` | Y | — | — | 실제 회차 청구 원금이 확인될 때만 |
| `billed_total_amount` | `BIGINT` | Y | — | — | 실제 회차 청구액이 확인될 때만 |
| `product_type_code` | `VARCHAR(64)` | N | — | — | 원본 prod_type |
| `installment_total` | `INTEGER` | Y | — | — | 전체 회차 |
| `installment_current` | `INTEGER` | Y | — | — | 현재 회차 |
| `remaining_principal` | `BIGINT` | Y | — | — | 할부 결제 후 잔액 |
| `match_status` | `VARCHAR(32)` | N | — | — | MATCHED UNMATCHED AMBIGUOUS |
| `excluded_from_strategy` | `BOOLEAN` | N | — | — | 카드론/리볼빙 상세 전략 제외 |

**제약조건**
- `UNIQUE (bill_id, source_row_key)`
- `CHECK (installment_total > 0)`
- `CHECK (installment_current > 0)`
- `CHECK (installment_current <= installment_total)`
- `CHECK (remaining_principal >= 0)`

## 증권

### `securities_account` · P0

증권계좌의 순수 현금 예수금. CMA/MMF 보유 상품 중복 제외.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `sync_id` | `BIGINT` | Y | FK → finance_sync.id | — | 조회 근거 |
| `institution_code` | `VARCHAR(64)` | N | — | — | 증권사 |
| `source_account_key` | `VARCHAR(128)` | N | — | — | 가명 계좌 키 |
| `account_type` | `VARCHAR(64)` | Y | — | — | 계좌 유형 |
| `is_cma` | `BOOLEAN` | Y | — | — | CMA 포함 여부 |
| `is_account_link` | `BOOLEAN` | Y | — | — | 은행예수금 방식 여부 |
| `linked_bank_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 검증된 연계은행 계좌 |
| `cash_balance` | `BIGINT` | Y | — | — | 순수 예수금 (음수 가능) |
| `withdrawable_amount` | `BIGINT` | Y | — | — | 출금가능액 |
| `credit_loan_amount` | `BIGINT` | Y | — | — | 신용융자; 상세 상환 전략 제외 |
| `mortgage_amount` | `BIGINT` | Y | — | — | 담보 대출; 상세 전략 제외 |
| `base_date` | `DATE` | Y | — | — | 금투-002 기준일 |
| `valuation_at` | `TIMESTAMPTZ` | Y | — | — | 조회시각 |
| `currency_code` | `CHAR(3)` | N | — | — | MVP KRW |

**제약조건**
- `UNIQUE (user_id, institution_code, source_account_key)`
- `CHECK (currency_code = 'KRW')`

### `securities_holding` · P0

증권 보유자산 평가액. 투자 배분 방향용; 개별 매수 미구현.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `account_id` | `BIGINT` | N | FK → securities_account.id | — | 증권 계좌 |
| `sync_id` | `BIGINT` | N | FK → finance_sync.id | — | 조회 근거 |
| `applied_terms_id` | `BIGINT` | Y | FK → product_terms.id | — | 펀드 약정 연결 가능 |
| `source_holding_key` | `VARCHAR(128)` | N | — | — | 종목·계좌·포지션 등 안정 키 |
| `product_code` | `VARCHAR(64)` | N | — | — | 원본 상품/종목 코드 |
| `product_name` | `VARCHAR(100)` | N | — | — | 종목명 |
| `product_type` | `VARCHAR(64)` | N | — | — | 상품 종류 코드 |
| `product_type_detail` | `VARCHAR(100)` | Y | — | — | CMA/MMF/ETF/펀드 등 |
| `exchange_code` | `VARCHAR(64)` | Y | — | — | 거래소 코드 |
| `credit_type` | `VARCHAR(64)` | Y | — | — | 신용구분 코드 |
| `position_type` | `VARCHAR(64)` | Y | — | — | 포지션 구분 |
| `holding_quantity` | `NUMERIC(30,8)` | Y | — | — | 보유수량 |
| `quantity_unit` | `VARCHAR(100)` | Y | — | — | 수량 단위 |
| `acquisition_amount` | `BIGINT` | Y | — | — | 매입금액 |
| `valuation_amount` | `BIGINT` | Y | — | — | 평가액 |
| `base_date` | `DATE` | N | — | — | 금투-004 기준일 |
| `valuation_at` | `TIMESTAMPTZ` | Y | — | — | 평가 시각 |
| `is_execution` | `BOOLEAN` | Y | — | — | 체결 기준 여부 |
| `asset_class` | `VARCHAR(32)` | N | — | — | 구버전 STABLE/RISK/UNKNOWN 보존용; 새 점수 산출에 사용하지 않음. |
| `classification_policy_version` | `VARCHAR(64)` | Y | — | — | 자산분류 정책 버전 |
| `risk_grade` | `INTEGER` | Y | — | — | 확인된 위험등급 |
| `risk_grade_source` | `VARCHAR(100)` | Y | — | — | 운용사/판매사 출처 |
| `principal_guaranteed` | `BOOLEAN` | Y | — | — | 원금 보장 여부; 안정 중심과 별개 |
| `score_evidence_id` | `BIGINT` | Y | FK → product_score_evidence.id | — | 해당 종목·기준일에 확인한 점수 근거; 미확인 NULL |
| `historical_return_ratio` | `NUMERIC(16,8)` | Y | — | — | 과거 수익률 비율; 미래 확정 수익 아님 |

**제약조건**
- `UNIQUE (account_id, source_holding_key)`
- `CHECK (asset_class IN ('STABLE', 'RISK', 'UNKNOWN'))`

### `securities_transaction` · P1

증권 거래 확인용. 은행→증권 이체를 실제 투자 체결로 오인 방지.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `account_id` | `BIGINT` | N | FK → securities_account.id | — | 증권 계좌 |
| `sync_id` | `BIGINT` | N | FK → finance_sync.id | — | 조회 근거 |
| `source_row_key` | `VARCHAR(128)` | N | — | — | 정규화 거래키 |
| `external_txn_id` | `VARCHAR(64)` | Y | — | — | 원본 거래번호 |
| `bank_transaction_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 확인된 이체 연결 |
| `product_code` | `VARCHAR(64)` | Y | — | — | 종목코드 |
| `trans_date` | `DATE` | N | — | — | 거래일 |
| `trans_at` | `TIMESTAMPTZ` | Y | — | — | 거래시각 |
| `trans_type` | `VARCHAR(64)` | N | — | — | 원본 유형 코드 |
| `trans_type_detail` | `VARCHAR(100)` | Y | — | — | 거래 상세 |
| `quantity` | `NUMERIC(30,8)` | Y | — | — | 거래 수량 |
| `quantity_unit` | `VARCHAR(100)` | Y | — | — | 수량 단위 |
| `unit_price` | `NUMERIC(30,8)` | Y | — | — | 거래 단가 |
| `amount` | `BIGINT` | Y | — | — | 거래금액 |
| `settlement_amount` | `BIGINT` | Y | — | — | 정산금액 |
| `balance_after` | `BIGINT` | Y | — | — | 거래 후 예수금 |
| `status` | `VARCHAR(32)` | N | — | — | COMPLETED CANCELLED UNKNOWN |

**제약조건**
- `UNIQUE (account_id, source_row_key)`

## 예정 지출·중복 매칭

### `planned_cashflow` · P0

다음 급여일까지의 예정 출금 건. 원천 일정과 단일 대응, 예약액은 allocation_item에서 조회.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `payment_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 출금 계좌 |
| `expense_schedule_id` | `BIGINT` | Y | FK → expense_schedule.id | — | 고객 지출 원천 |
| `auto_transfer_id` | `BIGINT` | Y | FK → auto_transfer.id | — | 자동이체 원천 |
| `loan_schedule_id` | `BIGINT` | Y | FK → loan_schedule.id | — | 정기 대출 회차 원천 |
| `card_bill_id` | `BIGINT` | Y | FK → card_bill.id | — | 카드 청구 원천 |
| `savings_contract_id` | `BIGINT` | Y | FK → savings_contract.id | — | 적금 대상 (자동이체와 함께 가능) |
| `source_kind` | `VARCHAR(32)` | N | — | — | EXPENSE AUTO_TRANSFER LOAN CARD SAVINGS OTHER |
| `occurrence_key` | `VARCHAR(128)` | N | — | — | 동일 의무/일정의 내부 고유키 |
| `scheduled_date` | `DATE` | N | — | — | 지정일 |
| `expected_processing_date` | `DATE` | Y | — | — | 예상 처리일 (가정/확인) |
| `processed_at` | `TIMESTAMPTZ` | Y | — | — | 실제 처리시각 |
| `change_deadline` | `TIMESTAMPTZ` | Y | — | — | 변경 마감; 확인 시 |
| `amount` | `BIGINT` | Y | — | — | 예정 총액 |
| `status` | `VARCHAR(32)` | N | — | — | SCHEDULED PARTIALLY_PAID PAID CANCELLED FAILED UNKNOWN |
| `certainty` | `VARCHAR(32)` | N | — | — | CONFIRMED ESTIMATED UNKNOWN |
| `source_type` | `VARCHAR(32)` | N | — | — | USER_INPUT MOCK DERIVED |
| `matched_transaction_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 실제 출금 확인 (단일 연결; 분할은 transaction_match) |
| `retry_status` | `VARCHAR(32)` | Y | — | — | 재처리 상태 |
| `direction` | `VARCHAR(8)` | N | — | 'OUT' | OUT 예정 출금 / IN 확정 가용 유입 |

**제약조건**
- `UNIQUE (user_id, occurrence_key)`
- `CHECK (amount >= 0)`
- `CHECK (num_nonnulls(expense_schedule_id, auto_transfer_id, loan_schedule_id, card_bill_id) <= 1)`
- `CHECK (source_kind IN ('EXPENSE','AUTO_TRANSFER','LOAN','CARD','SAVINGS','SAVINGS_MATURITY','OTHER'))`
- `CHECK ((source_kind = 'EXPENSE' AND expense_schedule_id IS NOT NULL) OR (source_kind = 'AUTO_TRANSFER' AND auto_transfer_id IS NOT NULL) OR (source_kind = 'LOAN' AND loan_schedule_id IS NOT NULL) OR (source_kind = 'CARD' AND card_bill_id IS NOT NULL) OR (source_kind IN ('SAVINGS','SAVINGS_MATURITY') AND savings_contract_id IS NOT NULL) OR source_kind = 'OTHER')`
- `CHECK (direction IN ('IN','OUT'))`
- `CHECK (source_kind <> 'SAVINGS_MATURITY' OR direction = 'IN')`

### `transaction_match` · P0

중복/결제/취소/내부이체 연결. 금액 배분이 필요한 다대다 관계.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `bank_transaction_id` | `BIGINT` | N | FK → bank_transaction.id | — | 기준 은행 거래 |
| `other_bank_transaction_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 상대 은행 거래 |
| `card_usage_id` | `BIGINT` | Y | FK → card_usage.id | — | 체크/승인 거래 |
| `card_bill_id` | `BIGINT` | Y | FK → card_bill.id | — | 신용카드 청구서 |
| `loan_repayment_id` | `BIGINT` | Y | FK → loan_repayment.id | — | 대출 상환 거래 |
| `savings_deposit_id` | `BIGINT` | Y | FK → savings_deposit.id | — | 적금 거래 |
| `securities_transaction_id` | `BIGINT` | Y | FK → securities_transaction.id | — | 증권 거래 (P1) |
| `planned_cashflow_id` | `BIGINT` | Y | FK → planned_cashflow.id | — | 예정 출금 건 |
| `match_type` | `VARCHAR(32)` | N | — | — | INTERNAL_TRANSFER CARD_SETTLEMENT DEBIT_CARD LOAN_PAYMENT SAVING_PAYMENT SECURITIES_TRANSFER SCHEDULE_PAYMENT |
| `matched_amount` | `BIGINT` | Y | — | — | 확인된 연결 금액 |
| `match_status` | `VARCHAR(32)` | N | — | — | CONFIRMED CANDIDATE REJECTED AMBIGUOUS |
| `matched_at` | `TIMESTAMPTZ` | N | — | — | 판정 시각 |

**제약조건**
- `CHECK (num_nonnulls(other_bank_transaction_id,card_usage_id,card_bill_id,loan_repayment_id,savings_deposit_id,securities_transaction_id,planned_cashflow_id) = 1)`
- `CHECK (other_bank_transaction_id <> bank_transaction_id)`
- `CHECK (matched_amount >= 0)`

### `fund_reservation` · P0

기존 목적성 확보금. 실제 계좌 재원 및 예정 납부와 연결. 이전 확정 배분 항목과 중복 등록하지 않음.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `account_id` | `BIGINT` | N | FK → bank_account.id | — | 실제 확보 계좌 |
| `planned_cashflow_id` | `BIGINT` | Y | FK → planned_cashflow.id | — | 예정 납부 대상 |
| `reservation_key` | `VARCHAR(128)` | N | — | — | 원천 고유 키 |
| `purpose` | `VARCHAR(32)` | N | — | — | LIVING / EXTRA_CASH / DEBT / SAVING / OTHER |
| `reserved_amount` | `BIGINT` | N | — | — | 확보 원금 |
| `remaining_amount` | `BIGINT` | Y | — | — | 미사용 확보금; 미확인 NULL |
| `status` | `VARCHAR(32)` | N | — | — | ACTIVE / RELEASED / USED / UNKNOWN |
| `source_type` | `VARCHAR(32)` | N | — | — | CUSTOMER_CONFIRMED / MOCK_BANK / UNKNOWN |
| `evidence_json` | `JSONB` | Y | — | — | 마스킹한 계좌·일정 확인 근거 |
| `as_of` | `TIMESTAMPTZ` | N | — | — | 확인 시각 |

**제약조건**
- `UNIQUE (user_id, reservation_key)`
- `CHECK (reserved_amount >= 0)`
- `CHECK (remaining_amount BETWEEN 0 AND reserved_amount)`
- `CHECK (purpose IN ('LIVING','EXTRA_CASH','DEBT','SAVING','OTHER'))`
- `CHECK (status IN ('ACTIVE','RELEASED','USED','UNKNOWN'))`
- `CHECK (source_type IN ('CUSTOMER_CONFIRMED','MOCK_BANK','UNKNOWN'))`
- `CHECK (status <> 'ACTIVE' OR remaining_amount IS NOT NULL)`

## 분석·확정·실행

### `allocation_plan` · P0

확인된 급여 거래 1건당 배분 계획. 최초 고객 선택 원안과 수정·확정안을 구분.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `user_id` | `BIGINT` | N | FK → users.id | — | 고객 |
| `deposit_txn_id` | `BIGINT` | N | FK → bank_transaction.id | — | 확인된 SALARY 거래 |
| `deposit_amount` | `BIGINT` | N | — | — | 급여 입금액 스냅샷 |
| `principal_amount` | `BIGINT` | N | — | — | 이번 신규 배분 원금. 실제 입금액 및 최신 가용재원 이하. 제외한 월급은 자유재원에 한 번만 반영. |
| `this_payday` | `DATE` | N | — | — | 급여일 |
| `next_payday` | `DATE` | N | — | — | 다음 급여일 |
| `status` | `VARCHAR(32)` | N | — | — | DRAFT NEEDS_INPUT READY_FOR_CONFIRMATION INSUFFICIENT_FUNDS BLOCKED CONFIRMED PARTIALLY_EXECUTED COMPLETED CANCELLED |
| `confirmed_run_id` | `BIGINT` | Y | FK → analysis_run.id | — | 확정 근거 분석 |
| `initial_proposal_json` | `JSONB` | Y | — | — | 고객이 최초 선택한 불변 원안(마스킹); 반복 수정에도 덮어쓰지 않음. |
| `confirmed_at` | `TIMESTAMPTZ` | Y | — | — | 고객 확정 시각 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 생성 시각 |
| `updated_at` | `TIMESTAMPTZ` | N | — | — | 갱신 시각 |
| `lock_version` | `INTEGER` | N | — | — | 낙관적 락 버전 |
| `selected_candidate_id` | `BIGINT` | Y | FK → allocation_candidate.id | — | 최초 선택한 성향별 최종 후보 |
| `selected_at` | `TIMESTAMPTZ` | Y | — | — | 최초 선택 시각 |
| `current_edit_json` | `JSONB` | Y | — | — | 현재 고객 수정안 및 검증 비교 결과; 확정 항목과 구분 |

**제약조건**
- `UNIQUE (deposit_txn_id)`
- `CHECK (deposit_amount > 0 AND principal_amount > 0 AND principal_amount <= deposit_amount)`
- `CHECK (next_payday > this_payday)`
- `CHECK (lock_version >= 0)`
- `CHECK (status NOT IN ('CONFIRMED','PARTIALLY_EXECUTED','COMPLETED') OR (confirmed_run_id IS NOT NULL AND confirmed_at IS NOT NULL))`
- `CHECK (status IN ('DRAFT', 'NEEDS_INPUT', 'READY_FOR_CONFIRMATION', 'INSUFFICIENT_FUNDS', 'BLOCKED', 'CONFIRMED', 'PARTIALLY_EXECUTED', 'COMPLETED', 'CANCELLED'))`
- `FOREIGN KEY (id, confirmed_run_id) REFERENCES analysis_run (plan_id, id) DEFERRABLE INITIALLY DEFERRED`
- `CHECK ((selected_candidate_id IS NULL AND selected_at IS NULL) OR (selected_candidate_id IS NOT NULL AND selected_at IS NOT NULL AND initial_proposal_json IS NOT NULL))`
- `FOREIGN KEY (id, selected_candidate_id) REFERENCES allocation_candidate (plan_id, id) DEFERRABLE INITIALLY DEFERRED`

### `analysis_run` · P0

분석 기준시점·자료 revision·단계·현재 실행. 공통 fact_pack 및 검증 계산 결과를 구조화해 저장.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `plan_id` | `BIGINT` | N | FK → allocation_plan.id | — | 배분 계획 |
| `revision` | `INTEGER` | N | — | — | 분석 revision |
| `mode` | `VARCHAR(32)` | N | — | — | INITIAL REANALYSIS USER_EDIT EXECUTION_RECHECK |
| `parent_run_id` | `BIGINT` | Y | FK → analysis_run.id | — | 직전 분석 |
| `data_as_of` | `TIMESTAMPTZ` | N | — | — | 모든 AI 공통 기준시점 |
| `comparison_end_date` | `DATE` | N | — | — | 금융효과 공통 비교 종료일 |
| `input_snapshot_json` | `JSONB` | Y | — | — | 마스킹된 입력·조회 상태·3개 급여주기·자산 정책 및 ID |
| `user_edit_json` | `JSONB` | Y | — | — | 수정 요청 금액·일자·기존안 참조 |
| `prompt_version` | `VARCHAR(64)` | N | — | — | 프롬프트 버전 |
| `architecture` | `VARCHAR(32)` | N | — | — | PERSONAS = 공통 분석+세 캐릭터. SPECIALISTS/SINGLE은 구버전·비교 실험용; 별도 총괄 없음. |
| `status` | `VARCHAR(32)` | N | — | — | RUNNING SUCCESS NEEDS_INPUT NEEDS_REANALYSIS BLOCKED FAILED |
| `validation_status` | `VARCHAR(32)` | N | — | — | NOT_INDEPENDENTLY_VERIFIED |
| `is_current` | `BOOLEAN` | N | — | — | 현재 분석 여부 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 분석 시작 시각 |
| `completed_at` | `TIMESTAMPTZ` | Y | — | — | 종료 시각 |
| `snapshot_key` | `VARCHAR(128)` | Y | — | — | 동일 기준시각 자료 가명 ID |
| `fact_pack_version` | `INTEGER` | Y | — | — | 공통 자료 버전 |
| `fact_pack_json` | `JSONB` | Y | — | — | cashflow/debt/saving_investment의 fact_pack: optional_budget_krw, baseline_cash_need_krw, mandatory_obligations, earmarks, options, constraints, target_score, forecast_scenarios, evidence |
| `stage` | `VARCHAR(32)` | Y | — | — | ANALYZE / PREPARE / RESPOND / FINALIZE / COMPARE / USER_EDIT / EXECUTION_RECHECK / COMPLETE |
| `calculation_policy_version` | `VARCHAR(64)` | Y | — | — | 예측·검증 계산 정책 버전 |
| `calculation_state_json` | `JSONB` | Y | — | — | 요청 ID·요청 금액/일자·scenario ID·검증 결과·근거·상태·버전; 미완료 계산은 verified 금지 |
| `validation_summary_json` | `JSONB` | Y | — | — | 업무 검증 결과·오류·조건; 독립 금융 검산 PASS와 구분 |

**제약조건**
- `UNIQUE (plan_id, revision)`
- `UNIQUE (plan_id, id)`
- `CHECK (revision > 0)`
- `CHECK (mode IN ('INITIAL', 'REANALYSIS', 'USER_EDIT', 'EXECUTION_RECHECK'))`
- `CHECK (architecture IN ('SPECIALISTS', 'SINGLE', 'PERSONAS'))`
- `CHECK (validation_status = 'NOT_INDEPENDENTLY_VERIFIED')`
- `CHECK (status IN ('RUNNING','SUCCESS','NEEDS_INPUT','NEEDS_CALCULATION','NEEDS_REANALYSIS','BLOCKED','FAILED'))`
- `CHECK (status NOT IN ('SUCCESS','NEEDS_INPUT','NEEDS_REANALYSIS') OR input_snapshot_json IS NOT NULL)`
- `UNIQUE (id, fact_pack_version)`
- `CHECK (fact_pack_version > 0)`
- `CHECK (stage IN ('ANALYZE','PREPARE','RESPOND','FINALIZE','COMPARE','USER_EDIT','EXECUTION_RECHECK','COMPLETE'))`
- `CHECK (fact_pack_json IS NULL OR (fact_pack_version IS NOT NULL AND snapshot_key IS NOT NULL AND jsonb_typeof(fact_pack_json) = 'object'))`

### `ai_analysis` · P0

공통 분석·캐릭터별 단계 호출 결과. 공개용 요약과 내부 처리용 구조화 결과 분리; 추론 전문 저장 금지.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `run_id` | `BIGINT` | N | FK → analysis_run.id | — | 공통 실행 |
| `agent_type` | `VARCHAR(32)` | N | — | — | COMMON / PUDDING / WIBI / DUJI; 기존 역할은 LEGACY에서만 호환. |
| `attempt_no` | `INTEGER` | N | — | — | 동일 역할 호출 순서 |
| `model_name` | `VARCHAR(100)` | Y | — | — | 사용 모델 |
| `status` | `VARCHAR(32)` | N | — | — | SUCCESS NOT_APPLICABLE NEEDS_INPUT NEEDS_REANALYSIS BLOCKED FAILED |
| `result_json` | `JSONB` | Y | — | — | 단계별 마스킹된 구조화 결과; PREPARE interpretation/priority_order/preferred_candidate_id/candidates/review_triggers/open_issues; private_answers 다른 캐릭터 전송 금지. |
| `error_code` | `VARCHAR(64)` | Y | — | — | 실패 코드 (원문 로그 금지) |
| `one_line_reason` | `TEXT` | Y | — | — | 간략 근거 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 호출 시각 |
| `phase` | `VARCHAR(32)` | N | — | 'LEGACY' | ANALYZE / PREPARE / RESPOND / FINALIZE / USER_EDIT / EXECUTION_RECHECK / LEGACY |
| `fact_pack_version` | `INTEGER` | Y | — | — | 호출이 참조한 자료 버전 |
| `public_result_json` | `JSONB` | Y | — | — | 고객 공개 결론·근거·장단점; 비공개 원문 제외 |

**제약조건**
- `UNIQUE (run_id, agent_type, phase, attempt_no)`
- `CHECK (attempt_no > 0)`
- `CHECK (status IN ('SUCCESS','NOT_APPLICABLE','NEEDS_INPUT','NEEDS_CALCULATION','NEEDS_REANALYSIS','BLOCKED','FAILED'))`
- `CHECK (phase IN ('ANALYZE','PREPARE','RESPOND','FINALIZE','USER_EDIT','EXECUTION_RECHECK','LEGACY'))`
- `CHECK (phase = 'LEGACY' OR ((agent_type = 'COMMON' AND phase IN ('ANALYZE','USER_EDIT','EXECUTION_RECHECK')) OR (agent_type IN ('PUDDING','WIBI','DUJI') AND phase IN ('PREPARE','RESPOND','FINALIZE'))))`
- `CHECK (fact_pack_version > 0)`
- `FOREIGN KEY (run_id, fact_pack_version) REFERENCES analysis_run (id, fact_pack_version)`

### `ai_question` · P0

공통 분석/캐릭터 준비 중 한 논점씩 질문. 사실·공통 조건과 캐릭터 개인 선호·조건 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `run_id` | `BIGINT` | N | FK → analysis_run.id | — | 질문 발생 분석 |
| `plan_id` | `BIGINT` | N | FK → allocation_plan.id | — | 계획; 이전 답변 재사용 기준 |
| `asked_by` | `VARCHAR(32)` | N | — | — | 질문 역할 |
| `question_key` | `VARCHAR(128)` | N | — | — | 의미 기준 중복 질문 방지 키 |
| `question_text` | `TEXT` | N | — | — | 비식별 질문 |
| `answer_json` | `JSONB` | Y | — | — | 마스킹된 답변; 로컬 원문은 해당 캐릭터만 전달. 공개 카드에 필요한 전제만 노출. |
| `status` | `VARCHAR(32)` | N | — | — | OPEN ANSWERED SKIPPED UNKNOWN |
| `asked_at` | `TIMESTAMPTZ` | N | — | — | 질문 생성 시각 |
| `answered_at` | `TIMESTAMPTZ` | Y | — | — | 답변 시각 |
| `phase` | `VARCHAR(32)` | N | — | 'LEGACY' | ANALYZE / PREPARE / LEGACY |
| `answer_scope` | `VARCHAR(32)` | Y | — | — | FACT / GLOBAL_CONSTRAINT / LOCAL_PREFERENCE / LOCAL_CONDITION |
| `owner_agent` | `VARCHAR(32)` | Y | — | — | 로컬 답변 소유 캐릭터; 공통 답변 NULL |
| `options_json` | `JSONB` | Y | — | — | 선택지·직접 입력·스킵 |
| `affects_json` | `JSONB` | Y | — | — | 답변으로 달라지는 금액·일정·전제 |
| `applied_fact_version` | `INTEGER` | Y | — | — | 공통 답변 반영 자료 버전; 새 revision 연결 검증 |

**제약조건**
- `UNIQUE (plan_id, question_key)`
- `CHECK (status IN ('OPEN', 'ANSWERED', 'SKIPPED', 'UNKNOWN'))`
- `FOREIGN KEY (plan_id, run_id) REFERENCES analysis_run (plan_id, id)`
- `CHECK (phase IN ('ANALYZE','PREPARE','LEGACY'))`
- `CHECK (phase = 'LEGACY' OR (answer_scope IS NOT NULL AND ((phase = 'ANALYZE' AND asked_by = 'COMMON' AND answer_scope IN ('FACT','GLOBAL_CONSTRAINT')) OR (phase = 'PREPARE' AND asked_by IN ('PUDDING','WIBI','DUJI')))))`
- `CHECK (answer_scope IS NULL OR ((answer_scope IN ('FACT','GLOBAL_CONSTRAINT') AND owner_agent IS NULL) OR (answer_scope IN ('LOCAL_PREFERENCE','LOCAL_CONDITION') AND owner_agent IS NOT NULL AND owner_agent = asked_by AND owner_agent IN ('PUDDING','WIBI','DUJI'))))`
- `CHECK (applied_fact_version > 0)`

### `allocation_item` · P0

선택·승인한 하나의 계획의 실행 항목만 저장. 신규 배정액과 기존 확보 재원, 실행 총액 분리.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `plan_id` | `BIGINT` | N | FK → allocation_plan.id | — | 확정 계획 |
| `payment_account_id` | `BIGINT` | Y | FK → bank_account.id | — | 출금/유지 계좌 |
| `planned_cashflow_id` | `BIGINT` | Y | FK → planned_cashflow.id | — | 정기 납부/예정 지출 대상 |
| `loan_id` | `BIGINT` | Y | FK → loan.id | — | 추가 상환 대상 |
| `savings_contract_id` | `BIGINT` | Y | FK → savings_contract.id | — | 추가 적금 대상 |
| `securities_account_id` | `BIGINT` | Y | FK → securities_account.id | — | 증권계좌 입금 대상; 매수 아님. |
| `quote_id` | `BIGINT` | Y | FK → loan_repayment_quote.id | — | 추가 상환 견적 |
| `category` | `VARCHAR(32)` | N | — | — | LIVING DEBT SAVING INVESTMENT CASH_HOLD |
| `purpose` | `VARCHAR(32)` | N | — | — | 기존 목적 + EXTRA_CASH_RESERVE(별도 여유금), SECURITIES_DEPOSIT(증권 입금). INVESTMENT_DIRECTION/CASH_HOLD 구버전 호환. |
| `planned_amount` | `BIGINT` | N | — | — | 이번 월급에서 신규 배정한 금액; 추가상환 신규 재원은 총출금액 중 신규 충당분. |
| `reserved_amount` | `BIGINT` | N | — | — | 이번 월급 신규 배정액 중 아직 사용하지 않은 확보액. 기존 확보금은 funding으로 구분. |
| `released_amount` | `BIGINT` | N | — | — | 미실행 중 고객 해제된 금액; 타 계획에 재사용하지 않음 |
| `execution_timing` | `VARCHAR(32)` | N | — | — | KEEP WAIT NOW |
| `scheduled_date` | `DATE` | Y | — | — | 예정 실행일 |
| `status` | `VARCHAR(32)` | N | — | — | PENDING PARTIALLY_EXECUTED EXECUTED DEFERRED FAILED CANCELLED |
| `reason` | `TEXT` | Y | — | — | 고객 확정 시 설명 |
| `effect_status` | `VARCHAR(32)` | N | — | — | CONFIRMED ESTIMATED CONDITIONAL UNKNOWN |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 확정 항목 생성 시각 |
| `execution_total_amount` | `BIGINT` | Y | — | — | 승인된 실제 실행 총액; 신규 배정액 + 해당 항목에 연결한 기존 확보금. 구버전 NULL; 생활비·여유금은 통장 유지. |

**제약조건**
- `CHECK (planned_amount >= 0)`
- `CHECK (reserved_amount >= 0)`
- `CHECK (released_amount >= 0)`
- `CHECK (reserved_amount + released_amount <= planned_amount)`
- `CHECK (category IN ('LIVING','DEBT','SAVING','INVESTMENT','CASH_HOLD','CASH_BUFFER'))`
- `CHECK (purpose IN ('LIVING_RESERVE','REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','INVESTMENT_DIRECTION','CASH_HOLD','EXTRA_CASH_RESERVE','SECURITIES_DEPOSIT'))`
- `CHECK (purpose <> 'EXTRA_REPAYMENT' OR (loan_id IS NOT NULL AND quote_id IS NOT NULL AND savings_contract_id IS NULL))`
- `CHECK (purpose <> 'SAVING_DEPOSIT' OR savings_contract_id IS NOT NULL)`
- `CHECK (purpose <> 'REQUIRED_PAYMENT' OR planned_cashflow_id IS NOT NULL)`
- `CHECK (num_nonnulls(loan_id,savings_contract_id) <= 1)`
- `CHECK (status IN ('PENDING', 'PARTIALLY_EXECUTED', 'EXECUTED', 'DEFERRED', 'FAILED', 'CANCELLED'))`
- `CHECK (execution_timing IN ('KEEP', 'WAIT', 'NOW'))`
- `CHECK (purpose <> 'INVESTMENT_DIRECTION' OR (loan_id IS NULL AND savings_contract_id IS NULL AND quote_id IS NULL))`
- `CHECK (quote_id IS NULL OR loan_id IS NOT NULL)`
- `CHECK (execution_total_amount >= planned_amount)`
- `CHECK (purpose <> 'EXTRA_CASH_RESERVE' OR (category = 'CASH_BUFFER' AND payment_account_id IS NOT NULL AND execution_timing = 'KEEP'))`
- `CHECK (purpose <> 'SECURITIES_DEPOSIT' OR (category = 'INVESTMENT' AND securities_account_id IS NOT NULL AND loan_id IS NULL AND savings_contract_id IS NULL AND quote_id IS NULL))`

### `allocation_execution` · P0

모의 실행 요청/승인/결과. 여러 번 부분 실행, 성공액만 합산.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 (Long) |
| `item_id` | `BIGINT` | N | FK → allocation_item.id | — | 확정 배분 항목 |
| `execution_kind` | `VARCHAR(32)` | N | — | — | MOCK_APPROVED: 승인 모의 실행 / OBSERVED_SETTLEMENT: 모의 원본 출금 관측 |
| `recheck_run_id` | `BIGINT` | Y | FK → analysis_run.id | — | 실행 직전 재분석 |
| `quote_id` | `BIGINT` | Y | FK → loan_repayment_quote.id | — | 실행 시 실제 모의 견적 (초기 견적과 다를 수 있음) |
| `idempotency_key` | `VARCHAR(128)` | N | — | — | 중복 요청 방지 키 |
| `requested_amount` | `BIGINT` | N | — | — | 고객 승인 요청 총액 |
| `available_amount_at_check` | `BIGINT` | Y | — | — | 실행 전 실제 출금 가능 재원 |
| `executed_amount` | `BIGINT` | Y | — | — | 실제로 성공한 모의 총 출금액(신규 및 연결된 기존 재원); 실패는 NULL. 증권 입금은 매수 완료 아님. |
| `principal_amount` | `BIGINT` | Y | — | — | 상환 원금 또는 적금 납입액 |
| `fee_amount` | `BIGINT` | Y | — | — | 실행 수수료 |
| `settlement_interest_amount` | `BIGINT` | Y | — | — | 별도 정산 이자 |
| `other_settlement_amount` | `BIGINT` | Y | — | — | 기타 비용 |
| `status` | `VARCHAR(32)` | N | — | — | PENDING EXECUTED PARTIALLY_EXECUTED DEFERRED FAILED |
| `mock_transaction_id` | `BIGINT` | Y | FK → bank_transaction.id | — | 모의 성공 출금 거래 (있을 때) |
| `mock_result_key` | `VARCHAR(128)` | Y | — | — | 모의 실행 결과 ID |
| `approved_at` | `TIMESTAMPTZ` | Y | — | — | 고객 실행 승인 시각 |
| `checked_at` | `TIMESTAMPTZ` | Y | — | — | 잔액/조건 재확인 시각 |
| `executed_at` | `TIMESTAMPTZ` | Y | — | — | 성공 처리 시각 |
| `failure_code` | `VARCHAR(64)` | Y | — | — | 실패/보류 이유 |

**제약조건**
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

### `allocation_candidate` · P0

캐릭터별 준비 본안 1개 및 실제 선택지 존재 시 조정 후보 1~2개. 후보는 독립된 전체 월급 대안이며 합산 금지.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `plan_id` | `BIGINT` | N | FK → allocation_plan.id | — | 배분 계획 |
| `run_id` | `BIGINT` | N | FK → analysis_run.id | — | 동일 분석 실행 |
| `fact_pack_version` | `INTEGER` | N | — | — | 공통 자료 버전 |
| `agent_type` | `VARCHAR(32)` | N | — | — | PUDDING / WIBI / DUJI |
| `candidate_key` | `VARCHAR(128)` | N | — | — | 해당 run·캐릭터의 후보 ID |
| `total_amount` | `BIGINT` | N | — | — | 신규 배정 원금 합계 |
| `candidate_json` | `JSONB` | N | — | — | 항목별 신규 배정액·기존 확보재원·실행 총액·대상·일자·전제·효과·점수·근거 ID·alternative_group |
| `validation_status` | `VARCHAR(32)` | N | — | — | PENDING / VALID / INVALID / CONDITIONAL |
| `validation_json` | `JSONB` | Y | — | — | 검증 계산값 ID·오류·조건; 독립 검산과 구분 |
| `is_preferred` | `BOOLEAN` | N | — | FALSE | 회의 전 본안 |
| `is_final` | `BOOLEAN` | N | — | FALSE | 회의 후 최종 후보 |
| `final_reason` | `TEXT` | Y | — | — | 유지/변경 이유 공개 요약 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 생성 시각 |

**제약조건**
- `UNIQUE (run_id, agent_type, candidate_key)`
- `UNIQUE (plan_id, id)`
- `UNIQUE (run_id, agent_type, id)`
- `FOREIGN KEY (plan_id, run_id) REFERENCES analysis_run (plan_id, id)`
- `FOREIGN KEY (run_id, fact_pack_version) REFERENCES analysis_run (id, fact_pack_version)`
- `CHECK (agent_type IN ('PUDDING','WIBI','DUJI'))`
- `CHECK (fact_pack_version > 0)`
- `CHECK (total_amount > 0)`
- `CHECK (jsonb_typeof(candidate_json) = 'object')`
- `CHECK (validation_status IN ('PENDING','VALID','INVALID','CONDITIONAL'))`
- `CHECK (NOT is_final OR (validation_status = 'VALID' AND final_reason IS NOT NULL))`

### `ai_meeting_message` · P0

공개 입장·상호 검토·최종 입장. 공개 발언 순서와 응답 대상 및 검증된 자기 후보를 연결. 비공개 답변과 내부 추론 제외.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `run_id` | `BIGINT` | N | FK → analysis_run.id | — | 회의 실행 |
| `fact_pack_version` | `INTEGER` | N | — | — | 자료 버전 |
| `agent_type` | `VARCHAR(32)` | N | — | — | PUDDING / WIBI / DUJI |
| `phase` | `VARCHAR(32)` | N | — | — | OPENING / RESPONSE / FINAL |
| `sequence_no` | `INTEGER` | N | — | — | 공개 순번 |
| `reply_to_message_id` | `BIGINT` | Y | FK → ai_meeting_message.id | — | 이전 공개 발언 ID |
| `candidate_id` | `BIGINT` | Y | FK → allocation_candidate.id | — | 언급한 검증된 자기 후보 |
| `message_text` | `TEXT` | N | — | — | 공개 결론·근거·쟁점·장단점 |
| `evidence_refs_json` | `JSONB` | Y | — | — | 공개 가능한 근거 ID |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 생성 시각 |

**제약조건**
- `UNIQUE (run_id, sequence_no)`
- `UNIQUE (run_id, id)`
- `FOREIGN KEY (run_id, fact_pack_version) REFERENCES analysis_run (id, fact_pack_version)`
- `FOREIGN KEY (run_id, reply_to_message_id) REFERENCES ai_meeting_message (run_id, id)`
- `FOREIGN KEY (run_id, agent_type, candidate_id) REFERENCES allocation_candidate (run_id, agent_type, id)`
- `CHECK (agent_type IN ('PUDDING','WIBI','DUJI'))`
- `CHECK (phase IN ('OPENING','RESPONSE','FINAL'))`
- `CHECK (sequence_no > 0)`
- `CHECK (reply_to_message_id <> id)`

### `allocation_item_funding` · P0

확정 항목이 사용하는 이전 확보금의 원천 연결. 신규 배정액과 별도이며, 원천별 사용 합계를 동시성 제어로 검사.

| 컬럼 | PostgreSQL 타입 | NULL 허용 | PK/FK | 기본값 | 업무 의미 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | PK | AS IDENTITY PRIMARY KEY | 내부 식별자 |
| `item_id` | `BIGINT` | N | FK → allocation_item.id | — | 이번 확정 배분 항목 |
| `reservation_id` | `BIGINT` | Y | FK → fund_reservation.id | — | 외부/기존 고객 확인 확보금 |
| `source_item_id` | `BIGINT` | Y | FK → allocation_item.id | — | 이전 확정 계획의 미사용 확보 항목 |
| `amount` | `BIGINT` | N | — | — | 연결한 기존 확보 재원 |
| `created_at` | `TIMESTAMPTZ` | N | — | — | 연결 시각 |

**제약조건**
- `CHECK (num_nonnulls(reservation_id, source_item_id) = 1)`
- `CHECK (source_item_id <> item_id)`
- `CHECK (amount > 0)`

## 인덱스

- `CREATE UNIQUE INDEX ux_analysis_current ON analysis_run (plan_id) WHERE is_current;`
- `CREATE INDEX ix_bank_txn_date ON bank_transaction (account_id, trans_date);`
- `CREATE INDEX ix_sync_scope ON finance_sync (user_id, scope, scope_key, requested_at DESC);`
- `CREATE INDEX ix_card_bill_due ON card_bill (user_id, payment_due_date);`
- `CREATE INDEX ix_cashflow_due ON planned_cashflow (user_id, expected_processing_date, scheduled_date);`
- `CREATE INDEX ix_saving_deposit_date ON savings_deposit (contract_id, transaction_date);`
- `CREATE INDEX ix_loan_schedule_due ON loan_schedule (loan_id, due_date);`
- `CREATE INDEX ix_quote_candidates ON loan_repayment_quote (loan_id, execution_date, principal_amount, quote_as_of DESC);`
- `CREATE INDEX ix_execution_item ON allocation_execution (item_id, status);`
- `CREATE UNIQUE INDEX ux_candidate_preferred ON allocation_candidate (run_id, agent_type) WHERE is_preferred;`
- `CREATE UNIQUE INDEX ux_candidate_final ON allocation_candidate (run_id, agent_type) WHERE is_final;`
- `CREATE UNIQUE INDEX ux_funding_reservation ON allocation_item_funding (item_id, reservation_id) WHERE reservation_id IS NOT NULL;`
- `CREATE UNIQUE INDEX ux_funding_source_item ON allocation_item_funding (item_id, source_item_id) WHERE source_item_id IS NOT NULL;`

## 저장·갱신·출처 기준

- 고객 및 설정: 고객 입력/동의 시 갱신; 기관 조회는 finance_sync 기준일과 상태 유지.
- 금융 원천: 모의 기관 응답; 상품 마스터/약정/점수 근거는 공식 자료 또는 명시한 시연 가정, 출처·기준일·버전 유지.
- 분석: 공통 자료 revision 변경 시 새 run; 동일 버전에서 검증된 후보만 사용. 질문·계산 결과는 필요한 데이터만 저장.
- 최초 선택 원안 불변, 현재 수정안과 승인 항목 분리. 완료 거래와 승인/미실행 기록 유지. 미선택 후보는 실제 계좌·캘린더에 반영하지 않음.
- 기존 확정 계획이 참조하는 run·후보 및 실행 근거는 보존. 미선택 분석 중간 이력의 장기 보관 기간은 팀 확인 필요.
- 서비스 검증: 동일 고객 소유권, 선택 후보가 현재 동일 run/version의 VALID 최종 후보, 필수 납부/현금/한도/견적/전제, 후보별 신규 배정 합계=원금, 기존 확보금 연결과 사용 한도, 승인과 실행의 중복 방지. SQL CHECK만으로 다중 행 합계·불변성·권한·발언 순서를 보장하지 않음.

[변경 이유·프롬프트 매핑·구현 영향](README.md)
