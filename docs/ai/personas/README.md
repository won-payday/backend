> **최신 기준은 [v5 최종 기획 검토안](../personas-v5/README.md)입니다.** 아래 내용은 이전 계약의 보존본입니다. 기존 10회/RESPOND/FINALIZE·목표 점수·분석 이력 저장 규칙은 신규 구현에 사용하지 않습니다. 첨부 원문 대조 전 실제 호출 금지.

# 페이데이 AI 내부 데이터 계약 v4.0.0-review

> 2026-12-01 11:17 기획 및 전달된 01~04 프롬프트 기준. **리뷰안**, 구현/승인 전. v3 분야별 AI/총괄은 이전 버전. 기존 리소스를 삭제하거나 자동 연결하지 않는다.
> 백엔드가 금융 계산·검증, AI가 근거 해석·전략·비교·설명. 실제 LLM 호출·실거래·정답 데이터 생성은 하지 않음.

## 빠르게 이해하기

- 프롬프트: AI에게 어떤 일을 할지 설명하는 지시문.
- JSON 계약: AI가 어떤 필드로 정보를 주고받는지 약속. JSON Schema는 구조·타입 검증, 금융 정확성은 Java 검증 별도.
- fact_pack: 한 기준시점에서 계산·검증한 공통 금융 자료. 세 친구는 같은 버전을 읽는다.
- 후보(candidate): 본안/조정안 중 하나. 세 AI가 서로 월급을 나누는 것이 아니라 각각 동일 원금의 전체 계획을 제시한다.
- 백엔드 검증을 통과한 후보만 고객 선택 가능. 공개 발언은 원문 추론이나 비공개 답변이 아니라 결론·근거 요약.

## 근거 및 미확인 자료
- 팀 Notion 최신 기획안(2026/12/01 11:17), 사용자 전달 원문 01_공통분석_AI.md, 02_푸딩_AI.md, 03_위비_AI.md, 04_두지_AI.md. 네 파일은 classpath prompts/personas 아래 원문 텍스트 보존(끝 개행 추가).
- 00 공통 시스템, 05 회의 단계 지침, 데이터/전달규약.md, AI별 입력데이터.md, 원본 전체 JSON Schema/호출 예시(기획안 ZIP)는 전문 미대조. **원문과 동일하다고 주장하지 않는다.** 이 문서의 상세 필드/상태는 개발 제안이며 원문 확보·팀 리뷰 후 차이 반영.
- ERD v2.1 PR #48, 백엔드 계산 책임 계약, 기존 PR #50/#52/#65 참고. ERD/REST/Java에 아직 v3가 남아 있음. API 명세 #50 변경은 다음 작업.

## 파일
- [호출 및 상태 계약](ORCHESTRATION.md)
- [데이터 매핑·프론트 전달 계약](DATA_MAPPING.md)
- [팀 논의 사항](DECISIONS.md)
- [검증 기록](VALIDATION.md)
- [프롬프트 README](../../../src/main/resources/prompts/README.md)
- [JSON Schema](../../../src/main/resources/schemas/ai) : persona-*.schema.json 총 28개(공통 타입 포함)
- [형식 예시](../../../src/test/resources/fixtures/ai/personas) : 28 정상 구조 / 8 오류 구조. 시연 예시와 독립 검산 구분.

## 공통 명명 및 상태
- 모델 경계는 프롬프트의 snake_case 유지(fact_pack, preferred_candidate_id 등); REST는 기존 팀 camelCase 및 {success,data,error}. Java 서버가 명시적 변환. 프론트에 모델 출력 JSON 직접 전달 금지.
- 원화 정수 KRW, 금리 DECIMAL_RATIO, BigDecimal, 자산 점수 1~6/미분류 null. 모델에 상대일(day=분석기준일+N)과 가명 토큰 전달; 서버 KST 날짜 변환. 비교기간·과세기준·근거·확실성 명시. 최종 금융 효과는 동일 기간·세후 기준으로 비교하며 미확인·세전 값은 확정 비교에 혼용하지 않는다. 숫자 출력은 고객 화면에서 쉼표 처리.
- context = analysis_id + snapshot_id + revision + fact_pack_version + 정책 버전. 각 후보·계산·발언의 run 소유권 및 동일 버전 서버 확인. 요청/응답 context 일치 필수.
- 상태 READY/NEEDS_INPUT/NEEDS_CALCULATION/NEEDS_REANALYSIS/BLOCKED/FAILED. 원문 프롬프트의 ready/needs_calculation 등과 의미는 동일하며 계약 스키마의 대문자 표기 사용을 모델 호출 시 명시한다. 원본 전달규약 확보 후 표기 최종 대조. READY는 구조적 준비 완료, 금융 실행 승인 아님. 서버 분석 RUNNING 및 DB SUCCESS 등 매핑은 구현 계약 참조.
- 확실성 confirmed/estimated/conditional/unknown과 validation_status PENDING/VALID/INVALID/CONDITIONAL는 별개. 미확인 금액 null, 0은 확인된 0. 계산 결과의 VERIFIED는 백엔드만 부여.

## 인터페이스 목록

