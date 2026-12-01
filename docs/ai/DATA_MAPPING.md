> **최신 기준은 [v5 최종 기획 검토안](personas-v5/README.md)입니다.** 아래 내용은 이전 계약의 보존본입니다. 기존 10회/RESPOND/FINALIZE·목표 점수·분석 이력 저장 규칙은 신규 구현에 사용하지 않습니다. 첨부 원문 대조 전 실제 호출 금지.

> **이전 v3 설계 문서입니다.** 12/01 최신 기획·계산 책임은 [성향별 AI v4 검토안](personas/README.md)을 참조하세요. 아래는 기존 이력이며 신규 구현 기준이 아닙니다.

# AI 데이터 매핑 — ERD v2.0 / OpenAPI v0.1.0 리뷰 제안

ERD #48, API #50, AI 원문 v3 기준. DB 필드와 DTO 명칭은 서로 같을 필요가 없고, 서버가 변환한다. 기존 Entity 미구현/ERD 미승인 상태로 아래는 개념 매핑이다.

| AI 입력/출력 | ERD 원천/저장 | REST 대응 및 처리 |
|---|---|---|
| analysisId, snapshotId, requestRevision, dataAsOf, analysisMode | analysis_run.id/revision/data_as_of/mode/input_snapshot_json | currentRun.runId/revision/dataAsOf/mode; snapshotId는 서버 생성 가명 메타데이터, 독립 DB 컬럼 없음 |
| salaryTransactionId, salaryDate, salaryAmount | allocation_plan.deposit_txn_id/this_payday/deposit_amount, bank_transaction | salaryTransactionId/depositAmount, 숫자 DB ID ↔ 가명 문자열 |
| allocationBudget, availableAllocationAmount, assignedBudget | allocation_plan.principal_amount, bank_account.withdrawable_amount, allocation_item 예약금 | allocationAmount와 실제 신규 가용액 분리. assignedBudget은 역할별 후보 예산, DB 컬럼 추가 아님 |
| dataLookupStatus | finance_sync.scope/lookup_status/data_as_of/all_pages_fetched | lookupStatuses 배열에서 범위별 요약. 성공 0건 vs 실패 분리 |
| accounts, existingReservations | bank_account, allocation_item, allocation_execution | 잔액/가용액, 이전 확보/미실행액 |
| historyCycles, bankTransactions, cardBills, cardTransactions | bank_transaction, card_bill, card_usage, card_bill_line, transaction_match | 과거 3개 급여 주기, 카드 승인/정산 중복 제거. 원문 적요/가맹점 이름 미전달 |
| plannedCashflows, availableMaturityFunds | planned_cashflow, expense_schedule, auto_transfer, savings_contract | calendar 및 upcomingEvents, 예정과 실적 구분 |
| loans, loanSchedules, loanRepayments, repaymentQuotes | loan, loan_schedule, loan_repayment, loan_repayment_quote, product_terms | 정확한 날짜/원금/총출금 견적. quoteId, feeAmount, settlementInterestAmount, otherSettlementAmount |
| savingsContracts, savingsDeposits, savingsBenefits, savingsBenefitProgress | savings_contract, savings_deposit, savings_benefit, savings_benefit_progress, product_terms | 실납입과 예정 납입 별도, 우대 인정 실적과 조건 |
| securitiesAccounts, securitiesHoldings, targetAssetRatio | securities_account, securities_holding, payday_setting | assetSummary; 순수 예수금과 상품 평가액 중복 제거, UNKNOWN 유지 |
| cashflowResult/debtResult/savingInvestmentResult | ai_analysis.result_json 및 agent_type/status | 내부 분석 원문만 저장, FE 원문 미노출 |
| customerAnswers, skippedQuestionIds, questions/nextQuestion | ai_question.question_key/question_text/answer_json/status | question.id는 서버 DB 숫자 ID. questionText→text; SINGLE_CHOICE→CHOICE; options.value→optionId; skipHandling→skipEffect; 이유는 근거 요약에서 구성 |
| allocationCandidates, recommendedCandidateId | ai_analysis.result_json, allocation_plan.initial_proposal_json | 추천 candidate 하나 선택 후 proposal.items. 미확인/불가 시 확정 금지 |
| executionItems | 확정 전 JSON, 승인 시 allocation_item 생성 | itemKey는 revision 내 임시 키; plannedAmount=신규 총출금 예산; scheduledTransactionId→plannedCashflowId; loanAccountId→loanId; quoteId→서버 검증된 LoanQuote DTO; 숫자 ID 변환 |
| modificationComparison | analysis_run.user_edit_json, ai_analysis.result_json | comparison.summary/benefits/tradeoffs/effects로 변환; 이번 계획만 수정 |
| reanalysisRequests | analysis_run/ai_analysis | 내부 호출 제어, FE raw JSON 노출 금지 |
| canConfirm, planStatus, analysisStatus | analysis_run.status, allocation_plan.status | LLM 의견을 서버 상태로 직접 복사하지 않음. NEEDS_INPUT→계획 NEEDS_INPUT, RUNNING은 run, 실패·보류는 구조적 검증 이후 매핑 |
| 실행 결과 | allocation_execution, allocation_item, bank_transaction | 실제 서버 실행 기록만 EXECUTED/PARTIALLY_EXECUTED; AI 출력에서 성공 상태 생성 금지 |

## DTO 값에 대한 미확정 사항
역할별 상세 입력은 원문에 필드명이 정의되지 않아 ERD 컬럼 및 금융 분석 필요 항목으로 제안했다. forecastPolicy, historyCycles, duplicateGroupId, 미청구 예상일, 금리 적용기간, 적금 후반부 제한/이자 계산 규칙, 펀드 클래스·수익률, assetScope 등은 기존 테이블의 약정 JSON/거래 매칭/조회·고객 정책에서 구성하거나 null로 제공한다. DB에 존재하지 않는 값은 임의 생성하지 않는다. enum 값의 세부 정책(quoteSource, assetClass, suitabilityStatus, selectionMode, taxBasis 등)은 팀 검토 후 ERD와 통일한다. requiredSavingsItems/requiredRepaymentItems/assetCoverage/calculationDetails/실행 항목의 내부 형태는 신규 제안이다.
