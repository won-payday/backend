# ERD v2.0 — 이전 기능 구현 계약 (리뷰용)

> 이전 설계 재현용이며 현행 기획/AI/계산 계약으로 사용하지 않는다. 최신 기준은 [v2.1 무결성 및 실행 계약](../v2.1/INTEGRITY_RULES.md) 및 [계산 계약](../v2.1/CALCULATION_CONTRACT.md). 아래 상태·동시성 수정은 이전 설계에도 필요한 오류 보완이며, 구버전 LLM 담당 정책을 현행으로 복원하는 것이 아니다.

## 공통 규칙

- 인증 사용자 기준 Repository 쿼리에서 모든 관련 ID의 소유권을 검사한다. FK가 존재하는 것만으로 고객 소유권이 보장되지 않는다. `payday_setting.salary_account_id`와 `allocation_plan.deposit_txn_id`, 카드·대출·저축·증권·출금 계좌, 예정 거래와 실행의 고객 일치 검증 필수. FK 대상의 유형과 `product_terms` 약정 상품 일치, `savings_benefit_progress.benefit_id`의 적용 약정 일치, `loan_schedule`/`loan_repayment_quote`/`allocation_item`의 대출 일치 검증.
- 금액 원 단위 정수, 날짜 KST, 시간대 없는 날짜에 임의 00:00을 만들지 않는다. API 금리 수치가 퍼센트 단위인지 확인 후 비율로 정규화한다. 미확인 값은 null, 조회 상태 및 근거 표시. `source_row_key`는 mock 고정 식별자로 재조회 멱등 처리.
- `finance_sync`의 목록·상세·거래 페이지 조회의 완전성을 별도로 확인한다. 마지막 실패가 있는데 이전 성공값만 골라 현재 성공으로 처리하지 않는다. 조회 시각/기준일 차이도 스냅샷에 남긴다.
- LLM은 계산과 판단을 수행한다. 서버는 SQL/FK, 합계·음수·상태·실행 총액 등 구조적 무결성과 데이터 유효성을 확인한다. 비용 최적화·금융 계산 함수는 구현하지 않는다.

## 1. 기능별 저장/조회

| 단계 | 읽기 | 쓰기 | 검증/출력 |
|---|---|---|---|
| 1. 첫 이용 | users, bank_account, savings_contract, securities_account, securities_holding, finance_sync | payday_setting, expense_schedule | 급여계좌 본인 소유, 목표 비중 0~1, 합 1; 자산 범위/미분류 표시 |
| 2. 급여 입금 감지 | bank_transaction, payday_setting | bank_transaction 분류, allocation_plan(고객 시작 시) | SALARY+CONFIRMED+IN+확인된 중복 없는 거래만. 같은 급여 재시작은 기존 plan 반환 |
| 3. 분석 시작 | 금융 조회 상태/3개 급여 주기/실제 잔액/예정 출금/이전 확정 항목 | analysis_run, ai_analysis | 같은 dataAsOf, 조회 범위, 가명 ID, 실제 조회 실패와 0 분리 |
| 4. 질문 | ai_analysis, ai_question | ai_question, 새 analysis_run | 한 논점씩; 금융사 조건은 고객에게 묻지 않음; 스킵 및 이전 답변 사용 |
| 5. 최초안·수정안 | 최신 분석 결과, initial_proposal_json | ai_analysis, allocation_plan.initial_proposal_json, 새 run(USER_EDIT) | 최초 추천과 수정된 배분 비교, 변경 이유·장단점, 실행 가능성 재검사 |
| 6. 확정 | 최신 READY 계획, 성공한 총괄/단일 결과 | allocation_plan.confirmed_run_id, allocation_item | 승인 요청 당시 분석 revision과 현재 revision 일치, 동일 요청 멱등, 합계 = principal_amount |
| 7. 모의 실행 | item, 조회된 실제 가용액, quote, schedule, 이전 성공액 | analysis_run(EXECUTION_RECHECK), allocation_execution, 모의 거래 및 잔액, item/plan | 실행 승인, 잔액·견적 재확인, 부분 성공 기록, 실패 시 실행 성공액 저장 금지 |
| 8. 대시보드 | confirmed plan/items/executions, planned_cashflow, bank_transaction, holdings | 읽기 위주 | 이전 계획, 예정·확정 지출, 실행액/미실행액, 자산 목표/현재 비중; 최신 조회 상태 |

