# 데이터 매핑 및 API 연동 초안

| 계약 | ERD v2.1 저장/조회 | 주의 |
|---|---|---|
| context, fact_pack | analysis_run.snapshot_key/fact_pack_version/fact_pack_json, revision 및 분석 기준시점 | 같은 plan/run/revision·고객 소유권 |
| cashflow | bank_account/bank_transaction/expense_schedule/planned_cashflow/card_usage/card_bill/transaction_match | 중복·취소·미청구·미납·목적성 자금 |
| debt | loan/loan_schedule/loan_repayment/loan_repayment_quote/product_terms | 계약·기준시점·견적 일치 |
| saving_investment | savings_contract/savings_deposit/savings_benefit/progress/securities_account/securities_holding/product_score_evidence/payday_setting | 현재 약정과 기존 계약 구분, 점수 1~6 |
| earmarks | fund_reservation, allocation_item 및 allocation_item_funding | 신규 원금과 기존 재원 구분 |
| questions/answers | ai_question.phase/answer_scope/owner_agent/affects_json/answer_json | LOCAL 원문 제한, 공통 갱신 시 새 버전 |
| calculation_requests/results | analysis_run.calculation_state_json/calculation_policy_version | 서버 계산 ID·입력·조건·시나리오·결과·근거·확실성 |
| prepare/output | ai_analysis.phase/agent_type/result_json/public_result_json | raw chain-of-thought 제외 |
| candidates | allocation_candidate.candidate_json/is_preferred/is_final/validation_status | 모델 제안과 서버 검증 분리 |
| meeting | ai_meeting_message.sequence_no/phase/candidate_id/reply_to_message_id | 복수 답변 참조 저장 방식 확인 필요 |
| selection/edit | allocation_plan.selected_candidate_id/initial_proposal_json/current_edit_json | 최초 선택 원안 불변 |
| execution | allocation_item/execution_total_amount, allocation_item_funding, allocation_execution | 완료는 모의 거래 성공, 증권입금≠매수 |

## DB 상태와 모델 status
READY → 단계 성공 후 DB SUCCESS(최종 COMPARE 전 전체 run은 RUNNING); NEEDS_INPUT/NEEDS_CALCULATION/NEEDS_REANALYSIS/BLOCKED/FAILED 대응. ANALYZE/PREPARE/RESPOND/FINALIZE/USER_EDIT/EXECUTION_RECHECK는 모델 mode, COMPARE/COMPLETE는 서버 stage. COMMON/PUDDING/WIBI/DUJI와 이전 역할 LEGACY 구분. 실제 DB 제약·Enum·Entity 정합화는 #48/#65에서 확인 필요.

## 프론트에 전달할 데이터 (REST #50 개정의 입력)
서버가 persona-public-result 구조에서 camelCase DTO로 변환. 외부 REST 경로·상태코드 확정은 #50에서 수행.
- context → analysisId, revision, snapshotId(외부 노출용 토큰 또는 생략), factPackVersion; stage/status.
- current_question → currentQuestion: questionId, askedBy, scope, text, affects, options, allowDirectAmount, allowSkip. 내부 답변/원천 자료 미노출.
- messages → messages[]: messageId, agentType, phase, sequenceNo, replyToMessageIds, candidateId, text; 근거는 공개 허용 요약만.
- final_candidates → finalCandidates[]: candidateId, agentType, totalNewAllocationKrw, items(6대 배분 항목/계좌 표시명/업무일/신규 배정·기존 재원·총액), advantages, downsides, conditions, 구성점수 비교, selectable, validationStatus, blockers. 선택 불가 이유 표시.
- selected_candidate_id → selectedCandidateId, edit_comparison → original/edited/changes/advantages/downsides/executable/blockers.
- 내부 DTO schema의 ID/근거/조건은 무조건 그대로 전송하지 않고 접근 권한/마스킹 검사와 사용자 표시명·날짜 매핑을 거친다. 실제 숫자는 서버에서 공급, 프론트 금융 계산 금지. HTTP 응답은 기존 {success,data,error} 유지.
- [public-result.json](../../../src/test/resources/fixtures/ai/personas/public-result.json)은 **화면 구조용** 3개 시연안(모두 selectable=false). #50의 camelCase Mock 및 날짜/계좌 표시값과 대조. 실제 개발·시연 기준은 기존 P01 금융 Seed이며, 이 파일의 기획안 가상 예시는 화면 형식 확인 전용이다. 기존 P01 데이터와 독립 검산 자료는 변경하지 않으며 실제 계산값과 시연 Mock은 별도로 정합화해야 한다.
