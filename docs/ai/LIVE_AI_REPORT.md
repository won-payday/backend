# #174 실제 AI 입출력 검증 리포트

기존 ApprovedLiveModelPostgresIntegrationTest를 재사용한다. #150 통합 Draft에서는 별도 공개 의미 검토를 포함하여 검증 계약 및 범위별 최소 호출량을 변경한다. 물리 DB 변경 없음. 원문 저장은 합성 검증 원천에 대해 별도로 승인된 로컬 PC에서만 허용한다. 이전 테스트 XML은 호출량/검산 결과이며 과거 실제 원문을 복원하지 않는다.

## 보고서 범위

- **기본 READY(롤백)**: 실제 세 기관 동의·금융정보 조회, 설정, P01 급여·원금, 공통/역할 질문·답변, 세 VALID 후보·첫 발표. 기존 demo-v1 계약의 서버 검증이며 네 약관/실제 FE·DEV 검증은 아님.
- **후속(롤백)**: 별도 승인으로 고객 요청형 의견 여섯 방향(12개 발언) 및 동일 요청 멱등성·고정 후보 불변·실제 모델 선택/서버 대체 출처, 실제 금액 변경 비교·Java 재검산·적용·승인·KEEP 실행 차단·NOW 실행 전 확인 및 계획/대시보드/캘린더. 테스트가 여섯 조합을 요청하며 운영 고정 회의를 만들지 않는다.
- 실제 모델 후보 중 추가 현금과 NOW 증권 입금(2원 이상)이 함께 있는 안을 선택하고 증권 입금에서 최대 10만원(최소 입금 1원 보존)을 추가 현금으로 옮긴다. 원금/필수 항목 보존·두 행 증감·수정안 실제 적용을 검증한다. 이는 시험 선택이며 추천 금액이 아니다. 적격 후보가 없으면 실제 변경 비교를 NOT_RUN, 서버가 수정안을 차단하거나 작업에 실패하면 FAIL로 기록하고, 실제 VALID 원안 중 당일 NOW 증권 입금이 있는 안을 우선 선택하여 CANDIDATE 적용·승인·KEEP 차단·가능한 NOW 실행 전 확인·대시보드/캘린더 검증을 계속한다. 현행 API는 없는 행 추가나 원금 미배분을 허용하지 않으므로 없는 추가 현금 행을 만들거나 무변경 비교를 실제 변경 PASS로 처리하지 않는다. Java 재검산을 통과한 유효한 executable 미리보기와 previewId가 있을 때 PREVIEW를 적용한다. AI 비교 설명이 서버 대체된 경우에도 유효한 미리보기의 롤백 적용·승인 경로는 검증하되 실제 모델 검증 FAIL로 기록하고 커밋은 금지한다.
- 각 실제 LlmClient 전송 시도의 System/User/반환 원문 및 공급자 반환 토큰/종료/시간을 별도 카드로 기록한다(재전송도 별도 카드이나 재시도 원인/순번 표지는 없음). 공급자 반환 카드는 wire 검증 전 결과이며 개별 카드가 wire 검증 성공을 뜻하지 않는다. 실제 wire 통과는 별도 단계 기록과 대조한다. 개별 거절 사유·재시도 여부의 정확한 대응은 HTML만으로 확인할 수 없고 테스트의 안전한 Gateway 오류/검증 로그를 별도 확인한다. 예외 호출은 고정 업무 오류 enum(예: AI_CALL_FAILED, AI_EMPTY_RESPONSE) 또는 고정 TEST_ERROR/UNEXPECTED_RUNTIME 분류만 남기고 공급자 반환 시간·토큰·종료 정보는 UNKNOWN이다. 공급자 HTTP 상세·메시지·스택은 기록하지 않는다. Java 검산과 실제 모델 결과는 분리. 의견은 MODEL_AUTHORED와 서버 안내를 구분하고 API 공개 출처와 저장 출처를 대조한다. 비교는 실제 검토 통과 aiExplanation 존재 및 서버 대체 안내를 검사한다. 정상 COMPLETED 의견은 각 모델 수락 PASS/FAIL 및 6조합 종합을 기록한다. 의견 작업 자체가 COMPLETED에 도달하지 못하면 FAIL 카드를 남기고 구조 검증을 즉시 중단한다. 다른 필수 assertion이나 작업 예외에서도 부분 보고서만 남을 수 있으며 이후 미실행 단계를 PASS로 간주하지 않는다. 서버 대체·호출 부족이나 실제 비교/실행 전 확인 NOT_RUN은 전체 실모델 성공으로 인정하지 않는다. 구조 검증을 통과한 범위에서 가능한 원안/수정안 롤백 검증을 마친 후 종합 JUnit 실패로 기록하며, 어떤 누락·실패도 일회용 DB 커밋으로 진행하지 않는다.
- **당일 커밋형 모의 실행**: 별도 승인된 새 일회용 로컬 review DB(보고서 생성 전에 합성 계정 5개 외 전체 계정 추가 여부 검사)에서만 API-29 확인→API-22 접수→API-23 결과→같은 요청 재전송→은행 잔액 감소/증권 예수금 증가 및 거래 1회·연결·매수 없음·대시보드/캘린더/이력 재조회(이번 실행의 mock_transaction_id로 달력 entryId를 식별하여 정확히 한 건 검증). 선택된 증권 입금 1건만 실행한다. 다른 금융 항목 전체의 모의 실행, 실제 금융거래, FE/DEV, 비동기 분석 경합 검증은 범위 밖이다. REQUIRES_NEW 실행 직전 TestTransaction을 종료/커밋하므로 계정·계획·증빙이 DB에 남는다. 실패하더라도 자동 초기화하지 않으며 다음 실행 전 새 승인된 초기 archive를 별도 일회용 DB에 준비한다. 과거 재현에서는 커밋 금지.

