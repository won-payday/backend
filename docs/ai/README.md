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

## DEV 배포 연동

기존 인프라 구성([backend #34](https://github.com/won-payday/backend/pull/34), [infra #8](https://github.com/won-payday/infra/issues/8))을 유지한다. Jenkins의 이미지 빌드·테스트에는 실제 API 키를 제공하지 않는다. AI를 활성화할 때만 승인된 비밀 관리 경로를 통해 WAS 컨테이너 런타임에 다음 값을 주입한다.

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
- PromptLoader: 서버에서 고정한 classpath Markdown 경로 로딩

```java
String system = promptLoader.load("smoke/system.md");
String response = llmClient.generate(system, "연결 확인");
```

위 코드는 서버 내부 호출 예제이며 공개 API를 만들지 않는다. 실제 호출은 비용이 발생한다. 모델 가용성과 API 키 권한은 팀 API 프로젝트에서 확인한다.

최종 금융 프롬프트/입출력 DTO/구조화 JSON 및 무결성 검증/재분석 오케스트레이션은 별도 이슈에서 구현한다. loadWithCommon은 공통 프롬프트 등록 후 사용한다. 일반 문자열 응답은 금융 분석 성공을 의미하지 않는다. 실제 금융거래는 수행하지 않는다.

## 테스트
```powershell
.\gradlew.bat test
```
기본 테스트는 Mockito 및 프롬프트 로딩으로 검증하며 OpenAI API를 호출하지 않는다. 실제 연결 확인은 별도 승인된 키와 합성 데이터로 진행한다.
