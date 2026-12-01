# 페이데이 AI 내부 계약 v5.0.0-review (2026-12-01 최종 기획)

**쉽게 이해하기:** 세 친구가 각자 월급 전체를 어떻게 나눌지 정하고, 서버가 세 안을 모두 검산한 뒤에만 회의를 시작합니다. 회의는 이미 정해진 안의 장단점을 설명하는 9개 발언으로 끝납니다. 회의 내용으로 돈의 금액이나 조건을 바꾸지 않습니다. 고객이 고르거나 직접 수정할 때에만 계획 저장 경로가 열립니다.

## 확정된 기준
- [최종 기획안](https://app.notion.com/p/2026-12-01-4293c9cbb5a480829c85ce07a0053841)의 히스토리 이후 본문과 [요구사항 정의서](https://docs.google.com/spreadsheets/d/1Gf4Wqilk05Qh7mGK6tSJEo0yVaSzQFUvJO39HcyDdCM/edit?gid=1131792712), [기능 명세](https://docs.google.com/spreadsheets/d/1Gf4Wqilk05Qh7mGK6tSJEo0yVaSzQFUvJO39HcyDdCM/edit?gid=433101) F12~F20 및 F24~26.
- 12/01 사용자 확정: **기존 구축 P0/P01 대표 시연 데이터, P01~P05 및 58건 독립 기대값 유지.** 새 기획안 설명용 배분 수치를 기존 Seed에 넣거나 테스트 정답으로 사용하지 않는다. [Seed #60](https://github.com/won-payday/backend/pull/60) 참고.
- 분석 중 세션에 입력·계산·질문·답변·후보·대화·원안/수정 비교 보관. 영구 DB에는 급여별 마지막 고객 선택/적용안 및 승인·실행 결과만 저장. 완료 거래 있는 계획 단순 덮어쓰기 금지. 세 후보 전부 VALID 전 회의 시작 보류.
- Java 계산/검증, AI 전략·설명. 같은 모델 엔드포인트를 서버가 호출. 목표 점수 입력 및 비교 제거, 현재 구성 지표는 내부 계산으로 유지.

## 파일 및 적용 경계
- [호출 흐름](ORCHESTRATION.md), [데이터 매핑](DATA_MAPPING.md), [확정/남은 결정](DECISIONS.md), [검증 기록](VALIDATION.md).
- [프롬프트 등록표](../../../src/main/resources/prompts/personas-v5/registry.json), [JSON Schema](../../../src/main/resources/schemas/ai/v5), [형식·상태 테스트 사례](../../../src/test/resources/fixtures/ai/personas-v5).
- 기존 v3/v4 프롬프트·스키마·AI 형식 예시는 [문서 보관소](../archive/README.md)로 원본 그대로 이동했다. v5만 실행 리소스에 남기며 아직 실제 호출은 비활성이다.
- **첨부 ZIP 원문 미확보:** Payday_Server_Prompts_Windows.zip, AI_상황별_프롬프트.zip, AI별_입력데이터.md, 최종 HTML. 최신 본문에서 확인한 규칙 및 v4 상세 금융 데이터 구조를 기반으로 작성한 제안이며 원문과 동일하다고 주장하지 않는다. registry.activation_allowed=false. 원본 대조 및 팀 승인 전 실제 호출 금지.
- 계약의 요청 봉투: run_id, data_version, stage, role, request_id, payload. role은 common/pudding/wibee/dooji로 통일. 상세 금융 payload는 기존 v4 스키마에서 목표 점수 제거, 동일 run_id/data_version으로 이름 정리. candidate_id는 계획의 plan_id(세션용 가명 참조)로 변경. REST camelCase 매핑은 #50에서 합의하며 DB PK와 혼용 금지.
- 모델 응답: ANALYZE/PREPARE는 type과 payload를 가진 QUESTION/CALC/FACT_PACK 또는 PLAN/BLOCKED, 회의는 text/responds_to/evidence_ids만, COMPARE는 설명만. 이 포장 규격은 본문 기반 구현 제안(첨부 원문 대조 필요).
- JSON Schema는 형식 검증이다. 동일 버전, role/요청 매칭, 범위·권한, 문장 숫자 근거, 날짜·금액 합계·조건·중복·저장 잠금은 백엔드 검증 필수. 실제 계산 기대값을 모델에 전달하지 않는다.