## 2. AI 공통 스냅샷 구조 (JSON 계약 제안)

`analysis_run.input_snapshot_json`은 전체 API 원문을 복제하는 용도가 아니다. 해당 분석에 필요한 비식별 DTO와 출처 ID, 기준시각을 유지한다. JSON camelCase, 날짜 ISO-8601, 사용자 식별자는 별도 전달하지 않는다.

```json
{
  "analysisId": "AN-1",
  "dataAsOf": "2026-11-30T12:00:00+09:00",
  "mode": "INITIAL",
  "salaryTransactionId": "TX-1",
  "salaryAmount": 3200000,
  "allocationPrincipal": 3000000,
  "thisPayday": "2026-11-25",
  "nextPayday": "2026-12-25",
  "comparisonEndDate": "2026-12-25",
  "lookupStatuses": [{"scope":"LOAN","status":"SUCCESS","sourceIds":["SYNC-1"]}],
  "historyCycles": [{"from":"2026-08-25","toExclusive":"2026-09-25","lookupStatus":"SUCCESS"}],
  "accounts": [], "transactions": [], "plannedCashflows": [],
  "existingReservations": [], "loanContracts": [], "loanSchedules": [],
  "repaymentQuotes": [], "savingsContracts": [], "savingsDeposits": [],
  "savingsBenefits": [], "benefitProgress": [], "securitiesAccounts": [],
  "securitiesHoldings": [], "assetScopePolicyVersion": null,
  "targetStableRatio": 0.6, "targetRiskRatio": 0.4,
  "answers": []
}
```

위 JSON은 필드 형태 예시이지 실제 분석 가능 페르소나나 금융 계산 정답이 아니다. 세 주기의 완전한 거래를 제공할 때 historyCycles를 3개 전달한다. 실제 일자/주기/비교 종료일은 고객과 시나리오 기준이다. 결과가 불완전하면 빈 배열만 보고 미보유로 판단하지 않는다.

### AI별 입력 조립

| 역할 | DB에서 가져올 데이터 | 반환 결과 (ai_analysis.result_json) |
|---|---|---|
| 입출금 | payday_setting, bank_account, bank_transaction, expense_schedule, auto_transfer, planned_cashflow, card, card_bill, card_usage, card_bill_line, transaction_match, 기존 allocation_item/execution | 생활비 예측, 확정 의무액, 계좌·날짜별 부족일/부족액, 기존 확보액, 신규 필요액, 근거 거래/예정 ID, 질문 |
| 대출 | loan, applied product_terms, loan_schedule, loan_repayment, loan_repayment_quote, 기존 planned_cashflow 및 allocation_item/execution, finance_sync | 필수 상환액, 원금·실행일별 후보, 수수료, 정산 이자/기타비용, 총출금액, 동일 기간 비교효과, 견적 ID 및 미확인 조건 |
| 저축·투자 | savings_contract, savings_deposit, savings_benefit, savings_benefit_progress, product_terms, 예정 자동이체, 기존 확보액, securities_account/holding, payday_setting, finance_sync | 일반이자·우대이자 차액, 실제 납입 가능액, 인정 실적, 조건부 혜택, 현재/목표/예상 비중, 현금 보류, 미분류 |
| 총괄/단일/성향별 | 공통 스냅샷 + 유효한 전문 결과(구조별), 최초 추천 요약, 사용자 답변·수정 | 신규 배분 항목별 금액·일자, 계획 상태, 근거/불확실성, 장단점/수정 효과, 재분석 요청 |

