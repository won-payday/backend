# DEV AI 배포 전 확인표 (#126 → #120 / #70)

## 적용 범위와 담당

#126의 SDK 재시도 차단과 ANALYZE 응답 안정성 변경 및 [#120](https://github.com/won-payday/backend/issues/120)의 운영 공급자 구현에 대한 배포 선행 조건이다. DB 준비·적용은 [#70](https://github.com/won-payday/backend/issues/70)이 담당한다. 이 문서는 #38의 기존 런타임 비밀 전달 계약을 유지하며 인프라 설정·등록표·실제 DEV를 변경하지 않는다. #126과 #120의 정확한 최종 배포 SHA 및 현재 설정을 대조한다. PR 후보의 검증은 배포 완료가 아니다.

## 1. WAS 기동 전 점검 (인프라 담당 + 백엔드 담당)

| 점검 대상 | #120 구현 기준 |
|---|---|
| `AI_CHAT_PROVIDER` | none(기본)/openai/gemini 중 하나 |
| `SPRING_AI_MODEL_CHAT` | 미설정 또는 none. 직접 openai/gemini 설정 금지 |
| `OPENAI_MODEL`, `GEMINI_MODEL` | 선택 공급자의 정확한 승인 모델 |
| `OPENAI_API_KEY`, `GEMINI_API_KEY` | 선택 공급자 키만 안전하게 런타임 주입(또는 승인된 configtree의 app.ai.*.api-key) |
| `SPRING_AI_OPENAI_MAX_RETRIES`, `SPRING_AI_OPENAI_CHAT_MAX_RETRIES` | 미설정 또는 0 |
| 공통/채팅별 Spring AI base URL·키·모델·response format 직접 override | 새 명시적 공급자 설정에 사용하지 않음. 잔존 설정 제거 |
| 관측 로그 | 프롬프트/응답 본문 비활성 |

- [ ] 인프라 PR [#22](https://github.com/won-payday/infra/pull/22)의 가동 LXC 구성 사본은 `dev/runtime/compose.was.yml`에서 AI_CHAT_PROVIDER=none 고정 및 configtree 비밀 주입을 사용한다. 실제 가동 파일·Jenkins 관리자 설정·Spring 프로필/외부 설정 우선순위·JVM 인자 등을 루비님과 대조한다. `SPRING_JPA_HIBERNATE_DDL_AUTO=validate` 및 기존 DB/JWT 계약을 변경하지 않는다.
- [ ] 승인된 비밀 관리 경로로 WAS에만 키를 전달한다. configtree 예시는 [AI 개발 가이드](README.md#dev-배포-연동) 참고. 파일·컨테이너 사용자 권한과 유효 설정을 격리 기동에서 확인한다. 전체 env/Compose 렌더링·inspect·Actuator env/configprops를 출력하거나 채팅에 공유하지 않는다. 공급자·모델·재시도·JSON 모드·키 존재 여부와 승인 여부만 결과로 남긴다.
- [ ] 잘못된 공급자, 누락 키, 0이 아닌 SDK 재시도, 본문 관측 활성화는 활성 공급자 WAS 기동 실패로 처리한다. none은 실제 어댑터를 만들지 않는다. 등록표 미승인/모델 불일치는 외부 호출 금지 상태다.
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
| 등록표 | activation_allowed와 approved_models의 정확한 조합(현재 false, 빈 목록) |

- [ ] #120 실제 SDK loopback에서 두 공급자 요청 및 오류 시 1회 HTTP 전송, 잘못된 설정 차단과 OFF, 등록표/모델 불일치 검증. #126의 Gateway/금융/보안/작업권 회귀 확인.
- [ ] 로컬 Gemini의 355309d 비기밀 smoke와 MAXIMUM/INJECTED·SKIP/INJECTED 성공은 이전 격리 검증 근거다. 운영 공급자 구현·실제 당일 시연 완료와 구분한다. JSON 모드가 모든 오류를 막는다는 보장은 없다.
- [ ] #58/#68, 공급자별 외부 전송·데이터 정책 및 비용 승인 후 별도 활성화 PR에서 정확한 공급자/모델 등록과 활성화 잠금을 검토한다. 로컬 테스트용 true 및 테스트 데이터/설정은 배포에 포함하지 않는다.
- [ ] 승인 후 비기밀 연결 → 당일 합성 금융 분석 → FE 통합 및 실패/복구 검증. 장애 시 분석 시작/재개 차단 및 작업권 확인 후 none으로 변경하고 WAS 재생성; 필요시 이전 호환 이미지와 설정을 복구한다. 자동 공급자 전환, 공유 DB 초기화, 금융 검증 완화 금지.

## 3. 조회·재시도 및 시연 확인

API-16은 고객 및 세션 행 잠금 안에서 만료된 작업권과 확정된 PLAN 소진 기록을 좁은 조건에서 FAILED로 복구할 수 있다. 조회는 모델을 호출하거나 TTL을 연장하지 않는다. API-15에서 새 멱등 키로만 명시 재시도한다. FE는 같은 runId의 중첩 폴링을 피하고 대기 종료 상태를 구분한다. 시연 규모의 잠금 대기/응답 시간은 실제 DEV에서 확인한다. 부하 검증 없이 병목이 없다고 단정하지 않는다. 자세한 내용은 [FE 연동 가이드](../api/FRONTEND_GUIDE.md)와 [OpenAPI](../api/openapi.yaml)를 따른다.

## 4. 완료 기록 (실제 확인 후 체크)

- [ ] 인프라 담당자의 DEV 유효 AI 설정 확인(비밀값 제외)
- [ ] #126 및 #120의 실제 배포 SHA/팀 승인/전체 CI 확인
- [ ] 격리 기동 및 재시도/JSON 모드 확인
- [ ] #70 데이터 보존·배포 순서·복구 조건 확인
- [ ] DEV 기동·헬스·승인된 실제 AI 및 FE 통합 시연 확인

현재 이 문서 작성 시 실제 DEV 접속·설정 변경·배포·실호출은 수행하지 않았다.
