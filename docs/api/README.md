# 우리WON 페이데이 API 명세 v0.2.0-review

> 2026-12-01 · **리뷰 초안 (미승인/미구현)**. [최신 노션 기획안](https://app.notion.com/p/2026-12-01-11-17-4293c9cbb5a4801684a9d1a5f0994324)(12/01 11:17) 및 이후 팀 결정이 최우선. 이전 3-2 기능 명세와 API 가안은 식별자·경로 추적용이며 기획과 충돌하면 최신 기획 적용. ERD v2.1 #48, AI v4 #52와 정합화. 구글 산출물의 기존 API-01~27 식별자·경로를 우선 유지하고 API-28(로그인), API-29(실행 전 확인)를 보완했다. 11/30 v0.1.0은 [이전 커밋](https://github.com/won-payday/backend/blob/6a8d39a463d4975ba104789398aaedfe3ecb8687/docs/api/openapi.yaml)에서 확인한다. 아직 팀 승인된 REST 기준선은 없다.

## 확정된 로그인 방식 (12/01)

ID + 비밀번호로 로그인한다. 이메일 입력 없이 `loginId`를 전송한다. DB 내부 고객 번호(`users.id`)는 기존과 동일하다. 실제 인증 구현은 통합 PR #65에서 진행한다.

## 실행 결과 확인 규칙 (PR #48 추가 리뷰)

실행 중 실패와 서버 중단을 구분하고, 이미 접수한 같은 요청은 새로운 금융 실행 없이 기존 상태를 반환합니다. [공통 API 규칙](API_RULES.md#실행-실패중단재요청-처리-api-22--api-23--api-29)과 프론트 연동 가이드 STEP 9를 참고하세요. DB·서비스 구현은 아직 완료되지 않았습니다.

## 무엇을 먼저 보면 되나요?
- [OpenAPI 원본](openapi.yaml): 29개 operation, 83개 schema. JSON 문법으로 직렬화한 YAML 1.2 호환 문서. 실제 Springdoc 결과가 아니다.
- [공통 규칙 및 상태](API_RULES.md)
- [프론트 연동 가이드](FRONTEND_GUIDE.md): 화면별 호출 순서, 상태 처리, 기존 경로와의 차이
- [팀 확인/ERD 정합성](DECISIONS.md)
- [Mock JSON](examples/README.md): 기존 P01 금융 원천 기준 화면 테스트 초안(계산·AI 검증 미실행).
- [Swagger 가이드](SWAGGER_GUIDE.md), [변경 이력](CHANGELOG.md)

## API 목록

| ID | 기능 ID | Method | Path | 기능 | 주 응답 | 우선순위 |
|---|---|---|---|---|---|---|
| API-01 | F01, F08 | GET | `/api/v1/entry` | 서비스 진입·설정 진행 상태 | 200 Entry | P0 |
| API-02 | F02 | POST | `/api/v1/consents` | 기관별 연결 동의 기록 | 201 GrantResult | P0 |
| API-03 | F03 | POST | `/api/v1/syncs` | 동의 범위 모의 조회 시작 | 202 Sync | P0 |
| API-04 | F03 | GET | `/api/v1/syncs/{syncId}` | 조회 상태·실패 범위 확인 | 200 Sync | P0 |
| API-05 | F04, F05 | GET | `/api/v1/assets` | 계좌·개별 보유 상품·현재 구성 점수 | 200 Assets | P0 |
| API-06 | F05 (이전 ID 참고) | PUT | `/api/v1/settings/asset-goal` | 장기 목표 자산 구성 점수 설정·저장 | 200 Goal | P0 |
| API-07 | F06 | PUT | `/api/v1/settings/payroll` | 급여·생활비 계좌와 급여일·알림 저장 | 200 Settings | P0 |
| API-08 | F07, F08 | GET | `/api/v1/expenses` | 정기지출 및 분류 확인 후보 조회 | 200 Expenses | P0 |
| API-09 | F07 | PATCH | `/api/v1/expenses` | 정기지출 일괄 반영 | 200 Expenses | P0 |
| API-10 | F08 | PUT | `/api/v1/transactions/{transactionId}/classification` | 모호한 거래 용도 확정 | 200 Classification | P0 |
| API-11 | F09 | POST | `/api/v1/onboarding/complete` | 최초 설정 완료 | 200 Entry | P0 |
| API-12 | F10 | POST | `/api/v1/internal/payroll-events` | 모의 급여 입금 이벤트 수신 | 200 Matched | P0 |
| API-13 | F10, F11 | GET | `/api/v1/salaries/{salaryId}` | 이번 급여 입금액·선택 가능액 조회 | 200 Salary | P0 |
| API-14 | F11 | POST | `/api/v1/plans` | 이번 월급 배분 초안 생성 | 201 Plan | P0 |
| API-15 | F12, F13, F14, F15 | POST | `/api/v1/plans/{planId}/runs` | 분석 시작 또는 실패·보류 후 재시도 | 202 Run | P0 |
| API-16 | F12, F16, F17, F18 | GET | `/api/v1/runs/{runId}` | 분석·질문·회의 진행 조회 | 200 Run | P0 |
| API-17 | F16, F17 | POST | `/api/v1/runs/{runId}/questions/{questionId}/answers` | 분석 질문 답변·건너뛰기 | 202 Run | P0 |
| API-18 | F19 | GET | `/api/v1/runs/{runId}/candidates` | 세 캐릭터 최종 후보 비교 | 200 Candidates | P0 |
| API-19 | F19 | PUT | `/api/v1/plans/{planId}/selection` | 검증된 후보 하나 선택 | 200 Plan | P0 |
| API-20 | F20 | POST | `/api/v1/plans/{planId}/revisions` | 선택한 계획 수정 및 비동기 비교 | 202 Run | P0 |
| API-21 | F21 | POST | `/api/v1/plans/{planId}/approvals` | 최신 선택·수정안 고객 승인 | 201 Approval | P0 |
| API-22 | F22, F23 | POST | `/api/v1/plans/{planId}/items/{itemId}/executions` | 고객 확인 후 항목별 모의 실행 | 202 신규 접수 / 200 동일 요청 Receipt | P0 |
| API-23 | F22, F23 | GET | `/api/v1/executions/{executionId}` | 모의 실행 결과 조회 | 200 Receipt | P0 |
| API-24 | F09, F24 | GET | `/api/v1/dashboard` | 생활비·추가 여유금·모든 미실행 항목 | 200 Home | P0 |
| API-25 | F25 | GET | `/api/v1/calendar` | 월간 금융 캘린더 | 200 Calendar | P0 |
| API-26 | F26 | GET | `/api/v1/plans` | 확정 월급 배분 이력 | 200 History | P0 |
| API-27 | F20, F26 | GET | `/api/v1/plans/{planId}` | 선택 원안·최신안·실행 상세 | 200 Detail | P0 |
| API-28 | F01 | POST | `/api/v1/auth/login` | 모의 고객 ID·비밀번호 로그인 | 200 LoginData | P0 |
| API-29 | F22 | POST | `/api/v1/plans/{planId}/items/{itemId}/execution-check` | 모의 실행 전 금액·견적·잔액 확인 | 200 ExecutionCheck | P0 |

세부 요청·응답 필드 및 타입, 인증·헤더·오류는 OpenAPI를 기준으로 한다. 내부 모델의 snake_case와 외부 REST camelCase는 서버에서 변환. API는 검증 및 마스킹된 고객용 결과만 노출한다. API-06 목표 점수 설정은 최신 기획의 MVP 범위. 이전 F05 내용은 개정 대상. API-12는 프론트에서 호출하지 않는다.

## 검증
정적 생성 검사: operationId 29개 유일, 모든 내부 ref 및 path parameter 대조, 56개 요청/응답·공통 오류 예시, 10개 별도 Mock 구조 검사. 세 후보·수정안 신규 합계 3,200,000원 산술 확인. 공식 OpenAPI validator/실제 Swagger·Gradle·CI·DEV/API 호출·금융 검산 미실행. 이 문서는 구현 및 금융 실행을 보장하지 않는다.


## 시연 데이터 기준
서비스 기능·정책은 최신 노션 기획안, 실제 개발·시연용 고객·상품·거래 데이터는 [기존 금융 데이터 Seed](https://github.com/won-payday/backend/tree/f9be292b266e2243033347cdcd5648b0e807b0bf/docs/seed/v1)(P01 대표 사례, P02~P05 보조 사례)를 따른다. 기존 Seed와 독립 검산 자료를 기획안 설명용 수치로 변경하지 않는다. P01 원천 기반 Mock으로 수정했다. 최종 시연에는 최신 계산·AI 검증값을 반영해야 한다.
