# 팀 ZIP 원문과 서버 내부 계약 분리

2026-12-01 제공 Payday_Server_Prompts_Windows.zip(사용자 확인: AI_상황별_프롬프트.zip와 동일): registry.json 및 14개 txt를 team-source/에 원문 그대로 등록. 15개 Git blob SHA 대조 일치. 등록표의 모델 출력은 wire-* 스키마만 참조한다. 기존 v5 스키마는 서버 내부 정규화/검증 구조의 제안이며 모델 출력에 직접 사용 금지. ID/점수/검증 상태는 서버가 발급·계산한다. 원문 수정 없음.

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
- OPEN 90자 이하; CHALLENGE/REPLY 60~120자, 3~4개 비어 있지 않은 줄. responds_to는 서버 발언 ID 그대로(턴 번호와 동일하다고 가정하지 않는다). 원문 회의 입력은 speaker/addressed_to/turn_no/referenced_speech/public_cards/public_evidence/public_history. 프론트는 좌석 배열 다음 칸을 오른쪽, 이전 칸을 왼쪽으로 그린다.
- wire-*는 명시된 외부 필드와 알려진 유형만 검사하는 **임시 형태 계약**이다. ZIP에 미정의인 FACT_PACK 중첩 구조, PLAN의 premises/benefit/tradeoff 타입, category 코드, choice.value 표현 범위, CALC operation/inputs, COMPARE 배열 항목 타입, 발언 ID 타입, 역할별 요청 payload 상세는 팀 입력 데이터 명세 확인 후 확정한다. 현재 value scalar, effect 문자열, account_ref 문자열, execution_day nullable 상대 정수, speech ID 문자열/정수는 검토 제안이다.
- 원본 AI별 입력 데이터 MD를 확보했다. [입력 매핑](INPUT_MAPPING.md) 참고. wire-request는 원문 봉투만, wire-meeting-request는 공개 필드명 및 제안된 중첩 투영까지 검증한다. ANALYZE/PREPARE/COMPARE의 금융 payload 상세 스키마는 미확정이다. 등록표의 request_payload_status로 명시하며 activation_allowed=false 유지. 상세 스키마 합의, 서버 정규화 어댑터, 금융 검산, 소유권·근거·질문 필요성·세 후보 검증 연결 전 호출 금지. 기존 P0/P01 Seed 및 58 기대값은 변경하지 않는다.
