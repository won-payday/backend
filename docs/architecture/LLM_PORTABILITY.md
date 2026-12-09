# LLM 공급자 교체 및 금융권 내부망 전환 설계

상태: 구현된 분리 구조와 검증 준비, 내부망 도입 목표를 구분한다. #121은 로컬 공급자 교체 검증, #120은 WAS 공급자 선택 구현 및 별도 시연용 모델 승인·활성화·DEV 검증이다. 실제 내부망 LLM 설치, 사내 승인 및 망분리 규제 적합성 입증은 범위 밖이다.

```mermaid
flowchart TB
    FE["WON 뱅킹 / 페이데이 UI"] --> API["Spring Boot API · 인증 / 소유권"]
    API --> FIN["Java 금융 원천 검산 · 필수 배정 · 허용 옵션"]
    FIN --> INPUT["역할별 최소 정보 · 가명 참조"]
    INPUT --> GW["V5ModelGateway · 프롬프트/JSON 계약"]
    GW --> CLIENT["LlmClient 인터페이스"]
    CLIENT --> CONFIG["LlmConfiguration · 공급자/모델 승인"]
    CONFIG --> OA["OpenAiLlmClient / Spring AI"]
    CONFIG --> OFF["DisabledLlmClient · 호출 차단"]
    OA --> OPENAI["OpenAI 호환 API"]
    OA --> GEMINI["Gemini 호환 API · JSON_OBJECT"]
    OA -. 향후 승인 및 검증 .-> PRIVATE["내부망 LLM 서버 (vLLM / Ollama 등)"]
    OPENAI --> GW
    GEMINI --> GW
    PRIVATE -. 응답 .-> GW
    GW --> VERIFY["Java 원금/필수/옵션/근거 검증"]
    VERIFY --> RESULT["검산 완료 후보 · 고객 승인 · 모의 실행"]
```

| 구분 | 현재 상태 / 원칙 |
| --- | --- |
| 호출 경계 | `LlmClient` 인터페이스, `OpenAiLlmClient`, `DisabledLlmClient` 구현. Spring AI OpenAI 어댑터를 사용한다. |
| 요청/응답 | `V5ModelGateway`가 등록표·요청·JSON·참조·응답을 검사한다. 고객별 원천/선택 원금 및 실행 권한은 Java가 검증한다. 모델 응답은 그 자체로 금융거래 승인이나 실행 명령이 아니다. |
| 로컬 검증 | #121 로컬 검증 경로에서 출발하여 #120이 운영 LlmProvider 옵션을 공유한다. 프로젝트 입력 전송 승인은 선택한 공급자와 일치해야 하며 다른 공급자로 자동 승계되지 않는다. Gemini 실제 연결과 P01 전체 모델 검증은 실행 결과가 있을 때만 PASS. 모델에 따라 응답 품질, 파라미터, 도구/JSON 계약 및 토큰 사용량이 달라질 수 있다. |
| DEV/PRD | WAS 환경 설정에서 none/openai/gemini를 선택한다. 등록표 활성화 및 정확한 모델 승인 필요. 고정 HTTPS 주소, 공급자별 키, SDK 재시도 0, Gemini JSON_OBJECT. 승인된 구성으로 WAS 재생성 및 검증하며 런타임 고객 요청으로 선택할 수 없다. 실제 배포/내부망 운영 완료 아님. |
| 내부망 목표 | 내부 추론 서버의 OpenAI 호환 인터페이스 또는 별도 `LlmClient` 구현을 도입하는 경로를 검토한다. 실제 금융권 배포 전 외부 egress 차단, 내부 TLS/인증·접근 권한, 데이터 반출/저장·로그 정책, 모델/버전 관리, 보안·정확성·성능·장애 복구를 검증해야 한다. 내부망이라는 사실만으로 안전성이나 규제 준수가 보장되지 않는다. |

### 발표 표현 예시

“금융권의 내부망과 고객 금융정보 보호 요구를 고려해 모델 호출과 금융 계산·검증을 분리했습니다. 현재는 OpenAI 호환 어댑터를 공유하는 OpenAI/Gemini/OFF 선택 구조를 구현하고, 합성 데이터 기반 공급자별 검증을 구분해 기록합니다. 향후 승인된 내부 LLM으로 전환하더라도 금융 업무 규칙을 서버에서 유지하는 구조를 목표로 하며, 실제 내부망 구축 및 운영 보안 검증은 후속 과제입니다.”

실제 Gemini/OpenAI 연결 및 금융 통합 결과가 확보되면 테스트 ID, 대상 모델/버전·커밋·원천, PASS/FAIL/NOT_RUN 근거를 추가한다. 연결 성공만으로 금융 검증이나 내부망 전환 완료를 주장하지 않는다.

참고: [Spring AI OpenAI Chat 설정](https://docs.spring.io/spring-ai/reference/api/chat/openai-chat.html), [Gemini OpenAI 호환 API](https://ai.google.dev/gemini-api/docs/openai), [Gemini 요금 및 무료 이용 데이터 정책](https://ai.google.dev/gemini-api/docs/pricing). 실제 호출 방법은 [AI 개발 가이드](../ai/README.md) 및 [검증 가이드](../ai/VERIFICATION_RUNBOOK.md).
