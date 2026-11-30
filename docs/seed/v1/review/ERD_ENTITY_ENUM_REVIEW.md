# ERD v2.0 / Entity / Enum 정합성 정리 — 리뷰 제안 (2026-12-01)

**상태: REVIEW_REQUIRED / 미승인 / DB·Entity·기존 Seed 미변경.**  
관련: BE #14, #47(PR #48), #49(PR #50), #51(PR #52), #53, #58. 최신 develop `18801ab5f99347767a0987444d21382f2c90367c`, Seed 기준 `595f1c9534957ea6ff9dba5f44ebd2b291703f17`. ERD/REST/AI PR은 미병합. 실제 도메인 Entity·Repository·금융 Enum은 원격에서 확인되지 않았다. 팀 로컬 미커밋 코드 확인 불가.

## 1. 결정 요청 (P0)

1. **DB 정규화 값은 ERD v2.0 데이터 사전 기준으로 통일**한다. 실제 DB 구현은 승인된 Entity가 담당한다. 원본 API 코드와 내부 Enum, 표시/AI DTO Enum은 구분한다. raw codes는 검증 전 String, 내부 상태는 영역별 `@Enumerated(EnumType.STRING)`. 같은 이름 status/verification_status라도 의미가 다르면 별도 Enum. 무조건 valueOf/ordinal/대문자 변환 금지.
2. **공통 시간 컬럼은 필요한 테이블만 사용**한다. DB_RULES.md와 현재 DDL 유지. BaseTimeEntity는 created_at/updated_at 모두 있는 allocation_plan에만 상속; 나머지는 아래 규칙. OffsetDateTime/TIMESTAMPTZ; 거래·조회·약정 시각을 감사 컬럼으로 대체하지 않는다.
3. **변경은 승인 이후 동일 PR에서 정합화**한다. JSON/SQL, 조회 조건, 원본→내부 mapper, DTO·스키마·프롬프트·fixture, 데이터 사전 및 Entity를 같이 점검. 공유 DEV/PRD에 미승인 SQL 금지.

## 2. 실제 Seed 불일치 17개 컬럼 / 193개 필드값

상품 24행 + 고객 482행 = 506행; 불일치 레코드 168행(같은 행의 여러 필드는 별도 집계). DDL CHECK 검사는 이전 정적 대조에서 통과했으나 VARCHAR 값의 업무 어휘가 사전과 다르다. 아래는 **현재 데이터 사전 허용값에 대한 변환 제안**이다. 적용 전 원문 보존 및 담당자 승인 필수.

