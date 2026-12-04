# 팀 ZIP 원문과 서버 내부 계약 분리 — 버전 및 전환 경계

**이전 원문 대조 기록(12/01):** 2026-12-01 제공 Payday_Server_Prompts_Windows.zip(사용자 확인: AI_상황별_프롬프트.zip와 동일): registry.json 및 14개 txt를 team-source/에 원문 그대로 등록. 15개 Git blob SHA 대조 일치. 등록표의 모델 출력은 wire-* 스키마만 참조한다. 기존 v5 스키마는 서버 내부 정규화/검증 구조의 제안이며 모델 출력에 직접 사용 금지. ID/점수/검증 상태는 서버가 발급·계산한다. 원문 수정 없음. 이 기록은 12/04 제공본 일치 증명이 아니다.

**최신 목표(12/04):** 선택 원금만 배분하고 기존 잔액·기존 목적성 확보금·미배분 급여·월급 외 유입은 배분에서 제외한다. 세 VALID/첫 발표 후 선택 가능, 요청 조합만 의견 생성·재사용, 기본 7회·최대 19회. OPEN 최대 90자, CHALLENGE/REPLY 최대 120자(최소 글자/줄 수 제한 없음). #24에서 최신 14개 프롬프트·등록표·입력 MD와 실제 wire/서버 부록/검증기/DTO를 대조·갱신하고 #21/#90에서 런타임을 전환한다.

## 기존 원문 형식 (전환 전 구현 참조)

| 단계 | 모델 응답 |
|---|---|
| ANALYZE | QUESTION/CALC/FACT_PACK/BLOCKED |
| PREPARE | QUESTION/CALC/PLAN/BLOCKED |
| OPEN/CHALLENGE/REPLY | text, responds_to, evidence_ids |
| COMPARE | changes, benefits, tradeoffs, execution_issues, evidence_ids |

- QUESTION: label/value/effect, fact/global_constraint/local_preference. 질문 0개 가능. 고객만 답할 수 있고 실행 가능한 선택 2개 이상, 차이 검증 가능, 기존 답/역할 우선순위로 해결 불가일 때만. null은 0원 아님. 서버가 질문 및 답변의 소유·범위·버전·선택값을 검증한다.
- CALC: operation/inputs/evidence_ids. 서버 허용 작업 및 각 입력 상세 타입 검증 후 실행; 원문에 operation 목록/inputs 상세 정의 없음.
- PLAN: category/amount_krw/account_ref/execution_day/evidence_ids 항목과 premises/benefit/tradeoff/evidence_ids. plan_id/agent_type/context/점수/VALID는 모델이 출력하지 않는다. 모델 초안 검산 후 서버가 내부 후보로 정규화하고 ID 발급. 임의 점수 계산 금지.
- FACT_PACK: as_of/facts/forecasts/global_constraints/obligations/existing_funds/discretionary_krw/options/unknowns/evidence_ids.
- BLOCKED: reason/missing_refs. COMPARE는 원문의 5개 배열만 허용.
- 전환 전 OPEN 90자 이하; CHALLENGE/REPLY 60~120자, 3~4개 비어 있지 않은 줄(최신 목표와 다르므로 전환 대상). responds_to는 서버 발언 ID 그대로(턴 번호와 동일하다고 가정하지 않는다). 원문 회의 입력은 speaker/addressed_to/turn_no/referenced_speech/public_cards/public_evidence/public_history. 프론트는 좌석 배열 다음 칸을 오른쪽, 이전 칸을 왼쪽으로 그린다.
- wire-*의 기존 상세 자료형과 허용 작업, 최신 전환 요구는 [WIRE_CONTRACT.md](WIRE_CONTRACT.md)에서 구분한다. 팀 원문의 필드명·질문·말투는 변경하지 않는다.
- 12/01 시점 원본 AI별 입력 데이터 MD를 확보했다. [입력 매핑](INPUT_MAPPING.md) 및 [상세 계약](WIRE_CONTRACT.md) 참조. ANALYZE/PREPARE/COMPARE의 요청과 응답 스키마가 등록되어 있다. 서버 정규화 어댑터, 금융 검산, 소유권·근거·질문 필요성·세 후보 검증 연결 전 activation_allowed=false 유지. 최신 정상 시연 기대값 사용, 기존 58개 원본 보존.

서버는 원문 뒤 server-contract/common.txt와 단계별 부록을 연결한다. 원문에 없는 JSON 상세 형식만 보충한다. 모델의 구조화 값은 서버 기준과 대조하고 PLAN은 범위 매칭 후 실제 선택액으로 금융 검산해야 한다. 세 역할 모두 VALID 전 회의 금지. [상세 계약](WIRE_CONTRACT.md).
