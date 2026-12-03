# API 화면 및 상태 전이 테스트 예시

**P01은 실제 시연용 금융 원천, contract-demo-*는 별도의 합성 성공 계약 테스트**입니다. 둘을 섞지 않습니다.

## 1. P01 원천 및 미검증 화면 자료

[원본 P01 금융 Seed](https://github.com/won-payday/backend/blob/9a7edcf8d74fa31a3624f6e5f3481a761ff2f1cd/docs/seed/v2.1/customer/customer_seed.json), P01-20261125. P01~P05 정상 시연용 원천 및 독립 검산 개정본 기준입니다.

| 파일 | 사용 범위 |
| --- | --- |
| [p01-source-facts](p01-source-facts.json), [p01-baseline](p01-baseline.json) | 원천과 기초 합계 참고, API 응답 아님 |
| [assets](assets.json), [expenses](expenses.json), [calendar](calendar.json) | 자산·예정 지출·캘린더 화면. assets.json은 구성 지표 미확정 상태 예시(점수/분류액 등 null, 분포 빈 배열). #56 정상 조회에서는 계산값이 채워짐; [프론트 표시 가이드](../FRONTEND_GUIDE.md) 참고 |
| [running](running.json), [question](question.json), [blockedComparison](blockedComparison.json) | 분석 진행·질문·차단 화면 |
| [candidates](candidates.json) | P01 미검증 후보 표시 전용. 세 안 모두 selectable=false이므로 실제 API-18 성공 응답으로 사용 금지 |
| [editComparison](editComparison.json), [executionCheck](executionCheck.json) | 미검증 수정안·실행 차단 화면. 적용/실행 불가 |
| [dashboardEmpty](dashboardEmpty.json), [conflict](conflict.json) | 빈 대시보드 및 오류 화면 |

P01 선택 원금 3,200,000원, 생활비 1,250,000원, 약정 원리금 500,000원, 적금 자동납입 300,000원, 증권 정기이체 0원, 필수 합계 2,050,000원, 선택 예산 1,150,000원. 기존 잔액 250,000원 및 월급 외 유입 제외. 미검증 후보 자동납입분 KEEP. 다음 급여일 2026-12-25. 실제 AI·계산·실행 결과 아님. creditedAt 필수 키, 실제 시각 미확인 null.

## 2. 합성 성공 계약 예시

[contract-success.json](contract-success.json)은 P01과 관계없는 작은 합성 테스트로, 다음 호출 구조를 검토하기 위한 묶음입니다.

| 묶음의 키 | API | 확인 내용 |
| --- | --- | --- |
| salary → draft → run | 13 → 14 → 15 | Session.runId, 최초 planVersion=0; /runs 및 /runs/{runId}/start |
| meeting → candidates → selection | 16 → 18 → 19 | 세 VALID 후보, 첫 발표 3개, PUDDING/WIBEE/DOOJI, 선택 Session |
| edit | 20 → 16 | 같은 runId의 수정 미리보기 및 previewId |
| apply | 30 (제안) | 영구 planId, version=1, READY_FOR_CONFIRMATION |
| approval → check → execute → receipt | 21 → 29 → 22 → 23 | confirmedQuotes[]로 승인, 일회성 확인 토큰, 영구 항목 ID, 처리 중·성공 결과 |

[meeting.json](meeting.json)은 합성 1턴 진행 상태, [executionPending.json](executionPending.json)은 합성 PENDING 상태입니다. P01 차단 예시에서 성공 예시로 이어진 실제 기록이 아닙니다. 샘플의 checkRef·ID는 실사용 토큰이나 계정이 아니며 실제 API 요청에 하드코딩하지 않습니다. 캘린더·이력은 최종 적용안과 거래·실행 증빙을 사용합니다.

## 3. 검증 범위

직전 OpenAPI 개정에서 96개 요청·응답/공통 오류 예시, 개별 Mock 13개(미검증 후보의 선택 불가 포함), 상태·형식 추가 검사 20개를 제한적으로 확인했습니다. 합성 전체 흐름 파일은 그 검사에 사용한 데이터 묶음입니다. 공식 OpenAPI validator·실제 금융 계산·LLM·DB/REST 호출은 미실행이며, 화면 Mock만으로 실제 금융 실행 가능성을 판단할 수 없습니다.

- [opinion.json](opinion.json): API-32 합성 요청/접수/완료, 동일 조합 재사용.
- [insufficientPrincipal.json](insufficientPrincipal.json): P03 일부 선택 10만원 부족 BLOCKED.
- existingFundingKrw는 호환용 0 고정. 신규 FE에서는 사용하지 않습니다.
