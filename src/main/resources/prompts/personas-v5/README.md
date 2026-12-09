# 팀 원문과 서버 출력 부록

- `team-source/`: 12/01 제공본 14개 txt 및 등록표 원문 보존. 기존 고정 9턴 회의 실행 계약에 연결된 OPEN/CHALLENGE/REPLY 9종은 이 경로를 유지한다.
- `team-source-1204/`: 12/04 첨부 ZIP의 14개 txt 및 등록표 원문. LF 정규화 뒤 Git blob SHA-1 대조 15/15 일치. [입력 MD](../../../../../docs/ai/personas-v5/source/AI-input-data.md)도 같은 방식으로 대조했다. 최신 원문은 직접 수정하지 않는다.
- 상위 `registry.json`: ANALYZE 1종, PREPARE 3종, COMPARE 1종은 12/04 원문을 사용한다. 회의 원문 9종 전환은 #21/#90에서 실행 상태·발언 검증기·스키마와 동시에 연결한다. 공통·단계별 서버 부록은 별도 관리한다. `OUTPUT_SCHEMA_JSON`은 해당 응답 스키마의 참조 확장본이다.
- 12/04 원문의 selected_principal_krw는 현 wire 계약의 facts.allocation_budget_krw로 표현한다. existing_funds는 선택 원금 경로에서 빈 배열인 호환 키다. 별도 키를 추가해 이중 원금이 생기지 않도록 한다.
- 만기 지급액/일자/상태는 AI 요청에서 제외하며 계약 만기일은 계산 조건으로 유지한다. 질문의 null 선택지는 제거하고 서버의 null 답변(건너뛰기)은 보존한다.

**활성화 금지:** `activation_allowed=false`. 질문/CALC 재개, 필요한 원천 배열 및 부족액 REST, #21/#90의 선택형 회의, #58/#68 통합·보안 검증과 팀 승인 전 실제 모델 호출 금지.

[목표와 현행 계약](../../../../../docs/ai/personas-v5/README.md) · [wire 계약](../../../../../docs/ai/personas-v5/WIRE_CONTRACT.md).