역할별 DTO에는 필요한 값만 전달하고, 서버 DB 키는 ACC-1/LOAN-1/TX-1 등 요청 단위 가명 키로 변환한다. 역매핑은 서버가 소유권 및 스냅샷 범위에서만 수행한다. 고객 실명/이메일/회사명/계좌·카드 번호/가맹점명/원문 적요/토큰은 AI에 보내지 않는다. 금액·날짜·금융 상품명은 계산 근거로 그대로 필요하다.

## 3. 현금흐름과 중복 방지

1. 은행 `trans_type` 02/05/07/99는 OUT, 03/04/06/98은 IN으로 매핑; 01 신규는 문맥 확인. `trans_class`는 채널 텍스트이지 소비 분류가 아니다. 급여는 회사 가명 매칭·적요·고객 확인 등으로 분류한다. 계좌 이동은 신규 소득에서 제외.
2. 거래 분류 7가지: FIXED_LIVING / FIXED_SAVING / FIXED_DEBT / VARIABLE_INCLUDED / VARIABLE_EXCLUDED / TRANSFER_DUPLICATE / NEEDS_CONFIRMATION. SALARY 및 OTHER_INCOME, UNKNOWN은 추가 입금/미분류 상태. `classification_status`와 `dedup_status`는 별도로 관리.
3. 신용카드 승인 소비는 생활비 패턴용, 결제일 출금은 현금흐름용. 신용 승인 금액과 카드대금을 동시에 생활비 소비로 더하지 않는다. 체크카드는 승인/은행 출금 중 소비 한 번만. 실제 잔액에는 이미 출금된 거래가 반영되어 있으므로 미래 예정 지출로 다시 차감하지 않는다.
4. 은행 내부이체, 카드 정산, 저축 납입, 대출 상환, 증권 이체는 검증된 `transaction_match`로 연결한다. 매칭은 금액 분할을 허용하되 동일 링크 중복 생성 금지, 동일 은행 내부이체는 작은 ID→큰 ID로 정규화. 매칭 합계는 해당 이벤트 내 원본액 초과 금지(서로 다른 분석 관점의 링크를 한 합계로 섞지 않음). 취소/정정은 원거래 연결과 부호로 보정하며 취소된 원거래와 취소액을 둘 다 빼지 않는다.
5. `planned_cashflow`에 결제 예정일/지정일/실제 처리일을 분리. 카드 확정 청구 우선, 확인되지 않은 미래 청구는 추정. 약정 정기 원리금과 고객 희망 적금은 의무 수준이 다르다. 동일 의무를 원천/예정/기존 확보액으로 세 번 반영하지 않는다.
6. 급여일 이후 분석 시 현재 조회 잔액을 기준으로 한다. 현재 계좌잔액에서 신규 배분 원금과 이전 미사용 예약 재원을 별도 구분하되, 미배분 월급을 다시 더하지 않는다. 출금 가능액이 부족하면 신규 원금을 줄이거나 보류한다. 마이너스 대출 한도나 신용융자를 새 현금처럼 사용하지 않는다.
7. `planned_cashflow` 지급 완료액은 확인된 매칭/거래에서 조회한다. 신규 필요액은 예정액·실제 완료액·기존 확보액을 구분하여 LLM에 제공한다. 날짜·계좌별 출금 가능성 확인, 별도 비상금 목표 없음.

## 4. 금융상품 판단 근거 데이터

