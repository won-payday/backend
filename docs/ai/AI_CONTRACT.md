> **최신 기준은 [v5 최종 기획 검토안](personas-v5/README.md)입니다.** 아래 내용은 이전 계약의 보존본입니다. 기존 10회/RESPOND/FINALIZE·목표 점수·분석 이력 저장 규칙은 신규 구현에 사용하지 않습니다. 첨부 원문 대조 전 실제 호출 금지.

> **이전 v3 설계 문서입니다.** 12/01 최신 기획·계산 책임은 [성향별 AI v4 검토안](personas/README.md)을 참조하세요. 아래는 기존 이력이며 신규 구현 기준이 아닙니다.

# 페이데이 AI 내부 계약 v3.0.0 — 2026-11-30 리뷰 초안

## 기준과 적용 범위
- 사용자가 요청한 Notion v3 기준선. 공통 + 분야별 3개 + 총괄의 원문은 그대로 보존. 성향별 대안은 기본 실행에서 제외(팀 결정 필요).
- 9개 Notion JSON 문서의 10개 코드 블록을 source-v3에 그대로 보존. 빈 문자열/빈 배열/null은 설명용 자리표시자. 원문 입력은 공통 입력만 있으며 전문 역할별 상세 입력은 서술형 목록이다.
- 새 schema는 JSON Schema Draft 2020-12. 원문 이름·중첩 구조 유지, 공통 effectStatus가 총괄 원문에 누락되어 추가 제안. 빈 배열의 요소 형식, 역할별 입력 필드 이름, enum 후보, nullable 여부는 ERD #48 및 API #50과 맞춘 구현 제안이며 원문과 구분한다. 실제 JSON에 금액·금리·계약 조건을 임의 생성하지 않는다.
- 14개 schema: 공통 입력/출력 2, 전문 3종 및 총괄 입력/출력 8, 질문/비교/재분석/일별 현금흐름 4. 각 파일은 독립 진입점이며 상대 $ref는 같은 디렉터리에서 로컬 해석한다. $id는 외부 접속하지 않는 식별자. OpenAI 구조화 출력의 지원 subset과 다를 수 있으므로 그대로 provider에 제출 가능하다고 가정하지 않는다.
- 원화 금액 정수(Long), 부호 있는 잔액/순효과/차이는 음수 허용, 금리/비중은 BigDecimal 및 소수비율(0.032=3.2%). JS 안전 정수 범위는 API 초안과 맞춘 제안. 미확인은 null/UNKNOWN, 빈 배열은 조회 상태와 함께 해석. 날짜 ISO/KST, 시각 offset 포함.
- 모든 역할의 analysisId/snapshotId/requestRevision/dataAsOf는 동일 입력과 대조. sourceIds, 계좌, 상품, 견적, 질문 ID는 서버가 요청 단위 가명화하고 역매핑한다. raw 고객 식별자·계좌번호·원문 적요·키·검산 정답 금지.
- REST와 AI 내부 계약 분리: AI는 계산 및 전략, 서버는 기본 무결성 및 승인/실행. LLM은 실제 실행 상태를 결정하지 않는다.

## 파일 목록
| 역할 | 입력 | 출력 |
|---|---|---|
| 공통 | common-input | common-output |
| 입출금 | cashflow-input | cashflow-output |
| 대출 | debt-input | debt-output |
| 저축·투자 | saving-investment-input | saving-investment-output |
| 총괄 | supervisor-input | supervisor-output |
보조: customer-question, modification-comparison, reanalysis-request, daily-cashflow. 실제 경로 src/main/resources/schemas/ai/*.schema.json. 모든 출력은 역할별 전체 스키마로 검증한다(공통 스키마 단독으로 역할 확장 객체 검증하지 않음).

## 원문과 보완안
| 내용 | 처리 |
|---|---|
| 원문 JSON 출력 필드 | 그대로 유지(총괄 effectStatus 추가) |
| 빈 배열 | 질문/계산 근거/예정 지출/현금흐름/실행 항목 등 구체 구조 제안 |
| 역할별 입력 | v3 프롬프트의 데이터 목록과 ERD를 기반으로 DTO 필드 제안 |
| target_agent 설명 vs targetAgent 예시 | 실제 계약은 camelCase targetAgent |
| 투자성향 | 검사 제외 결정 방향 반영; investmentProfile=null, suitabilityStatus=NOT_APPLICABLE 제안. 자산 비중/투자 방향만 표시, 매수 없음 |
| 자동 재분석 | 동일 고객 입력 최대 1라운드 제안; 고객 신규 답변은 새 revision |
| LLM planStatus | DRAFT/READY_FOR_CONFIRMATION/INSUFFICIENT_FUNDS/BLOCKED만 허용. 고객 질문/확정/실행 상태는 BE가 별도 관리 |
| 조회 상태 | SUCCESS/PARTIAL/FAILED/NOT_CONNECTED, 대출 생략은 성공 완전 조회 및 원금·미납 없음일 때만 |
| 승인 조건 | canConfirm은 AI 의견; 최신 성공 run, 합계, 실제 가용액, 소유권, 대상·일자·견적 검증 후 서버 결정 |
| 명세 원문과 테스트 | 원문 JSON은 자리표시자라서 엄격 schema 통과를 요구하지 않음; shape/invalid는 별도 구조 테스트 예시 |

## 스키마 외 필수 검증
JSON Schema는 구조를 검증할 뿐 금융 계산 정답, 참조 ID 일치, 날짜·계좌 관계, 합계 등을 보장하지 않는다. 서버가 requestRevision 및 snapshot ID, 데이터 범위, 근거 ID, enum 조합, 동일 질문 반복, 미확인 값, 중복 후보 그룹, 배분 합계 및 잔액, 금액·견적·기한, 미실행액 및 멱등성을 검사한다. 고객 승인 전 모의 거래 없음. 실패/보류 응답의 canConfirm=false. SUCCESS라도 합계·근거 누락이나 null 금액이 있으면 확정 금지. 실제 금융 효과는 팀 독립 기대값으로 테스트한다. 별도 Java 금융 계산 엔진은 MVP 제외.

## 검증 결과 및 한계
- 프롬프트 원문 5개와 대안 3개 코드 블록을 직접 추출, JSON 코드 블록 10개 파싱 및 보존.
- 원문에 나온 모든 JSON 필드(예시로 표시된 중첩 요소 포함)의 schema 포함 여부 확인.
- 14개 schema/14개 정상 형식 예시/6개 의도적 오류 예시를 생성 단계 자체 검사. 형식/필수 필드/타입/enum/const/범위/내부 참조 검사. 공식 Draft 2020-12 validator 실행, 실제 Java DTO 연결, 모델 호출 및 금융 기대값 검산 미수행.
- schema는 MVP 적용 후보이며 팀 승인 전 확정된 계약 아님. 의존성 추가 및 Spring AI 설정 변경 없음. 기존 PR #38/#48/#50은 미병합 리뷰 의존성. Notion 원본 링크는 팀 방침으로 Git에 미등록.