| 호출 | 입력 schema | 출력 schema | 책임 |
|---|---|---|---|
| ANALYZE | persona-analyze-input | persona-analyze-output | 입출금·대출·저축투자 통합 및 fact_pack |
| PREPARE | persona-prepare-input | persona-prepare-output | 독립 해석/우선순위/본안과 조정 후보 |
| RESPOND | persona-meeting-input | persona-respond-output | 공개 입장과 허용 후보에만 응답 |
| FINALIZE | persona-meeting-input | persona-finalize-output | 검증된 자기 후보 유지 또는 변경 |
| USER_EDIT | persona-edit-input | persona-edit-output | 불변 원안과 수정안 비교 설명 |
| EXECUTION_RECHECK | persona-execution-input | persona-execution-output | 최신 조건 확인 및 설명, 완료는 서버 거래 결과 |
| 계산 | persona-calculation-request | persona-calculation-result | AI 요청 → 백엔드 검증·계산; LLM 호출 아님 |
| 화면 데이터(서버 내부 DTO 초안) | - | persona-public-result | 공개 발언·질문·세 최종안·선택 및 수정 비교; REST 별도 변환 |

공통 fact_pack에는 GLOBAL 사실·조건만 포함한다. 캐릭터별 질문에서 파생된 시나리오·계산·옵션·근거는 자기 private_answers 및 local_context에 별도 전달한다. 상대 캐릭터에게는 원본 후보가 아닌 public_candidates의 공개 조건·금액·장단점·점수·근거 요약만 전달한다. owner_agent·scenario_id·계산결과 접근 권한은 서버 검증 필수.

공통 입력에는 급여·계좌·3개 완료주기 거래·계좌별 예정 흐름·청구 및 미청구·대출 계약/견적/의무/완료·적금 계약/실적/혜택·보유 평가액/점수 근거·질문 답변·계산 결과가 포함된다. 정확한 공식 약정(이자 일수/절사/면제 기준 원금·갱신·그룹별 상한 등)은 백엔드가 원천 DB로 계산하고 terms_evidence_refs 및 검증된 결과로 전달한다. 원본 기관 DTO/고객 이름/회사명/계좌번호/자유 메모는 포함하지 않는다. 상세 원천 필드와 JSON 구조는 원본 전달 규약 확보 뒤 최종 확정.

### 출력 핵심
ANALYZE result는 cashflow, debt, saving_investment, fact_pack을 모두 포함한다. 계산·질문이 남으면 status와 배열을 반환하고 result는 null 또는 확인된 부분만. READY이면 필수 세 분야가 검증된 자료로 완성되어야 한다(조회 성공 0건은 NOT_APPLICABLE, 조회 실패/미연결은 UNKNOWN/제한 사유). 필요한 필수값 미확인으로 후보 실행 불가하면 BLOCKED.
fact_pack 필수 필드는 optional_budget_krw, baseline_cash_need_krw, mandatory_obligations, earmarks, options, constraints, target_score, forecast_scenarios, evidence. 신규 배정/기존 재원/실행 총액, alternative_group, 날짜, 근거, 비교 효과 구분.
PREPARE result: interpretation.observations/public_summary, priority_order, preferred_candidate_id, candidates(최대 3), review_triggers, open_issues. 성향별 고정비율 금지.
RESPOND/FINALIZE: 후보 ID 및 공개 문장·근거·응답 대상만, 새 금액을 창작하지 않음. 서버가 공개 메시지 ID·순서를 부여. FINALIZE의 KEEP/CHANGE/NO_VALID_CANDIDATE. 신규 사실은 NEEDS_REANALYSIS.
USER_EDIT result: original/edited/changes/advantages/downsides/executable/blockers. original은 최초 선택 이후 불변, 서버가 수치 대조. EXECUTION_RECHECK: 확정 금액/현재 실행 가능액/미실행액/조건 변경/재승인 여부, 실제 성공 상태는 거래 결과만.

## 검증 경계
JSON Schema는 모양만 검사한다. 필수 3분야, 조건부 필수값, 같은 ID/버전/소유권, 질문의 scope 및 답변 타입, 후보 합계/기존 확보금·의무 중복/일정/한도/견적/점수/근거/계산 검증, 개인정보 차단, 원안 불변성, 실행 멱등성은 Java 서비스에서 검사한다. 기존 자체 validator 호환 키워드만 사용, 공급자 structured output에 그대로 전송 가능하다고 가정하지 않는다. 공식 validator와 Java 테스트는 후속. 예시는 구조·시연 가정이며 검산 정답 또는 실제 실행 가능한 안이 아님.


## 기준 문서 우선순위
최신 노션 기획안(12/01 11:17) 및 이후 명시적 팀 결정이 최우선이다. 아직 개정되지 않은 단계별 기능 명세는 참고 자료다. 고객 목표 점수 직접 설정과 세후 비교는 확정된 기획이며 재논의하지 않는다.

## 실제 시연 데이터 기준
이미 구축한 [금융 데이터 Seed](https://github.com/won-payday/backend/tree/f9be292b266e2243033347cdcd5648b0e807b0bf/docs/seed/v1)의 P01이 대표 시연 기준이며 P02~P05는 보조·예외 사례이다. 이 폴더의 기획안 가상 수치 예시는 JSON 형식 확인 전용이며 P01의 값이나 독립 검산 정답이 아니다. 원본 데이터와 기존 기대값을 보존하고 최신 계산 정책에 맞춘 계산·검증을 별도로 수행한다. 새 고객 선택값은 임의로 고정하지 않는다.
