# AI 프롬프트 관리

현재 개발 검토 기준은 [v5 성향별 계약](../../../../docs/ai/personas-v5/README.md)과 [등록표](personas-v5/registry.json)입니다. 이전 v3/v4 프롬프트와 Schema 및 형식 예시는 [문서 보관소](../../../../docs/ai/archive/README.md)로 이동했습니다. 구버전 `loadWithCommon` 및 RESPOND/FINALIZE 호출을 사용하지 않습니다.

v5도 첨부 원문 대조 및 팀 승인 전 실제 호출하지 않습니다(`activation_allowed: false`). #65의 기존 로더·입력 조립·테스트를 최신 계약에 맞춰 전환해야 합니다. 실제 모델 호출, 고객 정보 및 검산 정답 로그 노출 금지.

`PromptLoader.load`는 서버가 정한 상대 `.md`·`.txt` 경로 또는 등록표의 `prompts/` 접두어가 포함된 경로를 읽습니다. `smoke/system.md`는 연결 확인 전용입니다. 등록표에 따른 결합 및 활성화 검사·호출은 #65의 범위이며 이 로더 자체는 실제 호출을 수행하지 않습니다.