## 독립 집중 검증 범위 (선택)

기본 READY 및 기존 FULL(후속 전체)은 변경하지 않는다. FULL에서 적격 두 행이 없으면 여전히 실제 변경 NOT_RUN 및 전체 실패/커밋 금지다. API-20은 기존 행만 편집하므로 실제 후보에 없는 추가 현금 행을 추가할 수 없다. 이 제약을 운영에서 완화하거나 AI 생성 원안을 조작하지 않는다.

- **ORIGINAL_EXECUTION**: 실제 P01 READY 이후 당일 NOW 증권 입금이 있는 실제 VALID CANDIDATE 원안을 우선 선택하고 적용·승인·KEEP 차단·NOW 실행 전 확인·조회 검증. 의견과 수정 비교는 명시적 범위 밖(NOT_RUN)이며 이전 실행 결과를 합산하여 PASS 처리하지 않는다. 당일 별도 커밋 승인과 신규 일회용 DB 조건, 실제 증권 입금 항목·검산·모든 해당 범위 검증 성공 시에만 API-22/23 커밋 실행한다. 적격 입금 부재, 모델 READY 실패, 적용/승인/실행 확인 실패는 여전히 FAIL/커밋 차단. 이 모드의 PASS는 전체 후속/변경 비교 PASS가 아니다. 10~40회 중 승인된 한도(예시 15회).
- **COMPARE_FIXTURE**: 기존 AnalysisWorkflowTest.revisionRevalidatesWholeAllocationAndKeepsOriginal 독립 합성 1,000원 fixture를 공유한다. 생활비 500원 유지, 추가 현금 200→300원, 증권 입금 300→200원, 두 행 ±100원, 총액 1,000원 불변을 Java 검산하고 실제 common.compare 호출과 서버 대체 여부를 확인한다. 실제 P01 AI 후보를 만들어 넣지 않으며 DB의 금융/세션 쓰기, P01 조회/분석·의견·REST 적용/승인/실행을 하지 않는다. 기존 초기 로컬 review DB 격리 검사는 유지한다. 공급자별 프로젝트 전송/원문 보관/후속 승인 필요, 호출 상한 정확히 2(정상 생성 1회+의미 검토 1회, 교정 여유 없음), 커밋 옵션이 있으면 보고서 생성 전에 거절. 실제 모델 수락이 없으면 FAIL. 이 결과는 합성 변경 비교 경계 검증이며 P01 실제 후보의 변경 비교는 여전히 NOT_RUN일 수 있다.

## 실행 (Windows PowerShell)

