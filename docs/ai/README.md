# AI 개발 환경

Spring AI 2.0.0 BOM 및 OpenAI Starter를 사용한다. #120은 동일 OpenAI 호환 SDK를 WAS의 단일 공급자 선택에 재사용한다. AI는 기본 비활성화되며 키 없이 일반 기능을 개발할 수 있다. 기존 금융 계산·REST·DB 구조를 변경하지 않는다.

## Windows PowerShell
```powershell
$env:AI_CHAT_PROVIDER="none"
# 승인된 격리 서비스 검증에서만 아래 중 하나를 선택하고 해당 모델·키를 주입한다.
# $env:AI_CHAT_PROVIDER="gemini"; $env:GEMINI_MODEL="gemini-3.5-flash-lite"
# $env:AI_CHAT_PROVIDER="openai"; $env:OPENAI_MODEL="gpt-5.4-mini"
# 실제 키는 승인된 비밀 전달 경로로 주입한다.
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

[#126 배포 전 확인표](DEV_AI_PREFLIGHT.md)와 #70 DB/세션 보존 절차를 먼저 확인한다. 인프라의 기존 Jenkins 이미지 빌드 및 digest 배포 경로를 유지하며 API 키를 빌드에 제공하지 않는다.

| 환경 변수 | OFF (기본) | Gemini | OpenAI |
|---|---|---|---|
| AI_CHAT_PROVIDER | none | gemini | openai |
| GEMINI_MODEL | 불필요 | 승인 모델명(현재 로컬 검증 예: gemini-3.5-flash-lite) | 불필요 |
| GEMINI_API_KEY | 불필요 | WAS 런타임 비밀 | 불필요 |
| OPENAI_MODEL | 불필요 | 불필요 | 승인 모델명(기본 gpt-5.4-mini) |
| OPENAI_REASONING_EFFORT | 무시 | 무시 | 공란(공급자 기본값)/low/medium/high; Terra 첫 비교 medium |
| OPENAI_API_KEY | 불필요 | 불필요 | WAS 런타임 비밀 |

- `LlmConfiguration`은 환경 변수를 `app.ai.provider`, `app.ai.openai.{model,api-key}`, `app.ai.gemini.{model,api-key}`로 읽는다. Spring AI 자동 chat 설정은 `none`으로 고정한다. `SPRING_AI_MODEL_CHAT`은 미설정 또는 정확히 `none`이어야 하며, `openai`/`gemini` 등 다른 값은 AI OFF인 WAS에서도 기동 실패로 처리한다. Compose/override, 외부 프로필, JVM 인자 등 최종 유효 값을 머지/자동 배포 전에 확인한다. 기존 `AI_CHAT_PROVIDER`와 키/모델 환경 변수는 유지한다. 직접적인 `SPRING_AI_OPENAI_*_BASE_URL/API_KEY/MODEL/RESPONSE_FORMAT` 계열 override는 새 공급자 옵션에 사용하지 않으므로 제거한다. SDK 상위·chat별 max-retries는 미설정 또는 0만 허용(활성 공급자 기준).
- `LlmProvider`의 고정 HTTPS 주소는 OpenAI `https://api.openai.com/v1`, Gemini `https://generativelanguage.googleapis.com/v1beta/openai/`이다. Gemini만 JSON_OBJECT, 두 공급자 모두 SDK timeout 60초 및 SDK 재시도 0. 기존 `spring.ai.openai.timeout`/`spring.ai.openai.chat.timeout` (`SPRING_AI_OPENAI_TIMEOUT`/`SPRING_AI_OPENAI_CHAT_TIMEOUT`) 설정은 이 명시적 SDK 경로에서 적용되지 않으므로 제거한다. timeout은 현재 코드 고정값이며 변경 시 `LlmProvider` 수정·회귀 검증·이미지 재빌드가 필요하다. 공급자 장애에서 다른 공급자/모델로 자동 폴백하지 않는다. JSON_OBJECT는 금융 스키마 검증의 대체가 아니다.
- 선택 공급자의 모델/키 누락 또는 잘못된 공급자 설정은 기동을 차단한다. 등록표 `activation_allowed=true`와 `approved_models`의 정확한 공급자·모델 조합이 모두 승인돼야 실제 호출한다. 공급자 구현 PR #127은 false 및 두 승인 목록을 비워 둔다. 별도 시연 활성화 변경안은 `activation_allowed=true`, `approved_models.gemini=[gemini-3.5-flash-lite]`, `approved_models.openai=[]`만 허용하며, 기본 `AI_CHAT_PROVIDER=none`은 유지한다. 운영 승인·검증 및 해당 이미지 배포 전 키 주입만으로 활성화되지 않는다. 별도 승인 PR에서 운영 등록표를 변경하면 해당 병합 SHA의 새 이미지를 빌드·배포해야 한다. OpenAI 전환도 해당 모델 승인 후 환경 설정과 WAS 재생성으로 처리한다. 동적 전환 API는 없다.
- 인프라 PR [#22](https://github.com/won-payday/infra/pull/22)의 DEV `dev/runtime/compose.was.yml`에는 현재 `AI_CHAT_PROVIDER: "none"`이 명시되어 있다. 루비님이 실제 서버의 override와 configtree 또는 승인된 런타임 비밀 주입을 확인한다. 예: 기존 configtree 계약에 맞는 읽기 전용 비밀 파일의 컨테이너 대상 이름 `/run/secrets/app.ai.gemini.api-key` 또는 `/run/secrets/app.ai.openai.api-key`를 검토한다. 파일 권한·WAS 사용자 읽기 여부·실제 유효 설정은 격리 기동에서 확인한다. 이 예는 인프라 변경 승인이나 실제 적용 완료가 아니다.
- Dockerfile, 이미지 레이어, 빌드 인자, FE VITE 변수, 저장소, 로그에 키를 넣지 않는다. 전체 Compose 렌더링, 컨테이너 inspect, env/configprops 출력 금지. DB/JWT 및 실행 프로필은 유지한다.
- 승인된 배포 전 공급자 HTTPS/인증·모델 권한·비용·데이터 처리 정책 확인. 진행 중 분석과 작업권을 종료/만료시키고 #70의 데이터/세션 호환성을 확인한 뒤 기존 digest 배포 절차에서 WAS만 재생성한다(단순 restart는 환경 변경 미반영 가능). 실제 승인된 당일 P01 및 FE 연동, Gateway/FE 지연과 오류를 확인한다. 장애 시 새 분석 차단 → AI_CHAT_PROVIDER=none 설정 → 기존 digest 기반 WAS 재생성/헬스체크. 필요시 승인된 이전 정상 이미지와 **이전 호환 설정**을 함께 복구한다. 모델 호출을 헬스체크로 추가하지 않는다.

## 공통 코드
- LlmClient: 모델 호출 인터페이스
- LlmConfiguration / LlmProvider: 단일 운영 공급자 및 고정 SDK 옵션, 정확한 승인 조합 검사
- OpenAiLlmClient: 두 공급자가 공유하는 ChatClient 기반 구현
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

[Spring AI 2.0 OpenAI SDK](https://docs.spring.io/spring-ai/reference/2.0/api/chat/openai-chat.html)의 timeout 60초 및 maxRetries 0을 `LlmProvider`가 설정한다. 기존 공통/채팅별 재시도 설정은 활성 공급자에서 0 이외의 값이 있으면 기동을 차단한다. 관측 및 메트릭은 기존 등록기를 사용하되 프롬프트/응답 본문 로그 활성화는 거절한다. 활성 OpenAI 호환 어댑터는 실제 모델 옵션의 재시도 횟수가 0이 아니면 기동을 차단한다. 공통 Gateway는 WAS당 한 활성 공급자(GPT/Gemini 공통)에 공정 세마포어로 동시 전송 최대 2개, 전송 슬롯 대기 최대 65초를 적용한다. 분석·의견·비교의 큐/재시도 대기 뒤 매 전송 직전 작업권과 등록표 승인을 다시 확인한다. SDK 오류의 안전한 HTTP 상태만 분류하여 408/429/500/502/503/504 및 HTTP 상태 없는 확인된 timeout은 슬롯 반환 후 2~2.5초 지연 재시도한다. SDK 전체 요청 timeout은 openai-java 4.39.1의 OpenAIIoException이 직접 감싼 OkHttp 4.12.0의 정확한 InterruptedIOException("timeout")도 포함한다. [SDK 전송 경로](https://github.com/openai/openai-java/blob/v4.39.1/openai-java-client-okhttp/src/main/kotlin/com/openai/client/okhttp/OkHttpClient.kt), [OkHttp timeoutExit](https://github.com/square/okhttp/blob/parent-4.12.0/okhttp/src/main/kotlin/okhttp3/internal/connection/RealCall.kt). 임의 중단/취소·executor 거절은 timeout으로 간주하지 않으며 원문 예외 메시지를 기록하지 않는다. 다른 상태/미확인 SDK 오류, 취소 및 명시적 안전 필터·거부는 재전송하지 않는다. 기존 응답 형식 교정 및 일반 어댑터 오류 호환을 포함하여 wire 요청당 최대 2회 전송 상한은 유지한다. SDK 재시도 0, 다른 공급자 자동 폴백 없음. 별도 환경 변수·인프라 변경 없음. 전체 분석에는 여러 역할·계산·교정이 포함되므로 120초 또는 세션 작업권 180초 내 종료를 보장하지 않는다. `elapsedMillis`는 해당 어댑터 호출의 경과 시간이며 전체 작업 시간과 구분한다. #58에서 승인된 합성 데이터의 호출별 토큰·소요시간과 전체 분석 시간을 측정하고, 재시도 관측 및 lease 갱신/CAS를 확인한다. timeout을 변경해야 하면 현재 코드 고정값에 대한 별도 변경 및 회귀 검증을 진행한다. 키 없이 실제 모델 호출·타임아웃 동작을 검증했다고 간주하지 않는다.

### 시연 안정화의 범위와 운영 후속 (#176)

- **연결 장애의 잔여 한계:** HTTP 상태가 없고 확인된 timeout도 아닌 `ConnectException`, `SocketException`(connection reset 등)은 현재 SDK 어댑터에서 자동 재전송하지 않는다. 이전 일반 AI_CALL_FAILED 재시도보다 이 경우의 복구 범위가 좁아졌다. 12/08에는 확인된 503 문제의 제한적 완화와 기존 시연 일정/검증 범위 유지가 우선이다. 촬영·체험 검증에서 연결 실패가 반복되면 명시적 연결 수립 실패와 전송 도중/응답 대기 중 끊김을 구분하여 재시도 대상 확대를 우선 검토한다. 예외 타입만으로 공급자 미수신/미과금을 보장하지 않는다. timeout 역시 이미 전송되었을 수 있다. 모델 재전송 자체는 금융 실행이 아니나 중복 과금·지연 위험이 있으며, 확대 시 전송 최대 2회·작업권·승인·Java 검산·취소 차단·민감 정보 비노출을 유지하고 loopback 실패/복구 테스트 및 호출량/지연을 확인한다.
- **다중 체험 운영:** 동시 전송 2개와 슬롯 대기 65초는 단일 WAS의 시연 우선 제한이지 가입 정원, 사용자별 요청 제한 또는 공급자 계정 전체 RPM/TPM·비용 한도가 아니다. 동시 분석 증가 시 슬롯 대기 만료(AI_PROVIDER_QUEUE_TIMEOUT → AI_CALL_FAILED) 및 작업권 만료가 가능하다. #149/#167의 기존 공개 활성화 조건에 따라 인프라 담당과 WAS 수·가입 정원·동시 분석/사용자별 요청 제한·공급자 RPM/TPM·비용 예산을 함께 협의하고 부하/대기·실패율을 검증한 뒤 공개한다. 환경변수화나 값 변경은 협의/검증 후 별도 결정하며 이 PR에서는 고정값과 인프라를 유지한다.
- **SDK 업그레이드 회귀 필수:** 전체 요청 timeout 분류는 현재 OpenAI SDK/OkHttp의 내부 예외 타입과 정확한 고정 메시지에 의존한다. Spring AI, OpenAI Java SDK 또는 OkHttp 버전 변경 시 실제 해결된 의존성 및 timeout 발생 경로를 다시 대조하고 `OpenAiCompatibleEndpointTest.sdkTimeoutIsClassifiedWithoutHiddenRetry`, `OpenAiLlmClientTest.distinguishesSdkCallDeadlineFromCancellation`과 기존 Gateway 재시도 테스트를 반드시 통과시킨다. 다른 예외 메시지를 로그에 남기거나 모든 InterruptedIOException을 재시도하도록 완화하지 않는다.

## 테스트
```powershell
.\gradlew.bat test
```
기본 테스트는 Mockito, 프롬프트 로딩, 공급자 설정/등록표 승인 및 실제 SDK loopback HTTP로 검증하며 외부 API를 호출하지 않는다. `LlmConfigurationTest`, `LiveProviderSettingsTest`, `OpenAiCompatibleEndpointTest`, `V5PromptRegistryTest`, `OpenAiLlmClientTest`, `V5ModelGatewayTest`를 키 없이 우선 실행한다. 실제 연결 확인은 별도 승인된 키와 합성 데이터로 진행한다.

### GPT 시연 전환과 추론 수준 (#120)

[GPT/Gemini 전환 가이드](GPT_DEMO_SWITCH.md)를 따른다. `OPENAI_REASONING_EFFORT`는 선택된 OpenAI 경로와 동일 테스트 옵션에만 적용한다. 비어 있으면 공급자 기본 추론 수준을 사용한다. 현재 메인 등록표는 `gpt-5.4-mini`를 승인하고 `activation_allowed=true`로 두며, WAS 기본 공급자는 `none`이다. 실제 호출에는 승인된 환경에서 `AI_CHAT_PROVIDER=openai`와 비밀 키를 명시해야 한다. 실제 SDK timeout 60초, Gateway 재시도/동시 전송 제한은 변경하지 않는다.
