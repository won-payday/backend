# 팀 입력 데이터 명세 ↔ 서버 계약 매핑

근거: [AI별 입력 데이터 원문](source/AI-input-data.md), [팀 프롬프트 원문 계약](TEAM_SOURCE_CONTRACT.md). MD는 논리 항목 목록이지 기관별 API 필드 또는 완성된 JSON 예시가 아니다. 아래는 기존 서버 내부 v5 구조를 재사용하는 **구현 매핑 제안**이다. 실제 시연은 기존 P0/P01~P05 및 독립 검산 58건 기준. 모델 응답과 서버 내부 DTO를 그대로 동일시하지 않는다.

| 입력 문서 범위 | 기존 내부 스키마/구조 | 백엔드 조립·검증 기준 |
| --- | --- | --- |
| 공통 요청·자금 (7~12행) | context, analyze-input.salary_transaction_ref/salary_amount_krw/allocation_budget_krw/available_allocation_krw, salary_day, lookup_status, cashflow.earmarks/prior_unexecuted | 선택한 급여·기준시각·스냅샷·버전 확인. 기관 실패/미보유/0 구분. 완료 거래·기존 확보금은 서버 거래/예약과 대조. 완료 거래 전역 요약 전달 여부는 어댑터에서 확인 |
| 입출금 (13~23행) | analyze-input.cashflow.accounts/completed_salary_cycles/planned_flows/card_bills/earmarks/prior_unexecuted/forecast_policy_ref, common_answers, calculation_results | 마스킹된 3개 완료 주기·급여/생활계좌·분류·중복 그룹·청구/미납·미청구·만기 유입을 실제 출금과 소비 분석에서 구분. 예측 정책/상단 시나리오는 서버 계산값. 계산 불가 UNKNOWN/BLOCKED |
| 대출 (24~32행) | analyze-input.debt.contracts/quotes/completed_repayments, calculation-result.effects/option | 기존 약정 버전, 필수 납부·정산 이자·총 출금액·면제 한도·부분상환·기존 확보금·비교기간을 검산 |
| 예적금 (33~40행) | analyze-input.saving_investment.contracts, planned_flows/earmarks, calculation-result.effects/option | 기존 계약·금리·세금·절사·납입 실적·한도·조건별 최소액·유지기한을 검증. 납입과 선택 우대 구분 |
| 증권·구성 (41~47행) | saving_investment.holdings/securities_accounts/salary_already_in_assets, fact-pack.current_asset_score, calculation-result.asset_score/effects | 원화 평가액·위험 등급·신용 등급·분모·미분류·예수금·기존 주문과 보유 상태를 서버가 확인. 이체 직후 및 매수 가정 점수는 서버 결과, 매수 완료 아님 |
| 준비 공통 (48~53행) | prepare-input.context/fact_pack/private_answers/calculation_results/local_context, fact-pack.options/mandatory_obligations/earmarks | 같은 버전 공통 사실·의무·확보금·예산·검증 옵션. 공통 답변 반영 후 새 버전, 개인 답변 자기 역할만. 원문 답변은 server question_id+answer로 투영; 값·권한은 서버 질문 기록과 대조 |
| 푸딩 (54~56행) | 공통 예측·earmarks·local_context | 기존 유보액과 소비 변동에서 중복 차감. 신중하다는 이유로 질문하지 않는다 |
| 위비 (57~58행) | 계산 결과 effects, 현재 구성·local_context | 같은 기간·과세 기준·혜택·수수료·유동성. 의례적 우대 질문 금지 |
| 두지 (59~61행) | local_context.constraints/forecast_scenarios/options, 검증 계산값 | 고객 명시 한도와 조건부 계획. 조건부 절감은 해당 안만 재계산. 신규 투자계좌 입금이 실제로 갈릴 때만 질문 |
| 회의 (62~65행) | meeting-state/public-card/speech, wire-meeting-request/wire-public-speech | 세 역할 모두 동일 버전 VALID 이후 서버 고정 ID 발급. 공개 카드·발언·근거만 투영. 원문 payload 7개 필드 외 개인 답변·원본 후보·검증 오류 원문은 전송 금지. 내부 permitted_candidate_ids는 서버가 확인. 발언 ID↔턴 매핑 및 좌석 방향 고정 |
| 수정·실행 (66~69행) | compare-request 내부 selected_original/edited/calculation_results/validation/changes; 승인·실행 DB | 수정 전후 검증값과 동일 기준 견적만 비교. 모의 실행 전 최신 잔액·견적·완료 거래 검증. AI 설명 결과를 실행 권한으로 사용하지 않음 |

## 원문과 논리 문서의 표현 차이
- MD의 local_condition(52, 60행)은 내부 조건/시나리오로 유지 가능. 원문 QUESTION scope는 fact/global_constraint/local_preference 세 종만. 별도 네 번째 wire 값은 금지. 고객이 확인한 로컬 선호의 적용 범위/조건을 서버가 저장하며 공통 사실로 승격하지 않는다.
- MD의 본안·조정 후보, permitted_candidate_ids는 준비 중 비교 또는 서버의 검증 근거로 해석한다. 최종 출력은 각 역할 PLAN 하나, 회의에서 변경 불가.
- PREPARE의 점수 분포는 계산 결과로만 전달한다. PLAN wire 출력에서 plan_id/agent_type/context/score/validation_status를 금지; 서버만 발급·계산·검증한다.
- 입력 문서의 "공통 분석 AI · 수정·실행"은 수정 설명 단계와 서버 실행 단계로 분리. LLM에 거래 승인/실행 권한 없음.

## 구현 전에 확정할 상세 매핑
1. 공통/준비/수정 payload는 원문의 봉투 필드만 확정되어 있고 상세 키·타입 예시 없음. 기존 내부 DTO와 증거·옵션·원문 question_id+answer를 투영할 어댑터 필요. 기존 내부 스키마를 모델 출력 validator로 사용하지 않는다.
2. FACT_PACK 중첩 값·PLAN premises/benefit/tradeoff 타입, category 코드, choice.value 표현 및 직접 금액 입력 방식, CALC operation 및 입력 whitelist, COMPARE 배열 항목, 발언 ID 타입은 팀 검토 필요. operation이 미등록이거나 입력이 맞지 않으면 서버 실행 금지.
3. 기존 내부 29종 스키마는 논리 구조 검토안이다. 입력 문서 모든 행의 실제 공급·단위·값 정합성(#65, #60)을 검증해야 한다. 특히 완료 거래, 기관 조회 상태, 계획 잠금, 계약 기준일 및 개인 답변 원천 검증.
4. 등록표의 wire-request는 봉투 검사 전용, 회의 wire-meeting-request는 공개 투영 제안. 상세 매핑 승인·금융 검산·P01 시연 통합 테스트 및 실제 호출 전 검증기 연결까지 activation_allowed=false.
