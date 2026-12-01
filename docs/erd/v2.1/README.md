# ERD v2.1 — 12/01 최신 기획 반영 검토안

> 미승인 설계 후보. 기존 v2.0(34개/554컬럼)은 이전 기준선으로 유지하며 공통 오류만 보완. PR #65 실제 구현은 미변경. 41개 테이블 / 677개 컬럼. 변경 근거: [2026-12-01 11:17 기획안](https://app.notion.com/p/2026-12-01-11-17-4293c9cbb5a4801684a9d1a5f0994324), 전달받은 01 공통분석, 02 푸딩, 03 위비, 04 두지 프롬프트. 00 공통 시스템·05 회의 지침·전체 JSON Schema/전달 규약·HTML 첨부 원본은 미대조. 세부 enum·컬럼명은 설계 제안.

## 기준 문서 우선순위

[최신 노션 기획안](https://app.notion.com/p/2026-12-01-11-17-4293c9cbb5a4801684a9d1a5f0994324)(12/01 11:17)과 이후 명시적 팀 결정이 최우선이다. 아직 개정되지 않은 기능 명세와 충돌하는 경우 최신 기획을 따른다. 고객 목표 구성 점수 직접 설정은 MVP 범위이며 현재 목표 컬럼을 활용한다. 금융 효과는 동일 기간·세후 기준이다.

## 파일

- [ERD](ERD.md): 전체 및 영역별 관계도
- [DB 명세](DATA_DICTIONARY.md): 모든 컬럼/타입/키/NULL/기본값/업무 의미/제약
- [참고 SQL](schema.sql): 빈 개인 검토 DB용, 기존 DB에 실행 금지
- [스키마 모델](schema_model.json): 위 문서의 공통 원본
- [참고 SQL 생성·대조 스크립트](render_reference.mjs): `node docs/erd/v2.1/render_reference.mjs --check`로 SQL/사전 정합성 확인. `--write`는 문서용 SQL만 재생성, DB 실행 없음.
- [ERD 핵심 흐름 SVG](ERD_OVERVIEW.svg): 핵심 분석·선택·실행 흐름
- [이전 데이터 매핑](../v2.0/MYDATA_MAPPING.md): 기존 금융 데이터 매핑은 유지, 신규 컬럼/점수·후보·단계는 이 문서의 보완안 기준. 새 필드는 실제 API 제공 필드로 단정하지 않음.

## 리뷰 반영

[리뷰 처리 내역](REVIEW_RESPONSE.md) · [무결성 및 실행 계약](INTEGRITY_RULES.md) · [진단 SQL](INTEGRITY_AUDIT.sql). 현재 변경은 설계 검토안이며 기존 DB 미적용. 기존 금융 Seed 값 유지; 새 FK 매핑은 #60에서 보완했고 #65 실제 구현은 연계 필요.

## 무엇이 바뀌나요?

| 요구 | 설계 대응 |
|---|---|
| 공통 분석 하나, 세 캐릭터 독립 준비 | analysis_run.fact_pack_json, snapshot_key, fact_pack_version; ai_analysis.phase + agent_type |
| 질문과 계산이 필요한 상태 | ai_question.answer_scope/owner_agent/affects_json; analysis_run.calculation_state_json. FACT/GLOBAL_CONSTRAINT만 공통 갱신, LOCAL_CONDITION은 scenario ID 별 계산 |
| 본안 1개 + 필요한 조정 후보 1~2개 | allocation_candidate: 후보별 신규 원금·기존 재원·총 실행액·대상·일정·전제·근거, 검증 상태 및 preferred/final 분리 |
| 상대 근거 검토, 유지·변경 가능 | ai_meeting_message: 공개 입장, 응답 대상, 후보, 발언 순서. 검증된 허용 후보만 사용. 회의 중 질문 금지. 고객 노출 발언 수는 05 지침 확인 전 고정하지 않음 |
| 최종 비교, 고객이 하나 선택 | 같은 원금 전체를 나누는 대안 3개; 합산 금지. allocation_plan.selected_candidate_id/initial_proposal_json 불변, current_edit_json 현재 수정안. 확인 후 승인된 allocation_item만 생성 |
| 기존 확보금 중복 금지 | fund_reservation, allocation_item_funding. 현재 월급 신규 금액과 실제 실행 총액 분리. 이전 확정 항목과 외부 확보금 동일 원천 중복 금지 |
| 구성 점수 1~6 | payday_setting.target_asset_score, product_score_evidence, securities_holding.score_evidence_id. 예·적금/미투자 원화 예수금 1점; 확인된 펀드·ETF 7-위험등급; 회사채 공식 등급/회차 근거; 미분류 분모 제외. 생활비·대출대기금 분모 제외; 입금 직후 vs 매수 가정 분리 |
| 생활비, 카드·대출·적금 조건 | 기존 금융 테이블 확장: 미납 포함 관계, 금리기간, 미청구·결제일, 만기 실제 가용액·예정 유입. 회사·급여일로 확인한 알림, 동의 기관 상태, 생활비 계좌 및 반복 거래 상대 토큰 |
| 선택안 수정·모의 실행 | USER_EDIT·EXECUTION_RECHECK의 결과와 현재 수정안, 신규 여유금/증권입금 목적. 실제 완료는 거래 성공으로만 판단, 실패·부분·재요청 구분 |

## 새 테이블

- `finance_connection`: 고객의 기관 연결 동의 및 철회 상태. finance_sync 조회 성공/실패와 구분.
- `payday_notification`: 등록 회사·급여일 대조 후 급여로 확인된 입금 거래의 모의 알림. 출장비·성과급·일반송금 제외.
- `product_score_evidence`: 종목별 공식 등급·시연 분류 가정 및 내부점수의 버전별 근거. 고객 보유 평가액과 분리.
- `fund_reservation`: 기존 목적성 확보금. 실제 계좌 재원 및 예정 납부와 연결. 이전 확정 배분 항목과 중복 등록하지 않음.
- `allocation_candidate`: 캐릭터별 준비 본안 1개 및 실제 선택지 존재 시 조정 후보 1~2개. 후보는 독립된 전체 월급 대안이며 합산 금지.
- `ai_meeting_message`: 공개 입장·상호 검토·최종 입장. 공개 발언 순서와 응답 대상 및 검증된 자기 후보를 연결. 비공개 답변과 내부 추론 제외.
- `allocation_item_funding`: 확정 항목이 사용하는 이전 확보금의 원천 연결. 신규 배정액과 별도이며, 원천별 사용 합계를 동시성 제어로 검사.

## 기존 테이블 변경

- `users`: `login_id`(영문·숫자 1~10자, NOT NULL·UNIQUE) 추가. 기존 `email`은 선택 정보로 보존, 로그인 미사용. 기존 고객 FK가 사용하는 `id`는 유지. 비밀번호 해시 저장 유지. [ID 로그인 적용 가이드](LOGIN_ID.md).

- `bank_account`: `is_living_account`
- `payday_setting`: `target_asset_score`, `score_policy_version`, `salary_notification_enabled` · 제약 변경/추가
- `bank_transaction`: `counterparty_token`
- `expense_schedule`: 기존 컬럼 의미/제약 수정
- `financial_product`: 기존 컬럼 의미/제약 수정 · 제약 변경/추가
- `savings_contract`: `maturity_payout_amount`, `maturity_payout_date`, `maturity_payout_status` · 제약 변경/추가
- `loan`: `interest_rate_effective_from`, `interest_rate_effective_to`, `overdue_principal`, `overdue_interest`, `overdue_fee`, `overdue_in_scheduled_amount` · 제약 변경/추가
- `card_bill`: `unpaid_in_confirmed_amount`
- `card_usage`: `merchant_token`, `unbilled_amount`, `expected_payment_date` · 제약 변경/추가
- `securities_holding`: `score_evidence_id`, `historical_return_ratio`
- `planned_cashflow`: `direction` · 제약 변경/추가
- `allocation_plan`: `selected_candidate_id`, `selected_at`, `current_edit_json` · 제약 변경/추가
- `analysis_run`: `snapshot_key`, `fact_pack_version`, `fact_pack_json`, `stage`, `calculation_policy_version`, `calculation_state_json`, `validation_summary_json` · 제약 변경/추가
- `ai_analysis`: `phase`, `fact_pack_version`, `public_result_json` · 제약 변경/추가
- `ai_question`: `phase`, `answer_scope`, `owner_agent`, `options_json`, `affects_json`, `applied_fact_version` · 제약 변경/추가
- `allocation_item`: `execution_total_amount` · 제약 변경/추가
- `allocation_execution`: 기존 컬럼 의미/제약 수정. 요청 해시(request_fingerprint), 최초 접수 시각(accepted_at), 처리 중 중복 방지 인덱스 추가. [실행 복구 규칙](INTEGRITY_RULES.md#5-실행-실패와-중단-복구-p0-구현-계약).

삭제 테이블/컬럼 없음. 12/01 ID 로그인 확정으로 기존 이메일 필수 조건만 완화. 기존 비중과 분야별 역할은 신규 기획에서 사용하지 않되 기존 seed·DB 보존을 위해 호환 필드/LEGACY로 남김. 새 점수를 예전 비율에서 임의 변환하지 않음.

## 프롬프트/데이터 계약 연결

- ANALYZE: cashflow, debt, saving_investment, fact_pack 모두 필요. 조회 실패와 미보유 구분, obligation_ref와 evidence ID로 중복 제거. fact_pack에 optional_budget_krw, baseline_cash_need_krw, mandatory_obligations, earmarks, options, constraints, target_score, forecast_scenarios, evidence. 자료의 확실성 confirmed/estimated/conditional/unknown.
- PREPARE: 같은 fact_pack, 자기 private_answers만. interpretation(observations/evidence_ref/public_summary), priority_order, preferred_candidate_id, candidates, review_triggers, open_issues. 후보의 신규 배정액·기존 재원·실제 실행 총액·대상 계좌·날짜·전제·장단점·목표 차이·근거 ID. 고정 비율 금지, 동일 결과 허용.
- RESPOND/FINALIZE: 공개 발언과 허용 candidate IDs만, 새로운 공통 사실이면 새 ANALYZE revision. 후보 내용은 생성 후 불변, 최종 플래그만 바꾸고 이전 후보를 덮어쓰지 않음. 같은 run에서 캐릭터별 본안과 최종안 최대 1개(부분 유니크 인덱스). 전체 합계/허용 조건 통과 시 선택 가능. 내부 추론 및 다른 캐릭터 private_answers 원문 노출 금지.
- USER_EDIT: 최초 selected_original 유지, edited와 같은 기준 snapshot에서 비교. changes/advantages/downsides/executable/blockers. 최신 잔액·날짜별 현금·혜택·견적·점수 재검증 전 확정 불가. 장기 목표 변경 금지.
- EXECUTION_RECHECK: 최신 잔액, 재원, 견적, 완료·미실행 대조. 부분 실행은 해당 금액에 맞는 견적·조건 확인. 완료 거래 재실행 금지.

## 무결성 및 저장 정책

1. 한 급여 거래당 plan 하나. 고객 선택 원금은 입금액·최신 가용액 이하. 후보별 신규 배정 합계=원금; 세 안끼리 합산 금지. 기존 확보금과 제외한 월급은 같은 계좌에서 한 번만 계산.
2. 공통 사실/전체 조건 변경은 새로운 revision 및 snapshot 생성, 이전 run is_current=false, 미선택 기존 후보 선택 금지. 로컬 조건은 해당 scenario/candidate에만 적용. 고객 소유권·같은 plan/run/version 검증. 공통 fact_pack_version은 후보가 연결되면 변경 금지.
3. 선택 후보는 해당 plan의 현재 run·VALID·is_final. 최초 선택 원안은 불변. 기존 선택 원안의 수정은 새 실행 분석 및 현재 수정안으로 기록. 미선택 안은 실행 item을 만들지 않음.
4. 실행 총액=planned_amount+연결된 funding의 합계; 지급/상환 총출금액은 유효 견적과 일치. 같은 원천 확보금·기존 계획의 미사용액을 동시 요청으로 중복 사용하지 않도록 잠금·합계 검증. 부분 성공 시 신규/기존 재원 실제 사용을 서버가 일관되게 정산. 생활비/여유금은 KEEP, 증권계좌 입금은 매수 아님. 출금일과 사용 가능일 검증.
5. 기존 SQL/seed/API의 단위는 유지. 공식 약정/상품 데이터와 모의 견적·모의 고객 데이터 구분. 미확인값은 NULL/UNKNOWN. 거래 취소/카드청구/본인계좌 이동 중복 제거, 기존 완료 거래 다시 계산 금지.
6. 2026-12-01 팀 결정: 최신 기획에 따라 Java 백엔드가 금융 계산·검증을 담당한다. LLM은 계산 요청(calculation_requests), 근거 해석, 후보 선택·비교·설명 담당. 계산 결과는 snapshot/revision, 요청 ID, 입력 조건, 정책 버전, 단위, 결과, 확실성·근거와 연결한다. 계산 미완료는 NEEDS_CALCULATION, 미확인 약정·견적은 조건부 또는 보류. 독립 검산 fixture 58건은 계산기 구현과 별도로 검증에 사용한다. 이 설계는 계산기 구현 완료를 의미하지 않는다.
7. 이전 분석 이력 정책과 최신 기획의 revision/최초 선택안 보존을 구분. 선택·승인·실행 참조 및 비교에 필요한 원안/스냅샷은 보존; 미선택·실패 중간 결과의 장기 보관 기간/정리 정책은 팀 결정 필요. DB 데이터 삭제 없음.

## 적용 및 검증

- 이번 변경은 문서 설계안. PostgreSQL DDL 실행, JPA Entity/Repository/DTO, API(OpenAPI), AI JSON Schema, fixture/seed, Gradle test/build, 실제 LLM 호출, CI/배포는 변경·실행하지 않음.
- 기존 [통합 Draft #65](https://github.com/won-payday/backend/pull/65)의 v2.0 기반 구현은 새 설계 검토 후 별도 동기화. 기존 source fields 유지, nullable 추가 및 명시적 백필. 기존 Enum/UNIQUE 교체는 Hibernate update만으로 보장하지 않으므로 변경 SQL·백업·개인 검증 DB·복구 계획 필요. 공유 DEV/PRD 초기화 금지.
- **시연·개발 데이터는 이미 구축한 [금융 데이터 Seed](https://github.com/won-payday/backend/tree/f9be292b266e2243033347cdcd5648b0e807b0bf/docs/seed/v1) 기준(P01 대표 사례, P02~P05 보조·예외 사례).** 최신 노션 기획은 기능·정책·화면 흐름 기준이며 그 안의 가상 예시 고객 및 배분 금액은 설명용이다. 기존 고객 계약·거래·상품·독립 검산 데이터를 기획 예시 수치로 덮어쓰지 않는다. 새 목표 점수 등 최신 기능에 필요한 값은 실제 고객 선택 또는 근거가 있는 데이터로 보완하고, 계산 결과는 최신 정책에 따라 백엔드가 다시 산출·독립 검증한다. 프론트 Mock 및 발표 시연은 구축 데이터를 기준으로 정합화한다. 기존 형식 예시는 시연 정답이 아니다.
- 검증해야 할 사례: 같은 버전 세 안, 공통/로컬 답변 격리, 후보 변경/동일 결과, 원안 불변 반복 수정, 기존 재원 중복, 불확실성/조회 실패, 점수 분류/분모/입금 vs 매수, 중복 실행·부분 실행, 선택하지 않은 안 미반영. 00/05/전달규약 전문 확보 후 계약 확정.
- 정적 생성 검증: 41개 테이블 / 677개 컬럼 / 116개 단일 FK + 15개 복합 FK, 16개 인덱스, 중복 컬럼 없음·모든 FK 대상 테이블 존재. 실제 DDL 실행 검증 아님.