[검증 런북](VERIFICATION_RUNBOOK.md)의 기존 승인, 합성 P01~P05 초기 review DB와 날짜, 등록표·키·비용 및 보안 절차를 먼저 충족한다. 프로젝트 외부 전송·원문 보관·후속 모델 호출·DB 커밋은 각각 승인 대상이다. 공급자를 바꾸면 승인 재사용 금지. Git 작업 트리가 깨끗한지 확인한다.

### 필수: 승인된 검증 코드 SHA 확인 (모든 범위, 실호출 환경변수 설정 전)

집중 범위는 해당 하네스가 포함된 검토 완료 SHA에서만 실행한다. ORIGINAL_EXECUTION은 #180 질문 교정까지 포함해야 한다. 예전 a37c084 또는 #180 미포함 #178 단독 SHA를 선택하지 않는다. 담당자가 검토한 최종 SHA를 별도 전달받아 입력한다(현재 HEAD를 승인값으로 자동 대입 금지). 이미 검증한 로컬 통합 SHA efa18424ce821b2f5fe6a01d17d6aee0ab8360d1은 과거 로컬 검증 증거이며 배포 SHA가 아니다. 최종 배포 검증은 #70의 실제 이미지 SHA 및 [archive 버전/호환성 기준](../seed/v2.1/demo-date/ARCHIVE_VERSIONING.md)을 따른다. 동일 SHA 또는 승인된 대상 SHA의 복원/회귀 증빙이 필요하다.

```powershell
$approvedSha = (Read-Host "Approved test commit SHA").Trim()
if ($approvedSha -notmatch '^[0-9a-fA-F]{40}$') { throw "Invalid approved SHA" }
$actualSha = (git rev-parse HEAD).Trim()
if ($LASTEXITCODE -ne 0 -or $actualSha -ne $approvedSha) { throw "Test SHA mismatch" }
$dirty = @(git status --porcelain)
if ($LASTEXITCODE -ne 0 -or $dirty.Count -ne 0) { throw "Working tree is not clean" }
git merge-base --is-ancestor 014ea0b1cd79e060d6682dc877ca23a832b27a3e HEAD
if ($LASTEXITCODE -ne 0) { throw "Merged question correction is missing" }
$scopeSource = git show HEAD:src/test/java/com/won/payday/ai/service/LiveAiReport.java
if ($LASTEXITCODE -ne 0 -or ($scopeSource -join "`n") -notmatch 'ORIGINAL_EXECUTION' -or ($scopeSource -join "`n") -notmatch 'COMPARE_FIXTURE') {
    throw "Focused verification harness is missing"
}
```

과거 efa1842 결과를 다시 읽는 것은 가능하나 위 절차의 신규 실행은 #180 병합 커밋을 포함한 검토 승인 SHA에서 수행한다. SHA 확인 실패 시 즉시 중단하고 이후 코드 블록을 실행하지 않는다.

### 기본: READY까지 (롤백)

```powershell
git status --short
$env:PAYDAY_APPROVED_LIVE_AI_TEST="true"
$env:PAYDAY_LIVE_AI_PROVIDER="GEMINI"
$env:PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER="GEMINI"
$env:PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER="GEMINI"
$env:PAYDAY_LIVE_AI_REPORT_SHA=$approvedSha
$env:GEMINI_MODEL="gemini-3.5-flash-lite"
$env:DEMO_DATE="2026-11-25"
$env:PAYDAY_LIVE_AI_ANSWER="AVERAGE"
$env:PAYDAY_LIVE_AI_MEMO="BASELINE"
# Gemini: 범위별 자동 안전 상한 사용. OpenAI는 별도 승인된 값을 명시.
Remove-Item Env:PAYDAY_LIVE_AI_MAX_CALLS -ErrorAction SilentlyContinue
# 이전 실행 옵션이 남아 있어도 기본 실행은 READY까지만.
Remove-Item Env:PAYDAY_LIVE_AI_REPORT_SCOPE,Env:PAYDAY_LIVE_AI_REPORT_FOLLOWUP,Env:PAYDAY_LIVE_AI_REPORT_FOLLOWUP_APPROVED_PROVIDER,Env:PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER,Env:PAYDAY_LIVE_AI_EXECUTION_DB_CONFIRM -ErrorAction SilentlyContinue
# GEMINI_API_KEY 및 PAYDAY_JPA_TEST_DB_*는 기존 승인된 비밀 주입 경로 사용
```

