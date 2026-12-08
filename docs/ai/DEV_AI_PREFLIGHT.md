# DEV AI 배포 전 확인표 (#126 → #120 / #70)

## 적용 범위와 담당

#126의 SDK 재시도 차단과 ANALYZE 응답 안정성 변경 및 [#120](https://github.com/won-payday/backend/issues/120)의 운영 공급자 구현에 대한 배포 선행 조건이다. DB 준비·적용은 [#70](https://github.com/won-payday/backend/issues/70)이 담당한다. 이 문서는 #38의 기존 런타임 비밀 전달 계약을 유지하며 인프라 설정·등록표·실제 DEV를 변경하지 않는다. #126과 #120의 정확한 최종 배포 SHA 및 현재 설정을 대조한다. PR 후보의 검증은 배포 완료가 아니다.

## 1. WAS 기동 전 점검 (인프라 담당 + 백엔드 담당)

| 점검 대상 | #120 구현 기준 |
|---|---|
| `AI_CHAT_PROVIDER` | none(기본)/openai/gemini 중 하나 |
| `SPRING_AI_MODEL_CHAT` | 미설정 또는 정확히 `none`. `openai`/`gemini` 등 다른 값은 OFF에서도 WAS 기동 실패 |
| `OPENAI_MODEL`, `GEMINI_MODEL` | 선택 공급자의 정확한 승인 모델 |
| `OPENAI_REASONING_EFFORT` | OpenAI만 공란(공급자 기본값)/low/medium/high; Gemini/OFF 무시. [시연 전환 가이드](GPT_DEMO_SWITCH.md) |
| `OPENAI_API_KEY`, `GEMINI_API_KEY` | 선택 공급자 키만 안전하게 런타임 주입(또는 승인된 configtree의 app.ai.*.api-key) |
| `SPRING_AI_OPENAI_MAX_RETRIES`, `SPRING_AI_OPENAI_CHAT_MAX_RETRIES` | 미설정 또는 0 |
| 공통/채팅별 Spring AI base URL·키·모델·response format 직접 override | 새 명시적 공급자 설정에 사용하지 않음. 잔존 설정 제거 |
| `SPRING_AI_OPENAI_TIMEOUT` / `SPRING_AI_OPENAI_CHAT_TIMEOUT` | 과거 override 제거. #120은 `LlmProvider`에서 SDK timeout 60초 고정(환경 설정으로 변경되지 않음) |
| 관측 로그 | 프롬프트/응답 본문 비활성 |

