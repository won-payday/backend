# AI 개발 환경

Spring AI 2.0.0 BOM 및 OpenAI Starter를 사용한다. AI는 기본 비활성화되며 키 없이 일반 기능을 개발할 수 있다.

## Windows PowerShell
```powershell
$env:AI_CHAT_PROVIDER="openai"
$env:OPENAI_MODEL="gpt-5-mini"
# OPENAI_API_KEY는 승인된 비밀 전달 경로를 통해 환경 변수로 설정한다.
.\gradlew.bat bootRun --args="--spring.profiles.active=local"
```

Spring Boot는 .env를 자동으로 읽지 않는다. 실제 키는 IDE 환경 변수 또는 배포 시 비밀 관리 경로를 이용한다. 프롬프트/응답 본문과 키, 실제 계좌번호는 로그에 남기지 않는다.

## 로컬 공급자 교체 연결 확인 (#121)

[Gemini 호환 API](https://ai.google.dev/gemini-api/docs/openai)는 별도의 Gemini 키·모델·HTTPS 주소로 같은 Spring AI OpenAI 인터페이스를 사용할 수 있다. `ApprovedPublicLlmSmokeTest`는 실제 DB/서버/등록표/프로젝트 프롬프트를 읽지 않고 고정 비기밀 JSON 한 건만 전송한다. 팀에서 실제 연결 확인 범위를 승인하고 무료 할당량을 확인한 뒤 사용한다. 기본 CI에서는 실행하지 않는다.

Windows PowerShell (키가 화면이나 명령 기록에 나타나지 않도록 입력):

```powershell
$env:PAYDAY_LIVE_AI_PROVIDER="GEMINI"
$env:GEMINI_MODEL="gemini-3.5-flash-lite"
$secret = Read-Host "Gemini API key" -AsSecureString
$ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
try {
    $env:GEMINI_API_KEY = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
}
try {
    $env:PAYDAY_APPROVED_PUBLIC_LLM_SMOKE="true"
    .\gradlew.bat test --tests '*ApprovedPublicLlmSmokeTest' --rerun-tasks --no-daemon
} finally {
    Remove-Item Env:PAYDAY_APPROVED_PUBLIC_LLM_SMOKE -ErrorAction SilentlyContinue
    Remove-Item Env:GEMINI_API_KEY -ErrorAction SilentlyContinue
    Remove-Item Env:PAYDAY_LIVE_AI_PROVIDER -ErrorAction SilentlyContinue
    Remove-Item Env:GEMINI_MODEL -ErrorAction SilentlyContinue
    Remove-Variable secret,ptr -ErrorAction SilentlyContinue
}
```

모델은 계정의 무료 입력·출력 할당량 및 지원 여부를 확인하고 바꾼다. [가격표](https://ai.google.dev/gemini-api/docs/pricing) 기준 무료 서비스는 입력/출력이 제품 개선에 활용될 수 있으므로 실제 고객 데이터, 내부 프롬프트/문서, 비밀값을 보내지 않는다. 결제 설정은 변경하지 않는다. 429는 한도/요청 제한 가능성이 있으므로 반복 호출하지 않고 계정 한도를 확인한다.

결과는 Gradle 테스트 보고서의 PASS/FAIL 및 `PUBLIC_LLM_SMOKE` (공급자·모델·시간·사용량)만 공유한다. 프로젝트 금융 검증은 별도 팀 승인 및 등록표 잠금과 격리 DB가 필요한 [검증 가이드](VERIFICATION_RUNBOOK.md)를 따른다. 공급자별 프로젝트 입력 승인 변수 `PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER`는 선택한 `PAYDAY_LIVE_AI_PROVIDER`와 정확히 일치해야 하며 비기밀 smoke에는 적용하지 않는다. OpenAI도 별도 승인된 `PAYDAY_LIVE_AI_PROVIDER=OPENAI`, `OPENAI_MODEL`, `OPENAI_API_KEY`로 같은 연결 테스트를 수행할 수 있다. 실제 공급자 응답은 테스트하기 전에는 NOT_RUN. 내부망 LLM 구축·전환은 [아키텍처 목표](../architecture/LLM_PORTABILITY.md)와 같이 별도 검증이 필요하다.

## DEV 배포 연동

기존 인프라 구성([backend #34](https://github.com/won-payday/backend/pull/34), [infra #8](https://github.com/won-payday/infra/issues/8))을 유지한다. #126의 SDK 재시도 차단 이후에는 [DEV AI 배포 전 확인표](DEV_AI_PREFLIGHT.md)를 먼저 확인한다. Gemini 운영 공급자 연결과 JSON 모드 설정은 #120의 별도 구현·승인 대상이다. Jenkins의 이미지 빌드·테스트에는 실제 API 키를 제공하지 않는다. AI를 활성화할 때만 승인된 비밀 관리 경로를 통해 WAS 컨테이너 런타임에 다음 값을 주입한다.

| 환경 변수 | 설정 |
|---|---|
| AI_CHAT_PROVIDER | openai (기본 none) |
| OPENAI_MODEL | gpt-5-mini 또는 팀 확정 모델 |
| OPENAI_API_KEY | 인프라 비밀 관리 경로에서 주입 |

Dockerfile, 이미지 레이어, 빌드 인자, 프론트엔드 VITE 변수, 저장소와 로그에 키를 넣지 않는다. 기존 DB/JWT 환경 변수와 실행 프로필을 그대로 유지한다. 실제 비밀값 전달 구현은 인프라 담당자와 협의하며, 현재 PR에서는 변경하지 않는다.

AI 활성화 전 WAS에서 OpenAI API로의 HTTPS 외부 통신 가능 여부와 모델 권한을 확인한다. 합성 데이터로 실제 호출을 검증하고, Gateway의 응답 제한 시간과 프론트 요청 제한 시간(현재 15초)을 실제 AI 응답 시간과 비교한다. 장시간 호출이 필요한 분석 API의 시간 제한/비동기 처리 방식은 API 계약 확정 시 정하며 전역 타임아웃을 임의 변경하지 않는다. 헬스체크는 기존 Actuator 경로를 유지하고 유료 모델 호출을 헬스체크에 포함하지 않는다.

## 공통 코드
- LlmClient: 모델 호출 인터페이스
- OpenAiLlmClient: ChatClient 기반 구현
- DisabledLlmClient: 비활성화 시 명시적 실패
- PromptLoader: 서버가 정한 classpath `.md`/`.txt` 로딩. `prompts/` 접두어 포함 여부 모두 지원.
- LlmResult: 응답 문자열, 입력·출력·전체 토큰 수(미제공 null), 호출 소요시간(ms). `toString()`은 응답 본문을 포함하지 않음.

```java
String system = promptLoader.load("smoke/system.md");
LlmResult result = llmClient.generate(system, "연결 확인");
String response = result.content(); // 응답 본문은 로그에 남기지 않는다.
```

위 코드는 서버 내부 호출 예제이며 공개 API를 만들지 않는다. 실제 호출은 비용이 발생한다. 모델 가용성과 API 키 권한은 팀 API 프로젝트에서 확인한다.

금융 분석의 [v5 등록표와 내부 계약](personas-v5/README.md)은 현재 실행 계약과 최신 목표를 구분한다. `loadWithCommon`은 제거했고 등록표 기반 조립 및 분석 기반은 머지되었다. #24/#21/#90에서 최신 12/04 원문, 부록, 검증기, 입력 및 선택형 회의로 전환한다. JSON 중괄호가 템플릿으로 해석되지 않도록 원문을 그대로 전달한다. 등록표의 `activation_allowed` 실제 값은 작업 시점에 조회한다. 금융 분석 실제 호출은 승인·통합 검증 전 금지한다. 일반 문자열 응답은 금융 분석 성공을 의미하지 않으며 실제 금융거래는 수행하지 않는다.

### 실패 처리

| 공통 오류 코드 | HTTP | 의미 |
|---|---|---|
| AI_DISABLED | 503 | AI 모델 비활성화 |
| AI_CALL_FAILED | 503 | 공급자 호출 실패 |
| AI_EMPTY_RESPONSE | 502 | 공급자 응답 없음 또는 공백 |

기존 `BusinessException`과 공통 응답 형식을 사용한다. 공급자 예외의 클래스명·원인 클래스명 및 확인 가능한 HTTP 상태만 WARN에 남기며 예외 메시지·원인 객체·프롬프트·응답·키·스택은 기록하지 않는다. 입력이 비어 있으면 공통 `INVALID_INPUT`으로 호출 전에 거절한다.

### 호출 제한과 측정

[Spring AI 2.0 OpenAI 연결 설정](https://docs.spring.io/spring-ai/reference/2.0/api/chat/openai-chat.html)의 `spring.ai.openai.timeout` 및 공통/채팅별 `max-retries`를 사용한다(기본 60초, SDK 자동 재시도 0). 활성 OpenAI 호환 어댑터는 실제 모델 옵션의 재시도 횟수가 0이 아니면 기동을 차단한다. 최초 분석의 Gateway는 작업권을 확인하고 최대 두 번 전송한다(명시적 안전 필터/거부는 즉시 실패). 전체 분석에는 여러 역할·계산·교정이 포함되므로 120초 또는 세션 작업권 180초 내 종료를 보장하지 않는다. `elapsedMillis`는 해당 어댑터 호출의 경과 시간이며 전체 작업 시간과 구분한다. #58에서 승인된 합성 데이터의 호출별 토큰·소요시간과 전체 분석 시간을 측정하고, 재시도 관측 및 lease 갱신/CAS를 확인한 뒤 설정을 조정한다. 키 없이 실제 모델 호출·타임아웃 동작을 검증했다고 간주하지 않는다.

## 테스트
```powershell
.\gradlew.bat test
```
기본 테스트는 Mockito 및 프롬프트 로딩으로 검증하며 OpenAI API를 호출하지 않는다. 실제 연결 확인은 별도 승인된 키와 합성 데이터로 진행한다.