| 컬럼 | 기존 → DB 정규화 값 | 영향 필드 수 | 보존/주의 |
|---|---|---:|---|
| `financial_product.verification_status` | `DOCUMENT_VERIFIED` → `VERIFIED`; `API_AND_DOCUMENT_VERIFIED` → `VERIFIED`; `PARTIAL_DOCUMENT_VERIFIED` → `PARTIAL` | 5 | 원래 검증 출처·공식 문서·API 대조 여부를 상품 출처 메타데이터와 연결. VERIFIED는 확보 자료 범위의 확인일 뿐 판매/고객 적용 검증 아님. |
| `product_code.code_kind` | `BANK_PRODUCT_CODE` → `BANK_PRODUCT`; `DISCLOSURE_PRODUCT_CODE` → `FSS_PRODUCT`; `FUND_SHORT_CODE` → `FUND_CLASS`; `FUND_STANDARD_CODE` → `STANDARD_FUND` | 8 | source_system, source_institution_code, source_product_code, 원래 코드 종류 유지. SQL 조회 조건과 UNIQUE 충돌 검사 동시 수정. |
| `product_terms.verification_status` | `DOCUMENT_VERIFIED` → `VERIFIED`; `API_AND_DOCUMENT_VERIFIED` → `VERIFIED`; `PARTIAL_DOCUMENT_VERIFIED` → `PARTIAL`; `MOCK_ASSUMPTION` → `UNKNOWN` | 9 | rules_json에 기존 상세 검증 상태 및 source/source_ids 유지. MOCK_CONTRACT는 공식 약정 검증 불가이므로 UNKNOWN과 합성 출처를 조합. |
| `savings_benefit.condition_type` | `AUTO_TRANSFER_COUNT` → `COUNT`; `OR_CONDITION` → `OTHER`; `LINKED_ACCOUNT` → `OTHER`; `OPEN_BANKING` → `OTHER` | 8 | condition_code, threshold_count, performance_period_rule, source_clause 보존. OTHER는 일반 자동 승인 조건이 아님; 세부 조건에 따라 판단. |
| `savings_benefit.verification_status` | `DOCUMENT_VERIFIED` → `VERIFIED`; `PARTIAL_DOCUMENT_VERIFIED` → `PARTIAL`; `MOCK_ASSUMPTION` → `UNKNOWN` | 8 | 약정 출처 및 source_clause, 별도 provenance 기록 유지; 합성 적용 약정은 공식 검증값으로 표시 금지. |
| `expense_schedule.payment_method` | `BANK_TRANSFER` → `BANK` | 15 | 송금 수단 상세가 필요한 경우 원래 source metadata에서 유지. |
| `expense_schedule.source_type` | `MOCK_CUSTOMER_CONFIRMED` → `MOCK`; `MOCK_FORECAST` → `MOCK` | 15 | confirmation_status CONFIRMED/ESTIMATED와 원래 출처 상세를 함께 유지. |
| `savings_contract.accumulation_type` | `FREE` → `FLEXIBLE` | 4 | 공시 원본 rsrv_type F 및 약정 원본 표현 보존. product_rate_option의 정규화된 값도 FLEXIBLE 권장(사전에 제한 목록 없음, 추가 제안). |
| `auto_transfer.rule_status` | `MOCK_PRESET` → `MOCK` | 2 | 자동이체 등록은 실제 인정/완료가 아님. |
| `loan.exemption_rule_status` | `MOCK_ASSUMPTION` → `MOCK` | 1 | 면제 한도 및 갱신 가정은 실은행 확인 아님. |
| `loan_schedule.status` | `PLANNED` → `SCHEDULED` | 2 | 예정 상환 총액과 원금/이자 미확인 null 구분. |
| `loan_schedule.source_type` | `MOCK_CONTRACT` → `MOCK` | 8 | applied_terms_id와 모의 계약 출처 유지. |
| `transaction_match.match_type` | `OWN_TRANSFER` → `INTERNAL_TRANSFER`; `SAVINGS_DEPOSIT` → `SAVING_PAYMENT` | 15 | 매칭 상대 FK 및 금액 유지. 소유권 검증 유지. |
| `loan_repayment.transaction_type` | `SCHEDULED_REPAYMENT` → `REPAYMENT` | 6 | schedule_id로 정기 상환 연결; 임의 추가 상환과 혼동 금지. |
| `card_usage.status` | `CANCELED` → `CANCELLED` | 16 | canceled_date는 기존 컬럼 철자 그대로; Enum 문자열만 변경. |
| `card_bill_line.match_status` | `CONFIRMED` → `MATCHED` | 48 | card_usage_id 확인된 매칭만 MATCHED. transaction_match.match_status CONFIRMED는 변경하지 않음. |
| `planned_cashflow.status` | `PLANNED` → `SCHEDULED` | 23 | certainty는 독립 값. REST·AI 변환 별도. |

검증 상태는 VERIFIED/PARTIAL/UNKNOWN(현재 사전)로 유지하는 것이 변경량이 적다. 공식 자료 확인 범위를 넘는 VERIFIED 사용 금지. 모의 값 UNKNOWN은 **실제 은행 검증 여부** 기준이며, 모의 데이터 자체가 사용 불가라는 의미가 아님. product_terms.rules_json.source=MOCK_CONTRACT, source_clause 및 출처 sidecar로 합성 계약 여부를 유지한다. 특히 financial_product에는 rules_json이 없으므로 원래 상세 상태를 출처 메타데이터와 연결하거나 별도 provenance를 보존해야 한다. 데이터 사전에 별도 MOCK 상태를 추가하는 안은 향후 합의 사항이며 지금 임의로 추가하지 않는다.

`enum_normalization_review.json`은 컬럼별 허용값, 정확한 매핑, 발생 건수를 담는다. `enum_dry_run_provenance.json`은 원본 파일에서 바뀔 후보 필드와 원래/정규화 값의 추적용 기록이다. **원본 Seed는 변경하지 않았다.** 전수 dry-run에서 193개 필드값 모두 기존 사전 허용값으로 변환 가능했고 미매핑 0건. 실제 SQL 실행/Java Enum 역직렬화가 아님.

### 정규화 적용 시 함께 변경할 것

- product_seed.json + seed_products.sql의 code_kind INSERT, 조회, ON CONFLICT, 기존 매핑 검증; seed_customers.sql의 외부 코드 매핑 조건까지 같은 기준. 이미 적재된 구 코드와 신 코드의 동일 상품 중복 생성/서로 다른 상품 충돌을 검사한다. 기존 DB의 데이터 변경은 승인된 마이그레이션 별도.
- customer/customer_seed.json + seed_customers.sql의 12개 고객 전용 컬럼 및 공유 약정/우대조건 상태. 정규화 대상은 지정된 필드만; 전역 문자열 치환 금지.
- product_rate_option.accumulation_type의 FREE/FIXED도 FLEXIBLE/FIXED로 정규화 권장. 해당 컬럼에는 현재 사전의 허용 목록이 없어 17개 불일치 집계에는 미포함. 공식 API 원문 F/S와 약정의 원래 용어는 유지.
- customer_debt_input.json, src/test/resources/fixtures/verification/v1/debt-inputs.json, case-inputs/expected-results 및 mapper를 영향 범위별 수정. 기대 금융 금액·조건을 문자열 통일 때문에 바꾸지 않음. 별개 견적 status MOCK_CONFIRMED/PARTIAL/UNKNOWN 유지.