### 선택: 후속 실모델 (롤백)

위 기본 설정과 공급자별 후속 범위 승인을 충족한 경우에만 실행한다. #150 정상 FULL 최소 36회(최초 10 + 의견 24 + 비교 2). 승인된 Gemini 무료 티어 개발 검증은 기본 안전 상한 80회(명시적 하향 36~80회), OPENAI는 명시적 승인 상한 36~40회. 질문/CALC/교정/일시 오류도 상한에 포함한다.

```powershell
$env:PAYDAY_LIVE_AI_REPORT_FOLLOWUP="true"
$env:PAYDAY_LIVE_AI_REPORT_FOLLOWUP_APPROVED_PROVIDER="GEMINI"
# Gemini FULL: 기본 80회. OpenAI는 선택 공급자 승인 및 명시적 상한 36~40회 필요.
Remove-Item Env:PAYDAY_LIVE_AI_MAX_CALLS -ErrorAction SilentlyContinue
```

### 선택: 집중 범위 (후속 승인 필수, 서로 독립 실행)

기본 설정 및 별도 후속 공급자 승인 설정 후 다음 중 하나만 선택한다. FULL은 scope 환경변수를 지운 기본 후속 실행이다.

```powershell
# 원안 적용/승인/입금 검증만 (기본 롤백)
$env:PAYDAY_LIVE_AI_REPORT_SCOPE="ORIGINAL_EXECUTION"
$env:PAYDAY_LIVE_AI_MAX_CALLS="15"
```

또는 기존 11/25 초기 로컬 review DB 그대로 합성 변경 비교만 별도 검증한다.

```powershell
$env:PAYDAY_LIVE_AI_REPORT_SCOPE="COMPARE_FIXTURE"
$env:PAYDAY_LIVE_AI_MAX_CALLS="2"
Remove-Item Env:PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER,Env:PAYDAY_LIVE_AI_EXECUTION_DB_CONFIRM -ErrorAction SilentlyContinue
```

### 선택: 당일 실제 모의 증권 입금까지 (커밋형)

FULL 또는 ORIGINAL_EXECUTION 후속 설정까지 충족한 뒤(COMPARE_FIXTURE는 금지) **별도 팀 승인, 개인 전용 일회용 초기 DB(payday_seed_review), 실제 날짜 12/06~12/10 KST 06:00 이후**를 확인한 경우만 실행한다. 접속 대상은 localhost/127.0.0.1의 허용된 포트만이며 sentinel 5계정·빈 계획/세션/승인/실행/확인값을 검사한다. 공유 DEV/PRD 또는 기존 개인 데이터가 있는 DB 금지. 아래 날짜 예시는 실제 12/08에만 유효하다.

```powershell
$env:DEMO_DATE="2026-12-08"
$env:PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER="GEMINI"
$env:PAYDAY_LIVE_AI_EXECUTION_DB_CONFIRM="payday_seed_review:DISPOSABLE"
```

### 공통 실행 및 이번 실행 결과만 열기

