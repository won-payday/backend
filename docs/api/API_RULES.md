# 페이데이 REST API 규칙 — v0.1.0 리뷰 초안

## 계약과 범위
- API First: docs/api/openapi.yaml 단일 설계 원본. 승인 후 FE의 TypeScript DTO/MSW 및 BE Controller/DTO를 이에 맞춘다. Springdoc /v3/api-docs는 실제 구현 명세이며 설계 원본을 자동으로 읽지 않는다.
- ERD v2.0은 PR #48의 미승인 설계. AI v3 내부 JSON 계약은 REST와 분리. 본 문서의 신규 상태·경로·코드는 제안이며 실제 구현 완료 표시가 아니다.
- 최신 팀 합의: 월급만, 최근 3개 급여 주기, 비상금/소비 코칭 제외, 전체 보유자산 목표 비중, 고객 수정은 이번 계획만, 실제 금융거래 없음. 초기 기획의 성과급/투자성향/PB/PDF/개별 매수는 제외 또는 확장. 모의 입금 알림 UI는 조회 기반; 푸시 등록과 자동 스케줄러는 후속 확인.
- 내부 Notion 원본 URL은 기존 팀 방침에 따라 Git에 미등록. 기획(11/30 11:37), 팀 피드백, 금융상품 약정, AI 프롬프트 v3, ERD PR #48을 참고했다. 승인 전 충돌 사항은 팀 논의.

## HTTP / 데이터
- /api/v1, camelCase, application/json. 성공 {success:true,data:...,error:null}, 실패 {success:false,data:null,error:{code,message}}. 202는 분석 접수이지 금융 성공이 아님.
- ID·금액은 원 단위 정수; FE Number 정확성 때문에 안전 정수 범위(±9007199254740991) 제안, 초과는 계약 변경 필요. 금리/비중은 0.032=3.2%, 0.40=40% (팀 합의 필요). KST 날짜 DATE/ISO, 시각 offset 포함. 날짜 구간 inclusive, 급여 주기 내부 [급여일,다음급여일).
- 미확인 null, 조회 SUCCESS/PARTIAL/FAILED/NOT_CONNECTED 별도. null과 0 구분. 빈 배열은 조회 성공 여부와 함께 해석. 실제 금융 효과는 LLM 추정, 자체 점검은 독립 검산이 아님.
- JWT bearer 예정, 로그인만 인증 제외. 현재 JWT 필터 미구현. 모든 ID는 인증 고객 소유권·관계/조회 기준·대상 유형 검증. 타 고객 리소스는 404로 숨기는 정책 권장. 프론트 요청의 사용자 ID/회사명/원본 식별자를 LLM에 전달하지 않음.
- 공통 응답 코드는 실제 ErrorCode.java 기준 COMMON_400/401/403/404/500. 409/422/503 및 아래 도메인 코드는 신규 구현 제안. 인증 필터/예외 처리도 공통 형식으로 맞춰야 함.
- GET은 부작용 없음, 분석 GET 폴링은 1~2초 간격 권장, 일정 시간(예: 90초) 초과 시 백그라운드 진행 표시/재조회 가능. 타임아웃 후 POST 자동 반복 금지. 별도 큐 인프라 도입 없이 서버 작업 상태 저장/제한된 executor로 구현하는 안; 프로세스 재시작 후 RUNNING 복구/FAILED 정책 필요. 비동기 여부 승인 필요.
- /allocations POST는 급여 거래 유니크. 동일 금액 기존 반환(200/202), 다른 원금 409. 답변·수정·확정은 expectedRevision+lockVersion, stale 409; 같은 이미 확정 revision 재호출은 기존 확정안. RUNNING 중 중복 분석 금지. 실행은 Idempotency-Key 헤더(전역 유니크; 소유권 확인, 같은 요청만 재사용), 타임아웃 후 같은 키로 재조회/재요청. 실행 중 동시성 잠금 및 원자 반영.
- 모든 LLM 결과 검증은 서버의 소유권, 근거 ID, 합계, 잔액, 음수, 날짜/상태/견적 유효성 등 기본 무결성. 별도 금융 산식은 후속. 도메인 효과·상태는 추정과 실제 실행 분리.

## 상태 전이 (ERD와 일치)
| 종류 | 상태 | 규칙 |
| --- | --- | --- |
| Plan | DRAFT, NEEDS_INPUT, READY_FOR_CONFIRMATION, INSUFFICIENT_FUNDS, BLOCKED, CONFIRMED, PARTIALLY_EXECUTED, COMPLETED, CANCELLED | RUNNING은 Plan 상태가 아니라 Run 상태 |
| Run | RUNNING, SUCCESS, NEEDS_INPUT, NEEDS_REANALYSIS, BLOCKED, FAILED | 모드 INITIAL/REANALYSIS/USER_EDIT/EXECUTION_RECHECK; 실행 재확인은 확정안 변경 금지 |
| Item | PENDING, PARTIALLY_EXECUTED, EXECUTED, DEFERRED, FAILED, CANCELLED | 계획 금액 대비 성공 금액 |
| Execution | PENDING, EXECUTED, PARTIALLY_EXECUTED, DEFERRED, FAILED | 실행 요청 금액 대비 실제 성공 금액 |
| Effect | CONFIRMED, ESTIMATED, CONDITIONAL, UNKNOWN | 효과 수치의 확인 수준; 실제 거래 성공과 별개 |
| Feasibility | FEASIBLE, CONDITIONAL, INFEASIBLE | 실행 전 검토 |

