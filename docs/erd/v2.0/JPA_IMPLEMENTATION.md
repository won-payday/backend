# JPA 구현 대조 — 통합 Draft #65 / Issue #64

기준: ERD #48 (2197b624f7ae956f2a2bf4eaedd4e4fe1c9fb0ec), schema_model.json 및 schema.sql; 아직 승인되지 않은 설계 검토안. 스키마 자체를 수정하지 않는다. 생성된 Entity/Repository는 개발용이며 최종 팀 검토 필요.

## 구현 요약

- 34 Entity, 34 Repository, 554 컬럼 (감사 컬럼은 상속 포함), 97 단일 FK (읽기 전용 LAZY 연관, 스칼라 식별자가 쓰기 원천), 32 UNIQUE, 8 INDEX, 136 CHECK 표현식 (테이블별 AND 결합), 67 enum 컬럼. 데이터 사전 및 DDL의 닫힌 값 집합만 EnumType.STRING으로 매핑; 원본 코드·열린 문자열은 String으로 유지.
- BIGINT=Long, INTEGER=Integer, NUMERIC=BigDecimal, DATE=LocalDate, TIMESTAMPTZ=OffsetDateTime, JSONB=Hibernate JSON raw String, CHAR/VARCHAR 길이 명시. nullable은 boxed 타입으로 표현한다.
- 소유권 경로가 있는 고객 데이터는 findAllOwnedByUserId/findOwnedById를 사용한다. JpaRepository의 무제한 findAll/findById를 업무 API에서 직접 사용하지 않는다. 연결된 다른 ID들의 교차 고객 소유권·상품 약정 일치 검증은 서비스에서 추가 구현해야 한다. Entity를 HTTP/AI 응답으로 직접 반환하지 않는다.
- 두 복합 FK(allocation_plan의 (id, confirmed_run_id) DEFERRABLE INITIALLY DEFERRED 및 ai_question의 (plan_id, run_id))는 Hibernate 자동 생성으로 동등하게 재현하지 않는다. 참고 DDL에 유지하며 스키마 초기화/검증 및 서비스의 plan-run 일치 검사 필요. Hibernate validate만으로 모든 제약을 보장할 수 없다. CHECK는 각 테이블에서 하나의 AND 식으로 매핑(논리 동등성, 이름은 별도).
- DB 접속 및 실제 PostgreSQL/Hibernate 검증은 후속. 기존 개인 payday_seed_review는 이미 DDL과 Seed를 적용한 검토 DB이므로 ddl-auto=validate로만 사용한다. 공유 환경 적용, 자동 Seed 적재 없음.

| 테이블 | Entity | 소유권 조회 경로 | 감사 상속 |
|---|---|---|---|
| users | PaydayUser | id | CreatedTimeEntity |
| bank_account | BankAccount | userId | - |
| payday_setting | PaydaySetting | userId | UpdatedTimeEntity |
| finance_sync | FinanceSync | userId | - |
| bank_transaction | BankTransaction | accountRef.userId | - |
| expense_schedule | ExpenseSchedule | userId | - |
| auto_transfer | AutoTransfer | sourceAccountRef.userId | - |
| financial_product | FinancialProduct | 공개 상품 | - |
| product_code | ProductCode | 공개 상품 | - |
| product_terms | ProductTerms | 공개 상품 | - |
| product_rate_option | ProductRateOption | 공개 상품 | - |
| savings_contract | SavingsContract | userId | - |
| savings_benefit | SavingsBenefit | 공개 상품 | - |
| savings_benefit_progress | SavingsBenefitProgress | contractRef.userId | - |
| savings_deposit | SavingsDeposit | contractRef.userId | - |
| loan | Loan | userId | - |
| loan_schedule | LoanSchedule | loanRef.userId | - |
| loan_repayment | LoanRepayment | loanRef.userId | - |
| loan_repayment_quote | LoanRepaymentQuote | loanRef.userId | - |
| card | Card | userId | - |
| card_bill | CardBill | userId | - |
| card_usage | CardUsage | cardRef.userId | - |
| card_bill_line | CardBillLine | billRef.userId | - |
| securities_account | SecuritiesAccount | userId | - |
| securities_holding | SecuritiesHolding | accountRef.userId | - |
| securities_transaction | SecuritiesTransaction | accountRef.userId | - |
| planned_cashflow | PlannedCashflow | userId | - |
| transaction_match | TransactionMatch | bankTransactionRef.accountRef.userId | - |
| allocation_plan | AllocationPlan | userId | BaseTimeEntity |
| analysis_run | AnalysisRun | planRef.userId | CreatedTimeEntity |
| ai_analysis | AiAnalysis | runRef.planRef.userId | CreatedTimeEntity |
| ai_question | AiQuestion | planRef.userId | - |
| allocation_item | AllocationItem | planRef.userId | CreatedTimeEntity |
| allocation_execution | AllocationExecution | itemRef.planRef.userId | - |

검증 상태: 생성 시 DDL/model 컬럼 554개 일치, 타입·enum 값 집합 및 FK 경로 정적 대조. Java 컴파일/CI/실제 DB는 별도 기록. 다음 단계는 DB 조회 통합 테스트 및 공통 금융 조회 서비스/AI 입력 조립.

## 격리 PostgreSQL 검증 방법

`SeedJpaReadIntegrationTest`는 명시적으로 활성화한 경우에만 실행된다. CI의 별도 JPA Seed 검증 워크플로는 임시 PostgreSQL 17 서비스에 참고 DDL과 합성 Seed를 적재한 뒤, Hibernate validate, 28개 테이블 COUNT(506행), P01 실제 Repository 및 P02 교차 소유권 조회, JSONB를 읽기 전용으로 검증한다. 공유 DEV/PRD 및 실제 모델 호출 없음. CI의 DB 비밀번호는 해당 일회성 컨테이너에서만 사용하는 합성 값이다.

개인 Windows CMD에서 이미 적재된 payday_seed_review를 재사용한다면:

~~~cmd
set "PAYDAY_JPA_INTEGRATION_TEST=true"
set "PAYDAY_JPA_TEST_DB_URL=jdbc:postgresql://localhost:5432/payday_seed_review"
set "PAYDAY_JPA_TEST_DB_USERNAME=wlp"
set "PAYDAY_JPA_TEST_DB_PASSWORD=본인_로컬_DB_비밀번호"
gradlew.bat test --tests "*SeedJpaReadIntegrationTest" --tests "*ErdJpaMappingTest"
~~~

실제 비밀번호는 공유하지 않는다. 위 테스트는 로컬/CI loopback 전용이며 DDL 변경 없이 validate로 실행된다. Seed 1,277개 Enum 값 정적 대조 오류 0. CI 실행 결과는 PR Checks에서 확인한다.