```powershell
$actualSha = (git rev-parse HEAD).Trim()
if ($LASTEXITCODE -ne 0 -or $actualSha -ne $approvedSha -or $env:PAYDAY_LIVE_AI_REPORT_SHA -ne $approvedSha) { throw "Test SHA mismatch" }
$dirty = @(git status --porcelain)
if ($LASTEXITCODE -ne 0 -or $dirty.Count -ne 0) { throw "Working tree is not clean" }
$reportRoot = ".\build\live-ai-reports"
$before = @(Get-ChildItem $reportRoot -Directory -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName)
try {
    .\gradlew.bat test --tests '*ApprovedLiveModelPostgresIntegrationTest' --rerun-tasks --no-daemon
    if ($LASTEXITCODE -ne 0) { Write-Warning "테스트 실패: 이번 실행 부분 보고서와 JUnit 확인" }
} finally {
    Remove-Item Env:PAYDAY_APPROVED_LIVE_AI_TEST,Env:PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER,Env:PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER,Env:PAYDAY_LIVE_AI_REPORT_SHA,Env:PAYDAY_LIVE_AI_REPORT_SCOPE,Env:PAYDAY_LIVE_AI_REPORT_FOLLOWUP,Env:PAYDAY_LIVE_AI_REPORT_FOLLOWUP_APPROVED_PROVIDER,Env:PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER,Env:PAYDAY_LIVE_AI_EXECUTION_DB_CONFIRM -ErrorAction SilentlyContinue
}
$new = @(Get-ChildItem $reportRoot -Directory -ErrorAction SilentlyContinue |
    Where-Object { $_.FullName -notin $before -and (Test-Path (Join-Path $_.FullName 'report.html')) })
if ($new.Count -eq 1) { Invoke-Item (Join-Path $new[0].FullName 'report.html') }
else { Write-Warning "이번 실행의 유일한 보고서를 확인하지 못했습니다. 이전 보고서를 자동으로 열지 않습니다." }
```

동시 실행하지 않는다. GPT는 실제 승인된 정확한 OPENAI_MODEL 및 OPENAI_API_KEY와 공급자/프로젝트 전송/원문 보관/후속/커밋 승인값 OPENAI를 사용한다(필요한 옵션만). 등록표 우회 금지. 선택/메모 모드별 독립 실행, 각 실행은 별도 디렉터리. SHA는 실행자가 지정한 메타데이터로 자동 검증된 작업 트리 지문은 아니다. JUnit XML(build/test-results/test)과 HTML 상태를 함께 확인한다. 커밋형 검증 후 결과를 보존하고 새 초기 DB를 따로 준비하기 전 재실행 금지.

## 보관 안전

출력은 Git에서 무시되는 build/live-ai-reports/p01-*/report.html. 합성 DB 검사 후 생성, 일반 CI/운영/공유 DB 금지, 기존 결과 덮어쓰기 금지. HTML은 스크립트/원격 리소스가 없는 오프라인 문서이며 CSP와 escape 적용. 알려진 API 키/DB 비밀번호/JWT/테스트 비밀번호 해시/일회용 실행 확인값은 보관 시 제거한다. 임의 비밀이 모든 경우 탐지된다는 의미가 아니므로 실제 고객 원천 사용 금지, 팀 외 공유 금지. POSIX 개인 디렉터리/파일 권한, Windows는 사용자 관리 ACL 확인 필요. 공유 폴더/동기화 드라이브에서 실행 금지. 보고서를 Git/CI artifact/Notion/팀 채팅으로 자동 업로드하지 않는다. 실행 실패 시 정상 종료까지 수집한 내용을 INCOMPLETE로 작성하며 프로세스 강제 종료 시 보존은 보장하지 않는다. 실행 후 필요한 검토 기간만 로컬 보관하고 승인된 절차로 정리한다. 실제 모델 응답 원문을 일반 Gradle 로그/테스트 assertion 메시지로 출력하지 않는다.


## 12/08 #150 통합 검증 계약 (Draft)
등록표 활성화와 외부 전송/검증 범위 승인 없이는 실제 모델을 호출하지 않는다. 공급자별 로컬 안전/비용 상한은 아래 최신 정책을 적용한다. 의미 검토 호출도 동일 상한에 산입한다. 기존 HTML 보안·커밋 금지 및 범위별 합격 경계는 유지한다. 기존 계약으로 수행한 검증 결과를 이 계약의 PASS로 소급하지 않는다.

