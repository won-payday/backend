# AI 프롬프트 관리

최신 목표 및 현행 구현의 차이는 [v5 성향별 계약](../../../../docs/ai/personas-v5/README.md)과 [등록표](personas-v5/registry.json)입니다. 이전 v3/v4 프롬프트와 Schema 및 형식 예시는 [문서 보관소](../../../../docs/ai/archive/README.md)로 이동했습니다. 구버전 `loadWithCommon` 및 RESPOND/FINALIZE 호출을 사용하지 않습니다.

v5도 첨부 원문 대조 및 팀 승인 전 실제 호출하지 않습니다. #120 공급자 구현 당시 서버 운영 등록표는 잠금 상태(`activation_allowed: false`)였으며, 별도 시연 활성화 변경안은 Gemini의 `gemini-3.5-flash-lite`만 허용합니다. PR 검토 중 또는 승인·배포 전에는 실제 운영 활성화로 간주하지 않습니다. 12/01 대조 기록은 당시 원문 기준입니다. #24/#21/#90의 질문·첫 발표·선택형 의견 구현이 develop에 병합되었습니다. 원문 대조 이력과 최종 동일 SHA 검증은 구분합니다. 현재 운영 등록표 true와 #150 Draft false 및 WAS 기본 OFF를 구분하며 [최종 제출본 정리](../../../../docs/FINAL_DELIVERY.md)를 참조합니다. 전환 대상인 고정 9턴 런타임과 목표 7~19회 흐름을 구분하고 작업 시점의 실제 코드와 테스트에서 전환 여부를 확인합니다. 실제 모델 호출, 고객 정보 및 검산 정답 로그 노출 금지.

`PromptLoader.load`는 서버가 정한 상대 `.md`·`.txt` 경로 또는 등록표의 `prompts/` 접두어가 포함된 경로를 읽습니다. `smoke/system.md`는 연결 확인 전용입니다. 등록표에 따른 결합 및 활성화 검사는 기존 V5PromptRegistry/V5ModelGateway의 책임이며 이 로더 자체는 실제 호출을 수행하지 않습니다. #120 이후 실제 WAS 호출은 등록표의 activation_allowed 및 approved_models에 선택한 공급자·정확한 모델이 함께 승인되어야 합니다. 시연 활성화 변경안의 운영 등록표는 Gemini 승인 조합 한 개와 빈 OpenAI 목록만 포함합니다. 팀 원본 등록표는 변경하지 않습니다. WAS 기본 공급자 none, #58/#68 검증과 팀 승인, 승인된 시연 런타임 비밀 주입 및 별도 배포 조건을 유지합니다.