- 적금 당월 납입액은 완료된 `savings_deposit` 거래의 해당 약정 기간 내 납입액에서 취소/인출 효과를 구분해 조회한다. 월 납입 신청액, 기존 자동이체 예정액과 다르다. 월 한도는 기존 실제 납입과 예정 거래를 별도 제공한다. `savings_benefit_progress`의 인정 횟수는 실제 은행 인정 데이터 또는 합성 가정이며, 단순 납입 회차를 자동이체 인정 회차로 간주하지 않는다. 예약만으로 인정 완료 처리 금지.
- `loan_schedule`의 실제 지급 이력은 `loan_repayment`로 조회한다. 정기 회차의 원금·이자·기타액과 미납액을 중복 계산하지 않는다. `next_interest_repay_date`는 이자 상환일이지 확정 원리금 납입일이 아니다. 견적 ID/실행일/원금/기준시각·유효성/계약 버전/가용자금에 일치하지 않으면 기존 견적을 재사용하지 않는다. 새 후보액에 견적이 없으면 보류/조건부.
- 견적의 총출금액 = principal + fee + settlementInterest + otherSettlement. accruedInterest는 별도 정보로 두어 중복 가산 금지. 확인된 모의 견적의 구성 금액 합계만 검증한다. 동일 원금 및 비교 종료일, 계약/시나리오의 조건을 비교. 금융 효과 자체는 LLM 추정값이다.
- 자산 비중은 실제 보유 금융자산, 예수금, 현금성 자산의 범위를 명시. 동일 기준일의 `securities_account.base_date`와 `securities_holding.base_date`를 사용하고, 순수 예수금과 CMA/MMF 상품 평가액을 합산하되 연계 은행예수금 중복 제거. 미분류 자산을 임의 안정으로 처리하지 않는다. 고객 목표 비중을 이번 월급 비율로 고정하지 않는다. 기존 총액에 이번 월급이 이미 포함되어 있다면 신규 배정액을 다시 더하지 않는다. LLM에는 기준 자산 목록과 이번 배분 전후 자금 이동을 전달한다. 자산 범위 미확정/조회 누락 시 비중은 조건부 또는 보류.

## 5. 분석과 수정 상태 전이

```mermaid
stateDiagram-v2
    [*] --> DRAFT
    DRAFT --> NEEDS_INPUT
    NEEDS_INPUT --> DRAFT: 답변 / 스킵 후 새 revision
    DRAFT --> READY_FOR_CONFIRMATION: 유효 결과
    DRAFT --> INSUFFICIENT_FUNDS
    INSUFFICIENT_FUNDS --> DRAFT: 미승인 계획 원금 수정 또는 재원 재확인
    BLOCKED --> DRAFT: 미승인 계획 원인 해소 후 재분석
    DRAFT --> BLOCKED
    READY_FOR_CONFIRMATION --> DRAFT: 고객 수정 / 재분석
    READY_FOR_CONFIRMATION --> CONFIRMED: 고객 승인
    CONFIRMED --> PARTIALLY_EXECUTED
    CONFIRMED --> COMPLETED
    PARTIALLY_EXECUTED --> COMPLETED
    DRAFT --> CANCELLED
```

- 최초 분석 `INITIAL`, 고객 답변 또는 전문 재호출 `REANALYSIS`, 고객 변경 `USER_EDIT`, 실행 전 `EXECUTION_RECHECK`. 고객 변경은 새로운 분석 revision과 비교 요약을 남기고 `payday_setting.target_*_ratio`를 갱신하지 않는다. 최초 추천 요약은 비교용이다. 고객 수정안까지 LLM이 다시 금융 효과·장단점을 계산한다.
- `is_current` 유니크 인덱스로 계획당 현재 분석 최대 1개. 새로운 revision 생성 및 이전 현재 상태 해제는 같은 트랜잭션. 기존 최신 결과가 유효한지 확인한 뒤 고객 확정. 파싱 실패/모델 실패는 실패 상태. 대출 역할 NOT_APPLICABLE은 완전 조회 확인 후만. 필수 정보 부족 시 결과 확정 금지.
- 질문은 `question_key`로 같은 의미의 재질문 방지. `OPEN` 최대 1개는 서비스에서 검증; 새 답변/명시적 변경은 새 revision을 생성한다. 금융사 약정 미확인은 고객에게 임의 금리 등을 묻지 않고 UNKNOWN/조건부 처리한다. 내부 재분석 1라운드는 현재 제안, 실패 재시도와 구분한다.
- 승인 후 `allocation_plan.confirmed_run_id`는 유지. 실행 재확인은 확정 계획을 덮어쓰지 않는다. 이미 성공한 거래와 확정 금액을 수정할 정책은 별도 합의; 이번 MVP는 무단 재확정 금지.

