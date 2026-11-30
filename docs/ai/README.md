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
