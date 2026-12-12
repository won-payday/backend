# GPT / Gemini 시연 전환 및 검증 (#120)

## 상태 및 안전 범위

현재 운영 등록표는 Gemini 승인 조합만 허용한다. GPT-6.1 Terra는 정식 시연 후보이며 실제 OpenAI 모델 권한, 팀의 해당 공급자에 대한 합성 입력 전송·비용 승인 및 동일 최종 SHA 검증을 거쳐 별도 운영 활성화 PR에서 등록한다. 기존 Gemini 승인을 유지할지는 최종 운영 승인에서 확정한다. #150 등 진행 중 계약/등록표 변경을 먼저 대조한다. 이 작업은 등록표, Java 금융 계산, 프롬프트, DB, REST API, SDK 재시도 및 timeout, 외부 전송 승인 범위를 변경하지 않는다.

## 1. 모델과 추론 수준

| 선택 | 설정 | 권고 |
|---|---|---|
| GPT | `AI_CHAT_PROVIDER=openai`, `OPENAI_MODEL=gpt-6.1-terra` | 첫 품질 비교 후보 |
| 추론 | `OPENAI_REASONING_EFFORT=medium` | 먼저 품질 기준, 이후 low 비교 |
| Gemini | `AI_CHAT_PROVIDER=gemini`, `GEMINI_MODEL=gemini-3.5-flash-lite` | 기존 승인 조건 유지 |
| OFF | `AI_CHAT_PROVIDER=none` | 호출 차단 |

OpenAI 추론 수준은 공란(공급자 기본값)/low/medium/high만 허용하며 잘못된 값은 OpenAI 기동에서 차단한다. Gemini/OFF는 무시한다. OpenAI 공식 모델 문서: https://developers.openai.com/api/docs/models/gpt-6.1-terra . 추론 설정을 사용하면 temperature/top_p는 지정하지 않는다. 다른 모델의 허용 수준·가격·API 계약은 별도 검증 필요.

## 2. 로컬 연결 확인 (비기밀, 유료 호출 1회)

승인된 로컬 작업 브랜치에서 PowerShell로 실행한다. 키를 채팅, 코드, 커밋, 로그에 적지 않는다. 프로젝트 프롬프트 및 DB는 읽지 않는 기존 smoke이다. 일반 CI/DEV 헬스체크에 포함하지 않는다.

```powershell
$env:PAYDAY_LIVE_AI_PROVIDER="OPENAI"
$env:OPENAI_MODEL="gpt-6.1-terra"
$env:OPENAI_REASONING_EFFORT="medium"
$secret=Read-Host "OpenAI API key" -AsSecureString
$ptr=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
try { $env:OPENAI_API_KEY=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr) }
try {
    $env:PAYDAY_APPROVED_PUBLIC_LLM_SMOKE="true"
    .\gradlew.bat test --tests '*ApprovedPublicLlmSmokeTest' --rerun-tasks --no-daemon
} finally {
    Remove-Item Env:PAYDAY_APPROVED_PUBLIC_LLM_SMOKE,Env:OPENAI_API_KEY,Env:PAYDAY_LIVE_AI_PROVIDER,Env:OPENAI_MODEL,Env:OPENAI_REASONING_EFFORT -ErrorAction SilentlyContinue
    Remove-Variable secret,ptr -ErrorAction SilentlyContinue
}
```

비기밀 smoke의 PASS 및 `PUBLIC_LLM_SMOKE` 모델/지정 수준/시간/토큰 확인. 계정 한도, 과금 및 모델 접근 오류는 안전한 분류와 OpenAI Usage 화면으로 확인한다. Smoke만으로 금융 분석이나 실제 DEV 성공을 판단하지 않는다.

## 3. 실제 프로젝트 검증과 지연/비용

[실호출 런북](VERIFICATION_RUNBOOK.md)의 동일 SHA/격리 PostgreSQL/독립 기대값/전송 승인/등록표/호출 상한을 적용한다. 테스트 전용 승인 조합은 별도 검토된 격리 빌드에서만 설정하며 배포·일반 CI로 유입하지 않는다. 11/25 재현과 당일 검증을 구분한다. 프로젝트 입력 승인은 OPENAI로 별도 획득한다. 먼저 medium, 동일 입력 및 질문 선택으로 low를 비교한다. 각 조건의 실제 호출 수·재시도·실패·READY·검산/설명 품질과 호출별 `LIVE_USAGE` 및 전체 `LIVE_P01`을 기록한다. 비교 결과를 #58/#68/#120/#121/#161에 연결한다.

SDK의 60초는 호출 단위 한도이지 전체 분석 SLA가 아니다. 먼저 실제 호출 시간을 측정하고 60초 근접/timeout 발생, Gateway 재시도, 전체 분석/FE 대기, 작업권과 실패율을 확인한다. timeout 연장이나 동시성 변경은 기존 작업권/큐/취소/FE 영향 및 비용 검토 없이 하지 않는다. 실제 API 단가(실행일 확인)와 청구 사용량으로 비용을 계산한다. 누락된 사용량과 재시도 과금 가능성을 0으로 가정하지 않는다.

## 4. DEV 수동 전환 (운영 승인 이후)

[DEV 사전 점검](DEV_AI_PREFLIGHT.md)과 #70 절차 우선. 현재 인프라 저장소의 develop에는 실제 가동 compose 파일이 없으므로 서버의 적용 경로 및 Jenkins 설정을 확인하고 인프라 담당과 공유한다. 비밀 주입은 기존 승인된 configtree/런타임 방식으로 하며 두 키의 실제 값은 저장소에 넣지 않는다. 기존 WAS 환경 블록에서 AI_CHAT_PROVIDER를 환경에 따라 선택할 수 있게 구성할 수 있다. 예시 (기존 service/environment 블록에 필요한 항목만 병합; 전체 파일 대체 금지):

```yaml
environment:
  AI_CHAT_PROVIDER: "${AI_CHAT_PROVIDER:-none}"
  OPENAI_MODEL: "${OPENAI_MODEL:-gpt-6.1-terra}"
  OPENAI_REASONING_EFFORT: "${OPENAI_REASONING_EFFORT:-medium}"
  GEMINI_MODEL: "${GEMINI_MODEL:-gemini-3.5-flash-lite}"
  SPRING_AI_MODEL_CHAT: "none"
  SPRING_AI_OPENAI_MAX_RETRIES: "0"
  SPRING_AI_OPENAI_CHAT_MAX_RETRIES: "0"
```

기존 configtree를 유지하고 각 선택 공급자 키를 승인된 runtime secret으로 주입한다. 같은 키를 교차 사용하지 않는다. 환경 파일에는 모델 등 비밀 아닌 값만 관리하고 실제 배포 도구가 읽는 경로를 확인한다. 실제 유효값을 바꾼 뒤 승인된 digest 기반 WAS만 재생성한다(단순 restart 아님). 진행 중 분석 종료/작업권/세션 및 DB 보존 확인 → 기존 설정 보관 → WAS 재생성/헬스체크 → 당일 합성 시연 분석. 다른 공급자 호출이 자동으로 발생하지 않는다. 전환 실패 시 none 또는 이전 호환 모델·이미지·설정으로 승인된 절차에 따라 복구한다.

기본 OFF 및 정확한 모델 등록표 검사, 사용자 요청으로 공급자를 바꾸지 못하는 경계, SDK retry 0 및 기존 Gateway 제한 유지. 실제 DEV 변경·키 주입·모델 호출·비용 확인은 미수행.
