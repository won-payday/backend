# AI 프롬프트 관리

최신 목표 및 현행 구현의 차이는 [v5 성향별 계약](../../../../docs/ai/personas-v5/README.md)과 [등록표](personas-v5/registry.json)입니다. 이전 v3/v4 프롬프트와 Schema 및 형식 예시는 [문서 보관소](../../../../docs/ai/archive/README.md)로 이동했습니다. 구버전 `loadWithCommon` 및 RESPOND/FINALIZE 호출을 사용하지 않습니다.

v5도 첨부 원문 대조 및 팀 승인 전 실제 호출하지 않습니다(`activation_allowed: false`). 12/01 대조 기록은 당시 원문 기준입니다. #24/#21/#90에서 12/04 제공 원문·등록표·입력 MD·서버 부록·스키마·검증기·테스트를 최신 계약에 맞춰 전환해야 합니다. 전환 대상인 고정 9턴 런타임과 목표 7~19회 흐름을 구분하고 작업 시점의 실제 코드와 테스트에서 전환 여부를 확인합니다. 실제 모델 호출, 고객 정보 및 검산 정답 로그 노출 금지.

`PromptLoader.load`는 서버가 정한 상대 `.md`·`.txt` 경로 또는 등록표의 `prompts/` 접두어가 포함된 경로를 읽습니다. `smoke/system.md`는 연결 확인 전용입니다. 등록표에 따른 결합 및 활성화 검사는 기존 V5PromptRegistry/V5ModelGateway의 책임이며 이 로더 자체는 실제 호출을 수행하지 않습니다. #120 이후 실제 WAS 호출은 등록표의 activation_allowed 및 approved_models에 선택한 공급자·정확한 모델이 함께 승인되어야 합니다. 현재 운영 목록은 비어 있으며 실제 모델 활성화는 #58/#68 검증과 팀 승인 이후 별도 PR에서 진행합니다.
