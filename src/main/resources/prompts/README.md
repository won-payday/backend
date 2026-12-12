# AI 프롬프트 관리

최신 목표 및 현행 구현의 차이는 [v5 성향별 계약](../../../../docs/ai/personas-v5/README.md)과 [등록표](personas-v5/registry.json)입니다. 이전 v3/v4 프롬프트와 Schema 및 형식 예시는 [문서 보관소](../../../../docs/ai/archive/README.md)로 이동했습니다. 구버전 `loadWithCommon` 및 RESPOND/FINALIZE 호출을 사용하지 않습니다.

v5도 첨부 원문 대조 및 팀 승인 전 실제 호출하지 않습니다. #120 공급자 구현 당시 서버 운영 등록표는 잠금 상태(`activation_allowed: false`)였습니다. 이후 #218에서 `gpt-5.4-mini`를 승인 모델 후보로 등록했으며, #150 브랜치도 해당 모델을 포함하지만 새 계약 재승인 전까지 `activation_allowed: false`를 유지합니다. PR 검토 중 또는 승인·배포 전에는 실제 운영 활성화로 간주하지 않습니다. 12/01 대조 기록은 당시 원문 기준입니다. #24/#21/#90의 질문·첫 발표·선택형 의견 구현이 develop에 병합되었습니다. 원문 대조 이력과 최종 동일 SHA 검증은 구분합니다. 현재 운영 등록표 true와 #150 Draft false 및 WAS 기본 OFF를 구분하며 [최종 제출본 정리](../../../../docs/FINAL_DELIVERY.md)를 참조합니다. 전환 대상인 고정 9턴 런타임과 목표 7~19회 흐름을 구분하고 작업 시점의 실제 코드와 테스트에서 전환 여부를 확인합니다. 실제 모델 호출, 고객 정보 및 검산 정답 로그 노출 금지.

`PromptLoader.load`는 서버가 정한 상대 `.md`·`.txt` 경로 또는 등록표의 `prompts/` 접두어가 포함된 경로를 읽습니다. `smoke/system.md`는 연결 확인 전용입니다. 등록표에 따른 결합 및 활성화 검사는 기존 V5PromptRegistry/V5ModelGateway의 책임이며 이 로더 자체는 실제 호출을 수행하지 않습니다. #120 이후 실제 WAS 호출은 등록표의 activation_allowed 및 approved_models에 선택한 공급자·정확한 모델이 함께 승인되어야 합니다. 현재 #150의 OpenAI 후보 모델은 `gpt-5.4-mini`이며 `activation_allowed: false` 잠금과 #58/#68 검증·팀 승인은 그대로 필요합니다. 팀 원본 등록표는 변경하지 않습니다. WAS 기본 공급자 none, 승인된 시연 런타임 비밀 주입 및 별도 배포 조건을 유지합니다.

**#135 계약 변경 재승인 대기 (작업 PR):** OPEN의 실제 결합 프롬프트, wire 및 검증기가 변경되므로 이전 #128 활성화/실모델 결과를 승계하지 않는다. 이 작업 브랜치 운영 등록표는 activation_allowed=false로 잠긴 상태이며 기존 승인 후보 모델 목록은 이력/향후 검증 대상으로 보존한다. 실제 호출은 [검증 절차](../../../../docs/ai/VERIFICATION_RUNBOOK.md)에 따라 새 승인 및 별도 격리 검증용 빌드에서만 진행한다. 최종 서비스 활성화는 별도 승인/변경이 필요하다. 미병합 상태에서는 기존 develop 및 DEV를 변경하지 않는다. 단, 잠금 상태로 develop에 머지·자동 배포하면 AI_DISABLED로 분석이 차단될 수 있으므로 #146은 Draft로 유지한다. 새 계약의 승인된 격리 검증 및 최종 일반 활성화 승인 후 같은 PR에서 activation_allowed=true 복구 커밋과 회귀 테스트를 반영하여 최종 CI·팀 리뷰·배포 게이트를 확인하기 전 머지 금지. 촬영 시점까지 조건을 충족하지 못하면 기존 승인 빌드를 유지한다.


#136 Draft: OPEN/CHALLENGE/REPLY 서버 부록의 실제 발언 작성/검증 계약을 변경한다. 기존 #135 activation_allowed=false 잠금 유지; #58/#68 최종 동일 계약 검증 및 일반 활성화 승인, 승인 복구 커밋·CI·배포 게이트 전 머지 금지. 


## 12/07 자연어 원문 보존 — #135~#137 통합 Draft (최신)
기존 명사구/접두사/어미 제한 대신 팀 원문에 따라 자유 자연어를 작성하도록 서버 부록 OPEN/CHALLENGE/REPLY/COMPARE를 변경했다. 별도 public-text-review.txt 및 엄격한 review_id/decision/reason_code 스키마를 추가했다. 원문 14종·기존 공급자/모델 목록은 그대로이며 registry activation_allowed=false를 유지한다. 정상 생성 7/19 + 검토 3/15회, 비교 2회. 검토도 실제 외부 모델 호출이므로 승인 범위/비용/개인정보/오수락/오거절과 전체 계약 SHA를 #58/#68/#120에서 다시 확인하기 전 활성화하지 않는다. 이전 PR 잠금 유지.
