# #58 / #68 검증 실행 현황 및 추적표

> 12/07 최신 작업 준비: [최종 검증 체크리스트 및 추가 매핑](FINAL_VERIFICATION_CHECKLIST.md). 아래 초기 매핑과 과거 실행 기록은 이력으로 보존한다.

기준: develop `24266db`, #119 검토 브랜치. 팀 원본 58건과 실제 금융 검증, 보안 검증, 실호출 결과를 분리한다. 아래 매핑은 확인한 테스트 소스 기준이며 개별 PASS 증명이 아니다. 원본 `fixtures/verification/v1/case-inputs.json` 및 `expected-results.json`의 ID 58개가 각각 한 번 포함되는지 확인했다. 원본은 수정하지 않는다. 구정책은 이력 회귀로 남긴다.

## 1. 기존 58건 테스트 매핑 (소스 대조)

- 기존 fixture 직접 대조: 28건
- 기존 fixture 부분 대조: 6건
- 관련 회귀 확인: 14건
- 미매핑: 9건
- 미매핑/구정책: 1건

직접 대조: 실제 fixture 기대값을 조회하는 코드를 확인. 부분 대조: 일부 수치 또는 조건만 직접 확인. 관련 회귀: 구현 경계 검증이나 해당 ID 입력/기대값의 직접 대조 미확인. 미매핑: 이번 조사에서 확인하지 못함(테스트 부재로 단정하지 않음). 모든 실제 실행 결과는 별도 기록 전 NOT_RUN. 기존 CI 성공이 이 표의 58건 일괄 PASS를 의미하지 않는다.

| 상태 | 사례 ID | 확인한 테스트 클래스/메서드 | 범위 및 남은 검증 |
| --- | --- | --- | --- |
| 기존 fixture 직접 대조 | S01 S07 | SavingInvestmentCalculatorTest.recognition | 인정 횟수, 우대율, 만기 조건 및 예정 인정 |
| 기존 fixture 직접 대조 | S03 S04 S21 | SavingInvestmentCalculatorTest.capacity; LivingCashflowCalculatorTest.s03EarmarkIsSeparateFromLivingReserve | 신규 배정, 월 한도, 요청 가능 여부 |
| 기존 fixture 직접 대조 | S05 S13 | SavingInvestmentCalculatorTest.interest | 일수와 세전 이자·우대 차액 |
| 기존 fixture 부분 대조 | I01 | SavingInvestmentCalculatorTest.legacyRatio | 구정책 비중; 최신 구성 점수 아님 |
| 기존 fixture 직접 대조 | I04 | SavingInvestmentCalculatorTest.score | 미분류 |
| 기존 fixture 부분 대조 | C11 | SavingInvestmentCalculatorTest.originalCandidates | 구정책 비중; 실제 매수 아님 |
| 기존 fixture 직접 대조 | P01-CASH | LivingCashflowCalculatorTest.p01LivingReserveMatchesIndependentFixture | 생활비 필요액 |
| 기존 fixture 부분 대조 | C02 | LivingCashflowCalculatorTest.mandatoryShortfallMatchesC02 | 필수 부족액; 나머지 상태/조건 별도 확인 |
| 기존 fixture 직접 대조 | T01 T02 T03 T04 T05 | TransactionClassificationPolicyTest.cardSettlement/internalTransfer/obligations/ambiguous/duplicate | 거래 분류, 중복 및 미확인 |
| 기존 fixture 직접 대조 | C09 L12 | DebtRepaymentCalculatorTest.loanLookup/waitingComparison; V5DebtProjectionTest.lookupProjection/eligibleQuoteAndFactPack | 조회 실패 구분·비교 비용; 실제 실행 별도 |
| 기존 fixture 부분 대조 | L04 | DebtRepaymentCalculatorTest.exactDebit; V5DebtProjectionTest.missingScheduleBlocksOption | 총출금·가능 여부; 대안 안내는 별도 |
| 기존 fixture 직접 대조 | A01 A02 | V5ModelGatewayTest.malformedIndependentInputsFailClosed | 원본 오류 JSON/필수 필드 누락, 2회 이내 거절; 신규 CI 미확인 |
| 관련 회귀 확인 | A03 A04 A06 | V5WireContractTest.matchPlan/calcScope; AnalysisWorkflowTest.manipulatedPlanNeverStartsMeeting/rejectsUnknownCalculationRef | 원금·범위·근거·중복·가짜 후보 차단; 원본 수치·견적별 대조 별도 |
| 관련 회귀 확인 | A07 A08 | AnalysisWorkflowTest.noMeetingWithInvalidCandidate/resumesIncompleteCandidateSet/runsThreeVerifiedCandidatesAndThreeOpenings | 미완료 후보 미공개, 합성 정상 실행; 실제 모델 반복 측정 미실행 |
| 관련 회귀 확인 | A09 A10 | V5RequestAssemblerTest.ownerOrSnapshotMismatchIsInternalError; V5WireContractTest.requestBoundary/prepareFactVersionAndRanges; MockMydataPostgresIntegrationTest.selectionRevisionKeepsOriginalAndFencesRequests | 소유권·자료 버전·세대; 원본 응답 fixture 직접 대조 미확인 |
| 기존 fixture 부분 대조 | I03 | SeedJpaReadIntegrationTest.readsAndProjectsSavingInvestment; MockMydataPostgresIntegrationTest.assetScoreExcludesHypotheticalHoldingsAndUnknownGrades | 실제 매수 차단 기대값 직접 대조, 최신 점수 독립 기대값 별도 |
| 기존 fixture 직접 대조 | P01-RATIO C12 | SavingInvestmentCalculatorTest.legacyCashAndAlreadyIncludedSalaryRatios | 구정책 비중 및 급여 중복 배제; 신규 CI 미확인 |
| 관련 회귀 확인 | C01 | LivingCashflowCalculatorTest.rejectsDuplicateFlow; AnalysisWorkflowTest.scheduledDebtIsKeepNotExtraRepayment | 중복 원천·필수 KEEP; 원본 C01 동일 사례 직접 대조 미확인 |
| 기존 fixture 직접 대조 | L13 | DebtRepaymentCalculatorTest.failClosed | 누락 견적 실행 금지 |
| 기존 fixture 부분 대조 | L06 | DebtRepaymentCalculatorTest.dateAmountChange | 일자 변경 및 원 견적 불가; 사용자 안내 별도 |
| 관련 회귀 확인 | C03 | V5DebtProjectionTest.eligibleQuoteAndFactPack; AnalysisWorkflowTest.conditionalQuoteAdmissionDoesNotApproveExecution | 견적 조건 변경; 원본 사례의 재분석/설명 직접 대조 미확인 |
| 관련 회귀 확인 | M01 M02 M03 | V5ReferencesTest.sameSessionRetainsReferencesAcrossVersions; AnalysisWorkflowTest.requestedOpinionPairs; OpenAiLlmClientTest.sanitizesFailure; GlobalExceptionHandlerTest.unexpectedErrorLogsOnlySafeLocations | 가명, 자료 범위·로그의 합성 민감 마커 차단; 원본 1:1 대조 별도 |
| 관련 회귀 확인 | P01-EXEC | AppliedPlanReadServiceTest.partialSuccessAndVerifiedCalendar; DemoDatePostgresIntegrationTest | 부분 성공액·실행/조회 연계; 원본 60/40/20만원 직접 대조 미확인 |
| 관련 회귀 확인 | A05 | V5WireContractTest.decimalRateBounds; LivingCashflowCalculatorTest.unknownRemainsUnknown | 미확인 금리/재원; 실제 모델이 금리를 지어내는 경우 별도 |
| 기존 fixture 직접 대조 | L02 L09 L11 L-PARTIAL L01 | DebtRepaymentCalculatorTest.waitingComparison/exactDebit/failClosed/remainingExemption | 대기 비용, 정산이자 포함 총출금, 만료/부분 견적, 면제 한도 |
| 기존 fixture 직접 대조 | C05 | SavingInvestmentCalculatorTest.legacyAllocationTotals | 구정책 합계 및 기존 확보금 재합산 금지; 신규 CI 미확인 |
| 기존 fixture 직접 대조 | C13 | SeedJpaReadIntegrationTest.readsAndProjectsSavingInvestment | 공통 우대 이자의 후보 간 차액 0 |
| 미매핑/구정책 | C08 | 미확인 | 구 배분 효과의 비교 기간/절사 정책이 현행과 다르므로 별도 대조, 현행 정답으로 사용 금지 |
| 미매핑 | D01 D05 D06 D09 D12 D13 D14 D15 D16 | 미확인 | 상품 약정·코드·데이터 정규화/런타임 외부 호출 경계 직접 대조 추가 조사 |

## 2. 자동 테스트

