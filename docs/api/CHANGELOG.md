# API 변경 이력

## 2026-12-06 · #123 최초 설정 급여 추천

- API-05 `payrollRecommendation` 선택 객체 및 마스킹 계좌번호 표시 보완. 본인 조회 원천에서 반복 급여 계좌/명목일/확인 가능한 합성 급여처 추천. 고객 확인 후 기존 API-07 저장. 추천·기존 설정 분리, REST 경로·DB 스키마·금융 계산 정책 불변. 작업 브랜치 기준, CI·FE·DEV 검증 별도.

## 2026-12-06 · #90 작업 브랜치

- 리뷰 반영: 검산된 READY에서 모델 OFF/예상된 AI 응답 실패의 의견은 서버가 결정하며, ON에서는 실제 모델이 검증 논점을 선택한다. 역할별 선택 배정 중심의 반박/재반박, 내부 단계별 출처, 기존 API/DB 물리 구조 유지. 최초 분석·실제 모델 활성화 정책 변경 없음.

- API-32 요청·재사용 및 API-16 `opinions`/공개 발언 저장을 연결. READY 유지, 조합별 작업권, 실패 후 새 키로 재개 및 확정 반박 보존. 물리 DB 스키마 변경 없음. 실제 모델·CI·FE/DEV 검증 별도.

## 2026-12-04 — #15 대문자 로그인 실제 구현