### 공급자별 로컬 검증 호출 정책 (12/08 최신)
팀이 승인한 합성 입력·검증 범위 및 검토된 계약의 Gemini 무료 티어 반복 검증은 매번 비용 횟수 재승인을 요구하지 않는다. 실행자가 계정의 실제 무료 티어·쿼터를 확인하며 유료 과금 경로라면 비용 승인을 먼저 확인한다. 코드는 과금 티어를 판별하지 않는다. `PAYDAY_LIVE_AI_MAX_CALLS` 미설정 시 Gemini READY/ORIGINAL_EXECUTION=40, FULL=80, COMPARE_FIXTURE=2를 자동 적용한다. 선택적 명시값은 해당 범위 최소~기본 상한 이내로만 지정한다. OPENAI는 동일 변수 명시 필수(READY/ORIGINAL_EXECUTION 10~40, FULL 36~40, COMPARE_FIXTURE 2). 합성 의미 검토는 정확히 8건: Gemini는 `PAYDAY_LIVE_AI_REVIEW_CORPUS_MAX_CALLS` 생략 시 8, OPENAI는 명시 8. 둘 다 기존 별도 보안 검증 실행 플래그를 유지한다. 공급자/범위별 전송 승인, 등록표, 로컬 격리, 원문 저장·후속·DB 커밋 승인, 금융/보안 검증과 단계별 재시도 제한은 불변. 이 상한은 테스트 실행당 전송 시도 수이며 운영 WAS 총량/달러 한도 또는 계정 무료 쿼터를 보장하지 않는다.

### 공개 자연어 교정 후속 (12/08)
최신 자연어 검증 단계의 생성은 최대 3회(금융 ANALYZE/PREPARE 기존 2회 유지), 명시적인 일시 검토 장애의 동일 입력 재검토는 단계당 최대 1회다. 최대 호출 상한 및 실제 지연/사용량에 포함되며 정상 36회 기준 자체는 변하지 않는다. Gemini FULL 자동 안전 상한 80은 유지하며, 상한 소진/검증 거절은 PASS로 처리하지 않는다. 공급자별 승인과 별도 검토된 격리 활성화 필요.

### 단계 지연과 설명 품질 기록
FULL의 XML에서 `AI_STAGE_TIMING`, `LIVE_CALL_TIMING`, `LIVE_OPEN_QUALITY`, `LIVE_OPEN_SUMMARY`, `LIVE_P01` 및 실패 코드를 확인한다. 단계 시간은 큐/교정/검토를 포함한 Gateway 처리 시간, 호출 시간은 측정 래퍼 경계이며 실패도 포함한다. maxCheckGapMillis는 실제 DB lease 잔여 시간과 다르며, 최초 P01 동기 경로의 체크포인트 방식은 운영 비동기 갱신 경합 검증을 대체하지 않는다. 품질 인용 카운트는 자동 PASS가 아니므로 담당자가 로컬 HTML의 검산 카탈로그·수락된 실제 OPEN 문장·선택 이유·장단점을 직접 대조하고 공개 가능한 합격/실패 및 사유만 기록한다. 동일 최종 SHA의 SECURITY와 FULL이 모두 필요하다.

### 공급자 일시 장애의 명시적 재시도 재현
기본 롤백의 READY 전 일시 공급자 장애에 한하여 한 번 동일 run의 FAILED → 새 접수 키 재개를 수행한다. LIVE_RECOVERY와 LIVE_P01 explicitRecoveries를 함께 확인한다. 최초 실패/개별 실패 호출을 집계에서 빼지 않으며 누적 호출 상한은 그대로 유지한다. 일반 운영의 자동 재시도 변경이 아니다. 의미 검토 거절을 반복해서 통과시키는 용도가 아니며, 후속/커밋형·영구 장애는 기존 실패 유지. 모든 모델 문장과 금융 결과가 기존 단언을 통과해야 FULL PASS다.

## #197 발표 권한과 격리 하네스 (Draft 후보)

운영 WAS의 LlmClient는 인증 고객이 없는 generate 호출을 차단한다. 기존 동기 격리 하네스는 Spring app.ai.provider=none 및 presentation OFF로 고정하고 test 소스의 isolatedProjectClient로 기존 승인된 모델을 호출한다. 별도 PAYDAY_APPROVED_LIVE_AI_TEST=true, 공급자별 프로젝트 입력 승인, 등록표의 정확한 조합 및 CI 금지, 기존 DB/범위/호출 상한을 유지한다. 운영 권한을 완화하는 테스트 모드나 HTTP 우회는 없다. 선택적 PAYDAY_LIVE_AI_OUTPUT_TOKENS는 승인된 후보 출력 한도 실측에만 사용하며 공급자별 SDK 전송 상한을 적용한다. 운영 presentation 장부/다중 WAS/비동기 경합과 #120/#150 통합 실제 모델 검증은 별도이고 본 변경에서 실호출하지 않았다.
