# 우리WON 페이데이 API 명세 v0.3.0-review

> API v0.3.0-review 목표 계약(12/04 정책 반영). 목표 명세와 실제 코드·PR 병합·DEV 배포·통합 검증을 구분한다. 작업 시점에 [최신 develop](https://github.com/won-payday/backend/tree/develop), [PR](https://github.com/won-payday/backend/pulls), [CI](https://github.com/won-payday/backend/actions) 및 대상 환경 응답을 확인한다. 특정 커밋이나 경로 수를 현재 구현의 근거로 고정하지 않는다. 실제 미연동 범위만 Mock으로 개발하며 시연 검산은 별도다.

## 프론트 연동 확인 절차

| 구분 | API | 프론트 작업 기준 |
| --- | --- | --- |
| 진입·동의·조회·설정·급여·인증 | 01~05, 07~11, 13, 28, 41~44 | 현재 Controller·DTO와 실제 DEV 응답을 확인 후 연결. 실패/미확인과 0을 구분 |
| 기관 서버 전용 | 12 | FE 직접 호출 금지 |
| 분석·후보 | 14, 15, 16, 18 | 세션/시작/조회/후보의 실제 응답, 후보 검산과 첫 발표 완료 조건 및 모델 활성화 여부 확인 |
| 질문 | 17 | 병합된 질문 구현: 검산된 추가 현금 확보액·공통 변동생활비·두지 추가 투자액·위비 상환일·두지 조건부 소비 절감 질문 부분 구현. 최종 실제 모델·DEV 검증 전 Mock과 실제 결과 구분 |
| 조회 | 24~27 | #97/#99 변경 이력 및 [조회 구현 경계](DASHBOARD_IMPLEMENTATION.md) 확인. 최초 홈·캘린더·이력·영구 상세와 적용/실행 이후 조회의 실제 범위를 구분 |
| 선택형 의견·선택·수정·적용·승인·실행 | 19~23, 29~32 | 최신 Controller/DTO, 관련 PR 및 통합 테스트로 연동 가능 여부 확인. 미연동 부분만 Mock 유지 |
| 폐기 | 06 | 호출 금지 |

- OpenAPI의 `x-contract-status`와 API 카탈로그는 기록된 계약/구현 상태를 찾기 위한 출발점이다. 최신 코드·PR·실제 응답과 불일치하면 확인하여 공유하고 문서를 갱신한다.
- `Run.opinions`은 #90 병합 계약에서 필수 배열이다. 미요청은 빈 배열. 실제 DEV 검증 전 구버전 응답 누락은 빈 배열로 안전하게 표시한다.
- `Issue.shortfallKrw`는 검증된 필수액이 선택 원금을 초과할 때만 `BLOCKED / INSUFFICIENT_FUNDS`에 포함하도록 #24 후속 병합 계약에서 연결한다. 미확인/조회 실패는 부족액으로 표시하지 않는다. 최종 CI·DEV 확인 전 FE가 실제 지원을 가정하거나 부족액을 임의 계산하지 않는다.
- 자동 처리 예정분은 KEEP으로 별도 직접 실행하지 않는다. 직접 거래의 ESTIMATED/CONDITIONAL은 계획 검산이며 실행 가능 확정이 아니다.
- 분석 `runId`와 최종 적용 후 `planId`를 구분한다. 이미 확정된 같은 급여 재분석/재적용 금지. 고객 요청 상대 의견만 생성하는 목표 계약과 실제 구현의 차이를 확인한다.
- 합성 정상 성공 JSON은 UI 전용. P01~P05의 독립 회귀 및 최신 CI, 실제 DEV 배포 결과는 각각 확인한다.

- 세부 연동 순서와 안전 경계는 [대시보드 조회 구현](DASHBOARD_IMPLEMENTATION.md) 및 [프론트 연동 가이드](FRONTEND_GUIDE.md)를 참조한다.

## 먼저 확인할 것

| 문서 | 용도 |
| --- | --- |
| [OpenAPI](openapi.yaml) | 43개 operation / 115개 OpenAPI schema (#160 브라우저 보조 2개, #169 약관 3개, #196 초대 인증 API-44 문서 ID 제안 포함). JSON 문법으로 직렬화한 OpenAPI 3.1 문서. 요청·응답·오류의 원본 |
| [API 카탈로그](API_CATALOG.json) | API ID·경로·모델 목록 (90개 선별 모델 항목) |
| [프론트 연동 가이드](FRONTEND_GUIDE.md) | 화면별 호출 순서 및 실제로 넘겨야 하는 ID |
| [공통 규칙](API_RULES.md) | 분석·저장·승인·실행의 상태와 오류 처리 |
| [ERD 대응표](ERD_MAPPING.md) | API가 참조하는 저장 구조 |
| [결정 사항](DECISIONS.md) | 확정 정책과 추가 합의가 필요한 항목 |
| [Mock 사용 가이드](examples/README.md) | P01 미검증 화면 데이터와 합성 성공 계약 예시 구분 |
| [Swagger 가이드](SWAGGER_GUIDE.md) · [변경 이력](CHANGELOG.md) | 설계와 실제 Swagger의 차이, 버전별 이력 |

이 문서는 최신 기획과 ERD·AI 문서를 연결하는 목표 계약이다. 팀 API 명세 산출물과 함께 관리하며 실제 구현 변경 여부는 해당 PR diff와 최신 Controller/DTO/테스트에서 확인한다. OpenAPI의 x-contract-status는 기록된 상태이므로 최신 코드와 실제 환경에 대조한다.

## 핵심 흐름

1. ID·비밀번호 로그인 → 신규 계약 ON이면 API-41 약관 원문 4종 → API-42 서비스 동의 → API-02 기관별 동의 → API-43 현재 효력 → 세 기관(BANK/CARD/SECURITIES) 유효 연결·조회 → 최초 설정 완료. OFF에서는 기존 demo-v1 유지. 고객 목표 점수 설정은 제외.
2. 급여 및 원금 확인 → 임시 분석 세션 생성(API-14: POST /runs) 및 시작(API-15: POST /runs/{runId}/start). Session.runId만 사용하며 영구 계획은 생성하지 않는다.
3. 같은 자료 버전의 세 후보가 모두 VALID이면 푸딩→위비→두지 OPENING 3개 공개 후 선택 가능. 고객이 요청한 현재 안·상대 조합에 한해 CHALLENGE→REPLY, 같은 조합 재사용. 기본 7회, 의견 모델 ON 시 최대 19회(질문·계산·재시도 제외). OPENING 최대 90자, CHALLENGE/REPLY 최대 120자(공백·문장부호·줄바꿈 포함), 줄 수 제한 없음. (API-15~19, API-32).
4. 최종 적용(API-30)에서만 영구 계획/항목 저장 및 임시 세션 삭제. 이때 반환된 Plan.planId만 /plans 경로에 사용한다. REST에서는 DB PK를 숫자로 가정하지 않고 불투명 문자열로 처리한다.
5. 고객 승인(API-21) → 실행 전 확인(API-29) → 실행 접수(API-22) → 결과 조회(API-23). 적용·승인·실행 성공을 서로 구분한다.
6. 적용 전 취소(API-31)·만료 시 임시 세션 삭제. 급여별 최종 적용안과 승인·실행 증빙만 조회한다.

## API 목록

| ID | 기능 ID | Method | Path | 기능 | 주 응답 | 우선순위 |
| --- | --- | --- | --- | --- | --- | --- |
| API-01 | F01, F08 | GET | `/api/v1/entry` | 서비스 진입·설정 진행 상태 | 200 Entry | P0 |
| API-02 | F02 | POST | `/api/v1/consents` | 기관별 연결 동의 기록 | 201 GrantResult | P0 |
| API-03 | F03 | POST | `/api/v1/syncs` | 동의 범위 모의 조회 시작 | 202 Sync (신규 접수), 200 Sync (동일 요청) | P0 |
| API-04 | F03 | GET | `/api/v1/syncs/{syncId}` | 조회 상태·실패 범위 확인 | 200 Sync | P0 |
| API-05 | F04, F05, F06 | GET | `/api/v1/assets` | 계좌·개별 보유 상품·현재 구성 점수·최초 설정 급여 추천 | 200 Assets | P0 |
| API-06 | F05 (이전) | — | — | 폐기: 고객 목표 구성 점수 설정 | — | 제외 |
| API-07 | F06 | PUT | `/api/v1/settings/payroll` | 급여·생활비 계좌와 급여일·알림 저장 | 200 Settings | P0 |
| API-08 | F07, F08 | GET | `/api/v1/expenses` | 정기지출 및 분류 확인 후보 조회 | 200 Expenses | P0 |
| API-09 | F07 | PATCH | `/api/v1/expenses` | 정기지출 일괄 반영 | 200 Expenses | P0 |
| API-10 | F08 | PUT | `/api/v1/transactions/{transactionId}/classification` | 모호한 거래 용도 확정 | 200 Classification | P0 |
| API-11 | F09 | POST | `/api/v1/onboarding/complete` | 최초 설정 완료 | 200 Entry | P0 |
| API-12 | F10 | POST | `/api/v1/internal/payroll-events` | 모의 급여 입금 이벤트 수신 | 200 Matched | P0 |
| API-13 | F10, F11 | GET | `/api/v1/salaries/{salaryId}` | 이번 급여 입금액·선택 가능액 조회 | 200 Salary | P0 |
| API-14 | F11 | POST | `/api/v1/runs` | 급여별 임시 분석 세션 생성 (최소 원금 20만원) | 201 Session (신규), 200 Session (재사용) | P0 |
| API-15 | F12, F13, F14, F15 | POST | `/api/v1/runs/{runId}/start` | 분석 시작 또는 실패·보류 후 재시도 | 202 Run | P0 |
| API-16 | F12, F16, F17, F18 | GET | `/api/v1/runs/{runId}` | 분석·질문·회의 진행 조회 | 200 Run | P0 |
| API-17 | F16, F17 | POST | `/api/v1/runs/{runId}/questions/{questionId}/answers` | 분석 질문 답변·건너뛰기 | 202 Run | P0 |
| API-18 | F19 | GET | `/api/v1/runs/{runId}/candidates` | 세 캐릭터 최종 후보 비교 | 200 Candidates | P0 |
| API-19 | F19 | PUT | `/api/v1/runs/{runId}/selection` | 검증된 후보 하나 선택 | 200 Session (임시 선택) | P0 |
| API-20 | F20 | POST | `/api/v1/runs/{runId}/revisions` | 선택한 계획 수정 및 비동기 비교 | 202 Run (같은 세션 수정 접수) | P0 |
| API-21 | F21 | POST | `/api/v1/plans/{planId}/approvals` | 최종 적용 계획 고객 승인 | 201 Approval (신규 승인), 200 Approval (동일 요청) | P0 |
| API-22 | F22, F23 | POST | `/api/v1/plans/{planId}/items/{itemId}/executions` | 고객 확인 후 항목별 모의 실행 | 202 Receipt (신규 접수), 200 Receipt (동일 요청 기존 상태) | P0 |
| API-23 | F22, F23 | GET | `/api/v1/executions/{executionId}` | 모의 실행 결과 조회 | 200 Receipt | P0 |
| API-24 | F09, F24 | GET | `/api/v1/dashboard` | 생활비·모든 미실행 항목 | 200 Home | P0 |
| API-25 | F25 | GET | `/api/v1/calendar` | 월간 금융 캘린더 | 200 Calendar | P0 |
| API-26 | F26 | GET | `/api/v1/plans` | 확정 월급 배분 이력 | 200 History | P0 |
| API-27 | F20, F26 | GET | `/api/v1/plans/{planId}` | 급여별 최종 적용 계획 상세 | 200 Detail (영구 적용 계획) | P0 |
| API-28 | F01 | POST | `/api/v1/auth/login` | 모의 고객 대문자 영문·숫자 ID(1~10자)·비밀번호 로그인 | 200 LoginData | P0 |
| API-29 | F22 | POST | `/api/v1/plans/{planId}/items/{itemId}/execution-check` | 모의 실행 전 금액·견적·잔액 확인 | 200 ExecutionCheck | P0 |
| API-30 | F20/F21 연계 (제안) | POST | `/api/v1/runs/{runId}/apply` | 검증된 배분안 최종 적용 (제안) | 200 Plan | P0 (경로 합의 전 제안) |
| API-31 | F20/F21 연계 (제안) | DELETE | `/api/v1/runs/{runId}` | 미적용 세션 취소 (제안) | 200 CancelResult | P0 (경로 합의 전 제안) |
| API-32 | F18 | POST | `/api/v1/runs/{runId}/opinions` | 요청 상대 의견 생성·재사용 | 202 Run / 200 Run | P0 |

API-12는 모의 기관 서버 전용이다. 프론트는 호출하지 않는다. API-20은 DECISIONS.md에 기록된 202 Run+API-16 폴링 방식을 사용한다. 실제 FE 연동 확인은 별도다. 세부 필드와 성공/실패 응답은 OpenAPI를 참고한다.

캐릭터 enum PUDDING/WIBEE/DOOJI. 같은 자료 버전의 세 후보가 모두 VALID이면 푸딩→위비→두지 OPENING 3개 공개 후 선택 가능. 고객이 요청한 현재 안·상대 조합에 한해 CHALLENGE→REPLY, 같은 조합 재사용. 기본 7회, 최대 19회(질문·계산·재시도 제외). OPENING 최대 90자, CHALLENGE/REPLY 최대 120자(공백·문장부호·줄바꿈 포함), 줄 수 제한 없음. 이번 급여 선택 원금만 배분. 생활비(미납 카드 청구 포함)·약정 원리금·적금 자동납입·증권 정기이체를 각각 한 번 먼저 배정. 기존 계좌 잔액·미배분 급여·월급 외 유입금은 배분 계산 제외. 자동처리 예정분 KEEP, 추가분만 직접 실행. API-13 creditedAt은 필수 키·미확인 null. API-06 재사용 금지.

## #134 후보별 검산 금융 효과 (구현 PR)

기존 API-18 `lines[].effects`, `postDepositScore`와 API-20 `original`/`edited` 및 원안·수정안 입금 점수 필드에 서버 계산 결과를 연결한다. 동일 선택 행의 옵션·금액·날짜·견적·근거 검증 후만 반환하며 만기 효과와 공통 기간 대기 비용, 세전/세후, 조건부/추정을 분리한다. 세율 미확인이라도 검산된 세전 기본이자는 표시하고 세후 추정만 보류한다. 다음 달 KEEP의 처리월 현재 완료·예정액 및 한도 검증과 최소 인정액에 따라 조건부 만기 효과를 제공한다. 최소 인정액 미확인(null) 또는 미달이면 우대 차액만 제외하고 필수 KEEP·검산된 기본이자는 유지한다. 0은 실제 확인된 최소액으로 명시된 경우에만 유효하며, 미확인 null을 0으로 대체하지 않는다. 12/07 백엔드 담당자 결정으로 v2.1의 우리자유적금 모의 적용 약정(P01/P04) 한 건에 회당 30만원 이상 인정 가정을 명시한다. 공식 약정과 기타 미확인 최소액은 변경하지 않는다. 날짜별 archive·가입 번들은 동일 원천으로 재생성 및 격리 검증해야 한다. 실제 매수 가정 점수는 null, 단일 직접 증권 입금의 예수금 구성 효과만 제공. 요청·응답 필드 추가 없음. #141 선행 병합 후 통합 CI 및 FE 연동 검증 필요. [프론트 연동 가이드](FRONTEND_GUIDE.md) 참조.

## #135 후보별 검산 설명 (구현 PR)

> **이전 설계 이력 — 아래 제한 문법/7·19회 총호출 설명은 12/07 자연어 원문 보존 통합 Draft에서 대체됨. 최신 절이 우선한다.**



세 VALID 후보 이후 기존 OPEN 호출에서 모델이 자기 후보의 검산 근거로 장단점/전제/선택 이유를 작성하고 서버가 문장·수치·조건·참조를 검증한다. 서버가 모델 대신 설명을 만들지 않으며 검증된 text만 임시 저장·재공개한다. 필수 사실/전제는 서버가 유지한다. 기존 REST 필드/타입·금융 검산·원금·호출 수(기본 7회)는 불변. 후보 설명 누락/불일치의 실패·재개 및 구 세션 호환성은 #141/#70 및 FE 가이드 참고. Draft 정책 및 실제 모델 검증 필요. #136/#137은 별도.

## 추가 계약 보완

- 부분 재조회는 이전 syncId를 부모로 연결하고 같은 고객·유효 동의 집합의 최초 조회부터 현재 그룹까지 범위별 최신 결과를 누적한다. SUCCESS/EMPTY는 동의·범위·신선도가 유효한 경우 재사용하고 실패/부분/미확인 범위만 새 조회 결과로 교체한다. 동의 변경·만료 또는 기준 데이터 무효화 시 이전 성공을 인정하지 않는다. API-04는 누적 유효 범위를 반환하고 API-11은 세 기관의 필수 범위 전부 SUCCESS/EMPTY인지 누적 결과로 판단한다. 부모/루트 식별 및 영속화 방식은 구현 합의 필요.
- API-20 동일 고객·runId·멱등 키·정규화 본문은 현재 revision 검증보다 기존 접수 조회를 먼저 수행한다. 동일 요청은 현재 세대에 한해 새 revision 없이 기존 접수의 runId/revision과 상태를 202로 반환한다. 이미 지나간 세대는 409 STALE_VERSION. 다른 본문 409 IDEMPOTENCY_CONFLICT. 만료·삭제된 세션은 404 RUN_NOT_AVAILABLE. GET API-16으로 현재 상태를 확인한다.
- 같은 runId/revision의 세 후보 candidateId는 서로 달라야 한다. Java에서 교차 항목 유일성을 검증하고 중복이면 API-18 정상 응답 금지, API-19에서 하나로 특정할 수 없으면 409 INVALID_CANDIDATE. JSON Schema만으로 ID 유일성을 강제할 수 없다.
- API-16 수정 성공 previewId 필수, API-18 미완료는 RUN_NOT_READY. 최신 금융 조건 검증 후 적용한다.

## 검증 및 적용 범위

명세 커밋(`36438b7`)에서 제한적 정적 검사로 요청·응답 및 공통 오류 예시 96개, 개별 Mock 13개(P01 미검증 후보는 선택 불가 별도 검사), 추가 상태·형식 검사 20개를 확인했다. 공식 OpenAPI validator, 실제 Swagger/Gradle/CI/DEV 연동·금융 검산 및 다중 WAS 테스트는 아직 확인하지 않았다.

P01~P05 기존 금융 Seed 및 독립 기대값은 그대로 유지한다. 합성 `contract-demo-*` 예시는 금융 정답이나 실제 시연 결과가 아니다. [상세 Mock 구분](examples/README.md).

## 12/03 변경 요약 및 실제 구현 차이

이번 급여 선택 원금만 배분. 생활비(미납 카드 청구 포함)·약정 원리금·적금 자동납입·증권 정기이체를 각각 한 번 먼저 배정. 기존 계좌 잔액·미배분 급여·월급 외 유입금은 배분 계산 제외. 자동처리 예정분 KEEP, 추가분만 직접 실행.

- API-05: #123 후속 병합 `payrollRecommendation` 선택 필드(조회 전용), 마스킹 계좌번호 표시 보완. [프론트 연동 가이드](FRONTEND_GUIDE.md#step-3-자산-조회-및-최초-설정); 실제 병합·DEV 연동은 별도.
- API-07: #93 코드 급여일 1~31·말일→직전 영업일, PREVIOUS_BUSINESS_DAY 명시 또는 생략(동일 저장), `notifications=false` 정상. 다른 값 400; DEV 미검증. [12/04 확정 계약 및 현재 연동 기준](DECISIONS.md#1204-확정-계약) 참조.
- API-08/09: 기관 일정 4종 읽기 전용, 생활비 편집만 허용, 거래처 선택.
- API-32 `POST /runs/{runId}/opinions`: Idempotency-Key, OpinionInput, 신규 202/재사용 200. API-16 `Run.opinions` 조회. 첫 발표 이후 바로 후보 선택 가능.
- Line.existingFundingKrw는 FE 호환용 0 고정·폐기 예정. 실행은 NOW/WAIT 직접 거래만.
- API-30: 같은 급여의 확정 계획 변경·재분석 금지, 동일 요청 재전송만 재사용.
- API-24: 미적용 급여 ID를 기준으로 알림 동의와 독립된 배너 표시, 적용 후 숨김. API-05: 기존 예적금 만기 정보 제공. API-25: 확정 자동해지 지급액/일자 기준 예정 수입, 적용 계획 및 검증된 실행 대조(#97/#99 변경 이력). 실제 실행 원천 갱신과 통합 여부는 #92 및 최신 테스트에서 확인. 만기금은 배분 계산 및 별도 실행/전용 화면에서 제외.
- 기존 실행 승인/확인 계약 유지; 최종 확인 팝업과 신규 재승인 UI는 이번 범위 제외.

이 개정의 검증은 JSON 구조·내부 참조 및 내장 예시의 제한적 스키마 대조이다. Controller/DTO 및 실제 Swagger·DB/AI/FE 통합 검증은 후속 작업이다.

## 12/04 추가 확정

[12/04 확정 계약 및 현재 연동 기준](DECISIONS.md#1204-확정-계약)을 단일 정책 원문으로 사용한다. #93은 API-07의 PREVIOUS_BUSINESS_DAY 고정·생략 허용 변경 이력이다. 실제 지원 여부는 작업 시점의 코드와 대상 환경 응답으로 확인한다.

### #21 첫 발표 완료 기준 (12/06)

- 동일 runId/revision의 세 VALID 후보 및 고유 ID를 검증하고 푸딩→위비→두지 OPENING만 호출한다. 세 발표의 순서·후보 ID·메시지 ID·90자 이내·참조 없음 확인 후 READY 및 API-18 200. 이전에는 RUN_NOT_READY. GET은 모델 호출/TTL 연장 없음.
- 같은 자료의 부분 실패는 완료 후보·공통 CALC·발표 ID를 보존하고 미완료 발표만 재개한다. 기존 9턴 세션은 새 READY로 인정하지 않으며 재분석 안내한다. 배포/롤백 전 기존 작업권·세션 drain 및 호환성 확인. 영구 데이터 변경 없음.
- 의견 생성/API-32는 #90 작업 브랜치, 선택/수정 API-19/20은 #112 머지. #21에서는 모델 비활성화 유지; 실제 FE/DEV/모델, 독립 검산 및 보안은 #58/#68 후속. #136 Draft에서는 OPEN/CHALLENGE/REPLY를 모델이 공개 검산 사실로 직접 작성하고 서버가 구조·참조·길이를 검사하고 별도 의미 검토를 거쳐 통과한 text를 그대로 저장한다. 최초 분석 실패는 기존 차단/재개, 선택형 의견 OFF/예상 오류는 `[서버 안내·AI 의견 미생성]` 표시와 기존 비차단 정책 유지. 비공개 원문·미검증 금융 주장은 노출하지 않는다. 팀 승인 및 #58/#68 최종 계약의 실제 모델 검증 전 병합 금지.
- 이전 9턴 history 또는 speeches가 3개를 넘으면 새 계약에서 무효화한 조회 상태를 반환한다. GET은 저장된 답변/TTL을 변경하지 않는다. 고객이 새 분석을 생성하면 revision 증가와 함께 기존 질문·답변·후보·발언을 초기화한다. 기존 부분 첫 발표는 동일 ID 보존; 배포 전 기존 작업·세션 drain 확인. 현재 작업 publish의 완료 조건 불일치는 내부 오류로 FAILED/AI_CALL_FAILED(retryable=true), 고객의 완료 전 GET은 RUN_NOT_READY 유지.

#22 API-19/20 구현 경계: 첫 발표 3개 완료 후 임시 선택, 별도 수정 revision, 검산된 미리보기만 유효. 상세 동작은 FRONTEND_GUIDE.md의 #22 항목 참조. #90 의견·#91 적용은 별도. 실제 모델 및 DEV 검증 전.

- API-20 리뷰 후속: API-20 JSON 본문이 해석된 뒤 필수/추가 필드·lineId·정수 금액/범위·날짜·버전 형식·중복 항목 오류는 422 INVALID_EDIT로 통일한다. JSON 파싱 실패·필수 헤더 누락 등 공통 요청 오류는 400(COMMON_400), 유효 형식의 오래된 버전은 409 STALE_VERSION. Impact의 benefits/tradeoffs는 필드 호환을 위해 유지하며 검산된 배정액 증가/감소 및 주의사항일 뿐 금융상 좋고 나쁨을 평가한 결과가 아니다. 화면은 changes[].deltaKrw의 부호로 늘어난 항목/줄어든 항목/실행일 변경을 표시하고, 차단 사유 및 실행 전 확인 안내는 별도로 표시한다. 수정은 선택 원안 기준으로 매번 재계산한다. 직전 수정안을 화면 기본값으로 표시하더라도 제출 시 원안과 비교하여 변경된 모든 항목을 다시 전송한다. items는 최소 1개이며 빈 배열은 422 INVALID_EDIT이다. 유효한 기존 행의 원안과 동일한 금액·실행일 제출은 허용하므로 실제 변경이 없어도 전체 검산과 최신 세션·작업권 검증에 성공하면 READY/executable=true 및 새 previewId, changes=[]를 반환한다. 이전 수정안을 모두 원안으로 복원하는 경우 기존 원안 행 1개 이상을 원래 금액·실행일 그대로 보내 최신 미리보기를 생성할 수 있다. 다른 원안 동일 행은 생략한다. 차단/실패 상태에서는 실행 가능 미리보기로 표시하지 않는다. 12/06 승인된 수정 비교 정책: Java 검산 성공 및 최신 세션·자료·작업권 확인이 유효 미리보기 발급의 조건이다. 등록표 activation_allowed=true 및 AI_CHAT_PROVIDER=openai(활성 공급자)일 때만 common.compare를 호출하고 응답 형식·참조를 검증한다. AI OFF(등록표 잠금 및 AI_DISABLED 포함)는 별도 시스템 안내 없이, 공급자 실패·빈/잘못된 모델 응답은 비차단 안내와 함께 서버 검산 결과를 READY/executable=true/previewId로 반환한다. 사전에 OFF로 판단한 경우 모델 호출을 생략한다. 실제 호출/응답 실패에만 기존 tradeoffs에 서버 고정 안내를 추가하고 issues는 비워 두며 모델 원문·오류 상세를 공개하지 않는다. 화면의 증감은 changes에서 렌더링하고 tradeoffs 중 감소 항목의 description과 일치하지 않는 문장은 별도 안내로 표시한다. 검산 실패, 서버 요청 계약 오류, 만료/원천·버전 변경 및 작업권 상실은 성공으로 바꾸지 않는다. 최초 후보 생성은 여전히 승인된 실제 모델을 필요로 하며 자동 Mock 전환 없음. 등록표와 실제 배포 환경은 변경하지 않는다. 상세 기준은 FRONTEND_GUIDE.md의 #112 리뷰 후속 항목 참조. 팀/FE 확인 및 신규 CI 미완료.

#90/#112 통합: 최신 REST revision을 API-16에서 가져와 요청하고 원본 factPackVersion을 유지한다. 수정 중/실패/차단에도 원본 의견을 요청·재사용할 수 있고 수정 상태·impact는 독립. INVALID_CANDIDATE=409, INVALID_OPPONENT=422. 모델 OFF/예상 응답 오류의 서버 의견 정책은 FE 가이드 참조.

### #91 적용/취소 (PR 검증 전)
API-30 POST /runs/{runId}/apply 및 API-31 DELETE /runs/{runId} 구현. 목표 계약의 요청·응답 유지. 적용 후 영구 planId로 API-24/27 조회하며 승인·실행은 #57/#92 별도. 과거 “제안” 표기는 기준선 이력이다. PR/CI/실제 연동 미확인.

- #91 리뷰 반영: 수정 비교 BLOCKED/FAILED에서도 보존된 원안의 CANDIDATE 적용은 가능하며 PREVIEW는 READY에서만 가능. 독립 의견 작업은 최종 적용을 차단하지 않으며 적용/취소 후 늦은 결과 폐기.

- [승인·실행 전 확인 구현 및 검증](APPROVAL_IMPLEMENTATION.md) — #57, API-21/29; 실제 모의 거래 실행은 #92.

- [모의 금융 실행 및 결과 조회](EXECUTION_IMPLEMENTATION.md) — API-22/23, #92 구현 PR 검증 중; 날짜별 실거래 모의 저장·원천 갱신·홈/캘린더/상세 회귀 검증 추가. 실제 배포/AI/FE 검증 별도.

### #23 3차 (12/06)
API-24 생활비 예정·실제·잔여 집계에 #91 금융 기준시각 연결, API-25 명시 매칭으로 확인된 부분 지급 잔여, API-26 성공 출금 대조, API-27 실제 DB 견적 만료 확인. 기존 REST 구조·DB·Seed 유지. 상세는 [DASHBOARD_IMPLEMENTATION.md](DASHBOARD_IMPLEMENTATION.md). PR/CI/FE/DEV 검증 및 #57/#92 실제 흐름은 별도.

### #141 분석 중 견적 만료 재검증 (구현 PR)
원천 asOf와 DB 실제 견적 유효시각을 분리한다. 공통 입력의 유효 견적 만료/불일치 시 API-16 NEEDS_REANALYSIS, API-18 RUN_NOT_READY, 이전 버전/적용 요청은 기존 STALE_VERSION/APPLY_CONFLICT로 차단한다. 최신 분석에서 만료 견적을 옵션으로 제공하지 않는다. API 필드·물리 스키마 변경 없음. 상세 [FE 가이드](FRONTEND_GUIDE.md) 및 [저장 계약](../erd/v2.1/STORAGE_CONTRACT.md). CI·팀 정책/FE 실제 검증 별도.

### #149 체험 회원가입 (추가 API-33 제안)

- POST `/api/v1/auth/signup` — 공개 가입 경로, 기존 `LoginData` 성공 응답 재사용. 요청 `loginId/password/name`, 400 입력 오류, 409 LOGIN_ID_UNAVAILABLE, 429 SIGNUP_LIMIT_REACHED 또는 SIGNUP_RATE_LIMIT, 503 PAYDAY_TEMPORARILY_UNAVAILABLE. API 번호/계약은 FE 합의 대기.
- 기본 OFF, 수정 P02~P05 및 당일 템플릿 승인 전 503. 현재 번들은 과거 검토용이며 배포 활성화 금지. P01/PAYDAY와 기존 API 유지. [구현·검증 가이드](SIGNUP_IMPLEMENTATION.md).

- #152 팀 확정 신규 급여 잔여액 정책: API-13/14 공통 한도 및 미배분액 의미 변경, P01 310만원/205만원/105만원. 기존 320만원 실제 입금과 원본 Seed 보존. 구 임시 세션은 재분석 필요. 상세 [급여 정책/검증](SALARY_REMAINING_REVIEW.md), [FE 가이드](FRONTEND_GUIDE.md). 실제 DEV/GPT·최신 CI 검증 대기.

- #140: [PWA 급여 입금 알림 계약 및 운영 검증](PUSH_IMPLEMENTATION.md) — FE #82 기준 API-34~37 제안. 기존 API-12 및 자동 급여 배너와 분리. BE 병합, 기본 OFF 및 실기기/운영 승인 별도.

### #155 API-38 추가

`GET /api/v1/settings/payroll`은 기존 저장값 조회. 인증 고객 본인 저장 설정 조회. 최초 설정 완료/현재 기관 연결과 독립. configured=false는 저장 행 없음, 각 필드 null. true는 저장 행 존재; 기존 회사명/알림/생활비 계좌 미저장 값은 null, false는 그대로 반환. 본인 소유 계좌 참조 미확인은 해당 필드만 null; 다른 설정은 보존. 실제 DB 조회 실패는 오류로 반환. 계좌 참조는 저장값이며 PUT에서 현재 유효 계좌 및 조회를 재검증한다. 토큰 미노출. PUT API-07의 요청·응답 및 최초 설정 완료 검증은 유지.

### #157 신규·기존 급여 배분 가능 여부 선계산 (12/08 변경)

신규·기존 급여 배분 카드 및 원금 선택 화면에서 `GET /api/v1/salaries/{salaryId}?includeRecommendation=true`를 사용한다. 일반 상세는 opt-in 없이 조회 가능하며 `selectableMaxKrw`는 변경하지 않는다.

- `requiredReserveKrw`: 새로 확보할 생활비 및 필수 금융 배정 합계(미확인/미계산 null).
- `allocatableSurplusKrw`: max(0, 선택 상한 - 필수 확보액), 미계산 null.
- `allocationRecommended`: 검산된 원금 상한이 20만원 이상이고 필수 배정 예상액 이상이면 true. 추가 여유금 하한은 없다. 신규 입금 축하 자체와 배분 버튼을 구분한다. `allocationRecommendationStatus`는 미요청, 미확인, 부족, 원금 기준 미만 등 진단 상태. 최종 분석 검증을 대체하지 않는다.
- 20만원은 전체 배분 원금의 하한이다. 확인되지 않은 원천을 0원으로 간주하지 않는다. 조회 미요청 또는 선택 상한 자체가 20만원 미만이면 무거운 선계산 생략.
- 프론트는 유효한 신규·기존 급여 ID가 확정된 경우에만 조회하고 일반 상세 query와 별도 key 사용. React Query 동시 요청 중복 제거, 자동 폴링 금지, 화면 진입/기관 동기화/급여·지출·설정·실행 변경 시 무효화 및 재조회. 권장 결과를 장기 저장하지 않고 실제 배분 전 기존 한도 검증 유지. 서버 공유 캐시는 설정/지출 갱신 시 오권장 위험을 피하기 위해 사용하지 않는다.
- 금융 자료 기준은 검증된 sourceAsOf(시연 날짜 포함). 다음 보정 급여일은 제외. 기존 분석과 동일한 계좌별 보수적 계산을 적용하며 미확인 기타 잔액·장래 유입은 차감 근거로 인정하지 않는다. 확인된 기납부/미납 및 정기이체는 기존 검산 경로 재사용. 절감 가정/AI 선택지는 적용하지 않는다.
- P01 기존 촬영 동작과 별도 합성 잔여 급여 검산. DB·인프라 변경 없음. 실제 DEV 연동과 팀 기준 합의는 별도.

## #64 제출본 보완 — 병합된 추가 경로

| API | Method / 경로 | 상태 |
|---|---|---|
| API-33 | POST `/api/v1/auth/signup` | 합성 금융 체험 회원가입; 실제 DEV 검증 별도 |
| API-34 | GET `/api/v1/push/config` | VAPID 공개키 및 활성 상태 조회; 실제 DEV 검증 별도 |
| API-35 | PUT `/api/v1/push/subscriptions` | 기기 구독 등록·갱신; 실제 DEV 검증 별도 |
| API-36 | DELETE `/api/v1/push/subscriptions/{deviceId}` | 기기 시스템 푸시 구독 해제; 실제 DEV 검증 별도 |
| API-37 | POST `/api/v1/notifications/heartbeat` | 기기 활성·알림 확인 및 신규 알림 조회; 실제 DEV 검증 별도 |
| API-38 | GET `/api/v1/settings/payroll` | 저장된 급여 설정 조회; 실제 DEV 검증 별도 |
| API-39 (번호 제안) | GET `/api/v1/auth/session` | 현재 고객 인증 확인; 실제 DEV 검증 별도 |
| API-40 (번호 제안) | POST `/api/v1/auth/logout` | 브라우저 세션 쿠키 삭제; 실제 DEV 검증 별도 |

[브라우저 인증](BROWSER_SESSION.md) 기준 Cookie/Bearer 계약. API-13 권장 조회는 신규·기존 급여 공통 opt-in, 전체 원금 하한 20만원, API-38은 저장값 조회. #150 미병합 계약 제외. 실제 Springdoc 출력과 최종 DEV 응답 별도 확인.

### #139 서비스 및 기관 약관 계약 (새 계약 활성화 전 검토)

| API 번호(제안) | 경로 | 설명 |
| --- | --- | --- |
| API-41 | GET `/api/v1/consents/documents` | 문서 4개 원문·버전·해시·필수 범위·효력 |
| API-42 | POST `/api/v1/consents/service-terms` | 서비스 약관 동의/철회 접수, 멱등 키 |
| API-43 | GET `/api/v1/consents/status` | 인증 고객의 현재 동의 효력 및 증빙 |

API-02는 신규 계약 ON에서 현재 문서 해시를 함께 보낸다. 구 `demo-v1`/기존 FE 계약은 OFF에서 유지한다. 기존 API-03은 기관 consentIds 3개만 받으며 서비스 약관 권한은 서버에서 검증한다. 문서 번호는 제안, [상세 계약](TERMS_CONTRACT.md) 참조. API-02/42의 현재 문서 version/hash 불일치는 409 TERMS_DOCUMENT_CHANGED(400 요청 형식, 422 scope와 구분). 고객 인증 후 원문 열람·동의 확정. #169 병합, PR head df79e91 격리 PostgreSQL 7/7 및 기존 44/44 통과. 실제 DEV 활성화/연동 검증 별도. 카탈로그 exampleCount는 OpenAPI 전체의 단일 example 및 이름 있는 examples 항목의 출현 횟수(공통/중복 포함), fixtureCount는 examples 디렉터리의 JSON 파일 수.


## #136 실제 AI 공개 발언 (Draft)

> **이전 설계 이력 — 아래 제한 문법/7·19회 총호출 설명은 12/07 자연어 원문 보존 통합 Draft에서 대체됨. 최신 절이 우선한다.**



기존 API-16/32의 발언 text는 AI가 검산된 자기 후보/선택된 상대 후보 근거를 바탕으로 작성하며 제한 문법·참조·길이를 통과한 문장만 공개한다. OPENING 90자, CHALLENGE/REPLY 120자, 3개 첫 발표 후 선택 가능, 고객 요청형 조합 및 저장 재사용 유지. 모델 OFF/예상 실패의 기존 선택형 의견 비차단 경로는 명시적 서버 안내로 구분한다. 신규 API 필드/타입 없음. #135 잠금 상속; 최종 모델 검증 및 활성화 승인 전 머지 금지.


## 12/07 자연어 원문 보존 — #135~#137 통합 Draft (최신, 이전 제한 문법보다 우선)
API-16/18/32에 검토 통과 모델 원문을 그대로 표시하는 방향으로 제한 문법을 폐기한다. Speech의 선택적 source 필드와 Impact의 선택적 aiExplanation(정상 비교 AI 원문만, 그 외 null)이 추가되며 기존 금융/변경/승인/적용 계약은 유지한다. 검토 모델 호출 추가로 정상 공급자 호출 10/34회(생성 7/19회와 구분); #135~#137 팀 승인 및 동일 계약 금융·보안·실제 모델 검증 전 잠금 해제 금지. 상세 FE 표시 계약은 FRONTEND_GUIDE.md 최신 절 참조.

### #196 발표용 초대 인증 (검토 후보)

| API 번호(제안) | 경로 | 설명 |
| --- | --- | --- |
| API-44 | POST `/api/v1/auth/demo-invite/exchange` | 승인된 사전 준비 계정의 QR·PC 코드 1회 교환, 기존 Cookie 로그인 응답 |

[상세 계약 및 운영 명령](DEMO_INVITE_IMPLEMENTATION.md). 기존 금융 ERD/DB 스키마 및 로그인·가입 API 유지. 기본 OFF, 실제 FE/DEV 및 운영 승인 별도.

### #205 관리자 운영 계약 (공개 고객 API와 별도)

[ADMIN_CONSOLE_IMPLEMENTATION.md](ADMIN_CONSOLE_IMPLEMENTATION.md) 및 [admin-openapi.yaml](admin-openapi.yaml). 별도 운영자 인증, 사용자 페이지 조회, 미리보기·확인 지급 경로. 운영 활성화 전 OFF. 공개 API-34에 inAppEnabled 추가, API-37의 웹 내부 동작과 외부 키 설정 분리. 기존 고객 공개 API 번호/개수 유지.
