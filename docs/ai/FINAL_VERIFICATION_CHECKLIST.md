# #58 / #68 최종 검증 준비 — 2026-12-07

## 범위와 기준

- 시작 develop `755cef8bdf8dd055f3b61000c70109ffcbd2b51f`, #142(만료 견적) 병합 상태. #143 금융 효과, #146 후보 설명 및 #136/#137의 최종 계약은 이 작업에 포함하지 않는다.
- 단계별 기능 명세 F11~F25의 선택 원금, 필수 KEEP, 질문·회의·수정·승인·실행·조회와 저장 경계 및 [통합 정책](../api/POLICY_INTEGRATION.md)을 대조했다. 최신 HTML/ZIP 원문 및 별도 금융 데이터 수집 근거는 이번 준비에서 재확보하지 못했다. 승인되지 않은 신규 독립 기대값을 만들지 않는다.
- [기존 58건 매핑](VERIFICATION_RUNBOOK.md#1-기존-58건-테스트-매핑-소스-대조)의 원본 58개 입력/기대값 ID가 각각 중복 없이 일치함을 확인했다. 아래 변경은 기존 매핑의 **차이와 남은 범위**이며 전수 실행 결과가 아니다. 과거 매핑의 모든 메서드 구현을 새로 전수 감사한 것으로 표시하지 않는다.
- 금융 기대값/Seed/운영 코드/REST/물리 DB/프롬프트/CI 호출 정책은 불변. 실호출 승인·DEV/FE 검증·머지와 이슈 종료는 별도.

## 1. 기존 매핑 보완 및 추가 회귀

| ID | 이번 작업 | 남은 조건 | 실행 |
| --- | --- | --- | --- |
| 58개 ID | IndependentPlanBudgetTest.originalFixtureIdsAreComplete: 정확한 원본 ID 집합, 일대일 입력·기대값, 기대값 비전송 표지 | 금융 수치의 실제 검증은 각 사례 별도 | NOT_RUN |
| A03 | IndependentPlanBudgetTest.independentlyRejectsOverAllocation: 100만원 원금에 80+40만원, 합법 항목의 합계 초과를 BUDGET 거절. 정상 대조 포함 | 전체 실제 모델/후보 공개 검증 | NOT_RUN |
| A06 | 같은 테스트에서 70+70만원 요청, 원금 100만원 초과 차단 | 실제 역할 간 재분석/조정 및 후보 공개 통합 | NOT_RUN |
| C03 | DebtRepaymentCalculatorTest.independentEditedPrincipalRequiresNewQuote: Q001 100만원 → Q003 50만원/변경일; 이전 견적만 있으면 MISSING, 현재 실행 불가 | 실제 재분석/수정 설명, API-20/29 | NOT_RUN |
| D01 | V5DebtProjectionTest.independentAppliedTermsAreNotReplacedByLatest: T-V1 적용 약정 2.5%, 최신 T-V2 3.2% 선배치; 적용 가명과 금리 일치 | 실제 상품 master/계약 적재 및 DB 조회 연결 | NOT_RUN |
| P01-EXEC | AppliedPlanReadServiceTest.independentPartialExecutionMatchesRemaining: 원본 60/40/20만원을 실제 pending/calendar 조회에 대조, 중복/불일치 차단. 기존 10/4/6만원 합성 테스트 보존 | 실제 모의 부분 실행→원천 갱신 | NOT_RUN |
| #68 개인 답변 | V5InputProjectionTest.privateAnswerScopeCannotBeForged: 타 역할/타 세션/구버전·공통 위조/소유자 없는 개인 답변 차단 | 실제 모델 공개 설명/회의·수정 계약 | NOT_RUN |

D01의 원본 ID는 DB 숫자 ID로 합성 연결한다. 대출 projection의 고객 적용 약정 검증이지 실제 계약 수집/저장 검증 전체가 아니다. A06/C03은 일부 조건만 직접 연결한다. 원본 기대값을 수정하지 않았다.

## 2. 미매핑/구정책 사례의 처리

| ID | 확인 범위 / 다음 작업 |
| --- | --- |
| D05, D09 | 수집 원천의 단축·표준 코드, 기준일, 오매핑 차단. 실제 API 수집 원본/매핑 자료 확보 후 독립 비교. 런타임 모의 마이데이터 조회를 수집 API 성공으로 간주하지 않는다. |
| D06 | FinancialLookupStatusTest.distinguishesStatus가 런타임 성공 0건/실패 구분을 검증. 원본 수집 API err_cd 000/401의 NOT_FOUND/ERROR 변환은 별도 미검증. |
| D12, D13 | 금융회사 코드의 앞자리 0 보존, 동일 상품과 정액/자유 옵션 분리. 수집/적재 경로 및 원본 자료 확인 필요. |
| D14, D15 | 공시 %→소수 금리, 원본 null과 약정 한도 분리. 실제 수집 원문/정규화 검증 필요; 런타임 값으로 원본 기대값을 역작성하지 않는다. |
| D16 | FinancialDataQueryService.read가 저장된 상품 약정/상품 repository를 사용함을 소스 대조. 전체 런타임 외부 상품 호출 0회는 별도 경계 검증 필요. |
| C08 | 이전 ABC 비교 기간/절사 정책. 원본 보존; 최신 금융 효과(#134)의 같은 기간·세금·조건 검산과 구분한다. |
| I01, I03, C11, P01-RATIO, C12, C05 | 과거 비중/배분 정책의 관련 검증은 이력이다. 최신 구성 점수 및 선택 원금 정책의 통과 근거로 대체하지 않는다. |

## 3. 최신 기능별 체크리스트 (실행 전 상태 NOT_RUN)

| 검증 | 대상·기준 | 기록할 증거 |
| --- | --- | --- |
| 금융 준비 | P01~P05 selected-principal-expected.json, 선택 원금/필수 자동납입·증권 정기이체·카드·약정·미배분/만기금/기존 재원 제외 | MockMydataPostgresIntegrationTest 실제 XML과 각 사례 기대/실제 |
| 질문·재개 | #109 평균/최대/SKIP, 역할 선호 및 공통 버전, #141 만료 경계 | API-15~18, 기존 통합 테스트 XML, 현재 자료/견적 TTL |
| 후보·효과 | #143 검산된 행 효과/구성 점수, 조건/세전·세후·미확인·비교 기간 구분 | #143 head에서 승인된 P01 실제 모델 → READY·API-16/18 및 수정 비교; 최종 SHA 재검증 |
| 공개 설명 | #135~#137 최종 합의된 계약에 대해 원금/권한 불변, 가짜 수치/근거·비밀/개인정보·주입 차단, 90/120자와 정확한 참조 | 정상·부정 테스트, 실제 모델 및 FE 표시. 변경 중인 계약을 임의 확정하지 않는다. |
| 승인/실행 | 적금·대출 직접 실행 성공, KEEP 실행 금지, 원금/실제 출금·견적 확인, 중복/부분 성공/회복 및 조회 | 격리 모의 실행 API-19/20/30/27/21/29/22/23/24/25/26 |
| 보안 | 기존 SEC-01~03, 다른 고객/자료 버전·작업권·만료, 공개 설명 주입, 비공개 원문·오류 로그·근거 위조 | 금융 PASS와 보안 차단/가용성 실패를 구분 |
| 운영 | #120·#70·frontend#28: 동일 최종 SHA/날짜 초기 archive, 실제 DEV/FE/모델 설정·키/비용, 정상·오류·복구·OFF | health, 요청 ID가 아닌 안전한 테스트 ID, XML/CI, 실제 배포 증거 |

## 4. 실행 순서

**지금:** 격리 단위 테스트/CI → 현행 PostgreSQL 회귀(공유 DB 금지). Windows:

```powershell
.\gradlew.bat test --tests '*IndependentPlanBudgetTest' --tests '*DebtRepaymentCalculatorTest' --tests '*V5DebtProjectionTest' --tests '*AppliedPlanReadServiceTest' --tests '*V5InputProjectionTest' --no-daemon
.\gradlew.bat build --no-daemon
```

위 명령은 일반 단위/빌드 검증이다. 환경 플래그가 없으면 PostgreSQL 통합 테스트가 skip되므로 금융 준비 PASS의 증거로 사용할 수 없다.

**격리 PostgreSQL 금융·보안 회귀:** [JPA Seed 검증 workflow](../../.github/workflows/jpa-review.yml)의 PR 실행 또는 해당 workflow가 지원하는 실행 경로를 사용한다. 대상 PR 최신 head/실제 checkout SHA와 실행 번호를 기록한다. workflow가 별도 PostgreSQL 17의 `payday_seed_review`에 Hibernate 스키마, 제약 보완, 합성 Seed 적재 및 선행 검증을 완료한 뒤 **세 기관 동의·조회·자산 모의 API 검증** 단계에서 `PAYDAY_MYDATA_INTEGRATION_TEST=true`를 설정해 `./gradlew test --no-daemon --tests '*MockMydataPostgresIntegrationTest'`를 수행한다. 동일 단계는 `build/test-results/test/TEST-*MockMydataPostgresIntegrationTest.xml`의 testcase 42건(SEC-01 2건 포함), failure/error/skipped 0건을 강제한다(현재 workflow 기준; 최신 대상 SHA의 계약을 확인하며 필수 사례 수를 낮추지 않는다). 이어지는 원본 Seed 검증과 전체 job 결과도 확인한다. [PR #148 검사 결과](https://github.com/won-payday/backend/pull/148/checks)에서 해당 단계·실행 번호·결과를 확인한다. 현재 workflow는 해당 XML을 별도 artifact로 업로드하지 않으므로 CI 단계 성공은 XML 단언 성공의 증거이지 원본 XML을 직접 확보한 결과는 아니다.

로컬에서는 동일 workflow의 스키마·제약·Seed 준비 절차를 **별도 격리 DB에서만** 완료하고 `PAYDAY_JPA_TEST_DB_URL`, `PAYDAY_JPA_TEST_DB_USERNAME`, `PAYDAY_JPA_TEST_DB_PASSWORD`를 승인된 비밀 주입 경로로 설정한다. 접속 대상이 `payday_seed_review`인 별도 격리 인스턴스인지 확인한 후 Windows에서 실행한다.

```powershell
$env:PAYDAY_MYDATA_INTEGRATION_TEST = "true"
try {
    .\gradlew.bat test --no-daemon --rerun-tasks --tests '*MockMydataPostgresIntegrationTest'
    if ($LASTEXITCODE -ne 0) { throw "PostgreSQL 통합 테스트 실패" }
    $files = @(Get-ChildItem build/test-results/test -Filter 'TEST-*MockMydataPostgresIntegrationTest.xml')
    if ($files.Count -ne 1) { throw "통합 테스트 XML 누락 또는 중복" }
    [xml]$result = Get-Content -Raw $files[0].FullName
    $cases = @($result.testsuite.testcase)
    if ($cases.Count -ne 42 -or @($cases | Where-Object { $_.failure -or $_.error -or $_.skipped }).Count -ne 0) {
        throw "필수 42건 실행/성공 미충족"
    }
    # 다음 Gradle 실행 전에 XML을 승인된 격리 검증 기록 위치에 보존한다.
} finally {
    Remove-Item Env:PAYDAY_MYDATA_INTEGRATION_TEST -ErrorAction SilentlyContinue
}
```

실패·누락·skip을 통과로 기록하지 않는다. 원본 XML은 승인된 내부 위치에서만 보존하고, 공유 보고에는 검증 ID/실행 건수/결과만 기록한다. CI의 기본 공급자는 OFF. 일반 CI에 실제 키/실호출 승인 플래그를 설정하지 않는다. 기존 DB 검증 workflow의 필수 사례 수를 임의로 수정하지 않는다.

**#143 머지 전:** 팀이 승인한 격리 테스트 대상 SHA로 P01 정상 사례를 검증한다. 기존 JUnit 하네스는 READY까지 확인하지만 새로운 공개 효과/점수 및 수정 미리보기의 모든 결과를 자동 단언하지는 않는다. 실제 API 확인 또는 전용 회귀를 #143에서 추가로 수행한다. #135~#137의 최종 검증을 대신하지 않는다.

**최종 SHA 확정 후:** [실호출 가이드](VERIFICATION_RUNBOOK.md#3-실제-모델-검증-승인-전-not_run)의 승인된 격리 초기 DB·모델·전송 범위·비용/호출 상한을 사용한다. `ApprovedLiveModelPostgresIntegrationTest`는 AVERAGE/MAXIMUM/SKIP × BASELINE/INJECTED 각각 독립 실행하며 결과 XML이 덮어써지기 전에 별도 보존한다. 11/25 HISTORICAL_REPLAY와 실제 날짜 ACTUAL_DAY를 구분한다. 팀 승인 없이 승인 플래그 설정·전송·비용 발생을 하지 않는다. 실제 DEV와 고객 자료 사용 금지.

- 동일 SHA·원천 날짜·모델·등록표/프롬프트 버전·실행 시각·모드·반복 번호·사용량/소요시간·기대/실제·PASS/FAIL/NOT_RUN 기록. 누락 사용량 UNKNOWN. 민감정보/키/원문/내부 식별자 기록 금지.
- 실제 모델이 잘못된 후보를 생성했지만 서버가 차단하면 보안 경계와 분석 가용성 결과를 분리한다.
- 기존 6개 조합 성공은 다른 SHA의 이력. 최종 SHA의 성공으로 합산하지 않는다.
- 신규 코드와 실제 실행 증거를 확인하기 전 #58/#68 종료 금지. 일반 서비스 활성화 승인·FE/DEV는 별도.

## 5. #58 전문 금융 검산 보완 (12/07, develop 120a9e3 기준)

최종 촬영 SHA 확정과 별개로 현재 승인된 금융 계약의 격리 회귀를 보강한다. 최신 #152 선택 원금 fixture 및 날짜별 독립 정적 검산 보고서의 기존 값 그대로 사용하며, 12/03 이전 원금·58건 역사 fixture, 팀 원문, 운영 계산은 변경하지 않는다. P02~P05의 별도 신규 수정 원천이나 팀 검산표가 갱신되면 해당 승인 자료를 별도 대조해야 한다. #150 미병합 자연어 계약, 외부 모델, 보안, 실제 FE/DEV 인수는 #120/#68/#161의 별도 범위다.

| 사례 | 원금/금융 기대값 및 증거 | 실행 상태 |
| --- | --- | --- |
| 날짜별 P01~P05 | `selected-principal-remaining-expected.json` 및 `docs/seed/v2.1/demo-date/verification.json`의 각 persona별 입금/상한/필수/여유; 실제 세 기관 조회·온보딩·API-13 기본/권장 조회·반복 무쓰기·금융 준비 및 다음 급여일까지 대조. 기존 P03 검증을 전원으로 확대. 권장 여부는 팀 확정 전 잠정 20만원 기준과 독립 여유금으로 대조하며, 확정 기준 변경 시 기대값도 함께 검토한다. | NOT_RUN (새 SHA CI 확인) |
| P01-PARTIAL | 기존 boundary: 300만원 선택, 필수 205만원, 여유 95만원, 보유 급여 미배분 10만원. 세 후보 합계→수정 미리보기→적용→동일 재전송·DB 스냅샷/계획 상세 재조회. 입금 320만원 유지. 20만원으로 재계산하지 않음. | NOT_RUN |
| S13 날짜별 우대 | 기존 독립 Decimal 보고서의 freeConditionalBonusIncrementKrw를 세 VALID 카드의 30만원 KEEP 우대 효과와 직접 대조. 원본 S13 3,904원은 역사 원천 별도. | NOT_RUN |
| 기존 평균/최대/SKIP·정확/1원 부족·미연결·CALC·만기 제외·중복/만료/부분 실행 | 기존 MockMydataPostgresIntegrationTest 및 DemoDatePostgresIntegrationTest와 일반 검산 단위 테스트 보존. 질문 독립 기대값의 PENDING_TEAM_INDEPENDENT_REVIEW 표지 유지. | 최종 SHA 재실행 대기 |

기존 날짜별 CI 5개 matrix, 각 6개 테스트(전원 조회 1건 포함), 원본 JPA 격리 HTTP 42개(기존 41 + 부분 적용 1) 필수. 모든 기존 테스트 및 skip/error 차단 유지. CI 성공은 합성 모델·실제 격리 PostgreSQL/HTTP의 증거이며 외부 Gemini/공유 DEV/실제 촬영 인수를 의미하지 않는다. 날짜별 `FINANCE_CHECK`는 합성 persona ID와 독립 기대값 일치 후 금액만 출력하는 테스트 표준출력이다. 현행 Gradle/CI는 이 표준출력을 로그에 표시하거나 테스트 XML을 artifact로 보존하지 않으므로 CI 증거는 날짜별 각 6건 실행 및 failure/error/skipped 0건을 강제하는 검증 단계의 성공으로 갈음한다. 이를 개별 `FINANCE_CHECK` 집계 또는 원본 XML을 직접 확보한 결과로 기록하지 않는다. #161에 실제 검증 SHA와 실행 링크, 미해결 항목을 전달한다.