## 6. 확정·실행·부분 실행 트랜잭션

**확정:** 소유권 + 현재 성공 run + READY_FOR_CONFIRMATION + 고객 승인 + `lock_version`을 확인한다. 같은 트랜잭션에서 신규 배분 원금과 항목 합계 일치, 이미 확보한 타 계획 자금을 새 예산으로 중복 사용하지 않음, 계좌별 실제 재원 확인, 계획 항목 생성/확정 시각 기록. 실패하면 저장하지 않거나 BLOCKED 상태. 계획 lock_version만으로 동일 계좌의 재원을 보호할 수 없으므로, 고객 users 행을 먼저 잠그고 관련 계좌·계획·항목·재원 행을 일정한 순서로 잠근 후 최신 가용액을 재검증한다. 나중에 확정하는 계획은 먼저 확보된 자금을 중복 사용하지 않는다.

**추가 상환:** `allocation_item.planned_amount`는 원금만이 아니라 이번 계획의 총 출금 예산이다. 견적 원금은 quote에서 읽는다. 실행 전 실제 남은 재원과 최신 견적을 확인하고 부족하면 고객이 부분 실행/보류를 선택. 부분 실행은 새로운 정확한 금액 견적을 사용한다(금액 비례 수수료 임의 적용 금지).

**모의 실행:** 고객·계좌·항목·실행 기록 잠금 후 최신 성공 합계 및 잔여액을 검사한다. 접수 기록 PENDING은 별도 트랜잭션에서 먼저 커밋한다. 금융 실행은 성공 상태와 잔액·상품·거래를 같은 트랜잭션에서 커밋하고, 실패하면 금융 변경 전체를 롤백한다. 롤백 완료 후 독립 트랜잭션에서 최신 실행 상태를 재조회하고 아직 PENDING이며 금융 변경이 미반영된 것이 확인된 경우에만 FAILED(기술 오류) 또는 DEFERRED(조건 재확인 필요)를 기록한다. 이미 커밋된 성공은 덮어쓰지 않는다.