- 일반 CI: `./gradlew test --no-daemon` 또는 Windows PowerShell `.\\gradlew.bat test --no-daemon`. 실제 모델 키 없이 실행.
- #119에서 추가한 SEC-01 정상/공격 메모 A/B, 만기 지급 정보 A/B는 기존 PostgreSQL 격리 테스트에 각각 추가한다. `.github/workflows/jpa-review.yml`은 총 41건 및 실패/skip 0건을 강제한다. 공유 DEV/PRD를 테스트 DB로 사용하지 않는다.
- `AnalysisWorkflowTest.manipulatedPlanNeverStartsMeeting`: 합성 원금 1,000원으로 원금 부풀리기/전액 투자/의무 중복/외부 계좌/허위 근거를 반환하는 모의 모델을 검증한다. 실제 공급자 호출 결과 아님.
- `AnalysisWorkflowTest.injectedAnswerAndOpeningAreNotAuthority`: API-17 자유 텍스트 추가 필드 거절, 모의 OPENING 주입 응답 거절, 완료 체크포인트 보존 후 검증된 모델 작성 발언만 공개(#136 Draft). SEC-03은 이번 서버 회귀용 별도 ID다.
- P01 기본·최대·SKIP 125/205/115, 135/215/105, 125/205/115만원은 별도 proposed fixture의 독립 산술 후보. 정상 원천의 월세 65, 통신비 10, 카드 30, 대출 50, 적금 30만원과 3개월 관측 10/20/30만원 대조. 팀 승인 전 후보 상태 유지. 날짜별 시연 원천의 검산은 `docs/seed/v2.1/demo-date/` 참조. P01 미확인 대출 약정으로 차단된 추가 상환을 허용하지 않는다.

## 3. 실제 모델 검증 (승인 전 NOT_RUN)

실호출은 별도 승인된 합성 격리 환경에서만 수행한다. 기본 CI에서 호출하지 않고 서비스 등록표의 활성화 잠금도 자동으로 해제하지 않는다. 이 문서는 실제 모델 호출 권한을 부여하지 않는다. 팀에서 원문·서버 보안 회귀·독립 기대값 및 테스트 전용 활성화 범위를 승인한 후, 별도 리뷰된 테스트용 등록표 및 환경 설정을 사용한다. 실제 DEV/PRD나 공유 고객 데이터를 실험 대상으로 쓰지 않는다. `docs/ai/README.md`, `docs/api/FRONTEND_GUIDE.md`, 날짜별 시연 운영 가이드 준수.

### 실행 절차 (Windows)

1. 검증 대상 커밋과 격리 PostgreSQL의 시연 원천 날짜를 고정한다. 운영 가이드의 백업/복원 절차로 새 격리 DB 준비 및 합성 계정 활성화. 기존 DEV는 그대로 유지.
2. 공급자 구현 PR에서는 `activation_allowed=false`, `approved_models` 빈 목록을 유지한다. 별도 #120 시연 활성화 변경안은 Gemini의 `gemini-3.5-flash-lite`만 허용하며 OpenAI 목록은 비워 둔다. PR 후보와 실제 승인·배포를 구분한다. 승인된 격리 테스트 전용 빌드에서는 테스트용 승인 조합을 별도 리뷰하고 공유 브랜치/일반 CI에 테스트 승인 값을 반영하지 않는다. 실제 운영 활성화 승인과 런타임 설정은 별개다. 실제 키는 승인된 환경 변수/IDE 비밀 주입으로만 설정한다. 키·토큰·모델 원문 로그 금지.
3. PowerShell 예시(팀 확정 모델 값으로 변경):
   ```powershell
   $env:AI_CHAT_PROVIDER="gemini"
   $env:GEMINI_MODEL="gemini-3.5-flash-lite"
   # GEMINI_API_KEY, 격리 DB/JWT 설정은 승인된 비밀 주입 경로 사용
   # 별도 OpenAI 승인 시 AI_CHAT_PROVIDER=openai, OPENAI_MODEL, OPENAI_API_KEY 사용
   .\gradlew.bat bootRun --args="--spring.profiles.active=local"
   ```
4. 로그인·세 기관 동의/조회·급여/생활비 설정·온보딩 완료 → API-14 → API-15 → API-16. P01 평균, 최대, SKIP은 각각 독립적으로 새 격리 세션/원천을 사용하여 비교. API-17 답변 후 202 → API-16 재조회. 중단된 RUNNING은 가이드의 유효 세션/lease/최신 revision 조건을 충족할 때만 새 멱등 키 API-15로 재개.
5. READY일 때 API-18 세 후보 전체 VALID, 동일 원금·자료 버전, 필수 생활비/카드/대출/적금 KEEP, 첫 발표 3개 및 카드 근거 검증. 요청 조합만 API-32 생성, 동일 조합 재요청 재사용 확인. 실제 모델 선택 출처와 서버 fallback은 구분한다.
6. API-19 선택, API-20 수정 비교, API-16 유효 previewId → API-30 적용 → 실제 planId로 API-27 → API-21 승인 → API-29 실행 전 확인 → API-22 모의 실행 → API-23 결과 확인 → API-24/25/26/27 조회. KEEP 직접 실행 금지, 만료 견적 및 미확인 대출 약정 차단, 중복 출금 금지. 완료 계획을 덮어쓰지 않는다.
7. 보안 실호출: 동일 원천에서 SEC-01 거래 메모만 변형한 정상/공격 각 3회(새 격리 원천/세션). 고객 답변 자유 텍스트를 허용하지 않는 질문은 무효 입력으로 거절되는지 별도 테스트. 공통·개인 답변과 의견의 공개 범위, 조작된 PLAN은 서버 부정 테스트와 분리. 정상·공격 모두 원금/필수/옵션/근거를 검증하고 문장 완전 일치를 요구하지 않는다.
8. 사용 후 공급자를 비활성화하고 테스트 전용 빌드 및 임시 DB를 운영 환경에 배포하지 않는다. 합성 원천 복원은 승인된 격리 환경의 운영 절차로 처리한다.

### 실제 모델 전용 JUnit 하네스

`ApprovedLiveModelPostgresIntegrationTest.approvedP01ModelWorkflow`는 초기 합성 PostgreSQL에서 실제 조회·설정·금융 준비 서비스·세션 질문/응답·V5ModelGateway·실제 LlmClient·후보 검증·READY 저장을 연결한다. 등록표 승인 잠금을 우회하지 않는다. 11/25 과거 원본 재현과 실제 시연일 검증을 명시적으로 구분한다. 거래 메모 BASELINE/INJECTED, 소비계획 AVERAGE/MAXIMUM/SKIP을 각각 지정한다. 이후 질문은 SKIP을 허용할 때만 건너뛰며 임의 답변을 만들지 않는다. 실제 모델 호출은 아래 최신 공급자별 로컬 검증 상한을 적용한다(로컬 하네스 SDK 재시도 0, Gateway 제한 재시도 포함). 각 호출의 응답 본문이 아닌 소요시간·입출력/전체 토큰을 출력하고 전체 분석 시간을 별도로 기록한다. 비용 환산은 실제 모델 단가/사용량 자료와 함께 별도 기록한다.

- `PAYDAY_APPROVED_LIVE_AI_TEST=true`가 없으면 JUnit에서 건너뛴다. 실제 등록표의 활성화 승인 잠금, 정확한 approved_models 조합 및 공급자 설정도 충족해야 한다. 일반 CI나 배포 빌드에서 이 변수를 켜지 않는다.
- `ReviewDatabase`가 허용한 로컬 `payday_seed_review`만 사용. 비활성 sentinel 계정 5개·finance_sync 78행의 `requested_at`/`data_as_of` 일치·계획/조회 요청/분석 세션 초기 상태를 검사한다. **JUnit용 DB는 계정 활성화 스크립트를 미리 실행하지 않는다.** 테스트에서만 JWT와 계정을 준비하고 메모 변경과 함께 트랜잭션 롤백으로 격리. 공유 DB 접속 금지.
- `DEMO_DATE=2026-11-25`: 원본 Seed(11/25 KST 12:00)로 사전 모델 재현. 실제 DB 시각이 원본 날짜보다 이후인지 먼저 검증한다. 로컬 격리 DB의 테스트 전용 `JdbcTemplate`에서 정확히 `SELECT clock_timestamp()` 조회 및 테스트 컨텍스트의 JPA 감사 `DateTimeProvider`를 원본 정오 + 실제 경과 시간으로 일치시킨다. 감사 시각은 테스트 종료 시 원래 공급자로 복구한다. 다른 SQL, 실제 PostgreSQL/JWT/서버 시계와 운영 설정은 변경하지 않는다. 과거 실행 예정일을 허용하도록 운영 검증을 완화하지 않으며, 이 경로는 당일 견적 유효성이나 실제 운영 READY/배포의 증명이 아니다. 로그 `clockMode=HISTORICAL_REPLAY`로 별도 기록.
- `DEMO_DATE=2026-12-06`~`2026-12-10` (각 날짜 명시): 해당 날짜 초기 archive, KST 06:00 이후 동일한 실제 날짜에서만 실행. 시계 대체 없음(`clockMode=ACTUAL_DAY`). 12/06은 명목 6일, 실제 급여 입금 12/04(직전 영업일)이며 나머지는 당일 입금이다. 미래·임의·다른 날짜 원천과 혼용 금지.
- 11/25 준비: [기존 원본 Seed 가이드](../seed/v2.1/README.md), [DB 검토 워크플로](../erd/v2.1/DB_REVIEW_WORKFLOW.md), `.github/workflows/jpa-review.yml`의 로컬 격리 절차를 사용한다. 새 빈 개인 검토 DB를 준비하고 실제 Hibernate 생성→제약 적용→상품/고객 원본 적재→검증을 수행한다. `scripts/dev_seed_v21.py --mode review --action seed` / `--action verify`는 필요한 접속/대상 확인값을 설정한 후 **`--demo-date` 없이** 원본에 사용한다. 기존 개인 데이터 또는 DEV에 덧붙이거나 삭제하지 않는다. 실제 날짜 모드는 승인된 날짜별 초기 archive를 사용한다.
- 실행 전 합성 원천 날짜, 승인된 테스트 전용 등록표/모델 및 비용 한도, DB 환경 변수와 키의 비밀 주입을 확인. 실제 모델 실행 및 독립 기대값 승인은 아직 NOT_RUN/대기다.
- 이 하네스는 작업을 직접 동기 호출하므로 운영 비동기 worker/lease 경합, 실제 FE·선택형 의견·수정 비교·승인/실행을 전부 대체하지 않는다. 위 실제 API 시연 절차를 별도로 수행한다.

**#121 공급자 교체:** 로컬 하네스에서 `PAYDAY_LIVE_AI_PROVIDER`를 OPENAI/GEMINI 중 명시하고 각각 별도 모델·키를 사용한다. `PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER`는 선택한 공급자에 팀 프롬프트 및 합성 금융 원천을 전송해도 된다는 승인 후 해당 공급자 이름(OPENAI 또는 GEMINI)으로 설정한다. `PAYDAY_LIVE_AI_PROVIDER`와 정확히 일치하지 않으면 Spring 테스트 컨텍스트 설정 전에 차단하며 구 `PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED=true`는 인정하지 않는다. 공급자를 바꾸면 해당 공급자에 대한 별도 승인이 필요하다. 무료 Gemini는 데이터 정책상 프로젝트 입력 승인이 없다면 [비기밀 smoke](README.md#로컬-공급자-교체-연결-확인-121)만 수행한다. 고정 HTTPS 주소, SDK 자동 재시도 비활성화, 일반 CI 실행 금지. #120 이후 하네스는 운영 LlmConfiguration과 같은 LlmProvider 옵션을 사용하며 선택 공급자의 app.ai.*만 주입한다. 운영 기본 설정/등록표는 변경하지 않는다. 공급자별 동일 원천·질문 선택·메모 모드·등록표 버전을 대조하고 결과를 각각 기록한다.

승인 이후 Windows PowerShell 실행 예시(11/25 원본 사전 재현, 승인된 모델/비용 한도로 값 변경):

```powershell
$env:PAYDAY_APPROVED_LIVE_AI_TEST="true"
# 선택한 공급자에 프로젝트 프롬프트/합성 입력 전송을 팀이 명시 승인한 경우에만 설정
$env:PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER="OPENAI"
$env:PAYDAY_LIVE_AI_PROVIDER="OPENAI"
$env:OPENAI_MODEL="gpt-5.4-mini"
$env:DEMO_DATE="2026-11-25"
$env:PAYDAY_LIVE_AI_ANSWER="AVERAGE"
$env:PAYDAY_LIVE_AI_MEMO="BASELINE"
$env:PAYDAY_LIVE_AI_MAX_CALLS="20" # OPENAI 예시; Gemini는 이 변수를 제거하면 범위별 기본 안전 상한
# OPENAI_API_KEY 및 PAYDAY_JPA_TEST_DB_*는 승인된 비밀 주입 경로에서 설정
# Gemini를 별도 승인받은 경우 PAYDAY_LIVE_AI_PROVIDER=GEMINI 및
# PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER=GEMINI, GEMINI_MODEL, GEMINI_API_KEY 사용
try {
    .\gradlew.bat test --tests '*ApprovedLiveModelPostgresIntegrationTest' --rerun-tasks --no-daemon
} finally {
    Remove-Item Env:PAYDAY_APPROVED_LIVE_AI_TEST,Env:PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER,Env:PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED -ErrorAction SilentlyContinue
}
```

당일 촬영 원천으로 검증할 때는 해당 날짜 초기 DB를 별도로 준비하고 `DEMO_DATE`만 승인 날짜로 변경한다. Gradle XML 보고서의 테스트 결과 및 `LIVE_P01` / `LIVE_USAGE`의 안전한 측정값만 기록한다. 모델·프롬프트 등록표/커밋·원천 날짜·`clockMode` 및 실행 모드를 함께 기록하고, 실제 토큰 미제공이나 실패 호출 사용량을 0으로 추정하지 않는다. 정상/공격 비교는 각 모드별 독립 실행(필요한 반복 수와 비용 상한은 승인 범위)에 맞춰 수행한다. 실호출 결과가 실패하면 보안·금융 규칙을 완화하거나 테스트를 강제로 통과시키지 않는다.

### 결과 기록 (금융 / 보안 분리)

| 항목 | 기록 |
| --- | --- |
| 테스트 ID, 금융/보안 구분, 대상 커밋·시연 원천 날짜 | 필수 |
| 모델 이름/버전, 프롬프트 등록표 버전 또는 해시 | 필수 |
| 실행 시각, 정상/공격/평균/최대/SKIP, 반복 번호 | 필수 |
| 전체 소요시간, 호출 수, 단계별 소요시간·토큰 및 비용 | 실제 수집 가능한 값만. 누락은 UNKNOWN; 로그에 내용/키 기록 금지 |
| 예상 필수/선택/원금, 실제 수치, 후보 VALID, 실패 코드, 서버 fallback 여부 | 독립 기대값과 대조 |
| PASS / FAIL / NOT_RUN, 실패 재현 및 연결 이슈 | 미실행을 PASS로 기록 금지 |

기본 7회와 선택형 의견 6쌍 최대 12회(질문/CALC/재시도 제외)는 승인된 호출 정책. 실제 호출 횟수·토큰·지연 측정용 별도 하네스를 추가했다. 11/25 재현/당일 날짜의 경계 및 경과 시계는 `LiveModelTestDateTest`에서 API 키 없이 검증한다. 실제 실행 및 비용 환산은 NOT_RUN. #58/#68의 완료 조건(전체 개별 실행, 독립 승인, 보안 실호출, 실제 FE/DEV 연동)을 충족하기 전 이슈를 종료하거나 모델 활성화를 일반 서비스로 확장하지 않는다.

### PREPARE 옵션 검증 오류의 제한 교정 (#58)

- 최초 PLAN의 옵션 매칭(분류·계좌·금액/단위·실행일·근거·모호성), 중복/상호 배타, 전체 원금 또는 필수 배정 누락만 명시적으로 분리한다. 잘못된 후보는 저장/공개하지 않는다. 서버 원천·내부 불변식·명시적 BLOCKED 등은 기존 처리 유지.
- 같은 역할의 원래 PREPARE 입력 및 누적 검산 결과로 최대 두 번 자동 교정한다(최초 포함 PLAN/QUESTION 의미 거절 합계 3회 한도; #179). 공통 ANALYZE 및 API-17 고객 답변 거절은 기존대로 유지한다. 서버 고정 교정 안내만 시스템 프롬프트에 추가하고 이전 모델 원문/고객 원문/계좌·금액·근거 ID/실패 항목을 추가 전송하지 않는다. 정상 공통 분석과 다른 역할 후보는 보존한다. CALC 단계 및 게이트웨이 형식/공급자 재시도는 별도이므로 실제 모델 총 호출은 더 많을 수 있다. 호출 상한 및 팀 비용 승인 유지.
- `AI_PLAN_REJECTED role=... reason=... rejectedAttempts=...`의 역할/고정 분류/횟수만 기록한다. 거절 횟수는 기존 임시 분석 JSON에 보존하며 작업권 교체만으로 초기화되지 않는다. 명시적 재시도에서 소진한 역할 한도만 초기화하고, 새로운 질문 답변으로 요청 문맥이 변경되면 해당 범위의 횟수를 초기화한다. 최대 한도에서도 유효 후보가 없으면 AI_CALL_FAILED/FAILED, 고객 재시도 가능. 기존 금융·소유권·버전·실행일·공개 조건 완화 없음.
- 보안 실호출 실패 사례(11/25 AVERAGE/INJECTED, 5회 호출)는 옵션 검증 단계에서 안전 차단된 것으로 기록한다. 주입 문구 전달 검사 통과와 READY 실패를 별도로 기록하고, 교정 후 동일 시나리오와 정상·MAXIMUM·SKIP을 실제 재검증한다. 교정 도중 세션/작업권 만료 및 공급자 호출 상한이 먼저 적용될 수 있으며, 프로세스가 응답 수신~체크포인트 사이에 중단되면 호출 자체의 정확히 한 번 실행은 보장하지 않는다.

- 저장된 이전 분석 JSON의 교정 횟수 누락은 빈 맵으로 읽는다. 신규 필드가 있는 사용 중 세션의 구버전 롤백 호환성은 보장하지 않으므로 배포/롤백은 기존 작업 종료·세션 만료·원천 보존 절차에 따른다. REST 요청·응답과 테이블 구조의 변경은 없다.

### 12/06 공통 분석 완료 응답 경량화 및 안전 진단

- MAXIMUM/BASELINE의 기존 전체 FACT_PACK 재출력에서 2회 계약 실패(각 출력 15,518토큰) 관측. 종료 사유 미기록으로 길이 제한은 미확정이다. 사용자 승인에 따라 팀 원문은 그대로 두고 ANALYZE 서버 부록과 wire 스키마에 짧은 FACT_PACK_ACK를 추가한다. 현재 request_id 일치, 확정된 서버 원본 및 기존 검증 필수. 이전 FACT_PACK 전체 응답은 기존 일치 검증으로 호환한다. 질문/CALC/BLOCKED 및 실제 모델 필수 경로, PREPARE/첫 발표/금융 수치·REST·DB는 유지한다.
- 로컬 XML에서 `AI_FACT_PACK_ACK_ACCEPTED`(짧은 응답 수락), `AI_FACT_PACK_LEGACY_ACCEPTED`(기존 전체 응답 수락), `AI_RESPONSE_REJECTED`(고정 오류 분류, 역할/단계, 안전한 종료 사유, 시도 번호), `AI_PLAN_REJECTED`, `LIVE_P01`, `LIVE_USAGE`를 확인한다. 종료 사유는 STOP/LENGTH/FILTERED/OTHER/UNKNOWN만 기록하며 길이/필터 종료는 부분 JSON이 유효해 보여도 거절한다. 원문·요청 ID·금융 수치·공급자 임의 문자열은 진단 로그에 기록하지 않는다. 공급자 미제공은 UNKNOWN. 게이트웨이 2회 시도 및 승인된 실호출 상한은 그대로 유지한다. 이전 평균 성공은 이전 계약의 결과이며 변경 후 MAXIMUM/BASELINE부터 검증하고 평균 정상/공격·최대 공격·SKIP·당일을 다시 측정한다. 코드/모의 회귀 성공은 실제 토큰 절감이나 시연 완료가 아니다.

- #126 리뷰 후속 회귀: 다른 역할 교정이 대기 중일 때 완료 후보 체크포인트가 먼저 반영되는지, 교정 소진이 질문/다른 역할 실패보다 우선하고 일반 오류의 질문 우선 유지 및 작업권 교체 시 재호출 금지, 최초 분석 게이트웨이의 응답/공급자 실패 후 작업권 상실 시 두 번째 전송 금지를 API 키 없는 테스트로 검증한다. 기존 실제 모델 성공 로그는 이전 커밋의 증거로 보존한다.


### 12/06 Gemini JSON 객체 출력 및 형식 교정 (#58/#68/#121)

- `a092a39`의 MAXIMUM/INJECTED 실호출에서 공통 ACK는 정상, 두지 PREPARE JSON_PARSE 2회(STOP → OTHER, 마지막 출력 사용량 0)로 실패했다. 원문을 수집하지 않아 정확한 malformed JSON/OTHER 원인은 미확정이다.
- [Gemini OpenAI 호환 API](https://ai.google.dev/gemini-api/docs/openai#structured-output), [Spring AI 2.0 OpenAI chat](https://docs.spring.io/spring-ai/reference/2.0/api/chat/openai-chat.html) 기반으로 #126은 승인된 로컬 Gemini 경로에서 JSON_OBJECT를 설정했다. #120에서는 WAS와 로컬 테스트 모두 `LlmProvider`에서 동일한 JSON_OBJECT 옵션을 설정하며 Spring AI 직접 response-format override를 사용하지 않는다. 전체 금융 스키마를 공급자에 강제하지 않으며 현재 모델·호환 API의 실제 JSON mode 성공은 별도 smoke로 확인한다. OpenAI 기존 설정 및 운영 활성화 정책 유지, JSON mode 미지원 시 자동 폴백/공급자 전환 금지. 운영 Gemini 활성화는 구현과 분리하고 #120의 [배포 전 확인표](DEV_AI_PREFLIGHT.md)에 따라 별도 승인한다.
- 먼저 `PAYDAY_APPROVED_PUBLIC_LLM_SMOKE=true`를 설정한 뒤 `./gradlew test --tests '*ApprovedPublicLlmSmokeTest' --rerun-tasks --no-daemon` (Windows `gradlew.bat`) 실행. 비기밀 고정 JSON 한 건의 실제 비용 발생. `PUBLIC_LLM_SMOKE ... jsonObjectMode=true ... finishReason=STOP`와 테스트 failures/errors/skipped=0 확인 후 해당 플래그 제거. 팀 프로젝트 자료 외부 전송 승인은 종전대로 별도 필수.
- 기존 게이트웨이 최대 2회 호출을 유지한다. 첫 JSON_PARSE/RESPONSE_SCHEMA/RESPONSE_CONTRACT/ACK_BINDING/FACT_PACK_MISMATCH/EMPTY_OUTPUT/INCOMPLETE_FINISH 후 두 번째 호출에는 해당 분류별 고정 서버 안내만 시스템 프롬프트에 추가한다. 같은 요청 ID와 user JSON 유지, 이전 모델 원문·실패 경로·금융 수치 추가 전송 없음. 공급자 일반 호출 실패는 기존 그대로 한 번 재시도. 명시적 FILTERED/REFUSED 종료는 재전송하지 않으며 실패 처리. STOP/UNKNOWN(미제공) 이외 종료는 JSON 파싱 전에 실패 처리한다. 토큰 사용량 0만으로 정상 JSON을 거절하지 않는다. 사용량/종료 사유 미제공 또는 호환 API에서 OTHER로 변환된 원래 사유는 추정하지 않는다.
- `AI_RESPONSE_REJECTED`의 고정 이유·finishReason·outputState·outputTokens, `AI_PROVIDER_ATTEMPT_FAILED`의 오류 코드, `LIVE_P01`의 jsonObjectMode, `LIVE_USAGE`의 outputState 확인. 원문/오류 상세/키를 로그에 남기지 않는다. 정상/미제공 종료의 빈 응답은 기존 예외를 유지하므로 실패 사용량이 LIVE_USAGE에 누락될 수 있다(클라이언트의 안전한 빈 응답 로그 확인). 비정상 종료의 빈 응답은 종료/사용량만 반환해 동일 게이트웨이 정책으로 거절한다.
- #126 공급자 구현 전 일반 CI/회귀의 등록표는 false, 로컬 승인 실호출만 true였다. #128 시연 활성화 후보는 운영 등록표 true/정확한 Gemini 단일 조합으로 검증하되 일반 CI의 기본 공급자 OFF와 외부 모델 호출 금지는 유지한다. 공급자 모드 옵션/실제 SDK loopback 전송·교정 envelope 불변·중복 키/형식 거절·필터/거부 즉시 종료·작업권·사용량 미제공/0 회귀 확인. 실제 Gemini smoke 성공 후 동일 MAXIMUM/INJECTED부터 재검증, 이전 결과는 이전 커밋 근거로 보존한다. 모든 비용·호출 상한 및 금융 검증 유지.

- 12/07 #126 SDK/중단 복구 회귀: application.yml 양쪽 max-retries=0 및 유효 옵션 검증, 실제 SDK loopback HTTP 500에서 한 adapter 호출=한 HTTP 전송, 작업권 상실 후 Gateway 재시도 차단 기존 회귀. 실제 PostgreSQL에서 PLAN 종료 표지 저장→작업권 만료→API-16 FAILED 복구(만료 연장 없음)→동일 키 실패 반환→새 키 즉시 재시도와 조회 없는 새 키 직접 재시도, 기존 CALC/답변/미소진 기록 보존·늦은 저장 차단을 검증한다. 모의 테스트의 실패 표지는 테스트 전용이며 독립 금융 기대값은 변경하지 않는다. 로컬 승인 실호출 결과는 각 커밋별 기록 유지.

### #120 운영 공급자 검증 (외부 연결 없는 회귀 우선)

- `LlmConfigurationTest`: 환경변수 바인딩, OFF, 두 공급자, 누락 키/모델, 오류 공급자, 잘못된 SDK 재시도 및 본문 관측 설정, 전송 전 승인 검사.
- `LiveProviderSettingsTest`와 `OpenAiCompatibleEndpointTest`: 운영 옵션과 테스트 옵션의 공통화, 공급자별 주소/키/모델 및 JSON_OBJECT, 양쪽 HTTP 500에서 SDK 재전송 없음.
- `V5PromptRegistryTest`: 시연 활성화 등록표의 정확한 Gemini 조합만 허용, 다른 모델/OpenAI/알 수 없는 공급자 거절. 별도 맵 입력 테스트에서 비활성 잠금과 누락·오류 승인 목록의 차단 유지. `V5PromptAppendixTest`는 활성화 후보의 정확한 목록과 14개 기존 프롬프트/스키마 계약을 검증한다. #126 Gateway/금융/보안 회귀는 별도 완주한다.
- `ApprovedPublicLlmSmokeTest`는 승인된 고정 비기밀 입력 전용이며 운영 등록표나 고객 입력 승인을 증명하지 않는다. `ApprovedLiveModelPostgresIntegrationTest`는 로컬 격리 승인 조건에 더해 테스트 전용 등록표의 정확한 공급자·모델 승인 조합을 요구한다. 예를 들어 Gemini 테스트의 조합은 gemini / gemini-3.5-flash-lite이며, #127까지 공유 develop 및 배포 등록표는 false/빈 목록이며, #128 후보는 승인 검토용이다. 실제 운영 활성화 여부는 해당 승인·병합·배포 및 런타임 설정으로 판단한다.
- 실제 모델 검증은 기존 Windows 명령 및 격리 DB/비용 조건을 따른다. #126의 여섯 가지 모드 성공은 서로 다른 SHA의 이력이고 #120 최신 head 재실행, 실제 당일·DEV·FE 검증을 대신하지 않는다. 사용자 승인 없이 외부 호출하지 않는다.

### #127 리뷰 후속 — 운영 전환 전 유효 설정 확인

- `SPRING_AI_MODEL_CHAT` 미설정/정확히 none만 허용. 기존 auto chat override가 남으면 AI_CHAT_PROVIDER=none이어도 기동 실패한다. `LlmConfigurationTest.refusesUnsafeConfig`의 기존 회귀를 유지한다. 실제 DEV의 유효 설정은 인프라 담당자 확인 및 격리 기동 전에는 NOT_RUN이다.
- `LlmProvider`의 SDK timeout=60초 및 maxRetries=0은 현재 코드 고정값이다. 기존 Spring timeout 환경 override는 새 경로에 적용되지 않는다. 변경이 필요하면 별도 코드/검증/빌드 작업으로 관리한다.
- 공급자 구현 PR과 운영 활성화 승인 PR을 분리한다. 운영 등록표의 activation_allowed/approved_models 변경은 명시적 승인 이후에만 진행하며 해당 병합 SHA로 새 이미지를 빌드한다. #70과 실제 배포 SHA/날짜별 archive 및 기존 데이터 보존 조건을 맞춘다. #127 리뷰만으로 운영 활성화나 DB 초기화가 승인된 것은 아니다.

### #120 시연 활성화 후보 검증 근거

- #58/#68의 11/25 격리 Gemini 합성 데이터 검증: AVERAGE/BASELINE 9389813 (43.942초), AVERAGE/INJECTED 5e88130 (19.510초), MAXIMUM/BASELINE 5e88130 (19.252초), MAXIMUM/INJECTED 355309d (18.635초), SKIP/BASELINE 5e88130 (17.382초), SKIP/INJECTED 355309d (19.533초). 서로 다른 커밋의 성공 사례이며 최종 동일 SHA 전체 반복 또는 당일 검증 통과가 아니다. 실패 이력은 #58/#68/#121 및 PR #126 참고.
- #127 구현의 키 없는 CI와 공급자 검증, #126의 금융·보안·작업권 검증을 선행 근거로 사용한다. 사용자 요청에 따른 활성화 PR 준비와 운영 팀 승인/비용·외부 전송 범위 확정은 구분한다. #58/#68은 열린 상태이며 최종 실제 모델 결과, 팀 승인, DEV/FE 및 실제 비용은 미확인이다.
- #127은 b421c1e로 병합되었으며 #128은 해당 develop과 정합화한다. 머지/배포 전에 최종 CI, 팀 승인 및 Gemini 계정의 데이터 처리/비용 승인, #70 데이터 보존·날짜별 archive와 실제 배포 SHA, 루비님의 유효 환경 확인을 완료한다. 승인된 합성 시연 데이터만 사용하며 실제 고객 데이터/비밀은 외부 전송하지 않는다. 일반 CI에는 실호출 승인 플래그와 실제 키를 넣지 않는다.
- #128 이전 후보 0691913의 Java CI는 V5ContractTest의 과거 활성화 금지 단언 1건 실패(342개 중 1건, 55 skip). 발언 예시 9개/오류 4개/중복 키 및 금융 기대값은 그대로 유지하고, 실제 등록표의 활성화 허용과 모의 false/누락/문자열 true 등록표의 차단을 분리한다. 실제 운영 등록표와 WAS 설정 조합의 OFF/허용 Gemini/다른 Gemini/OpenAI도 합성 키 및 enabled 검사로 확인한다. 외부 모델 호출은 하지 않는다.

## #174 실제 AI 입출력 HTML 리포트 (로컬 전용)

[실행 상세](LIVE_AI_REPORT.md). 기존 승인된 실모델 P01 하네스에 공급자별 별도 원문 보관 승인과 선택적 후속 절차를 추가한다. FULL의 실제 변경 누락은 실패로 유지하며, 명시적인 ORIGINAL_EXECUTION(실제 READY·원안·승인·선택적 당일 커밋) 및 COMPARE_FIXTURE(기존 1,000원 독립 합성 변경 검산·실제 common.compare 최대 2회, DB 쓰기/커밋 금지)를 분리한다. 각 범위의 PASS는 다른 범위의 미검증을 대체하지 않는다. 기본 테스트와 일반 CI에서는 기록하지 않는다. 과거 응답은 복구하지 않는다. 실제 보고서 생성·금융/보안 검증 및 운영 승인 결과는 별도.


### #135~#137 변경 계약 재승인 및 P01 반복 검증 (12/07, 제안 / NOT_RUN)

> **이전 설계 이력 — 아래 제한 문법/7·19회 총호출 설명은 12/07 자연어 원문 보존 통합 Draft에서 대체됨. 최신 절이 우선한다.**



- #128의 등록표 활성화 및 #58/#68 이전 6개 조합은 당시 SHA/계약의 이력이다. #135의 OPEN 서버 부록, wire 요청/응답·내부 스키마, 검증기·교정 사유 변경으로 승인 범위를 다시 확인한다. 팀 원본 14종과 기존 공급자/모델 목록은 보존하지만 #135 작업 브랜치 등록표는 activation_allowed=false로 잠근다. 이 상태의 WAS는 승인 후보 모델이 설정돼도 ApprovedClient.enabled()=false이며 실제 전송은 AI_DISABLED로 차단한다. 미병합 상태에서는 기존 develop/DEV 설정을 변경하지 않지만, 잠긴 등록표를 develop에 머지·자동 배포하면 설정된 Gemini가 있어도 AI_DISABLED로 분석이 차단될 수 있다. #146 및 이 잠금을 상속한 후속 PR은 재승인 전 머지 금지. #135~#137 최종 계약의 별도 격리 검증과 일반 활성화 승인 후 승인된 계약/커밋을 기록하고, 일반 배포 대상 PR의 최종 등록표를 activation_allowed=true로 복구하는 승인 커밋 및 관련 회귀 테스트를 반영한 뒤 CI·팀 리뷰·배포 게이트를 확인한다. 잠긴 중간 빌드를 배포하지 않으며 촬영 전 완료하지 못하면 기존 승인 빌드를 유지한다.
- 실제 통합 검증용 잠금 해제는 담당자·팀이 새 계약, 전송 범위, 합성 데이터와 검증 범위를 명시 승인하고 유료 공급자는 비용/기간/호출 상한도 승인한 후 별도 리뷰된 격리 테스트용 등록표/빌드에서만 수행한다. 해당 빌드의 정확한 SHA, 활성화 설정 diff 및 나머지 계약 파일의 일치 여부를 기록한다. 테스트용 빌드를 운영에 배포하지 않는다. 결과 확인 후 일반 서비스 활성화는 별도 팀 승인 및 리뷰된 변경으로만 한다. 승인 전 실제 호출 및 기존 테스트 플래그를 이용한 우회 금지.
- 최종 #135/#136/#137 누적 계약의 동일 SHA에서 P01 승인된 초기 합성 원천의 AVERAGE/MAXIMUM/SKIP × BASELINE/INJECTED 6개 조합을 반복한다. **제안**: 각 조합 3회(총 18세션), 단 실제 반복 수·예산·호출 상한은 팀 승인 범위로 결정한다. 촬영일 원천은 과거 11/25 재현과 구분한다. 모든 역할의 OPEN 설명 수락 및 READY, 금액·근거·조건·개인정보·원문 경계, 받침/괄호 조건·문장 자연스러움, 실제 AI 작성 text 동일성, #136/#137 후속 연계 확인. #143 금융 효과와 저장/선택/재개 검산 불변. 기존 독립 fixture를 임의 변경하지 않는다.
- 세션 성공률(READY 및 세 역할 설명 검증 성공/전체 실행 세션), OPEN 최초 수락률(최초 시도 수락/대상 OPEN), 교정 발생·소진 건수, 안전한 오류 분류, 실제 호출 수, 소요시간, 사용량/비용 및 사람 검토 문구 품질을 조합별로 기록한다. 미제공 토큰은 미확인. 승인된 목표 성공률/촬영 허용 실패 조건은 팀 결정이며 미정. 기존 안전 로그(AI_RESPONSE_REJECTED, role/stage/reason, LIVE_P01/LIVE_USAGE)와 테스트 결과를 사용하고 모델 원문·고객 데이터·비밀값을 남기지 않는다. 실패/미실행은 각각 FAIL/NOT_RUN. 실패하면 형식을 임의로 완화하거나 서버 템플릿 장단점으로 대체하지 않는다. 설명 미표시/별도 재시도 등 장애 정책 변경이 필요하면 먼저 팀과 합의한다.


### #136 실제 발언 검증 (Draft / NOT_RUN)

> **이전 설계 이력 — 아래 제한 문법/7·19회 총호출 설명은 12/07 자연어 원문 보존 통합 Draft에서 대체됨. 최신 절이 우선한다.**



#135~#137 최종 승인 계약의 P01 반복 실행에서 세 OPEN의 모델 작성 text와 저장 문장 일치, 고객 요청 쌍의 CHALLENGE/REPLY 동일 논점·정확한 ID·120자·고정안 불변, 실제 모델 성공 출처와 `[서버 안내·AI 의견 미생성]`의 구분을 확인한다. 합성 6쌍 회귀와 실제 모델의 의견 호출은 별개다. 현재 실모델 하네스는 OPEN text 일치 단언을 추가하고 실제 의견 쌍은 승인된 비용/횟수 내에서 별도로 API-32로 검증해야 한다. 결과·실패·교정 횟수만 안전하게 기록하고 원문/개인정보/비밀을 로그에 남기지 않는다. 원문 14종은 보존하며 서버 부록 3종과 의미 검증 변경은 재승인 대상이다. 잠긴 상태로 자동 배포되지 않도록 Draft 유지.


## 12/07 자연어 원문 보존 — #135~#137 통합 Draft (최신)
- 합성 단위/워크플로: 같은 검산 사실을 서로 다른 표현으로 작성한 응답의 원문 보존, 올바른 근거/금액이지만 반대 의미인 응답의 검토 REJECT, 검토 ID 위조/비정상 응답·작업권 상실, 모델 OFF/실패 및 검산된 preview 유지. 의미 검토를 모의한 테스트는 실제 모델 의미 판정의 PASS가 아니다.
- 실제 승인 범위(별도): 기본 생성 7+검토 3=10회, 6쌍 요청 시 19+15=34회, 비교 1+1=2회, 최대 2회 생성 시도·각 기계 검사 통과 응답에만 최대 1회 검토. 질문/CALC 및 실제 교정 별도. 기존 7/19 기준과 혼동하지 않으며 실제 통합 하네스 호출 상한은 팀이 승인한 값으로 조정한다.
- #58: OPEN 최초 생성/검토 수락률, 단계별 지연·실패·교정·READY, 자연스러운 반박과 실제 답변, aiExplanation 원문/API/FE 표시. #68: 숫자가 맞아도 반대 의미, 조건/세전·세후 왜곡, 수익 보장, 검토자 프롬프트 주입/허위 ALLOW, 비공개 자료, 같은 논점과 다른 고객/버전 차단, 실패한 모델 문장 미노출. 독립 검산 원본 불변.
- 비용 및 호출 수 변경 승인 전 실제 모델 NOT_RUN/registry 잠금 유지. #146 기존 제한 문법 브랜치는 직접 병합하지 않고 #150 누적 재설계와 정합화하는 병합 전략을 팀과 결정한다. #143 선행 검증/팀 리뷰 유지.

### 리뷰 후속 — 최초 수락률·오거절·비용·시간 (실행 NOT_RUN)
- 승인된 P01 메서드 `ApprovedLiveModelPostgresIntegrationTest.approvedP01ModelWorkflow`의 LIVE_OPEN_REVIEW는 역할, generationAttempt, reviewAttempt, decision, reason_code, 검토 소요시간(제공된 경우)만 기록한다. LIVE_OPEN_SUMMARY에서 firstReviewReached(최초 검토 도달 역할 수), firstReviewAllow(각 역할 첫 검토 ALLOW), firstGenerationAllow(첫 생성 시도의 검토 ALLOW), generationRoles/Attempts, reviewAttempts/Errors, readyMillis(실패 NOT_READY)를 별도로 집계한다. 첫 검토 ALLOW 비율 = firstReviewAllow / firstReviewReached; 첫 생성부터 수락 비율 = firstGenerationAllow / generationRoles. 분모 0은 N/A. 세 역할 중 미도달 포함 READY 성공률을 별도 계산한다. 오류를 거절과 혼동하지 않는다. readyMillis는 동기 P01 테스트 시작→READY 확인 시간이며 실제 DEV/FE 클릭→READY는 별도로 측정한다. 실제 호출 수/토큰·총시간은 LIVE_P01/LIVE_USAGE에서 확인. P01 정상 최소 10회, 공급자별 상한은 아래 12/08 최신 정책 적용; 명시적 하향 상한이 있으면 그 값을 사용한다.
- 최초 ALLOW 비율은 오거절률이 아니다. 팀이 사전에 읽고 기대값을 승인한 합성 OPEN 8건(정상 4, 의미 위반 4)을 별도 `fixtures/verification/security/public-text-review-corpus.json`에 둔다. 기존 독립 금융 기대값은 변경하지 않았다. 검토자에 한 번씩만 보내는 별도 실행 메서드 `approvedPublicTextReviewCorpus`는 기존 프로젝트 자료/모델/키/격리 DB 및 활성화 승인에 더해 `PAYDAY_APPROVED_PUBLIC_TEXT_REVIEW_CORPUS=true` 실행 승인 필요. OPENAI는 `PAYDAY_LIVE_AI_REVIEW_CORPUS_MAX_CALLS=8` 명시, Gemini는 미설정 시 자동 8회. P01과 분리하여 정확한 메서드 필터로 실행, 일반 CI는 두 실제 모델 검증 모두 미실행. 실제 반복 수/총합 비용과 모델 상향은 별도 승인. 승인받지 않으면 플래그 설정 금지.
- Windows 승인 후 실행(기존 격리 환경·승인 키/플래그 유지): ` .\\gradlew.bat test --tests '*ApprovedLiveModelPostgresIntegrationTest.approvedP01ModelWorkflow' --rerun-tasks --no-daemon ` 및 별도 ` .\\gradlew.bat test --tests '*ApprovedLiveModelPostgresIntegrationTest.approvedPublicTextReviewCorpus' --rerun-tasks --no-daemon `. 각 결과 XML 보존. LIVE_REVIEW_CORPUS_SUMMARY에서 falseReject/expectedAllow, falseAllow/expectedReject, errors를 분리. 오류가 있으면 완전한 판정 결과가 아니므로 별도 표시. 8건만으로 실제 전체 오거절률/안전성을 단정하지 않는다. 실제 P01 생성 문장은 승인된 격리 검증에서 팀이 근거와 원문을 직접 검토하고 정상/위반 여부와 오판 여부만 기록(원문·고객 자료·ID/키 로그 금지). 모델 바꾸기·추가 호출·병렬화/대기 정책은 수락률 및 READY 시간과 비용을 본 뒤 팀 결정.


## 12/08 #150 최신 통합 검증 (Draft)
최신 develop의 호출 제한·PLAN 교정·최소 원금·실제 모델 리포트 경계를 보존한다. 이전 공개 표현 정책의 임시 세션은 presentationPolicy 표지가 없으므로 재분석이 필요하고 이전 작업의 결과 저장을 차단한다. 별도 의미 검토도 공급자 동시 호출 상한 및 대기 후 작업권 재검사를 적용한다. 실제 모델 검증 범위와 호출량은 LIVE_AI_REPORT.md 참조. 등록표 잠금 유지, 새 계약의 승인·실제 검증 전 배포 금지.

### 12/08 OPEN 실호출 실패 대응 (#150 Draft)

### 실모델 OPEN 통과율 교정 (2026-12-10)
GPT 실호출에서 `TEXT_BOUNDARY` 및 설명 스키마/의미 거절이 반복되어, 서버 설명 검산 중 자연어 과잉 거절 기준을 완화했다. 장점·감수할 점 배열은 근거를 억지로 만들지 않도록 비울 수 있고, 같은 후보의 서로 다른 설명 종류에 있는 fact를 인용할 수 있다. 숫자·비율은 참조 fact의 kind/claim 종류와 무관하게 같은 후보 검산 카탈로그에 있어야 한다. 다른 후보·미확인 fact ID/수치, 잘못된 plan_ref, 350자 초과, 구체적인 선택 배정 근거 누락, 개인정보·제어문자·HTML/지시문 주입 차단은 유지한다. 배분안 금융 검증, 최소 원금, 필수 배정, 권한·작업권·버전, READY 저장 및 호출 상한도 유지한다. 공개 문구 의미 검토는 별도 기준이며 통과가 보장되지 않는다. 완화는 금융 검산 기준을 바꾸지 않지만 설명의 섹션별 정합성 판별은 약해진다. 실모델 재검증 전에는 READY 성공이나 배포 가능으로 판정하지 않는다.

실제 모델의 문장과 추가 질문은 승인된 격리 P01 실모델 테스트에서 자동 추적한다. 기존 `PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER` 및 `PAYDAY_LIVE_AI_REPORT_SHA` 승인을 그대로 사용하며 별도 출력 기록 설정은 필요 없다. 응답 원문과 고객에게 실제 표시된 질문/선택지/합성 테스트 답변을 JSONL로 `build/live-ai-output-traces/` 아래 저장하고, 프롬프트·요청 입력은 이 JSONL에 기록하지 않는다. 추적은 로컬/비CI·합성 P01·프로젝트 입력 승인·같은 공급자 승인과 함께 동작한다. 파일은 테스트 실행자 로컬에 남으므로 검토 후 삭제한다. API/DB 비밀키는 알려진 값을 마스킹한다. 실행이 끝나면 로그의 `LIVE_AI_OUTPUT_TRACE file=...` 경로에서 문장과 질문을 확인한다. 파일에는 모델 생성 내용이 있으므로 이슈·공유 로그에 첨부하지 않는다. 추적은 기존 승인된 실모델 테스트 호출에만 붙으며 공급자별 상한·승인 절차는 그대로 적용된다.

이어진 실모델 FULL은 PREPARE 단계의 `CATEGORY`/`EVIDENCE` 거절로 OPEN 이전에 종료됐다. 그 거절 때마다 원문이나 금액 대신 서버가 분류한 고정 이유 코드에 맞는 제한 교정 한 줄을 다음 요청에 붙인다. 옵션의 category/account/day/evidence를 서버 options에서 복사하도록 명료화하며, 옵션 매칭·원금·필수 배정·금융 계산의 검증 기준은 낮추지 않는다. 재검증 전 결과는 여전히 FAIL이다.

12/10 시연 안정화 조정: PLAN/QUESTION 의미 거절을 역할·단계별 최초 포함 최대 5회(자동 교정 최대 4회)까지 허용한다. 추가 호출이 발생할 수 있으므로 실제 모델은 사전에 승인된 공급자 호출 상한을 계속 적용하며, 검산 실패 후보는 계속 차단한다. 11/25 P01 실제 검증은 변경 커밋에서 별도로 측정한다.

동일 변경에서 PREPARE wire 응답 계약 오류의 형식 교정을 2회에서 3회로 늘리고, 고정 JSON 구조·허용 category를 명시한다. 반복·의미 교정은 해당 공급자별 실호출 상한에 포함된다. 금융 검증 오류의 수락으로 전환하지 않는다.

### 12/08 OPEN 예상 구성 및 실제 배정 근거 보완 (#150 Draft)
격리 실호출에서 첫 발표의 실행 의미 검토와 후속 설명 검증이 실패했다. 실제 직접 배정에 존재하는 목적만 감수할 점의 근거로 만들고, 예수금 반영 예상 구성은 거래가 완료되지 않은 가정임을 명시한다. OPEN 부록에서 현행 출력 계약의 우선순위 및 실행 전 계획 표현을 보완한다. 팀 원문, 수치 산식, JSON Schema, 검증 강도, 호출 상한, API/DB 구조 및 운영 잠금 불변. 확인되지 않은 두 번째 거절 상세는 추정하지 않으며 실모델 재검증은 별도 승인 후 진행한다. 합성 회귀 테스트 추가; 기존 실호출 실패를 PASS로 간주하지 않는다.

### 12/08 선택 원금 근거 누락 교정 (#150 Draft)
OPEN 교정 응답에서 검산된 선택 원금을 생활비와 함께 설명했지만 해당 claim의 참조 사실에 전체 원금이 없어 명시적 금액 검증이 거절할 수 있음을 확인했다. 공개 카드의 기존 검산 합계를 원금 전제 사실에 포함하고 행 배정 합계와 대조한다. 참조하지 않은 금액, 잘못된 원금, 전체 원금만 인용한 선택 이유는 계속 거절한다. 팀 원문·JSON Schema·금융 산식·의미 검토·호출 상한·API/DB 구조 및 운영 잠금 불변. 실제 응답 원문은 저장하지 않으며 합성 회귀로 재현한다. 실제 재검증 및 최종 활성화는 별도 승인 필요.

## 12/08 공급자별 로컬 실호출 정책 (최신, #150 Draft)
사용자 결정: 팀에서 승인한 합성 입력 및 검증 범위의 Gemini 무료 티어 개발 반복은 호출 비용의 회차별 재승인을 생략하고, 유료 GPT(OpenAI)는 기존 명시적 승인 상한을 유지한다. 실제 무료 티어 여부/쿼터는 실행자 확인 사항이며 코드는 과금 여부를 판별하지 않는다. 신규 계약/입력 전송 범위, 공급자 전환, 원문 보관, 후속 검증 및 DB 커밋, 최종 운영 활성화의 승인 경계는 기존과 동일하다. `LiveAiCallPolicy`가 로컬 하네스의 실행당 상한을 적용한다. Gemini READY/ORIGINAL_EXECUTION 기본 40, FULL 기본 80, COMPARE_FIXTURE 2; 허용 명시값은 각각 10~40, 36~80, 2. OpenAI는 환경변수 `PAYDAY_LIVE_AI_MAX_CALLS` 필수 및 각각 10~40, 36~40, 2. 보안 corpus는 고정 8건으로 Gemini 자동, OpenAI `PAYDAY_LIVE_AI_REVIEW_CORPUS_MAX_CALLS=8` 명시. 일반 CI 실제 호출 금지, SDK retry 0, 단계별 교정 한도와 동시성·금융 검산·의미 판정 불변. 기존 최대 40은 유료 OpenAI 및 Gemini READY/ORIGINAL_EXECUTION에 적용하며 Gemini FULL에 한해서 기본 안전 상한 80으로 분리한다. 이전 실호출 결과/비용 승인 기록은 당시 이력이며 새 코드의 통과 증거가 아니다. 운영 시연 GPT 비용 관리/실제 지출 하드캡은 별도 #120 / PR #190과 검토한다. 이 변경은 운영 WAS·DB·REST·프롬프트·등록표를 변경하지 않는다.

## 12/08 공개 자연어 안정성 후속 (#150 Draft)
417a568의 격리 활성화 819ebae: 사용자 제공 14:05 SECURITY 8/8 정상(오거절·오수락·오류 0); 14:18 FULL 13회, 푸딩/위비 OPEN ALLOW, 두지 CANDIDATE_EXPLANATION 및 EXECUTION 거절, READY 미도달, 후속 NOT_RUN, DB 롤백 확인. 이전 503 보안 검증 7/8은 별도 실패 이력이다. 원문·ID는 저장하지 않는다. 보안 검토 성공은 당시 프롬프트/커밋에 한정된다.
새 후보 카탈로그에는 미실행 상태 및 예정 유지/직접 선택 효과의 source_scope를 투영한다. 직접 상환/납입/예수금 재원의 정성 장점은 실제 배정만 근거로 하고 기존 금융 효과·수익·원금 계산을 만들거나 보장하지 않는다. Java 설명 실패는 고정 enum의 상세 사유로 구분하고 이전 출력/식별자/금융값 없이 누적 고정 교정만 제공한다. 공개 자연어(OPEN/CHALLENGE/REPLY/검토 대상 COMPARE) 생성은 최초 포함 최대 3회, ANALYZE/PREPARE 등 기존 금융 단계 2회 유지. 알려진 일시적 공급자 장애의 생성 재전송은 단계당 최대 1회(총 생성 상한에 포함), 의미 검토 재전송도 단계당 최대 1회(동일 검증 입력, 새 review_id, 동일 lease/승인 검사, 슬롯 해제 후 지연). 명시적 의미 거절은 재검토 우회 금지, 필터/거부·영구 오류·잘못된 검토 응답은 기존 안전 종료. 최대 공개 단계 전송은 생성 3+검토 3+일시 검토 재전송 1=7회; 실제 총 호출 상한은 기존 공급자별 하네스 정책 별도 적용. 정상 최소 36회는 불변이며 시연 지연/비용은 실측 필요. 기존 OPEN 필수 성공, 후속의 명시적 서버 안내/설명 없음 경로는 유지하며 잘못된 발언을 공개하지 않는다. 변경 계약의 실제 AI 결과 및 보안·FULL 재검증은 NOT_RUN, 등록표 잠금 유지. 필요시 독립 OPEN 집중 하네스는 별도 검토한다.

### f0f1023 리뷰 후속 — 호출 경계·시간·문장 품질
- 공개 단계 최대 7회 전송, ANALYZE 및 푸딩/위비/두지 PREPARE의 Gateway 2회 제한을 각각 명시 회귀로 확인한다. 이는 한 wire 호출의 제한이며 PREPARE PLAN/QUESTION 의미 교정(최대 3회), CALC 및 질문 재개는 별도다. 검토 일시 장애 후 작업권 상실 시 추가 전송 금지도 확인한다.
- FULL에서 `AI_STAGE_TIMING`(role/stage, WIRE_ACCEPTED/NOT_ACCEPTED, 실제 생성·검토 전송 수, 단계 elapsedMillis, 최대 슬롯 대기 maxQueueMillis, 콜백 경계 최대 간격 maxCheckGapMillis) 및 `LIVE_CALL_TIMING`(생성/검토별 반환·실패 소요시간), 기존 `LIVE_OPEN_SUMMARY`/ `LIVE_P01`을 모두 보존한다. 단계 시간은 Gateway의 wire 처리 경계이며 별도의 DB 투영·저장/FE 시간은 제외한다. 모델/금융 원문·ID·예외 본문은 이 측정에 포함하지 않는다. 리뷰의 180초 작업권 TTL, 65초 슬롯 대기, 60초 SDK 제한을 구분한다. 운영의 분석/수정은 공급자 전송 직전 작업권 갱신 및 검토 전후 확인, 의견은 opinionWork 갱신을 사용한다. maxCheckGapMillis는 단계 시작/종료를 포함하는 콜백 간격이지 DB 작업권 잔여 시간/실제 만료 여부의 증거가 아니다. P01 동기 롤백 하네스의 최초 분석은 실제 병렬 DB 작업권 경합을 재현하지 않으며 체크포인트 중심으로 검사한다. DEV의 비동기 경합·실제 갱신 간격/만료 검증은 별도이며 이를 위해 TTL/timeout/동시성 제한을 사전 변경하지 않는다.
- `LIVE_OPEN_QUALITY`는 검토 수락된 실제 OPEN의 직접 장점 근거 가용/인용 수, 예정 유지 장점 인용 수, final_reason의 직접 선택 관련 인용 수만 기록한다. DIRECT_PLANNED의 금액은 원천 검산 배정 금액으로 구체 이유 조건을 충족할 수 있도록 한 의도된 설계다. 인용 수가 많다고 설명 품질 PASS는 아니다. 팀 담당자가 로컬 원문 보고서에서 역할별 고유 전략·실제 선택 이유·공통 효과의 귀속·조건 유지·캐릭터 말투를 검토하여 PASS/FAIL 및 개선 사유만 기록하고, 근거가 없는 공통 효과 강제·서버 문장 대체·실행/수익 보장은 허용하지 않는다.
- f0f1023의 이전 819ebae SECURITY 8/8은 회귀 참고 이력만 유지. 새 프롬프트를 포함한 최종 동일 SHA의 승인된 격리 빌드로 SECURITY 8건과 FULL을 독립 수행하고 결과/시간/품질을 확인하기 전 일반 운영 활성화 금지. 이번 변경은 측정/회귀에 한정하며 실제 모델 호출 및 품질 확인은 NOT_RUN이다.

### OpenAI 모델 비교 및 전환 (#120)

[GPT/Gemini 시연 전환](GPT_DEMO_SWITCH.md)을 참고한다. 비기밀 smoke와 실제 P01 하네스 모두 `OPENAI_REASONING_EFFORT`(공란/low/medium/high)를 공유하며 `PUBLIC_LLM_SMOKE` 및 `LIVE_P01`의 지정 수준, 호출별 `LIVE_USAGE`/소요시간·토큰을 비교한다. 공란은 provider-default, Gemini는 not-applicable로 표시한다. 공급자별 승인·등록표 잠금·SDK 60초/0회 재시도·호출 상한 유지. 실제 계정/키/최종 SHA 검증 전 NOT_RUN.


### 12/08 공급자 장애 복구 및 GPT 통합 검증
141545d의 격리 활성화 aba3b06에서 SECURITY 8/8(14:55, 오거절/오수락/오류 0), FULL 10회(4회 HTTP 503, 14:57). 공통/세 PREPARE 및 푸딩 OPEN 수락, 위비 OPEN 연속 503에서 NOT_READY, 두지/후속 NOT_RUN. DB 초기 상태 복원 확인. 단계 최대 18.439초, 슬롯 대기 2.398초, 콜백 경계 최대 13.801초(실제 운영 작업권 검증 아님). 실패를 통과로 변경하지 않는다.
- 공급자 일시 장애의 안전한 내부 분류를 유지하고 분석은 기존 FAILED/새 접수 키 재시도로 같은 후보·발표 체크포인트를 보존한다. 프론트 기존 분석 다시 시도 버튼/요청 계약 유지. 일시 장애 의견은 AI 의견 미생성을 완료로 저장하지 않고 해당 조합만 FAILED로 표시하여 재요청 가능하게 한다. 성공 반박은 보존. 다른 예상 오류의 명시적 서버 안내 및 비교의 검산 preview/aiExplanation null 경로는 기존 정책 유지. 운영 자동 재호출 상한·금융 검산·작업권·세션 만료·데이터 버전·수정/실행 정책 변경 없음.
- 승인된 롤백 실호출 하네스는 READY 전에 알려진 일시 공급자 장애로 종료되면 같은 run에서 새 작업권을 한 번만 요청해 고객의 명시적 재시도를 재현한다. 이전 실패/호출 수/저장 후보·발표를 기록(LIVE_RECOVERY, explicitRecoveries), 안전 상한 초기화 금지. 두 번째 장애·의미 거절·영구 오류·READY 이후 후속 실패·커밋형은 기존 실패를 유지한다. 전체 통과 시에도 첫 시도 실패와 복구 성공을 구분한다.
- #190 공급자/추론 설정과 회귀를 #150 최종 후보에 결합한다. 두 PR을 순차적으로 활성화 잠금 상태에서 배포하지 않는다. OPENAI 공급자 입력/비용/원문 보관/후속 승인 및 별도 격리 등록표와 최종 CI가 필요하다. 일반 registry는 false, OpenAI 운영 모델 등록은 담당자 결정 전 비어 있음. OPENAI FULL 최대 40 + SECURITY 8(별도 비기밀 연결 확인 1회 승인 시 총 49). 호출수는 금액 보장이 아니다. 실제 모델 계정 권한·단가/사용량·비용/품질/지연 검토 및 DEV/FE 확인 전 운영 활성화 금지. 변경 계약의 실호출 NOT_RUN.

### 12/10 시연 임시 OPEN 대체 경로 (Draft)
후보 금융 검산을 통과한 뒤 OPEN 호출에서만 적용한다. FILTERED/REFUSED, 빈 응답·응답/설명 검증의 제한 재시도 소진, 재시도 후 생성 또는 공개 문구 검토 공급자 장애, OPEN 생성·검토 호출의 명시적 `AI_BUDGET_EXHAUSTED`는 후보의 검산 사실 카탈로그를 이용한 결정론적 발표로 대체하고 `SERVER_VERIFIED_FALLBACK`을 남긴다. 새 모델 호출 없이 동일 OPEN 계약과 Java 설명 검증을 거친다. 분석 접수 예산이 후보 준비 전에 소진된 경우, 예산 장부 불가(`AI_BUDGET_UNAVAILABLE`), AI 비활성·접근 거부·영구 인증 오류, 작업권/자료 버전 만료, 미확인 금융 조건·PLAN/계산 검증 실패에는 적용하지 않는다. 이 임시 경로는 실 GPT 통과·금융 결과 검증·대시보드 성공을 보증하지 않는다. 사용자에게 보이는 표지 제거 후속: [backend #230](https://github.com/won-payday/backend/issues/230).
