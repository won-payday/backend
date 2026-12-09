# 금융 계산 및 AI 역할 계약 (2026-12-01)

근거: 최종 기획 12/01, [머지된 v5 계약 #52](https://github.com/won-payday/backend/pull/52), 공통분석·푸딩·위비·두지 프롬프트, 12/01 담당자 결정. 기존 LLM 계산 정책을 대체한다. 구현/승인 상태는 별개.

| 계산 영역 | 백엔드 계산·검증 | 미확인 처리 |
|---|---|---|
| 생활비·현금 | 최근 완료 3개 급여주기, 중복 제거, 계좌별 날짜순 잔액, max(0,-최저잔액), 부족액·첫 부족일 | 예측 정책/자동납부 조건 미확인 시 추정·조건 명시 |
| 대출 | 의무 납부, 견적 총출금액, 동일 종료일 이자 차이·순효과, 허용 시 대기이자 | 견적 없음/만료/조건 불일치면 재조회 또는 보류 |
| 저축 | 납입 한도, 자동납입 의무 및 추가 납입 구분, 우대조건 인정실적, 약정별 원금·기간·일수·절사·과세 | 약정 미확인 시 확정 이자 금지 |
| 자산 | 원화 평가액 가중평균, 분류 보류액, 이체 직후 및 가정 매수 구분 | 분류액 0이면 점수 NULL |
| 후보 검증 | 신규 배분 합계, 동일 의무 중복, 날짜별 잔액, 상품 한도, 견적, 고객 조건, 동일 자료 버전 | 검증 실패 후보 선택 금지 |

## 호출 계약
- 백엔드는 계산 요청을 허용된 유형·고객 소유권·입력 금액/일자·snapshot/version으로 검증한다. 임의 코드 실행 금지. 계산값은 요청 ID·정책 버전·근거·확실성과 함께 반환. LLM 출력의 숫자를 독립 계산값으로 취급하지 않는다.
- 목표 계약: Java 선계산 → ANALYZE(1) → PREPARE(3) → 세 후보 모두 VALID → OPEN(3). 고객이 요청한 조합만 CHALLENGE/REPLY(최대 6쌍, 같은 조합 재사용). 기본 7회, 최대 19회(질문/계산/재시도/수정 비교 제외). 공통 사실 변경 시 새 data_version; 개인 답변 원문 격리. 세 후보 VALID 및 첫 발표 3개 완료 후 선택 가능. 회의는 고정안 변경 권한 없음. 별도 총괄 없음. 기존 고정 9턴 런타임의 전환·테스트는 별도 완료 조건.
- common.compare는 세션의 선택 원안/수정안 및 서버 재검산 값을 비교한다. 실행 전 최신 재확인은 서버 검증 및 승인/실행 증빙으로 보존; 분석 이력 테이블 없음. [저장 경계](STORAGE_CONTRACT.md).
- 독립 기대값은 운영 AI 입력 및 계산기 구현 결과로 생성하지 않는다. 기존 58건의 유효성 재검토, 점수·후보·질문 범위·중복 실행 추가 테스트 필요.

## 구현 순서 및 상태
1. ERD v2.1, Entity/Repository와 데이터 마이그레이션 검토.
2. 계산 서비스 및 독립 단위 테스트 (현금흐름, 대출, 저축, 점수, 후보 검증).
3. 공통 분석 DTO/fact_pack, 계산 요청·응답 JSON Schema, 마스킹 및 오케스트레이션.
4. REST 응답·질문·후보 선택·수정·실행 상태 계약과 프론트 공유.
5. 합성 고객 seed/fixture 보완, 로컬 PostgreSQL·Gradle·실제 모델·통합 검증.

현재 문서 계약만 반영. 실제 계산 서비스/전체 JSON Schema/API/Entity/fixture 수정 및 실행 검증 미완료. 구버전 계약과 PR #65는 이 정책을 적용하기 전 구현이며 직접 배포하지 않는다.

## 최신 기획 기준
최종 금융 효과는 동일 비교 종료일·세후 기준으로 비교한다. 세전 이자·약정 원금 등 중간 계산값은 구분하고, 과세 정보를 확인하지 못한 효과를 확정 비교하지 않는다. 종료일 및 예측의 구체적 서비스 정책만 확인한다.

- 승인·실행 및 상태 전이는 [INTEGRITY_RULES.md](INTEGRITY_RULES.md) 필수. 상품·약정 확인, 원천 매칭·상한 일관성 검증 포함. 만기금 등 월급 외 유입은 배분 재원에서 제외한다. 만기 원천 데이터는 보존하며 기존 자산 조회·캘린더의 정보 표시에서만 활용한다. 확인된 자동해지 지급 예정일과 금액만 예정 유입으로 표시하되 배분 계산에는 사용하지 않는다.

## #52 입력 자료 매핑
- applied_base_rate/loan.interest_rate/prepayment_fee_rate/savings_benefit.bonus_rate는 비율 단위 0~1. 상품 원천이 퍼센트이면 명시 변환 후 확인. NULL과 0 구분.
- interest_calculation/early_termination은 고객 적용 product_terms.rules_json 및 savings_contract.tax_type/tax_rate와 실제 적용 약정에서 검증. 절사 S13 FLOOR_KRW_AFTER_SUM은 독립 기대값 그대로 유지. 약정 근거 미확인 시 null 또는 UNKNOWN. 자유 문장/LLM 계산으로 보완하지 않는다.
- securities_holding.risk_grade, risk_grade_source, classification_policy_version, is_execution 및 product_score_evidence.policy_version/official_risk_grade/rating_status/credit_rating을 동일 종목 및 버전으로 매핑. 원화 평가액 가중치, 미분류 제외, 현재 구성만 계산. securities_transaction은 관측 거래. 확인된 주문 조회가 없는 현재 P0에서 securities_orders=null, 확인된 0건만 []. 거래만으로 주문 상태 추정하지 않는다. 별도 주문 테이블과 실제 매수는 범위 외.

## 적용 약정 버전 선택 검증 (P0)
- 확인된 고객 applied_terms_id와 같은 product_id, 가입/재약정 시점 및 실제 적용 근거를 우선 확인. 최신 공시를 과거 계약에 자동 대입 금지. 효력일·기존 고객 적용 여부·예외·갱신 근거를 대조. 적용 ID가 없을 경우 단일 후보를 근거로 확정할 때만 연결; 겹치거나 근거 미확인이면 NULL/UNKNOWN 및 조건부/보류. 단순 최신순/첫 행 선택 금지.
- #53/#58/#65 검증: 가입일·종료일 경계, 갱신/재약정, 기존 고객 포함/제외, 겹치는 공개 공시와 기존 약정, 복수 모호 후보·무근거 ID·상품 불일치. 기존 고객 계약·기대값 불변.

## 거래 자동 분류 단계 (12/09)
- 마이데이터 신규 조회(sync) 직후 같은 트랜잭션에서 거래를 자동 연결·분류한다. 새 연결만 추가하고 기존 연결은 고치지 않으며, 고객 답(CUSTOMER)과 원천 확정(SOURCE+CONFIRMED) 행은 바꾸지 않는다.
- 계산에는 `classification_status = CONFIRMED`인 분류만 반영한다. CANDIDATE·NEEDS_CONFIRMATION·UNKNOWN은 소비·고정지출·급여 판정에 쓰지 않는다.
- 고객에게 묻는 거래는 NEEDS_CONFIRMATION인 출금 행과 SALARY CANDIDATE인 입금 행이다. 잔여 입금(OTHER_INCOME CANDIDATE)은 묻지 않으며 배분 재원에 넣지 않지만 PUT으로 답할 수 있다.
- 급여(SALARY) 후보는 고객이 확인해 CONFIRMED가 되어야 급여 거래로 인정한다. 예외: 종류 미확인 실시간 급여 입금이 급여 설정(계좌·회사 토큰·급여일)과 일치하고 직전 원천·고객 확정 급여의 ±10% 이내이면 `PayrollEventService.promote`가 SALARY/CONFIRMED/RULE(소비 제외)로 승격한다. 규칙 승격 급여는 이 비교 기준에서 제외한다.
- 분류가 바뀌면 진행 중인 분석 세션은 무효화한다. 분류 근거와 판정 순서는 `ClassificationRules` Javadoc을 따른다.

## 12/04 급여일·만기금 목표

[12/04 확정 계약 및 현재 연동 기준](../../api/DECISIONS.md#1204-확정-계약)의 급여일 목표 및 현재 연동 기준 참조.
다음 급여일은 #93의 PayrollCalendar를 사용하며 API-25는 #23에서 재사용한다. 기존 CALENDAR_DAY 검산 보존, 신규 날짜·금액 회귀 및 독립 검산 별도. 만기금은 확인된 maturity_payout_date 및 양수 지급액만 캘린더에 표시하며 계약 만기일 대체 금지 및 배분 제외.