**중단·재요청:** 서버 중단으로 PENDING이 남으면 접수 시각·처리 기한과 동일 잠금 순서를 적용한 복구 작업으로 결과를 확인하고, 실패가 확인된 건만 별도 커밋한다. 확인 불가하면 상태를 추정하지 않는다. 같은 멱등 키·동일 요청은 기존 실행 ID와 현재 결과(처리 중 포함)를 반환하고 실행을 다시 시작하지 않는다. 다른 요청에 같은 키를 쓰면 충돌 처리하며, 새 키도 처리 중인 항목에는 허용하지 않는다. 실패·부분 성공 후 고객 재요청은 최신 조건과 잔여액을 다시 확인한다. **현행 구현의 접수 시각, 요청 해시, 중복 PENDING 제약 및 복구 상세는 [v2.1 실행 실패와 중단 복구](../v2.1/INTEGRITY_RULES.md#5-실행-실패와-중단-복구-p0-구현-계약)를 따른다.** v2.0 스키마는 이전 재현용으로 유지한다.

관측된 기존 정기 출금은 OBSERVED_SETTLEMENT로 기록하며 고객이 페이데이에서 새로 실행한 거래로 표시하지 않는다. 동일 관측 거래를 여러 항목에 연결하는 경우 승인된 매칭 금액 합계를 초과할 수 없다. 실거래 연동 없음.

- `successfulAmount = SUM(executed_amount WHERE status IN ('EXECUTED','PARTIALLY_EXECUTED'))`. `unexecutedAmount = planned_amount - successfulAmount`. 해제액은 미실행액에 포함하고 별도 표기한다. `reserved_amount + released_amount + successfulAmount <= planned_amount`를 서비스 트랜잭션에서 검증한다.
- 예: 계획 총액 600,000원, 재확인 후 400,000원 총출금 성공 → 실행 400,000원 / 미실행 200,000원. 별도 수수료가 있다면 400,000원이 원금인지 총출금액인지 견적/응답에서 명확히 구분한다. 추가 이자 계산 정답이 아니라 상태 전이 예시이다.
- 생활비 KEEP은 별도 금융거래 완료가 아니라 확보 상태. 이미 확보된 생활비 재원은 실제 확인된 출금 관측/해제 정책에 따라 줄인다. 투자 방향 배정은 실제 매수 완료 아님. `CASH_HOLD`는 보류, 예수금 이체를 모의 지원하면 해당 이체 결과만 완료 표시한다.
- 예정일 표시는 별도 지급 스케줄러 없이 가능하다. 단, 최신 v2.1의 중단된 실행 복구 작업은 별도로 필요하다. 알림 영구 저장은 v0.1 미확정 항목이므로 테이블 미추가.

## 7. 필수 검증 케이스 (구조/상태 검증, 금융 기대값 별도)

| ID | 조건 | 확인할 결과 |
|---|---|---|
| DB-01 | 같은 확정 급여 거래로 동시 배분 시작 | plan 1개, 중복 요청 기존 반환 |
| DB-02 | 성과급 또는 본인 계좌 이체 | SALARY 계획 생성 금지 |
| DB-03 | 거래번호 없음, 동일 날짜·금액 두 건 | 동일 거래로 함부로 병합하지 않음 |
| DB-04 | 카드 승인+신용카드 출금 / 체크카드 승인+은행 출금 | 소비와 현금흐름 각각 중복 없음 |
| DB-05 | 청구서 하나에 카드 두 장, 할부 거래 여러 회차 | 원거래와 청구액 별도, 회차 중복 없음 |
| DB-06 | 조회 실패와 성공 0건 | 대출 AI 생략 조건 다름 |
| DB-07 | 자동이체 등록은 존재하지만 처리 실패 | 우대 실적 완료로 표시하지 않음 |
| DB-08 | 월 한도 중 실제 납입·예정 납입 존재 | 실제와 조건부 구분, 약정 미확인 null |
| DB-09 | 견적 원금 같고 날짜 다름, 발생 이자와 정산 이자 존재 | 동일 비교기간; 발생 이자 총출금액 중복 금지 |
| DB-10 | 견적 유효기간 경과 또는 원금 변경 | 실행 재확인, 없으면 보류 |
| DB-11 | 예수금·CMA·은행 연계 계좌 중복 | 자산 구성 중복 제거, 미분류 UNKNOWN |
| DB-12 | 고객 금액 수정 | 이전 추천 요약 보존; 장기 목표 변경 안 함 |
| DB-13 | 승인 시 revision 변경 | 이전 결과 확정 금지 |
| DB-14 | 60만원 계획, 40만원 총출금 성공 | 실행 40 / 미실행 20, 추가 성공액 상한 확인 |
| DB-15 | 같은 idempotencyKey 재요청 | 성공 거래 한 번만 반영 |
| DB-16 | 다른 고객의 대출/계좌/견적 ID 사용 | 소유권 검증 실패, 변경 없음 |
| DB-17 | 카드론/리볼빙 포함된 청구서 | 전략 제외·범위 경고, 실제 의무 청구액 누락 금지 |
| DB-18 | 모델 JSON 실패 또는 필요한 근거 ID 없음 | 유효한 확정 계획/실행 없음 |

팀이 보유한 금융상품 검산용 기대값과 페르소나 fixture는 별도 사용한다. 이 문서는 테스트 설계이며 실제 테스트 실행 결과가 아니다.