```mermaid
stateDiagram-v2
  [*] --> DRAFT
  DRAFT --> NEEDS_INPUT
  NEEDS_INPUT --> DRAFT: 답변/스킵
  DRAFT --> READY_FOR_CONFIRMATION
  DRAFT --> BLOCKED
  DRAFT --> INSUFFICIENT_FUNDS
  READY_FOR_CONFIRMATION --> DRAFT: 수정
  BLOCKED --> DRAFT: 원인 해소 후 재시도
  INSUFFICIENT_FUNDS --> DRAFT: 원인 해소 후 재시도
  READY_FOR_CONFIRMATION --> CONFIRMED: 최신 revision 승인
  CONFIRMED --> PARTIALLY_EXECUTED
  CONFIRMED --> COMPLETED
  PARTIALLY_EXECUTED --> COMPLETED
```
실행 성공액 합계와 미실행액을 백엔드가 조회. KEEP/WAIT와 실제 출금 성공을 구분. 생활비 확보·투자 방향·현금 보류는 자동 매수/상환으로 표시하지 않으며 COMPLETED 판정에서 비거래 항목의 충족 정책은 팀 확인 필요. CANCELLED는 데이터 상태만 보존; 취소/예약 해제 API는 미확정.

## 오류 계약
| HTTP | 코드 | 처리 |
| --- | --- | --- |
| 400 | COMMON_400 (기존) | 필드·형식 오류, 화면 입력 수정 |
| 401 | COMMON_401 (기존) | 재로그인 |
| 403 | COMMON_403 (기존) | 권한 없음 |
| 404 | COMMON_404 (기존) | 대상 없거나 소유권 숨김 |
| 409 | PAYDAY_STATE_CONFLICT (제안) | stale revision/lock, 중복 상충, 견적 변경/멱등 키 충돌; 최신 조회 |
| 422 | PAYDAY_RULE_VIOLATION (제안) | 원금 초과, 목표 합 불일치, 미확인 급여, 부족액, 허용되지 않은 실행/금융상품 제약 |
| 503 | PAYDAY_TEMPORARILY_UNAVAILABLE (제안) | 전체 요청 장애; 모델 분석 실패는 run FAILED, 개별 조회 실패는 lookup status |
| 500 | COMMON_500 (기존) | 예외 세부/키/원본 개인정보 숨김 |
도메인별 세분화 코드는 후속 PR에서 ErrorCode와 FE 처리 함께 정의. 실행 시도 결과 실패/보류는 HTTP 200 + execution.status로 반환할 수 있지만 승인 전 검증 거절은 409/422이며 새 성공 거래 없음.

## 확정/실행
- 초안 itemKey는 revision 범위. 전체 목록 수정, 합계 유지, 유형/대상 임의 변경 금지. 고객 수정 후 총괄 재분석; 별도 비교 화면은 강제하지 않고 설명 DTO만 제공. 독립 기대값 fixture는 기존 팀 테스트 자료 사용.
- 확정 시 영구 item ID 생성, 승인 이후 기존 confirmedRunId/항목 변경 금지. 실행 확인과 고객 승인 별도. 사전 확인 후 조건 변경되면 새 견적/새 승인; 임의로 적은 금액 실행하지 않음. 추가상환은 총출금액과 원금 구분, fee+settlementInterest+otherSettlement, 발생이자 중복 금지. 유효한 모의 견적이 없으면 보류.
- 미실행액=계획액-실행 성공액. 60만 원 항목에서 40만 원 총출금 요청이 전부 성공하면 execution EXECUTED, item PARTIALLY_EXECUTED, 미실행 20만 원. 기존 자동 출금은 OBSERVED_SETTLEMENT. 실제 개인 금융데이터 저장/노출 금지.

## FE/BE 구현 후 검사
- 명세 operationId, 요청 필수/nullable, 응답 wrapper, 상태/오류를 대조. FE MSW 합성 예시, BE MockMvc/통합 테스트. 스키마 예시는 형식용이며 금융 검산 fixture가 아님.
- 중복 급여, 중복 카드/은행 거래, 조회 실패 vs 성공 0건, 질문 스킵, stale 확정, 견적 만료, 부분 실행, 타 고객 ID, 승인 없는 실행, 중복 멱등키를 반드시 검증.
- Controller/DTO와 실제 /v3/api-docs 비교. 수정 시 openapi.yaml과 관련 코드/테스트/CHANGELOG 같은 PR. FE 담당 공유. 자동 계약 검사는 후속으로 검토.
