# #174 실제 AI 입출력 검증 리포트

기존 ApprovedLiveModelPostgresIntegrationTest를 재사용한다. 운영 코드·로그/DB 스키마/프롬프트·모델 등록표·기존 비용 상한 변경 없음. 원문 저장은 합성 검증 원천에 대해 별도로 승인된 로컬 PC에서만 허용한다. 이전 테스트 XML은 호출량/검산 결과이며 과거 실제 원문을 복원하지 않는다.

## 보고서에서 확인할 수 있는 것

- 실행자 지정 Git SHA, 모델/공급자, P01 원천 시각/날짜와 재현 모드, 소비계획/메모 선택, 호출 상한.
- 실제 세 기관 동의 및 동의 후 금융정보 조회, 급여 설정, 대시보드·급여 조회, 선택 원금과 공통/역할 질문·답변. 기존 구 계약 demo-v1 하네스의 범위이며 현재 신규 네 약관 화면의 실제 FE 검증은 아님.
- 모든 실제 LlmClient 호출의 System prompt와 User JSON, 공급자 반환 본문, 토큰/종료/시간, 실패(고정 설명). 재시도도 별도 카드. 알려진 비밀값은 REDACTED, 원문은 HTML 이스케이프만 적용하며 임의 금융 수치/응답을 생성하지 않는다.
- 형식·wire 계약 통과 결과(공개 승인 아님), Java 검산 PASS 및 실제 READY/candidates API 응답의 배분안과 첫 발표. 모델 출력과 Java 확정 결과, 독립 검산 후보(팀 검토 대기)를 구분한다.
- 선택 옵션: 두지 후보·푸딩 의견 1쌍(테스트 고정 선택), 기존 생활비 금액/일정 그대로의 no-op 수정 비교(실제 변경 효과를 주장하지 않음), 적용·승인·즉시 실행 가능 항목의 실행 전 확인, 계획·대시보드·캘린더. 의견/비교는 기존 서비스의 동기 작업 실행기를 사용하며 운영 비동기/브라우저 검증이 아니다. 실패 또는 서버 대체는 실제 반환을 확인한다.
- **실제 모의 출금은 NOT_RUN**. 기존 실행 서비스는 REQUIRES_NEW 커밋이 필요하므로 이 롤백 하네스에서 실행하지 않는다. 실행 후 상태는 #161의 별도 승인된 격리 커밋형 검증이 필요하다.

## 실행 (Windows PowerShell)

[검증 런북](VERIFICATION_RUNBOOK.md)의 기존 승인, 합성 P01~P05 초기 review DB와 날짜, 등록표·키·비용 및 보안 절차를 먼저 충족한다. 실제 프로젝트 외부 전송 및 원문 로컬 보관은 별도 승인 대상이다. 공급자 및 원문 보관 승인을 바꾸면 이전 승인을 재사용하지 않는다. 아래 예시는 Gemini, 11/25 과거 재현, 평균 선택이다. 최신 원천의 선택 상한/독립 기대값은 해당 SHA의 검증을 따른다. Git 작업 트리가 깨끗한지 확인한다.

```powershell
git status --short
$env:PAYDAY_APPROVED_LIVE_AI_TEST="true"
$env:PAYDAY_LIVE_AI_PROVIDER="GEMINI"
$env:PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER="GEMINI"
$env:PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER="GEMINI"
$env:PAYDAY_LIVE_AI_REPORT_SHA=(git rev-parse HEAD).Trim()
$env:GEMINI_MODEL="gemini-3.5-flash-lite"
$env:DEMO_DATE="2026-11-25"
$env:PAYDAY_LIVE_AI_ANSWER="AVERAGE"
$env:PAYDAY_LIVE_AI_MEMO="BASELINE"
# 승인된 호출 상한만 사용(예시 20, 실제 비용 발생)
$env:PAYDAY_LIVE_AI_MAX_CALLS="20"
# 추가 의견/수정 비교 호출까지 승인된 경우에만 true. 기본 READY까지.
$env:PAYDAY_LIVE_AI_REPORT_FOLLOWUP="true"
# GEMINI_API_KEY 및 PAYDAY_JPA_TEST_DB_*는 기존 승인된 비밀 주입 경로 사용
try {
    .\gradlew.bat test --tests '*ApprovedLiveModelPostgresIntegrationTest' --rerun-tasks --no-daemon
    if ($LASTEXITCODE -ne 0) { Write-Warning "테스트 실패: 부분 보고서와 JUnit 확인" }
} finally {
    Remove-Item Env:PAYDAY_APPROVED_LIVE_AI_TEST,Env:PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER,Env:PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER,Env:PAYDAY_LIVE_AI_REPORT_SHA,Env:PAYDAY_LIVE_AI_REPORT_FOLLOWUP -ErrorAction SilentlyContinue
}
$latest = Get-ChildItem .\build\live-ai-reports -Directory | Sort-Object LastWriteTime -Descending | Select-Object -First 1
if ($latest) { Invoke-Item (Join-Path $latest.FullName 'report.html') }
```

GPT는 실제 승인된 정확한 OPENAI_MODEL 및 OPENAI_API_KEY와 공급자/전송/보관 승인 세 값 OPENAI를 사용한다. 등록표 우회 금지. 선택/메모 모드별 독립 실행, 각 실행은 별도 디렉터리. 고정 SHA/원천·날짜·선택·프롬프트 버전을 맞춰 비교한다. SHA는 실행자가 지정한 메타데이터로 자동 검증된 작업 트리 지문은 아니다. 기존 테스트 보고서 build/test-results/test도 함께 확인한다.

## 보관 안전

출력은 Git에서 무시되는 build/live-ai-reports/p01-*/report.html. 승인된 합성 DB 검사 이후 파일을 만들며 일반 CI 실행 금지, 기존 결과 덮어쓰기 금지. HTML은 스크립트/원격 리소스가 없는 오프라인 문서이며 CSP와 escape 적용. 알려진 API 키/DB 비밀번호/JWT/테스트 비밀번호 해시/일회용 실행 확인값은 보관 시 제거한다. 임의 비밀이 모든 경우 탐지된다는 의미가 아니므로 실제 고객 원천 사용 금지, 팀 외 공유 금지. POSIX 개인 디렉터리/파일 권한, Windows는 사용자 관리 ACL 확인 필요. 공유 폴더/동기화 드라이브에서 실행 금지. 보고서를 Git/CI artifact/Notion/팀 채팅으로 자동 업로드하지 않는다. 실행이 실패하면 정상 종료 시까지 수집한 내용을 INCOMPLETE로 작성하며 프로세스 강제 종료 시 보존은 보장하지 않는다. 실행 후 필요한 검토 기간만 로컬 보관하고 승인된 절차로 정리한다. 실제 모델 응답 원문을 일반 Gradle 로그/테스트 assertion 메시지로 출력하지 않는다.
