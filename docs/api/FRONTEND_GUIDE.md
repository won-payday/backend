# 프론트 개발용 API 이용 순서

최신 노션 기획(12/01 11:17)이 최우선이다. 기존 시트의 API 경로·ID는 가능한 한 유지하되 이전 기능 명세와 충돌하면 기획을 따른다. 이 문서는 **설계 리뷰안**이며 실제 서버가 준비되었다는 뜻이 아니다. [OpenAPI](openapi.yaml), [예시](examples/README.md)를 기준으로 TypeScript DTO/MSW를 준비하고 실제 계약 승인 후 연결한다.

| 화면 | API | 처리 |
|---|---|---|
| 모의 로그인/서비스 진입 | 28 → 01 | ID(`loginId`) + 비밀번호 전송 → 토큰 수신 후 Entry.next에 맞춰 이동 |
| 기관 동의·조회 | 02 → 03 → 04 | 선택 기관 미연결 허용; syncId로 상태 확인 |
| 자산·급여·정기지출 | 05 → 06 → 07, 08~11 | 자산 분포·현재 점수 표시 후 고객이 목표 점수를 직접 설정·저장. 급여·생활비 계좌와 정기지출 설정 |
| 월급 알림/원금 선택 | 13 → 14 | 서버 이벤트 12는 프론트 호출 금지. 급여 입금액과 가용 원금 구분 |
| 분석 시작·진행 | 15 → 16 | 202 Run의 runId 폴링, 새 currentRunId로 전환 |
| 질문 | 16 → 17 → 16 | currentQuestion 한 개, optionId/직접 금액/SKIP, 전체 적용 확인. 로컬 원문은 다른 캐릭터에 노출 금지 |
| 세 친구의 회의 | 16 | speeches 배열의 seq, messageId로 중복 제거, 화면 발언 수 고정 금지 |
| 비교·선택 | 18 → 19 | selectable=true만 선택, 각 후보 전체 원금 합계, 다른 두 안 합산 금지 |
| 수정 | 20 → 16 → 27 | 202 후 Run.impact(원안/수정안/장단점), 비교 불가·부족 시 승인 비활성화 |
| 승인·실행 | 21 → 29 → 22 → 23 | 승인 ≠ 실행 성공, KEEP 제외. checkRef 유효/조건 동일할 때 고객 확인 후 모의 실행; 202 이후 Receipt 조회 |
| 대시보드·캘린더·기록 | 24,25,26,27 | 서버의 금액·날짜·실행 상태 표시 |

## 분석 상태 표시
- RUNNING: phase에 따라 분석·준비·회의 진행 화면; NEEDS_CALCULATION: 백엔드 계산 대기; NEEDS_REANALYSIS: 갱신된 자료로 다시 분석 중.
- NEEDS_INPUT: 현재 질문 표시. READY: 다음 화면(후보 비교 또는 수정 검토). BLOCKED/FAILED: 사유 표시, 사용자 재시도 시 API-15의 retryOfRunId. 동일 POST 자동 반복 금지.
- 선택은 validationStatus만이 아니라 selectable을 확인. 질문/계산/후보의 세부 검증은 서버 담당. FE에서 금리·월급 배분·구성 점수 계산 금지.
- 응답은 항상 envelope의 data를 사용. error.code로 처리, null과 0 구분. 에러의 실제 도메인 코드 구현 전에는 UI가 알 수 없는 code도 일반 안내.
- API-20 기존 시트 201 Impact → **202 Run**. 기존 시트의 WIBEE/DOOJI → WIBI/DUJI, phase/state 및 질문 구조 변경. 내부 AI schema와 REST가 동일하다고 가정하지 않음.

## 이전 GitHub v0.1.0과 경로 매핑
| 이전 GitHub 경로 | 개정 경로 |
|---|---|
| /members/me | /entry (사용자 표시 정보는 /auth/login 결과) |
| /mydata/status, /mydata/sync | /consents, /syncs, /syncs/{syncId} |
| /accounts, /payday/settings | /assets, /settings/payroll, /settings/asset-goal |
| POST /expenses, PUT /expenses/{expenseId} | PATCH /expenses |
| /payday/deposits, /payday/deposits/{transactionId}/classification | /internal/payroll-events, /salaries/{salaryId}, /transactions/{transactionId}/classification |
| POST /allocations | POST /plans + POST /plans/{planId}/runs |
| GET /allocations/{allocationId} | GET /runs/{runId}, GET /runs/{runId}/candidates, GET /plans/{planId} |
| /allocations/{allocationId}/answers, /retry | /runs/{runId}/questions/{questionId}/answers, POST /plans/{planId}/runs(retryOfRunId) |
| PATCH /allocations/{allocationId}, /confirm | POST /plans/{planId}/revisions, POST /plans/{planId}/approvals |
| GET /allocations | GET /plans |
| /allocation-items/{itemId}/execution-check, /execute, /executions | /plans/{planId}/items/{itemId}/execution-check, /plans/{planId}/items/{itemId}/executions, GET /executions/{executionId} |
| /dashboard, /calendar | 유지 (응답·월 조회 형식 보완) |

기존 v0.1.0 경로와 새 경로를 동시에 구현하지 않는다. 별도 호환 경로 필요 시 팀 결정.


## 프론트 시연 데이터 — P01 원천 기준

기존 [P01 Seed](https://github.com/won-payday/backend/blob/f9be292b266e2243033347cdcd5648b0e807b0bf/docs/seed/v1/customer/customer_seed.json)를 공통 기준으로 사용합니다. [원천 선별 JSON](examples/p01-source-facts.json), [기초 합계](examples/p01-baseline.json), [API 화면 Mock](examples/README.md)를 확인하세요. P01의 실제 기준일은 2026-11-25, 다음 급여일은 2026-12-24입니다. 급여 320만원, 급여계좌 345만원, 기타 계좌 535만원, 기존 생활비 기준 125만원, 대출 예정 50만원, 기존 적금 확보금 25만원, 유지 예정 적금 30만원을 원천에서 가져왔습니다. 5만원 추가 재원과 140만원 잔여는 기존 기준 단순 산술이며 최신 백엔드 계산 결과가 아닙니다. 세 배분안은 UI 테스트용 초안이고 실제 AI 응답이나 실행 가능안이 아닙니다. 선택 불가 상태를 표시합니다. 새 목표 점수·금융 효과는 null이며 고객 입력/백엔드 검증 후 표시합니다. 급여 시각·생활비 계좌·알림 동의 등 미확인 설정은 화면 동작 예시와 원천을 구분합니다. 기존 P01을 수정하거나 기획안 가상 수치를 쓰지 않습니다.