- API-28 loginId는 `^[A-Z0-9]{1,10}로 검증하고 잘못된 형식은 400으로 거절한다. 서버 자동 변환 없음. 기존 비밀번호·JWT·401 계약 유지.
- 신규 DB CHECK, PAYDAY 계열 초기 활성화 스크립트, OpenAPI·카탈로그·테스트 및 데이터 사전 동기화. 기존 Seed와 내부 ID 보존, DEV 적용/계정 활성화 별도.

## 2026-12-03 — v0.3.0-review 목표 REST 계약

- API-32 클릭 의견 신규 설계; API-16 opinions, 최대 15개 발언; API-18/19 첫 발표 3개 후 선택, 7~19회, 발언 최대 90/120자.
- 선택 원금·필수 자동납입/정기이체·직접 실행분 분리, 부족액 표시, 기존 확보금 호환 0, 최신 ERD 39개 테이블 대조.
- 급여일 1~31 말일 보정, 알림 false, 거래처 선택, 기관 일정 조회 전용, 미적용 급여 배너, 월급 외 유입 계산 제외.
- 같은 급여 확정 후 재분석·재적용 금지. 기존 승인·실행 계약 유지, 신규 팝업/재승인 UX 제외.
- #88의 실제 구현과 구분하는 목표 명세 개정이며 Controller/DTO·FE 및 DEV 통합 검증은 별도.


## 2026-12-02 — #56 자산 구성 범위·위험등급 필드 (12/02 기획), #15 INTRO 제거

- **API-05 필드 추가:** `accounts[].riskGrade`(1~6 또는 null), `accounts[].gradeSource`(`PAYDAY_RULE` 또는 null), `holdings[].riskGrade`(표시용 등급). `holdings[].gradeSource`는 자유 문구에서 `OFFICIAL`/`PAYDAY_RULE`/null로 정규화한다. `officialRiskGrade`는 공식 펀드·ETF 등급일 때만 채운다. 근거 대조 전 원천 등급은 노출하지 않는다.
- **API-05 값 변경:** 입출금 통장(급여·생활비 포함) 잔액은 모두 `excludedKrw`로 분류한다. 예적금·증권 예수금·투자상품만 구성 지표 분모에 들어간다. 보통주·국고채·국내 회사채 근거가 확인되면 서비스 규칙 점수로 분류한다.
- **API-01 enum 변경:** `next`에서 `INTRO`를 제거한다. 인트로는 프론트가 항상 표시한다.
- 경로 변경 없음. DB·의존성 변경 없음. 화면 예시(assets.json)와 FRONTEND_GUIDE 갱신.

## 2026-12-02 — #17 후속: 정기지출 세부 항목·거래처 및 모호한 거래 정보 (12/02 최종 기획)

- **API 변경.** API-08/09 `Expense`·`ExpenseEdit`: 기존 `counterpartyLabel` 하나를 `itemType`(세부 항목 enum 16종) · `itemName`(항목명) · `counterpartyLabel`(받는 분·거래처, 선택·null 가능)로 분리. 요청에서 `itemType`·`itemName` 필수, 항목과 `purpose` 불일치는 422 INVALID_SCHEDULE. 응답 `itemType`은 기존 데이터에서 null.
- **API 변경.** API-08 `Unclear`: `accountRef`(카드 이용 null), `recurringDay`(반복 아니면 null), `candidateCategories`(화면 우선 선택지 검토안) 추가. API-10은 기존처럼 전체 분류 허용.
- DB 변경: `expense_schedule.item_type`, `counterparty_label` 추가(NULL 허용, 40/654). 기존 데이터·독립 기대값 변경 없음. 실제 DEV 적용·FE 연동 미확인.

## 2026-12-02 — #56 API-05 값 채움 (PR #82)

- 기존 경로·응답 스키마/필드 타입은 유지한다. 현재 구성 점수, 분류/미분류/제외액, 점수 분포와 정책 버전을 검증 완료 시 반환한다. 가정 매수 행은 실제 보유 및 투자 합계에서 제외한다. `currentScore=null` 화면 문구는 '구성 지표 확인 중'. OpenAPI 및 화면 Mock 가이드에서 기존 예시가 점수 미확정 상태임을 명시한다. DB·의존성 변경 없음.

- 12/02 최종 리뷰 정리: API-30/31의 x-api-id를 추가하여 카탈로그의 활성 30개 ID와 경로를 일치시킴. API-20 폴링 제안 및 API-13 필수 nullable 키 설명 명확화.

- 12/02 추가 리뷰: 부분 재조회 누적 완료 판정, 수정 성공 previewId, RUN_NOT_READY, 수정 요청 멱등 선조회, 후보 ID 유일성, 최종 적용 전 금융 재검증 명시.

## 2026-12-02 — #50 추가 피드백 반영 (현재 검토안)

- 임시 세션 API-14 POST /runs, API-15 /runs/{runId}/start, API-19 /runs/{runId}/selection, API-20 /runs/{runId}/revisions로 분리. Session.runId와 Plan.planId를 별도 모델로 정의. API-30 적용 및 API-31 취소 번호 유지. /plans는 영구 계획만 다룬다.
- 역할 enum PUDDING/WIBEE/DOOJI, #52 OPENING ≤90자 및 CHALLENGE/REPLY 60~120자·3~4줄 검증, 대시보드 extraCashKrw 제거(구현-24).
- 미해결 리뷰 보완: API-21 고객 확인 견적의 ID·최신 조건 대조, API-27 PENDING/UNKNOWN 포함, API-29 existingExecutionId 및 요청액 전액 실행 가능 조건과 차단 예시, API-04 재조회 식별자 범위 구분, creditedAt 필수/null 명시. API-20 202 비동기 응답 합의 전 제안 표시.
- 활성 API 30개, Schema 87개, 카탈로그 모델 65개. 제한적 정적 검사: 예시 96개, Mock 13개, 추가 검사 20개. 실제 API/DB/Gradle/Swagger/금융 검산 및 CI 미확인. P01~P05 Seed/58건 기대값 변경 없음. 최신 명세의 경로·모델로 설명 문서 개정.

## 2026-12-01 — 최종 v5 및 PR #50 리뷰 보완 (이전 이력; 경로·모델은 12/02 개정으로 대체)

- 최종 기획, ERD v2.1(#48), AI v5(#52)에 맞춤. API-06 폐기(번호 유지), 세 기관 연결 필수, 고객 목표 점수 설정 제외, 세 후보 모두 VALID 및 읽기 전용 9턴 회의(기본 13회 호출).
- 임시 analysis_session과 영구 계획 저장을 분리. 기존 경로의 임시 planId=runId 별칭, 업무 planVersion 최초 적용 전 0/최초 적용 1. API-30 최종 적용 및 API-31 미적용 세션 취소를 신규 검토안으로 추가. 적용과 고객 승인·실행 분리, 같은 적용 요청의 재전송·만료·기존 실행/재원 의존성 규칙 반영.
- API-03 실패 범위 재조회, API-13 실제 입금 날짜/시각 구분, API-17 답변 유형별 필드 제약, API-20 비동기 수정 비교(합의 전), API-22 기존 실행 ID 포함 충돌·멱등 재요청, API-28 동일 로그인 오류, API-29 READY 토큰·재승인 조건 보완.
- 활성 API 30개, Schema 83개, 카탈로그 모델 62개. P01 금융 원천 및 독립 기대값은 그대로 유지하고, 미검증 화면 Mock과 합성 성공 계약을 분리.
- 설명 문서(README, API_RULES, FRONTEND_GUIDE, DECISIONS, ERD_MAPPING, examples/README)와 목록·ID·버전·상태를 최신 OpenAPI에 맞춤. 공식 validator 및 실제 Gradle/Swagger/DB/DEV/금융 테스트 미확인. API-20/30/31 FE/BE 합의, 산출물 시트 재대조, #65 통합 구현 및 리뷰 필요.

## 이전 이력 (보관; 현재 정책으로 사용하지 않음)

- 시연 데이터 기준 정정: 최신 기획은 기능·정책 기준, 기존 P01 Seed는 대표 시연 기준. 기획 예시 수치는 API 형식 확인용으로만 유지. Seed/검산/기존 예시 JSON 자체는 변경하지 않음.

- 12/01 기준 우선순위 정정: 최신 노션 기획 우선, 미개정 기능 명세는 참고. API-06 목표 구성 점수 설정 P0 및 최초 설정 흐름 반영, 동일 기간·세후 비교 명시, 팀 회의 안건에서 확정 정책 제거. 실제 API·DB 구현 변경 없음.

- 12/01 후속 보완: ID + 비밀번호 로그인 확정. 이메일 로그인 제외. API-28 경로와 요청 형식 유지, DB 로그인 ID 기준 명시. 팀 회의 안건을 사용자가 결정할 사항과 개발 담당 검토 사항으로 분리.

- 12/01 PR #48 추가 리뷰 반영: API-22 동일 키/동일 요청 200 기존 상태, 신규 접수 202, 409 IDEMPOTENCY_CONFLICT/EXECUTION_IN_PROGRESS 정의. API-23 결과 확인 및 API-29 처리 중 실행 차단, 프론트 네트워크 장애·재실행 규칙 보완. 기존 REST 경로/요청·응답 필드 구조와 P01 금융 예시는 변경 없음. 실제 서비스·복구 테스트 미실행.

## v0.2.0-review — 2026-12-01
- 3-3 산출물의 기존 27개 경로·ID 기준으로 GitHub v0.1.0을 교체. API-28 로그인 및 API-29 실행 전 확인 추가. 29 operation, 83 schema. 내부 AI v4/ERD v2.1 대응.
- API-20 202 비동기 수정 비교, 상태/질문/후보/발언/승인/실행 및 점수/기존 확보금/가용액 보완. 공통 응답 envelope 유지. 이전 명세는 이전 커밋에서 보존.
- 정적 ref/ID/path parameter·56개 예시·10개 mock 구조 확인. 실제 API/DB/빌드/금융 검산 미실행; 리뷰 및 팀 확인 필요.

## v0.1.0 — 2026-11-30 (리뷰 초안)
- Issue #49, ERD 리뷰 PR #48 및 Spring AI 환경 PR #38 참조.
- OpenAPI 3.1 REST 계약 24개: 인증, 모의 금융정보, 설정, 급여, 분석/질문/수정/확정, 모의 실행, 대시보드·캘린더·이력.
- 기존 공통 응답 형식과 /api/v1 유지. 상태/오류/멱등성/소유권, 합성 예시, 실행 전 재확인, 로컬/DEV Swagger 가이드 추가.
- 승인된 계약/Controller/DTO/Entity/인프라/의존성 변경 없음. 기존 Notion 원본 URL은 미등록.
- 정적 생성 검사: operationId 유일, 모든 내부 $ref 해석, 요청·응답 예시의 구조·타입·필수 필드·enum·범위 검사. 공식 OpenAPI validator, YAML parser, 실제 Swagger UI, 로컬 Gradle, 금융 검산 및 DEV 호출 미수행.

- P01 원천 기반 API 화면 Mock 및 OpenAPI 예시 보완. 기획 예시 배분 수치 제거, 원천 및 기초 합계 파일 추가. 실제 계산·AI 응답 및 승인/실행은 미검증.

## 2026-12-02 · 급여 입금 식별·배분 가능액 (#54)

- API-12 기관 전용 이벤트·멱등·충돌 응답과 API-13 조회 기준을 구현했다. [급여 구현·연동 기준](PAYROLL_IMPLEMENTATION.md)에 기존 확보금 차감과 #21 재사용 경계를 기록한다.

## 2026-12-04 — #23 1차 조회 구현

- API-24 최초 대시보드 및 미적용 급여 조회, API-25 검증 원천 금융 캘린더, API-26 영구 적용 이력 조회. 기존 REST 응답 구조 유지. 적용 후 생활비/실행 연결, API-27 상세는 후속. [구현 범위](DASHBOARD_IMPLEMENTATION.md).

## 2026-12-04 — #23 2차 영구 조회 구현

- API-27 영구 상세·견적·승인·실행 증빙, API-24 hasPlan 및 성공액 차감 미실행, API-25 직접 예정 및 검증된 출금 대조, UUID 커서 형식 선검증. Controller 21개/목표 전용 10개; 목표 계약 스키마 불변. 생활비 사용 귀속·부분 기관 지급과 실제 저장/승인/실행 통합은 후속. [구현 범위](DASHBOARD_IMPLEMENTATION.md).

- PR #99 리뷰 보완: 성공 출금 원천 대조를 조회 월 및 당월 연계 기관 일정으로 좁힘. 취소 계획의 투영 제외, 실제 은행 거래 보존, 이전 성공액의 잔여액 차감 유지. #92 원천 기준시각/조회 증빙 갱신 및 #91 실제 KEEP 저장 검증을 후속 필수로 명시.

- #112(761bd51) 머지 반영: API-32 최신 REST revision/원본 factPackVersion 분리, 수정 작업 상태 및 쌍별 작업권 독립, 기존 수정/의견 DTO 보존. INVALID_CANDIDATE 409 공통화, 0원 조건부 항목 제외. 통합 테스트 32건 기대. 실제 모델·DEV 변경 없음.

## 2026-12-07 #140 PWA 급여 알림 후보

FE #82의 push.ts 계약을 기준으로 API-34~37(제안 번호) 추가. 기존 API-12/24 및 금융 응답 변경 없음. 고객 JWT, 새 알림 5분 창, 기기별 ACK 및 발송권, 실제 Web Push, 기본 OFF. [연동/운영 검증](PUSH_IMPLEMENTATION.md). 실제 통합 검증 전 Draft 유지.

- #154 리뷰 후속: API-35/37 신규 등록 한도 429 `PUSH_DEVICE_LIMIT_REACHED` 추가(기존 403 소유권 오류 유지). 정상 OFF 무경고, 잘못된 명시 ON 고정 WARN, 후보 재확인 경합과 빈 작업 구분. FE #82와 신규성 5분/TTL·429 처리 협의는 최종 일괄 공유 대상. #153 선행 병합 후 스키마 재정합화 및 12/08 촬영 이후 검증 전 미머지.