## 3. DB ↔ REST / AI 계층 변환 제안

| 항목 | DB 기준 | REST/AI 기준 | 권장 처리 |
|---|---|---|---|
| AI 역할 | ai_analysis.agent_type DEBT | AI agentType LOAN | mapper DEBT↔LOAN; allocation_item.category DEBT는 별개의 분류. 원문 role 유지 |
| 지출 수단 | BANK/CARD/UNKNOWN | BANK/CARD/UNKNOWN | 동일; BANK_TRANSFER는 적재 단계에서 BANK |
| 지출 출처 | USER_INPUT/HISTORY_INFERRED/MOCK | CUSTOMER/DETECTED/MOCK | 명시적 양방향 매핑. MOCK 여부는 실제 고객 입력과 구분 |
| 지출 확인 | CONFIRMED/ESTIMATED/UNKNOWN | CONFIRMED/NEEDS_CONFIRMATION/UNKNOWN | ESTIMATED는 고객 확인을 요구하는 정책일 때 NEEDS_CONFIRMATION; 그렇지 않으면 ESTIMATED 표기 추가 제안 또는 UNKNOWN+사유. 묵시적 확정 금지 |
| 예정 처리 | SCHEDULED/PARTIALLY_PAID/PAID/CANCELLED/FAILED/UNKNOWN | PLANNED/COMPLETED/FAILED/DEFERRED/UNKNOWN | SCHEDULED→PLANNED, PAID→COMPLETED, FAILED/UNKNOWN 동일. 부분 납부·취소는 COMPLETED로 변환 금지. REST PARTIALLY_COMPLETED/CANCELLED 추가 권장, 미합의 시 UNKNOWN+명시적 세부상태/금액. DEFERRED는 retry_status/보류 근거에서 도출; DB status에 임의 저장 금지 |
| 예정 발생 | EXPENSE/AUTO_TRANSFER/LOAN/CARD/SAVINGS/OTHER | 위 6종 + SALARY/ALLOCATION | 화면 캘린더용 SALARY, ALLOCATION은 급여·배분 데이터에서 조립. planned_cashflow에 넣지 않음 |
| 견적 출처 | MOCK_BANK만 DDL 허용 | MOCK_BANK/BANK/ESTIMATED/UNKNOWN | 이번 MVP 저장·실행은 MOCK_BANK 한정. 나머지는 미확인/추정 표시만, 실은행 확인/실행으로 승격 금지 |
| AI 예정/대출 상태 | DB 상태 | 입력 Schema는 non-empty string | mapper와 프롬프트에 명시된 정규 상태를 정하고 strict enum 확장은 계약 변경 PR에서. 기존 PLANNED fixture는 영향 검토 후 변경 |

조회 상태 SUCCESS/PARTIAL/FAILED/NOT_CONNECTED, 분석 mode INITIAL/REANALYSIS/USER_EDIT/EXECUTION_RECHECK, 배분 Category/Purpose, 실행 Timing KEEP/WAIT/NOW 등 일치하는 값은 변경하지 않는다. PlanStatus/RunStatus/AgentAnalysisStatus/ItemStatus/ExecutionStatus/EffectStatus/FeasibilityStatus는 별도 타입. 대출 조회 실패/미연결 ≠ 미보유. 카드 bill-line MATCHED ≠ transaction_match CONFIRMED. 원본 금융기관 코드는 의미 확정 전 String+mapping으로 유지.

## 4. 공통 시간 컬럼 충돌

BaseTimeEntity는 LocalDateTime createdAt/updatedAt 모두 NOT NULL이고 주석은 모든 테이블 상속으로 되어 있지만, DB_RULES.md는 필요한 Entity만 상속, DATE→LocalDate / TIMESTAMPTZ→OffsetDateTime으로 정한다. 설계 34개 기준:

| 구분 | 수 | 대상 | 권장 |
|---|---:|---|---|
| 두 컬럼 모두 | 1 | `allocation_plan` | BaseTimeEntity 상속 |
| created_at만 | 4 | `users`, `analysis_run`, `ai_analysis`, `allocation_item` | @CreatedDate + 명시 필드 또는 CreatedTimeEntity |
| updated_at만 | 1 | `payday_setting` | @LastModifiedDate + 명시 필드 |
| 둘 다 없음 | 28 | 나머지 금융/조회/매칭 등 | 상속하지 않음. 업무 시각은 별도 유지 |

