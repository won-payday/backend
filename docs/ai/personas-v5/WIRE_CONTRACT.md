# 백엔드 wire 계약 — 현행 구현 참조 및 전환 기준

> 12/04 목표와 기존 실행 wire 형식을 구분한다. 아래 기존 필드·타입·스키마 세부는 전환 전 구현을 이해하기 위한 참조이며 최신 기획의 모든 계약이 구현된 것이 아니다. 12/01 당시 계약 원본은 [이전 기록](https://github.com/won-payday/backend/blob/4f54f95beb52baa8c9232004aa294daa20893b58/docs/ai/personas-v5/WIRE_CONTRACT.md).

## 최신 목표와 기존 형식의 차이

- 목표: 세 VALID 및 첫 발표 3개 후 READY, 고객 요청 후보/상대 조합만 CHALLENGE→REPLY(같은 조합 재사용), 7~19회. OPEN 최대 90자, 이후 최대 120자(줄 수/최소 길이 제한 없음). 기존 검증기·부록·스키마의 고정 9턴/13회·60자/3~4줄 제한은 #21/#90/#24 전환 대상이다.
- 목표: 기존 잔액·미배분 급여·기존 목적성 확보금·월급 외 유입은 배분 제외. 호환 existing_funds/earmarks/기존 금액은 빈 배열/0 또는 명시적 호환 형태로 제한, 필수 자동납입·정기이체는 전액 KEEP. 만기 지급액/일자/상태는 자산 조회·캘린더 전용이며 AI 입력에서 제외한다. 현재 저축·투자 분석 입력에 남아 있는 만기 필드의 제거는 #24/#56에서 수행한다.
- 최신 12/04 원문 및 MD와 상세 wire·server-contract·registry·검증기·fixture를 #24에서 함께 대조하고 계약을 전환한다. 이 문서만으로 스키마 변경이나 호출 활성화를 승인하지 않는다.

## 전환 전 실행 형식 (아래는 기존 구현 참조)

## 경계 및 공통 규칙
- 모델 I/O는 wire-*; internal/ 하위의 기존 v5 내부 스키마는 정규화/검산/세션용. 원문 봉투 run_id/data_version/request_id/role/stage/payload, stage·role 소문자. 금액 정수 KRW, 0과 null 구분, contract_rate/fee_rate/bonus_rate는 DECIMAL_RATIO 0~1(음수 및 1 초과 거절, 미확인 null), 외부 퍼센트 값 4.5는 서버가 0.045로 변환, 상대일 0=기준일(일정은 해당 급여 주기와 비교 기간 내에서 추가 검사), 가명 ID만. evidence_ids는 모델이 새로 만들지 않는다.
- 호출 시 등록표 순서대로 원문 txt + server-contract/common.txt + 단계별 부록을 모두 결합한다. 부록 OUTPUT_SCHEMA_JSON은 실제 응답 스키마의 참조를 확장한 값이며 테스트로 일치 여부를 확인한다. Spring AI/provider 구조화 출력 지원 여부에 의존하지 않는다. 구조 검증 통과만으로 금융 승인하지 않는다. 사용 가능한 ID/값은 서버 세션에서 검증한다.
- ANALYZE 입력은 기존 공통 금융 조회 구조, common_answers는 {question_id,answer}. PREPARE는 context/fact_pack/common_answers/private_answers/calculation_results/local_context. 준비 요청용 fact_pack은 서버가 확정한 공통 자료에 서버 context만 추가한 wire-prepare-fact-pack이다. 모델의 기존 FACT_PACK 응답은 호환용으로 유지하며, ANALYZE 정상 완료는 아래의 FACT_PACK_ACK를 우선한다. fact_pack.context의 run_id/data_version도 요청과 대조한다. local_context는 해당 역할에만 투영하고 private_answers는 서버 기록으로 필터링. 각 context 및 계산 결과의 run/data_version 검사. COMPARE는 서버 원안, 수정안, 계산 결과, validation, changes. 공개 회의는 원문 7개 payload 필드만. 실제 입력 생성 기반은 존재하나 최신 원문과 자료별 투영은 #24에서 검증한다.
- FACT_PACK 출력 as_of=0, facts 객체(신규 원금·가용액·생활비/필수액·부족액·현재 구성), forecasts/global_constraints/obligations/existing_funds/options/unknowns/evidence_ids. 배열 상세 구조는 wire-fact-pack 및 wire-earmark. ANALYZE의 server_fact_pack은 서버가 계산 완료한 투영이다. 정상 경로의 첫 ANALYZE 호출 전에 서버가 이 자료 및 관련 calculation_results를 완성하여 전달한다(선계산은 LLM 호출 아님). null은 추가 계산/확인 예외 경로이며 확정 FACT_PACK 응답을 받지 않는다. 상세 [호출 조건 및 역할 범위](ORCHESTRATION.md#공통-분석-첫-호출과-기본-호출-횟수). 서버가 계산한 금액·날짜·상태·원천 ID·범위를 대조한다. forecasts.description, global_constraints.description, options.conditions, unknowns.reason만 비교에서 제외하고 배열은 ID/복합키 또는 다중집합으로 비교한다. 동일 키 중복 및 누락 금지. 다음 단계로는 서버 원본의 복사본만 전달하고 모델 설명은 금융 사실로 사용하지 않는다. 모델이 facts/금액/일정을 변경하거나 선택지를 임의 확정할 수 없다. UNKNOWN은 별도 unknowns에 {ref,reason,evidence_ids}. 필수 정보·예산 미확인 시 BLOCKED, discretionary_krw는 확인된 선택 예산. 결과를 그대로 DB 저장하지 않는다.
- 전망 근거 투영: `forecasts[].evidence_ids`는 시나리오의 공통 근거 목록이다. `daily_balances[].evidence_ids`가 빈 배열이면 같은 시나리오의 근거를 상속한다. 필수 필드는 유지하며 별도 날짜 근거가 있으면 보존한다. 모델은 서버의 배열을 그대로 복사하고 근거 없음으로 해석하거나 임의로 추가하지 않는다. 내부 원천/날짜별 근거와 스키마는 변경하지 않는다.
- QUESTION은 질문 4조건 모두 충족 시만, scope 3종. value는 원화 정수(0 허용), 상대일을 표현하는 서버 발급 문자열 토큰, 기타 짧은 서버 확인 문자열/boolean. 모름/건너뛰기는 선택지가 아닌 별도 null 답변이다. 실제 입력은 서버가 기존 선택지 값과 대응시키며 임의 금액은 재계산·확인. 로컬 scope는 역할 하나에만 반영. 모델의 effect 문장을 서버 계산 근거로 쓰지 않는다.
- PLAN category는 LIVING_RESERVE, REQUIRED_PAYMENT, EXTRA_REPAYMENT, SAVING_DEPOSIT, EXTRA_CASH_RESERVE, SECURITIES_DEPOSIT, CASH_HOLD. amount_krw=이번 선택 원금에서 새로 배정한 금액, 기존 확보금을 합산하지 않는다. account_ref는 서버 제공 가명 계좌, execution_day는 기준일 이후 상대일(최대 36500) 또는 KEEP/유보 등 실행 없음에 한해 null. premises 문자열 배열, benefit/tradeoff 문자열. 각 행은 category/account/date/근거로 유일한 서버 허용 옵션과 매칭하고 min_krw ≤ amount_krw ≤ max_krw, (amount_krw-min_krw)%step_krw=0을 확인한다. amount_range=null은 선택 금지. 생활비/필수납부 min=max. 0원 모델 항목은 생략(서버 거절). 기존 재원으로 의무를 충당하는 설명은 구정책으로, 최신 경로에서는 기납부/중복을 제거한 필수 예정액을 이번 선택 원금에서 확보한다. 대안 그룹은 하나만 선택. 기준 금액은 유연한 옵션에서 정답이 아니다. 선택한 실제 금액으로 약정·견적·한도·의무·잔액·총액을 재검산하고 VALID 결과와 항목을 대조하기 전 고정/선택/회의 금지. 모호하거나 근거 부족이면 재요청/BLOCKED, 임의 target/quote 생성 금지. 원금 전액·잔액·필수 의무·한도·견적은 서버 검산. 내부 plan_id/score/validation_status는 서버 발급·계산. 중복 성공 거래 덮어쓰기 금지.
- COMPARE changes={item_ref,explanation,evidence_ids}[], benefits/tradeoffs={text,evidence_ids}[], execution_issues={issue_ref,explanation,evidence_ids}[]. 항목 ID/issue ID는 서버가 제공한다. 원금과 날짜 및 금융 차이는 서버 값으로 표시하며 모델 설명은 실행 여부를 결정하지 않는다.
- 실행 wire는 #90 작업 브랜치에서 서버 발급 문자열 발언 ID(턴 번호와 독립), OPEN 1~90자, CHALLENGE/REPLY 1~120자, 줄 수 제한 없음으로 전환. 공개 이력/순서는 최대 15; 현재 요청은 필요한 첫 발표 3개와 같은 쌍 반박만 투영한다. 세 역할 VALID 전 회의 금지. 과거 internal/meeting-state·speech·challenge/reply 스키마 및 V5ContractGuard의 숫자 참조/고정 9턴 검사는 보존용 fixture 계약이며 실제 요청형 의견에 사용하지 않는다.

## CALC 연산 whitelist
| operation | inputs | 검증 결과 |
|---|---|---|
| CASHFLOW | scenario_id (null=기준) | 검증된 일별 잔액/생활비 전망 |
| REQUIRED_PAYMENT | target_ref | 의무 납부·신규 필요액(구정책 기존 재원 필드 호환) |
| DEBT_QUOTE | target_ref, amount_krw, execution_day | 계약별 견적·유효기간·총 출금액 |
| DEBT_EFFECT | 위 3개 + comparison_end_day | 같은 종료일·세후 비용 효과 |
| SAVING_CAPACITY | target_ref, execution_day | 계약/납입 한도 |
| SAVING_EFFECT | target_ref, amount_krw, execution_day, comparison_end_day | 약정 조건·세후 효과 |
| ASSET_SCORE | items (wire-plan-item 배열) | 검증된 이체 직후/매수 가정 점수 |

서버만 request_id/calculation_id 발급. CANDIDATE_VALIDATION은 서버 내부 전용이며 모델 CALC로 실행할 수 없다. 모든 참조는 현재 고객·run·data_version·허용 근거 범위 안에서 확인하고 비교 종료일 >= 실행일. 실제 계산은 서버의 calculation-result(VERIFIED/CONDITIONAL/UNKNOWN/REJECTED)로 반환한다. 미등록 연산·잘못된 필드·소수·허용되지 않은 ID는 실행 전 거절. #24 작업 브랜치에서 7종을 기존 계산기/서버 확정 현금흐름·의무에 연결한다. 같은 역할에서 최대 8개 CALC, 오류 교정 2회(작업 내 안전 상한), 반복 차단. 결과는 기존 확정 옵션을 확장하지 않으며 추가 검산 결과만 누적한다. 역할별 체크포인트 저장·복구를 연결했다. 전체 질문 유형과 최신 선택 원금 독립 검산/실제 모델 검증은 #24/#58 후속.

## 유지 조건
최신 P01~P05 선택 원금 독립 기대값 사용, 이전 P0/58개 원본 보존. 진행 세션만 중간 저장, 최종 적용안 및 승인·실행 결과만 DB 저장, 세 안 전부 VALID 후 첫 발표. #24/#21/#90 및 #58/#68 연계 필요. 실제 모델 호출은 activation_allowed=false 상태 유지. 별도의 프론트 API 변경은 담당자에게 공유해야 한다.

## 실제 호출 전 필수 통합 조건
- 출력 부록 7개 및 등록표 변경을 기획/프론트에 공유하고 원문 성향·질문·말투 불변 여부를 확인한다. 백엔드 상세 타입은 담당자가 정하며 실제 호출 활성화는 최신 원문·입력/출력·계산 서비스·검증기·세션 연결 및 #58/#68 통합/보안 검증, 팀 승인 후 수행한다.
- 부록과 응답 스키마 일치 테스트, 실제 원문 조합 로더 테스트, 모델 응답 재시도/오류 처리 및 P01 통합 검산이 필요하다. 제공자 structured output을 사용하려면 oneOf/if/then 등의 지원을 별도로 검증한다. 현재는 프롬프트 부록 + 서버 검증 방식이다.
- 계좌/상품/약정 참조, 옵션의 허용 범위 및 각 범위에서의 실제 계산 결과는 서버에서 만든다. 범위형 옵션은 특정 금액의 금융 검산 결과가 아니다. 원본 공통 자료·범위·실행 조건을 확인하고 전체 금융 검산 후 서버 고정 ID를 발급한다.

- 12/06 사용자 승인: 실호출의 반복 전체 출력 실패(MAXIMUM 2회, 출력 각각 15,518토큰)를 줄이기 위해 ANALYZE 전용 완료 응답 `{"type":"FACT_PACK_ACK","payload":{"request_id":"현재 요청 ID"}}`를 추가한다. 팀 원문은 보존하며 서버 출력 부록과 실제 스키마를 동기화한다. 기존 FACT_PACK 응답도 기존 전체 비교 검증으로 호환하되 새 정상 응답은 ACK를 우선한다. 현재 요청 ID 일치·서버 원본 non-null·기존 스키마/허용 근거/옵션 범위/중복 ID 검증이 필수다. ACK 자체에서 임의 금융값/설명/근거 추가 금지. 서버 원본의 독립 복사본을 내부 FACT_PACK으로 정규화하므로 기존 계산 지문, 질문/CALC, PREPARE, 후보 및 REST 계약은 유지한다. 실제 AI의 검토·질문·추가 계산 판단은 유지하되 ACK가 검토 품질의 증거 또는 금융 승인인 것은 아니다. 검증 오류나 길이/필터 종료를 성공으로 대체하지 않는다. 실제 모델 성능 개선 및 호환 검증은 #58/#68에서 별도 확인.

### 현재 서버 지원 질문 의미 (#24 작업 브랜치)
`context=extra_cash_reserve_krw`, scope `global_constraint` 또는 `local_preference`, 서로 다른 검산된 추가 현금 금액 두 개를 허용한다. 원금 전액·필수 배정·계좌 한도·고정 선택 옵션을 검증한 완전한 대안을 사용하며 모델 effect/label/질문 원문은 권위가 아니다. 서버가 발급한 `q-extra-cash-global-...`/`q-extra-cash-{role}-...` 질문 ID와 정수 답변으로 의미를 전달한다. 고객 직접 입력은 별도 검산 가능 금액이 있을 때만 허용한다. SKIP은 null이며 조건을 적용하지 않는다. 공통 조건은 새 자료 버전으로, 개인 조건은 local_context 및 해당 후보 검증으로 연결한다. 아래 공통 소비계획과 역할별 투자액/상환일/두지 조건부 소비 절감 외 FACT 및 기타 주제는 실제 재계산/의미 검증이 연결되기 전 고객에게 표시하지 않는다. 이는 전체 목표 질문 지원 완료가 아니다.

`context=variable_living_total_krw`는 공통 ANALYZE의 `global_constraint` 전용이다. 공통 입력의 `cashflow.variable_plan_choices`는 원천에서 검증된 0개 또는 정확히 2개 관측 기준이고, 선택값은 두 `total_variable_krw`이다. 전체 적용 OPTION 확인 후 `q-variable-living-global-...` 답변을 적용한 Java `ConfirmedVariablePlan`으로 생활비 및 전체 필수·선택 예산과 옵션을 재검산한다. 신용카드·고정비·약정은 별도 원천 그대로 사용하고, 모델 원문/효과는 반영하지 않는다. SKIP은 기본 전망 유지, 직접 금액 입력은 지원하지 않는다. 공통 제약이 바뀌면 자료 버전 증가·구버전 후보/계산/개인 답변 무효화, 이미 확정한 다른 공통 조건은 보존 후 검증한다. 두지의 역할별 소비 절감은 아래 #108 개인 시나리오 계약을 사용한다.

### 역할별 질문 (#107)
- `additional_investment_krw`: dooji.prepare의 local_preference만. 기존 증권 정기이체 제외 추가 입금액 두 개(0 또는 정확한 서버 검산 옵션). `extra_repayment_day`: wibee.prepare의 local_preference만. 동일 대출·원금 및 비교 종료일의 검산된 오늘/이후 모의 견적과 비용 차이 근거, 예산 검산이 있어야 한다. wire 값은 상대일 정수이며 REST amountKrw=null. PREPARE의 private_answers 및 local_context만 해당 역할에 투영하고 정확한 선택 금액/날짜/옵션을 최종 후보에서 검증한다. 두 질문은 OPTION/SKIP만 허용, 개인 질문 결합 검산 미지원(역할별 최대 하나), 공통 자료 변경 없음. 팀 원문/출력 스키마 유지. #104 견적 유효기간 문제 별도.

### 두지 조건부 소비 절감 (#108)
- `local_variable_living_krw`: `dooji.prepare` 전용 `local_preference`, 완료 3주기의 관측 최저값과 기본 평균값을 원화 정수 두 개로 비교. 해당 역할에 개인 답변이 있거나 공통 확인값(0 포함)이 있으면 미지원. 기사용·예정 지출 하한, 의무 및 전체 원금 유지.
- `local_context`의 `dooji_reduction`은 선택 전 비교용이며 절감 OPTION 선택 후에만 독립 Java 전망·옵션으로 해당 역할 PLAN/CALC 검증. 유지 및 SKIP(null)은 공통 옵션과 공통 계산만 사용하고 `local_context=null`로 재개한다. 해당 역할의 `private_answers`에는 유지 선택값 또는 SKIP의 null을 보존한다. 공통 FACT_PACK, 다른 역할 후보 및 계산 체크포인트는 보존한다. 서버 고정 전제를 공개 후보에 표시한다. `amountKrw`는 전체 변동생활비이며 남은 생활비가 아니다. OPTION/SKIP만, 직접 금액 금지. 역할별 개인 질문 최대 하나. 실행 전 재검증 #22/#91/#57/#92, 실제 모델/FE/DEV 및 독립 검산 #58/#68.

### 공통 소비계획 우선 질문 (#109/#110)
- 신규 공통 분석에서는 `cashflow.variable_plan_choices`에 검산된 두 관측 기준이 있고 미응답이면 모델 호출 전 서버가 동일 `variable_living_total_krw` QUESTION을 발급한다. 두 전망의 생활비·필수액 차이, 예산 충족, 근거, 순서를 다시 검사한다. 이미 답변했거나 공통 추가 현금이 확정됐으면 반복 질문하지 않는다. 기존 CALC 체크포인트가 있으면 복원 경로 유지. 기존 팀 프롬프트 원문·wire 스키마 및 모델 활성화 경계 변경 없음.
- 공통 OPTION/SKIP 의미·자료 버전·역할별 격리·검산 정책은 #106~#108 유지. 실제 FE/DEV/모델 활성화 전 #58/#68 검증 필요.

### #22 common.compare 연결

selected_original/edited는 동일 runId 및 공통 data_version의 Java 검산 후보이며 items의 기존 item_ref를 보존한다. changes에는 서버가 계산한 change_krw와 허용 evidence_ids만 포함한다. 검산에 실패한 수정안은 모델에 보내지 않는다. 검산 성공 후 등록표 승인과 공급자가 활성인 경우에만 모델에 보내고 응답은 변경 item_ref와 실행 문제 issue_ref의 정확한 집합을 검증하며 자유 서술을 공개·저장하지 않는다. 비활성(AI_DISABLED 포함)은 별도 시스템 안내 없이, 공급자 실패/빈 응답/응답 계약 거절은 비차단 서버 안내와 함께 Java 검산 결과를 반환한다. 서버 wire 요청 조립 및 세션/버전/작업권 오류는 예외를 전파하며 유효 결과 저장을 우회하지 않는다. 원문·서버 부록·wire 스키마 변경 없음. 새 수정 revision은 REST/임시 세션에서만 관리하며 wire data_version은 공통 자료 버전이다. 실제 호출 활성화는 기존 설정 그대로 금지한다.

#90 통합: 실제 모델은 원본 factPackVersion으로 호출하며 REST 수정 revision과 별개다. 서버 모델 OFF/오류 대체도 같은 wire·발언 참조 계약 검증을 통과한다. 최초 분석 AI 필수 유지.

### 공통 비교 기간 산출 (12/06)
- `context.comparison_end_day = context.next_payday`(실제 선택 급여 및 서버 보정 달력). CALC의 동일 종료일 검증은 유지한다. 계약 만기 효과는 기존 `effects[].comparison_end_day`에 실제 만기 상대일을 붙이며 공통 기간과 다르면 공통 금액은 null, `SAVING_TERM_END_MISMATCH`로 표시한다. 동일 기간·과세 기준이 아닌 금액은 직접 비교하지 않는다. REST/DB/JSON 스키마/팀 원문 14종 변경 없음. 서버 계약 부록만 의미를 명시한다.


### #58 계약 변경 이력 및 팀 리뷰 (12/07)

- #126의 ANALYZE 전용 FACT_PACK_ACK는 내부 AI wire 계약 변경이다. REST·DB 물리 구조 및 팀 제공 프롬프트 원문은 변경하지 않는다. ACK와 기존 FACT_PACK은 모두 동일 서버 원본 검증을 거친다. 사용자 승인 기록과 상세 변경 이력은 [PR #126](https://github.com/won-payday/backend/pull/126), [이슈 #58](https://github.com/won-payday/backend/issues/58)에 유지한다.
- 계약 검토 범위: `src/main/resources/prompts/personas-v5/server-contract/analyze.txt`, `src/main/resources/schemas/ai/v5/wire-analyze-response.schema.json`, V5ModelGateway/V5WireGuard, V5WireContractTest/V5PromptAppendixTest/V5ModelGatewayTest, 기존 독립 금융 검산 및 실제 모델 검증. 팀원 리뷰·필수 CI 및 최종 활성화 승인 조건 유지. 이전 로컬 승인이나 CodeRabbit 결과는 팀 승인·배포 검증을 대신하지 않는다.
- 시연 종료 후 #58에서 계약 변경·금융/보안 검증과 공급자별 실제 결과를 종합 정리하고 변경된 부록·스키마·검증기·기획 산출물의 정합성을 확인한다. 다른 커밋에서 확보한 성공 사례를 최종 배포 커밋 전체 검증으로 합산하지 않는다.


## #135 검산 후 AI 후보 설명 — Draft 계약 확장

> **이전 설계 이력 — 아래 제한 문법/7·19회 총호출 설명은 12/07 자연어 원문 보존 통합 Draft에서 대체됨. 최신 절이 우선한다.**



팀 원문 14종은 그대로 유지한다. 서버 부록의 조건부 OPEN 확장: 요청 payload에 candidate_explanation_facts={plan_ref,facts:[{fact_id,kind,phrases}]}가 있을 때만 응답 candidate_explanation={plan_ref,premises,advantages,drawbacks,final_reason}을 반드시 포함한다. 각 claim은 {fact_ids,text}, 참조 1~3개; 배열별 최대 4개. 원문의 3필드 제한과 충돌하는 경우 이 조건부 확장에 한하여 부록 우선(팀 리뷰 필수). 없으면 기존 3필드만. 서버가 검산한 자기 후보의 공개 사실 명사구만 전송하고, 모델이 사실 선택·배열·어조·문장 조합을 작성한다. 임의 사실을 허용하지 않는 제한 문법이며 자유 한국어의 완전한 의미 검증은 아니다. 검증된 문장은 재작성하지 않으며 검증 실패 시 기존 Gateway 2회 한도 및 FAILED/명시 재시도 경로를 사용한다. REST/기본 7회/최대 19회(추가 질문/CALC/재시도 제외) 불변. OPEN 응답 길이 90자는 기존 발언 text에만 적용; 후보 설명은 별도 claim 길이 350자. 팀 정책·실제 모델 품질 및 비용/실패율 검증 전 병합 금지.

#135 리뷰 후속: 한국어 받침에 따른 이/가·을/를 검증을 추가하고, 괄호 조건은 제거하지 않으며 조사 판정만 괄호 앞 명사를 기준으로 한다. 중립 어미 사용을 권장한다. 이전 #128 활성화와 이전 #58/#68 실모델 결과는 새 계약의 승인이 아니므로 이 작업 브랜치 운영 등록표를 잠갔다. [실모델 검증 절차](../VERIFICATION_RUNBOOK.md)에 따른 새 승인 및 동일 계약의 반복 검증 전 일반 활성화/머지 금지. 기본 호출 수와 검증 실패 정책은 변경하지 않는다.


## #136 실제 AI 발언 (Draft)

> **이전 설계 이력 — 아래 제한 문법/7·19회 총호출 설명은 12/07 자연어 원문 보존 통합 Draft에서 대체됨. 최신 절이 우선한다.**



OPEN 응답 text는 기존 candidate_explanation_facts의 자기 후보 금액 근거로 작성(90자, evidence_ids=[], responds_to=null). CHALLENGE/REPLY는 기존 public_evidence 객체를 사용하되 opinion-v3-...-challenge/-reply의 summary를 완성 발언 대신 검산된 사실 명사구로 제공한다. 단계별 정확히 하나의 ID, 같은 논점·참조, 120자, 허용 접두사/어미 및 조사·조건 검증 후 모델 text를 그대로 공개한다. 원문 14종·응답 스키마 필드/타입·호출 단계 수 유지. 부록 open/challenge/reply 및 Gateway 의미 검증이 변경되므로 이전 활성화 승인 승계 금지. 비차단 서버 안내는 별도 출처이며 #135/#141/#70 잠금/배포 게이트 유지. 제한 문법의 표현력/성공률은 별도 실모델 검증 필요.


## 12/07 자연어 원문 보존 — #135~#137 통합 Draft (최신)
- OPEN/CHALLENGE/REPLY: phrases/summary는 서버의 검산 사실이며 복사 규칙이 아니다. 모델이 자연어를 자유 작성하고 기존 구조/후보/근거 종류·중복/단계/참조/길이 및 명백한 위험·명시 원화 및 숫자 퍼센트/퍼센트포인트 값을 검사한다. 별도 공개 검토의 decision과 허용된 reason_code만 사용한다. 허용 접두사·어미·조사 및 문장 수 강제는 없다. AI 텍스트는 통과한 그대로 저장한다.
- COMPARE: 기존 payload의 selected_original, edited, calculation_results, validation, changes에 선택적 comparison_facts={original,edited}를 추가한다(각각 기존 candidate-explanation-facts). 현재 실제 워크플로에서 반드시 제공한다. 응답 스키마는 그대로이고 검토된 text/explanation은 별도 REST aiExplanation에 그대로 전달한다. 금융 검산 및 실행 권한은 불변.
- 내부 검토는 팀 원문 14종 등록 키와 별도인 public-text-review.txt, internal/public-text-review-response.schema.json. 일회 review_id, decision, reason_code만 반환하며 ALLOW=NONE, REJECT=NONE 이외의 고정 코드이며 스키마·ID·정상 종료·작업권/활성화 검사 통과가 필요하다. 별도 같은 승인 공급자 호출이며 자연어 검토의 완전성/금융 검산을 보장하지 않는다.
- 정상 생성 7/19회 + 검토 3/15회 = 총 10/34회; 비교 1+1회. 교정·질문·CALC 별도. 비용/지연/오수락 및 잠금 복구 승인 전 병합 금지.
