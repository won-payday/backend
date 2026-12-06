# DEV AI 배포 전 확인표 (#126 → #120 / #70)

## 적용 범위와 담당

#126의 SDK 재시도 차단과 ANALYZE 응답 안정성 변경에 대한 배포 선행 조건이다. 실제 운영 Gemini 구현은 [#120](https://github.com/won-payday/backend/issues/120), DB 준비·적용은 [#70](https://github.com/won-payday/backend/issues/70)이 담당한다. 이 문서는 #38의 기존 런타임 비밀 전달 계약을 유지하며 인프라 설정·등록표·실제 DEV를 변경하지 않는다. #126과 #120의 정확한 최종 배포 SHA 및 현재 설정을 대조한다. PR 후보의 검증은 배포 완료가 아니다.

## 1. WAS 기동 전 점검 (인프라 담당 + 백엔드 담당)

| 점검 대상 | 확인할 조건 |
|---|---|
| `AI_CHAT_PROVIDER` / `SPRING_AI_MODEL_CHAT` | #126 기준 유효 Spring chat 값은 none 또는 openai. none일 때 DisabledLlmClient 사용. gemini 값은 #120 구현 확인 전 사용 금지 |
| `SPRING_AI_OPENAI_MAX_RETRIES` | 미설정(기본 0) 또는 0 |
| `SPRING_AI_OPENAI_CHAT_MAX_RETRIES` | 미설정(기본 0) 또는 0 |
| `OPENAI_MODEL`, `SPRING_AI_OPENAI_CHAT_MODEL` | 승인된 공급자 모델과 실제 유효 모델 일치 |
| `OPENAI_API_KEY`, `SPRING_AI_OPENAI_API_KEY`, `SPRING_AI_OPENAI_CHAT_API_KEY` | 승인된 공급자와 일치하는 키 존재 여부만 확인. 값 조회/공유 금지 |
| 공통/채팅별 base URL 및 response format | 선택 공급자와 같은 설정. 다른 공급자의 override 잔존 금지 |
| 프롬프트/응답 관측 로그 | log-prompt 및 log-completion 비활성 유지 |

- [ ] 루비님이 배포에 사용되는 실제 Compose override, Jenkins/런타임 주입, Spring 프로필, 외부 설정 파일, SPRING_APPLICATION_JSON, JVM 시스템 속성 및 실행 인자 등 설정 우선순위를 확인한다. 환경 변수 이름만 확인해 끝내지 말고 최종 유효 모델 옵션과 비교한다. 실제 배포 구성은 인프라 담당자 확인 전 미확인이다.
- [ ] 설정 및 키 확인은 권한 있는 환경에서만 수행하고 공유 결과는 공급자·모델·재시도 0 여부·JSON 모드·키 존재 여부 및 승인 여부의 PASS/FAIL로 한정한다. 전체 env/Compose 렌더링·컨테이너 inspect·Actuator env/configprops 출력, 비밀값·내부 접속 정보를 채팅·로그·이슈에 복사하지 않는다. 진단을 위해 Actuator 공개 범위를 늘리지 않는다.
- [ ] 활성 OpenAiLlmClient는 실제 모델 옵션 maxRetries != 0이면 생성자에서 예외를 던진다. 자동 Jenkins 배포 전에 두 설정과 추가 override를 점검하고, 같은 배포 빌드·승인된 설정을 격리 환경에서 먼저 기동 확인한다. AI none이면 이 어댑터의 검사는 실행되지 않는다. 잘못된 설정을 우회하기 위해 코드의 안전 검사나 금융 검증을 제거하지 않는다.
- [ ] 승인된 배포 절차에서 WAS 기동·기존 Actuator health·Gateway 경유 API 확인. 헬스체크에 실제 모델 호출을 넣지 않는다. 기동 실패 시 기존 정상 빌드/설정 복구 절차를 인프라 담당자와 적용하고 #70의 DB/세션 호환성 및 백업 경계를 확인한다. 승인 없는 자동 공급자 전환 금지.

## 2. Gemini 운영 활성화 조건 (#120)

