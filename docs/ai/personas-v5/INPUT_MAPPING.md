# 팀 입력 데이터 명세 ↔ 서버 계약 매핑

근거: 저장소의 [기존 AI별 입력 MD](source/AI-input-data.md)와 [원문 계약](TEAM_SOURCE_CONTRACT.md). 12/04 제공본으로 원문/상세 wire가 동기화되었다고 가정하지 않는다. MD는 논리 명세이며 아래 행 번호는 저장소의 기존 원문 기준이다. 최신 정상 P01~P05 선택 원금 기대값을 사용하고 기존 58건 원본을 보존한다. 모델 응답과 서버 내부 DTO를 그대로 동일시하지 않는다.

| 입력 문서 범위 | 기존 내부 스키마/구조 | 백엔드 조립·검증 기준 |
| --- | --- | --- |
| 공통 요청·자금 (7~12행) | context, analyze-input.salary_transaction_ref/salary_amount_krw/allocation_budget_krw/available_allocation_krw, salary_day, lookup_status, cashflow.earmarks/prior_unexecuted | 선택한 급여·기준시각·스냅샷·버전 확인. 기관 실패/미보유/0 구분. 완료 거래는 서버 증빙과 대조. 이번 고객 선택 급여만 배분 재원으로 사용하고 기존 잔액·목적성 확보금·미배분 급여·월급 외 유입은 제외 |
| 입출금 (13~23행) | analyze-input.cashflow.accounts/completed_salary_cycles/planned_flows/card_bills/earmarks/prior_unexecuted/forecast_policy_ref, common_answers, calculation_results | 마스킹된 3개 완료 주기·급여/생활계좌·분류·중복 그룹·청구/미납·미청구를 소비 분석과 출금 전망에 사용. 만기금 등 월급 외 유입은 배분 재원에 포함하지 않음. 확인된 만기 지급액·지급 예정일·지급 상태는 자산 조회·캘린더 전용으로 AI 입력에서 제외하며 별도 실행 대상으로 취급하지 않는다. 예측 정책/상단 시나리오는 서버 계산값. 계산 불가 UNKNOWN/BLOCKED |
| 대출 (24~32행) | analyze-input.debt.contracts/quotes/completed_repayments, calculation-result.effects/option | 기존 약정 버전, 필수 납부·정산 이자·총 출금액·면제 한도·부분상환·비교기간을 검산. 기존 확보금을 필수액에서 차감하지 않음 |
| 예적금 (33~40행) | analyze-input.saving_investment.contracts, planned_flows/earmarks, calculation-result.effects/option | interest_calculation(day_count_basis, rounding_rule, tax_rate, tax_type, evidence_refs), early_termination(rate_rule, conditions, certainty, evidence_refs)를 적용 약정과 대조한다. S13은 FLOOR_KRW_AFTER_SUM. 원본/정책 미확인 시 null, 임의 산식 금지. 필수 자동납입 전액 KEEP과 선택 추가 납입·조건부 우대 구분 |
| 증권·구성 (41~47행) | saving_investment.holdings/securities_accounts/salary_already_in_assets, fact-pack.current_asset_score, calculation-result.asset_score/effects | holdings.risk_grade/risk_grade_source_ref/classification_policy_version/credit_rating/rating_status/is_execution, securities_transactions 및 securities_orders를 서버 출처와 대조한다. 주문 미조회 null과 확인된 0건 [] 구분. 증권 입금과 실제 매수 구분. 현재/이체 직후 구성 계산과 가정 매수 방향 설명을 구분, 실제 매수 아님 |
| 준비 공통 (48~53행) | prepare-input.context/fact_pack/private_answers/calculation_results/local_context, fact-pack.options/mandatory_obligations/earmarks | 같은 버전 공통 사실·의무·선택 예산·검증 옵션. 공통 답변 반영 후 새 버전, 개인 답변 자기 역할만. 원문 답변은 server question_id+answer로 투영; 값·권한은 서버 질문 기록과 대조 |
| 푸딩 (54~56행) | 공통 예측·earmarks·local_context | 기존 잔액/유보액/미배분액은 생활비 필요액 차감에 사용하지 않음. 검증된 소비 변동 및 선택 예산을 활용. 신중하다는 이유로 질문하지 않는다 |
| 위비 (57~58행) | 계산 결과 effects, 현재 구성·local_context | 같은 기간·과세 기준·혜택·수수료·유동성. 의례적 우대 질문 금지 |
| 두지 (59~61행) | local_context.constraints/forecast_scenarios/options, 검증 계산값 | 고객 명시 한도와 조건부 계획. 조건부 절감은 해당 안만 재계산. 신규 투자계좌 입금이 실제로 갈릴 때만 질문 |
| 회의 (62~65행) | meeting-state/public-card/speech, wire-meeting-request/wire-public-speech | 세 역할 모두 동일 버전 VALID 이후 서버 고정 ID 발급. 공개 카드·발언·근거만 투영. 원문 payload 7개 필드 외 개인 답변·원본 후보·검증 오류 원문은 전송 금지. 내부 permitted_candidate_ids는 서버가 확인. 발언 ID↔순번 구분, 첫 발표 3개 후 고객 요청 후보/상대 조합만 의견 생성·재사용(고정 9턴 실행 제약은 전환 대상이며 전환 여부는 실제 코드로 확인) |
| 수정·실행 (66~69행) | compare-request 내부 selected_original/edited/calculation_results/validation/changes; 승인·실행 DB | 수정 전후 검증값과 동일 기준 견적만 비교. 모의 실행 전 최신 잔액·견적·완료 거래 검증. AI 설명 결과를 실행 권한으로 사용하지 않음 |

