# AI 프롬프트 관리

최신 목표 및 현행 구현의 차이는 [v5 성향별 계약](../../../../docs/ai/personas-v5/README.md)과 [등록표](personas-v5/registry.json)입니다. 이전 v3/v4 프롬프트와 Schema 및 형식 예시는 [문서 보관소](../../../../docs/ai/archive/README.md)로 이동했습니다. 구버전 `loadWithCommon` 및 RESPOND/FINALIZE 호출을 사용하지 않습니다.

현재 등록표는 `activation_allowed: true`이며 승인 모델 `gpt-5.4-mini`를 허용합니다. 다만 WAS 기본 공급자는 `none`이므로 `AI_CHAT_PROVIDER=openai`와 승인된 비밀 설정이 없으면 실제 모델 호출은 꺼져 있습니다. #150 원본 브랜치에서 사용한 잠금 설정은 해당 PR 작업 당시의 이력이며, 이 백포트는 메인의 승인 등록표와 일치시킵니다. 팀 승인된 합성 데이터로만 실제 검증을 진행하고 고객 정보 및 검산 정답을 로그에 남기지 않습니다. 12/01 대조 기록과 현재 코드의 최종 동일 SHA 검증은 구분합니다. 전환 대상인 고정 9턴 런타임과 목표 7~19회 흐름은 작업 시점의 실제 코드와 테스트에서 확인합니다.

`PromptLoader.load`는 서버가 정한 상대 `.md`·`.txt` 경로 또는 등록표의 `prompts/` 접두어가 포함된 경로를 읽습니다. `smoke/system.md`는 연결 확인 전용입니다. 등록표 결합 및 활성화 검사는 `V5PromptRegistry`와 `V5ModelGateway`가 담당하며, 로더 자체는 실제 호출을 수행하지 않습니다. 실제 WAS 호출은 등록표에서 공급자·정확한 모델이 승인되고 `AI_CHAT_PROVIDER`와 키가 설정되어야 합니다. 현재 메인 등록표는 `gpt-5.4-mini`를 승인하고 활성화하지만, 기본 공급자는 `none`입니다. 따라서 승인된 환경에서 공급자를 명시적으로 켜고 비밀을 주입하기 전에는 호출되지 않습니다.

**#135~#150 통합 계약 검증:** OPEN의 결합 프롬프트, wire, 스키마, 검증기가 바뀌었으므로 이전 #128 실모델 결과는 새 계약의 통과 증거가 아닙니다. 변경 계약을 [검증 절차](../../../../docs/ai/VERIFICATION_RUNBOOK.md)에 따라 동일 SHA로 검증한 결과와 리뷰 상태를 별도로 기록합니다. #150 당시의 activation 잠금은 PR 이력이며, 메인 백포트는 `gpt-5.4-mini` 승인과 메인 `activation_allowed: true`를 보존합니다. 실제 배포 전에는 최종 SHA의 CI 및 팀 리뷰를 확인합니다.


#136/#150 작업 이력: OPEN/CHALLENGE/REPLY 서버 부록의 실제 발언 작성·검증 계약을 변경했습니다. 당시 PR은 Draft/검증 대기였으며 activation 잠금을 사용했습니다. 이 백포트에서는 메인의 승인 등록표를 유지하고, 계약 검증·리뷰·CI 결과를 새 SHA 기준으로 확인합니다.


## 12/07 자연어 원문 보존 — #135~#137 통합 Draft (최신)
기존 명사구/접두사/어미 제한 대신 팀 원문에 따라 자유 자연어를 작성하도록 서버 부록 OPEN/CHALLENGE/REPLY/COMPARE를 변경했다. 별도 `public-text-review.txt` 및 `review_id`/`decision`/`reason_code` 스키마를 추가했다. 원문 14종과 승인 모델 목록은 유지한다. 생성·검토 호출 수는 실행 설정 및 `LIVE_AI_REPORT.md`를 기준으로 확인한다. 검토 역시 외부 모델 호출이므로 팀 승인된 합성 입력과 검증 범위에서만 실행하며, 검토 결과가 금융 검산을 대신하지 않는다. 메인 등록표는 `activation_allowed: true`다.