현재 #126에서 Gemini JSON_OBJECT를 설정하는 실제 경로는 src/test의 LiveProviderSettings와 비기밀 smoke이다. 테스트 설정을 DEV 적용 완료로 간주하지 않는다. #120 담당자가 최종 운영 설정의 이름과 우선순위를 확정해야 한다.

OpenAI 호환 API 사용 시 **다음 실제 Spring 설정값**이 서로 일치하는지 검증한다. 아래 환경 변수는 Spring 바인딩 예시이지 #126에서 새로운 운영 공급자 선택 기능을 제공한다는 의미가 아니다. #120의 최종 설정 매핑을 따른다.

| 설정 | 기대값 |
|---|---|
| `SPRING_AI_OPENAI_BASE_URL`, `SPRING_AI_OPENAI_CHAT_BASE_URL` | https://generativelanguage.googleapis.com/v1beta/openai/ (공통·채팅별 충돌 없음) |
| `SPRING_AI_OPENAI_CHAT_MODEL` | gemini-3.5-flash-lite 또는 별도 승인·검증 모델 |
| `SPRING_AI_OPENAI_CHAT_RESPONSE_FORMAT_TYPE` | JSON_OBJECT |
| 공통 및 채팅별 API key 설정 | 같은 승인된 Gemini 키를 안전한 런타임 주입으로 전달(다른 공급자 키 혼용 금지) |
| 공통 및 채팅별 max-retries | 0 |

- [ ] #120의 실제 운영 경로가 JSON_OBJECT를 SDK의 response_format.type=json_object로 전송하는지 외부 비용 없는 loopback/설정 테스트로 확인한다. 필수 모드 누락·잘못된 공급자 설정·키 누락 시 안전 차단과 기존 OFF/OpenAI 경로 회귀 검증을 포함한다. 기존 엄격한 서버 검증·Gateway 재시도 한도를 유지한다.
- [ ] 로컬 Gemini JSON 모드 실호출은 355309d의 비기밀 smoke 및 MAXIMUM/INJECTED·SKIP/INJECTED 성공 사례로 확인했다. 실제 운영 설정은 별도이며 JSON 모드가 모든 오류를 막는다는 보장은 없다. 팀 운영 활성화 승인 및 비용 한도를 확인한 뒤 비기밀 연결, 승인된 당일 합성 금융 분석 및 FE 통합 검증을 진행한다.
- [ ] 등록표 activation_allowed의 운영 승인 잠금, 공급자별 입력 전송 승인, 키/모델/비용, OFF 및 복구 절차를 확인한다. 로컬 테스트의 true를 배포에 가져오지 않는다.

## 3. 조회·재시도 및 시연 확인

API-16은 고객 및 세션 행 잠금 안에서 만료된 작업권과 확정된 PLAN 소진 기록을 좁은 조건에서 FAILED로 복구할 수 있다. 조회는 모델을 호출하거나 TTL을 연장하지 않는다. API-15에서 새 멱등 키로만 명시 재시도한다. FE는 같은 runId의 중첩 폴링을 피하고 대기 종료 상태를 구분한다. 시연 규모의 잠금 대기/응답 시간은 실제 DEV에서 확인한다. 부하 검증 없이 병목이 없다고 단정하지 않는다. 자세한 내용은 [FE 연동 가이드](../api/FRONTEND_GUIDE.md)와 [OpenAPI](../api/openapi.yaml)를 따른다.

## 4. 완료 기록 (실제 확인 후 체크)

- [ ] 인프라 담당자의 DEV 유효 AI 설정 확인(비밀값 제외)
- [ ] #126 및 #120의 실제 배포 SHA/팀 승인/전체 CI 확인
- [ ] 격리 기동 및 재시도/JSON 모드 확인
- [ ] #70 데이터 보존·배포 순서·복구 조건 확인
- [ ] DEV 기동·헬스·승인된 실제 AI 및 FE 통합 시연 확인

현재 이 문서 작성 시 실제 DEV 접속·설정 변경·배포·실호출은 수행하지 않았다.