## 원문과 논리 문서의 표현 차이
- MD의 local_condition(52, 60행)은 내부 조건/시나리오로 유지 가능. 원문 QUESTION scope는 fact/global_constraint/local_preference 세 종만. 별도 네 번째 wire 값은 금지. 고객이 확인한 로컬 선호의 적용 범위/조건을 서버가 저장하며 공통 사실로 승격하지 않는다.
- MD의 본안·조정 후보, permitted_candidate_ids는 준비 중 비교 또는 서버의 검증 근거로 해석한다. 최종 출력은 각 역할 PLAN 하나, 회의에서 변경 불가.
- PREPARE의 점수 분포는 계산 결과로만 전달한다. PLAN wire 출력에서 plan_id/agent_type/context/score/validation_status를 금지; 서버만 발급·계산·검증한다.
- 입력 문서의 "공통 분석 AI · 수정·실행"은 수정 설명 단계와 서버 실행 단계로 분리. LLM에 거래 승인/실행 권한 없음.

## 상세 계약 및 구현 경계

상세 타입과 허용 연산은 [WIRE_CONTRACT.md](WIRE_CONTRACT.md)를 따른다. 이 매핑은 실제 기관 필드 확인을 대신하지 않는다. #24에서 최신 원문·서버 소유권·근거·계약·일정·금액 검증 및 실제 역할별 투영을 대조한다. AnalysisFinancialInputs의 4개 원천 배열(completed_salary_cycles, planned_flows, card_bills, prior_unexecuted)이 비어 있었던 경로 및 만기 지급 정보의 AI 입력 노출은 실제 대상 브랜치의 조립 코드와 테스트로 다시 검증한다. #24/#56에서 만기 지급 필드를 AI 입력에서 제거하고 요청에 포함되지 않는지 검증한다. 빈 배열을 조회 완료/0건으로 임의 확정하지 않는다. 기존 DB/API 저장 경계를 적용하며 최신 정상 기대값과 이전 58건을 구분한다.

## 실제 호출 전 점검 (필수)
- 등록표의 원문 + 공통 부록 + 단계별 부록 전체를 로더가 결합해야 한다. 부록의 확장 응답 스키마와 실제 검증기가 일치하는지 테스트한다. 팀 원문 의도는 변경하지 않는다.
- ANALYZE.server_fact_pack은 서버 계산 완료 투영 또는 null이다. 정상 첫 호출 전에 Java가 선계산 완료 자료와 관련 calculation_results를 준비한다. null은 예외 경로이며 확정 FACT_PACK 수락 금지. 질문/추가 계산/재시도가 없을 때 공통 1회로 끝난다. 공통 응답은 구조화 값 검증 후 서버 원본으로 전달한다. options.amount_range는 허용 min/max/step 또는 null(선택 불가). 해당 역할의 개인 범위는 local_context에만 둔다. 범위 매칭 이후 정확한 금액을 계산기로 검산해 전체 VALID 결과를 확인하기 전 회의를 시작하지 않는다.
- 새 필드의 실제 DB/기관 출처 매핑, 미확인 처리, S13 및 정책별 독립 검산, 실제 모델 응답 검증은 #24/#58/#68 후속 필수. 공급할 수 없는 주문 상태를 임의 생성하지 않는다.

- #21/#90/#58은 P01 정상 첫 호출의 서버 선계산 자료, 목표 LLM 요청 수(1+3+3, 최대 19), 동일 조합 재사용, 질문/CALC 추가 호출, 필수 정보 미확인 차단을 검증한다. 기존 13회 테스트는 전환 전 기준이다. 공통 분석의 입력/출력 토큰 및 응답시간을 측정하여 경량화 필요성을 판단한다.

### #24 실제 원천 배열 투영 (작업 브랜치)
- `completed_salary_cycles`: 동일 소유 스냅샷의 마지막 네 급여 경계와 검증 분류 결과로 이전 완료 주기 세 개를 구성한다. 거래 참조는 가명, 날짜는 상대일, 일반 월급 외 입금과 원문 거래처/적요는 제외한다. 환불의 원거래 및 검증 가능한 중복 그룹만 연결한다.
- `planned_flows`: Java가 정규화한 미지급 예정 출금의 신규 필요액과 근거. 카드 행은 `card_bills`로 분리하고, 정기 증권이체는 별도 검증한 고정 KEEP 옵션에서 투영한다. 원금 합계는 `server_fact_pack`을 사용한다.
- `card_bills`: 같은 주기의 검증된 청구와 미청구 이용액·예정 결제일. card-usage 가명은 미청구 이용 건이다. 미확인 금액·계좌는 null을 보존한다. 기존 지급액 및 과거 카드 거래는 중복 계산하지 않는다.
- 아직 CI/실제 통합 요청 및 금융 설명 경계 검증 완료를 뜻하지 않는다.

### 역할별 질문·재계산 (#24 작업 브랜치)

- 추가 투자 입금액은 기존 증권 정기이체와 분리된 서버 검산 옵션, 추가 상환일은 동일 대출/원금과 같은 비교 종료일의 실제 모의 견적에서 가져온다. 개인 답변은 해당 PREPARE에만 전달한다.
- 두지의 조건부 절감은 완료 3주기의 실제 관측 최저값과 기본 평균값을 비교하는 초기 검증 범위다. 이미 사용한 금액 및 예정 변동지출 합보다 작은 금액, 공통 확인값과 충돌하는 조건, 실제 생활비 필요액이 동일한 경우에는 질문하지 않는다. 조건부 생활비·선택 예산·금융 옵션을 별도 가명 근거 맵과 Java 계산기로 재조립한다. 확인 전/유지/건너뛰기는 공통 옵션, 절감 OPTION만 두지의 로컬 옵션으로 검증한다. 이 비교값은 신규 공통 전망 정책이나 실제 지출 확정값이 아니다.