- [ ] 인프라 PR [#22](https://github.com/won-payday/infra/pull/22)의 가동 LXC 구성 사본은 `dev/runtime/compose.was.yml`에서 AI_CHAT_PROVIDER=none 고정 및 configtree 비밀 주입을 사용한다. 실제 가동 파일·Jenkins 관리자 설정·Spring 프로필/외부 설정 우선순위·JVM 인자 등을 루비님과 대조한다. `SPRING_JPA_HIBERNATE_DDL_AUTO=validate` 및 기존 DB/JWT 계약을 변경하지 않는다.
- [ ] **머지/자동 배포 전 필수:** 루비님은 Compose/override·Jenkins 런타임 환경·configtree·외부 프로필·SPRING_APPLICATION_JSON·JVM/실행 인자를 대조하여 실제 유효 `spring.ai.model.chat=none`을 확인한다. 잔존 `SPRING_AI_MODEL_CHAT=openai` 또는 `gemini`를 제거하거나 `none`으로 수정한다. 공급자 선택은 `AI_CHAT_PROVIDER` 하나로 관리하며 `app.ai.provider`를 중복 override하지 않는다. 현재 인프라 #22 후보 파일에는 `AI_CHAT_PROVIDER: "none"`이 있고 `SPRING_AI_MODEL_CHAT`은 직접 선언되어 있지 않지만, 실제 가동 서버 설정을 확인한 결과는 아니다. OFF 기동과 선택 공급자 기동을 격리 환경에서 확인하고 유효 설정의 PASS/FAIL만 공유한다. `AI_CHAT_PROVIDER=none`이어도 `SPRING_AI_MODEL_CHAT`이 `none`이 아니면 먼저 기동 실패한다.
- [ ] 승인된 비밀 관리 경로로 WAS에만 키를 전달한다. configtree 예시는 [AI 개발 가이드](README.md#dev-배포-연동) 참고. 파일·컨테이너 사용자 권한과 유효 설정을 격리 기동에서 확인한다. 전체 env/Compose 렌더링·inspect·Actuator env/configprops를 출력하거나 채팅에 공유하지 않는다. 공급자·모델·재시도·JSON 모드·키 존재 여부와 승인 여부만 결과로 남긴다.
- [ ] 잘못된 공급자, 누락 키, 0이 아닌 SDK 재시도, 본문 관측 활성화는 활성 공급자 WAS 기동 실패로 처리한다. SDK timeout은 60초 고정이며 이전 Spring timeout 속성은 무시되므로 남기지 않는다. 추후 timeout 변경은 코드 변경·회귀 검증·새 빌드가 필요하다. 60초는 전체 분석 완료 시간 보장이 아니다. none은 실제 어댑터를 만들지 않는다. 등록표 미승인/모델 불일치는 외부 호출 금지 상태다.
- [ ] #70의 DB/세션 호환성과 작업권을 확인한다. 승인된 digest 배포에서 WAS만 재생성한다. 단순 restart로 환경 변경을 반영했다고 간주하지 않는다. `dev/runtime/deploy.sh was <승인된 이미지 digest 참조>`의 실제 실행 경로·락·상태 기록·헬스체크를 인프라 담당자와 확인한다. 현재 스크립트의 이미지 롤백은 이전 환경 설정까지 자동 복구하지 않으므로 이전 호환 설정도 준비한다. 실제 실행은 승인 후에만 한다.

## 2. Gemini 운영 활성화 조건 (#120)

| 설정 | 기대값 |
|---|---|
| AI_CHAT_PROVIDER | gemini |
| GEMINI_MODEL | gemini-3.5-flash-lite 또는 별도 승인·검증 모델 |
| GEMINI_API_KEY | 승인된 Gemini 키, OpenAI 키 재사용 금지 |
| 실제 SDK endpoint | https://generativelanguage.googleapis.com/v1beta/openai/ |
| SDK response_format | json_object |
| SDK timeout / maxRetries | 60초 / 0 |
| 등록표 | 별도 시연 활성화 변경안: activation_allowed=true, approved_models.gemini=[gemini-3.5-flash-lite], openai=[] |

- [ ] #120 실제 SDK loopback에서 두 공급자 요청 및 오류 시 1회 HTTP 전송, 잘못된 설정 차단과 OFF, 등록표/모델 불일치 검증. #126의 Gateway/금융/보안/작업권 회귀 확인.
- [ ] 로컬 Gemini의 355309d 비기밀 smoke와 MAXIMUM/INJECTED·SKIP/INJECTED 성공은 이전 격리 검증 근거다. 운영 공급자 구현·실제 당일 시연 완료와 구분한다. JSON 모드가 모든 오류를 막는다는 보장은 없다.
- [ ] #127은 호출 통로 구현이며 머지만으로 AI가 켜지지 않는다. 이 후속 활성화 변경안은 서버 운영 등록표에서 Gemini 모델 한 개만 허용하는 후보이다. 기본 AI_CHAT_PROVIDER=none 유지; PR 검토 중/병합 전에는 실제 활성화 또는 배포 완료가 아니다. #58/#68의 검증 근거·미확인 범위와 공급자별 외부 전송/데이터 정책·비용·명시적 운영 승인 근거를 기록한 뒤 별도 활성화 PR에서 서버 운영 등록표의 `activation_allowed`와 `approved_models`에 정확한 승인 조합을 검토한다. Gemini만 승인되면 Gemini의 승인 모델만 등록하고 OpenAI 목록은 비워 둔다. 팀 원본 등록표/프롬프트는 수정하지 않는다. 로컬 테스트용 true 및 테스트 데이터/설정은 배포에 포함하지 않는다. 등록표는 이미지 내부 classpath 리소스이므로 활성화 PR 병합 커밋에서 새 이미지를 빌드하고 digest를 확인한다. 환경변수 변경만으로 활성화할 수 없다.
- [ ] 승인 후 최종 배포 SHA에 대응하는 #70 날짜별 archive(동일 SHA 생성 또는 [승인된 호환 증빙](../seed/v2.1/demo-date/ARCHIVE_VERSIONING.md))·체크섬·격리 복원 및 기존 DEV 상태/백업/쓰기 중단·복구 경계를 확인한다. 기존 DEV를 이미 준비했다면 새 archive를 임의로 재적재하지 말고 #70 담당자와 정합성 및 보존 절차를 확인한다. 이후 승인된 런타임 설정으로 WAS 재생성·헬스체크 → 비기밀 연결 → 당일 합성 금융 분석 → FE 통합 및 실패/복구 검증. 장애 시 분석 시작/재개 차단 및 작업권 확인 후 none으로 변경하고 WAS 재생성; 필요시 이전 호환 이미지와 설정을 복구한다. 자동 공급자 전환, 공유 DB 초기화, 금융 검증 완화 금지.

## 3. 조회·재시도 및 시연 확인

API-16은 고객 및 세션 행 잠금 안에서 만료된 작업권과 확정된 PLAN 소진 기록을 좁은 조건에서 FAILED로 복구할 수 있다. 조회는 모델을 호출하거나 TTL을 연장하지 않는다. API-15에서 새 멱등 키로만 명시 재시도한다. FE는 같은 runId의 중첩 폴링을 피하고 대기 종료 상태를 구분한다. 시연 규모의 잠금 대기/응답 시간은 실제 DEV에서 확인한다. 부하 검증 없이 병목이 없다고 단정하지 않는다. 자세한 내용은 [FE 연동 가이드](../api/FRONTEND_GUIDE.md)와 [OpenAPI](../api/openapi.yaml)를 따른다.

## 4. 완료 기록 (실제 확인 후 체크)

- [ ] 인프라 담당자의 DEV 유효 AI 설정 확인(비밀값 제외)
- [ ] #126 및 #120의 실제 배포 SHA/팀 승인/전체 CI 확인
- [ ] 격리 기동 및 재시도/JSON 모드 확인
- [ ] #70 데이터 보존·배포 순서·복구 조건 확인
- [ ] DEV 기동·헬스·승인된 실제 AI 및 FE 통합 시연 확인

현재 이 문서 작성 시 실제 DEV 접속·설정 변경·배포·실호출은 수행하지 않았다.
