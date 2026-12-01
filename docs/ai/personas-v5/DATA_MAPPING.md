# DB·REST·Java 연계 작업

| 데이터 | v5 저장 경계 | 관련 후속 |
| --- | --- | --- |
| 고객 계좌·거래·계약·상품·원화 평가액·위험등급 | 기존 DB 조회, P0 Seed 유지 | #60, #65 FinancialDataQueryService / FinancialSnapshot 재사용 |
| 공통 분석 context/fact_pack/계산/질문/답변 | 배분 진행 세션 전용 | #48 analysis_run, ai_analysis, ai_question 영구 저장 의존성 제거 검토 |
| 세 후보/좌석/9턴 발언/수정 비교/비공개 답변 | 현재 세션, 영구 DB 저장 제외 | #48 allocation_candidate, ai_meeting_message 및 FK 재설계 |
| 선택/적용 계획 | 급여별 한 건, plan version 및 승인/실행 연결 | #48 allocation_plan, selected_candidate_id/confirmed_run_id/recheck_run_id 의존성 검토. 세션 ID를 DB FK로 저장하지 않음 |
| 승인·항목·실행·기존 확보금 | DB 유지, 완료 거래 불변 | #48/#50 실행 복구·멱등성·잠금·잔액/견적 재확인 유지 |
| 목표 점수 | 입력/저장/비교 제외 | #48 payday_setting target_* 삭제 검토, #50 API-06 제외/API-11 개정 |

## API 연계 (PR #50 후속)
API-15/16: ANALYZE → PREPARE → 고정 → OPEN/CHALLENGE/REPLY → 선택 가능. runId/dataVersion, meetingId, seatOrder, turnNo, speaker, stage, respondsTo, cards, 공개 evidence만 반환; GET 조회는 추가 AI 호출 없음. API-17: 질문 ID·역할·버전 검증. API-18/19: 같은 세션의 고정안 세 개 모두 검증 시 선택 가능, 급여별 한 건 저장; 완료/처리 중 거래 있는 계획 교체 거절. API-20/27: 수정 비교와 적용 분리, 세션 종료 후 이전 원안 복구를 보장하지 않음. API-21~23/29: 현재 승인 버전과 실행 상태·멱등성 보호. API-24: 추가 여유금 생활비 합계/대시보드 표시 제외(승인 계획에서는 보존). API-25: 화면 만원 단위, 서버 KRW 정수 유지.

## Java 연계 (PR #65 후속)
기존 분야별 SpecialistInputAssembler/SupervisorInputAssembler를 활성 경로에서 교체, 공통 금융 조회 객체 재사용. registry의 stage/role 및 prompt 파일 조립, v5 전용 schema 해석기/DTO, 세션 상태 머신, 세 계획 사전 검증·고정, 9턴 스케줄러, 공개 투영 및 응답 검사, 선택·수정 적용 및 실행 보호를 구현한다. 공통 호출 LlmClient/마스킹/JSON 검증 기반 유지. v3/v4 PromptLoader 자동 연결 금지. 현재 역할별 snake_case를 REST camelCase로 명시적 변환한다. 이 PR은 독립 v5 계약 검증 기반까지만 다루며 실제 호출·금융 계산·세션 상태 전이·DB/REST 구현은 #65/#48/#50 범위다. 기존 #65의 v3 입력 조립기/PromptLoader/검증기/테스트는 보관 경로로 이동한 리소스를 참조하므로 v5로 전환한 후 통합한다. 미전환 상태로 병합 금지.

팀 원문 I/O와 서버 내부 구조는 [TEAM_SOURCE_CONTRACT](TEAM_SOURCE_CONTRACT.md) 기준으로 분리한다. #65는 wire 응답을 금융 검산 후 내부 후보로 정규화해야 한다. 원문 ID 및 점수 필드 임의 보충 금지.

원본 입력 MD의 논리 항목별 상세 매핑은 [INPUT_MAPPING.md](INPUT_MAPPING.md) 참조. 실제 기관/API 필드로 확정하지 않는다.