모든 Entity 상속으로 해결하면 61개 감사 컬럼(28×2+5)을 추가하게 되며 Seed/DDL의 NOT NULL/기존 데이터 문제가 생긴다. 일정상 권장하지 않는다. BaseTimeEntity의 주석과 타입만 수정하는 안을 권장하되 실제 변경은 DB 담당자 승인 후 진행.

예시 (미적용):

```java
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
public abstract class BaseTimeEntity {
    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
}
```

JpaConfig에서 필요 시 OffsetDateTime을 생성하는 DateTimeProvider/Clock을 명시하고 생성/수정 시각을 실제 PostgreSQL로 확인한다. 저장 시각은 instant 기준, 화면/급여일·영업일 계산은 Asia/Seoul. PostgreSQL timestamptz는 입력 offset 자체를 보존하는 타입이 아님. 테스트는 instant 동등성 및 KST 변환 확인. 직접 SQL은 JPA auditing이 동작하지 않으므로 해당 테이블의 NOT NULL 시간을 명시. analysis_date/transaction_date 등 DATE는 LocalDate, trans_at/quote_as_of/data_as_of는 실제 조회·거래 시각이며 대체 금지.

## 5. 적용 및 검증 순서 (담당자 협의)

1. DB 담당자가 PR #48에서 두 결정(데이터 사전 기준/공통 시간 범위) 승인하고 DDL·사전·DB_RULES·BaseTimeEntity 주석 간 충돌 제거.
2. 데이터 담당자가 17개 매핑 및 code_kind 조회 조건, 출처 추적, SQL·JSON 동시 변경. 데이터 변경은 작업 브랜치에서 먼저, 이미 적재 DB에 전역 UPDATE 금지.
3. REST/AI 담당자가 #50/#52 mapper와 계약 확인. 부분 납부/취소/미확인 결과 보존. 실제 Enum 값은 명시적으로 parse/validate; 미지원 입력은 검증 오류/정책상 UNKNOWN, 절대로 SUCCESS/0으로 대체하지 않음.
4. BE #14 담당자가 도메인 Entity·Repository 구현. Java 타입 Long/BigDecimal/String/LocalDate/OffsetDateTime/Boolean(nullable), JSONB 매핑, FK/UNIQUE/소유권 및 감사 필드 정합성.
5. 개인 PostgreSQL 17에서 Hibernate 생성 스키마와 참고 DDL 비교; 필요한 테스트에서 `ddl-auto: validate`로 확인, 공유 DB 사용 금지. 상품 24 + 고객 482행, 중복 적재, 조회 및 Enum round-trip, 4/1/1 감사 컬럼 유형, KST/UTC 시각, 원래 0010001/검산값 보존. 실행/LLM 결과는 별도 기록.

## 6. 검증 상태

- 전수 사전 비교 / 매핑 dry-run: PASS (17컬럼, 193값, 미매핑 0; 현재 Seed는 미정규화)
- Java Entity/Enum 구현, 표준 DTO 검증, DB 실적재/테스트: NOT_RUN
- 코드/정본 ERD/Seed 변경: 없음. 이 문서와 JSON 2개는 리뷰 제안.
- [데이터 사전](https://github.com/won-payday/backend/blob/2197b624f7ae956f2a2bf4eaedd4e4fe1c9fb0ec/docs/erd/v2.0/DATA_DICTIONARY.md), [DDL](https://github.com/won-payday/backend/blob/2197b624f7ae956f2a2bf4eaedd4e4fe1c9fb0ec/docs/erd/v2.0/schema.sql), [BaseTimeEntity](https://github.com/won-payday/backend/blob/18801ab5f99347767a0987444d21382f2c90367c/src/main/java/com/won/payday/global/domain/BaseTimeEntity.java), [DB_RULES](https://github.com/won-payday/backend/blob/18801ab5f99347767a0987444d21382f2c90367c/docs/erd/DB_RULES.md), [OpenAPI](https://github.com/won-payday/backend/blob/6a8d39a463d4975ba104789398aaedfe3ecb8687/docs/api/openapi.yaml), [AI mapping](https://github.com/won-payday/backend/blob/367c08a59fffc608580add2bf31bf3a6c01c9527/docs/ai/DATA_MAPPING.md), [기존 Seed](https://github.com/won-payday/backend/tree/595f1c9534957ea6ff9dba5f44ebd2b291703f17/docs/seed/v1). 내부 Notion URL은 저장소 컨벤션에 맞춰 미기재.
