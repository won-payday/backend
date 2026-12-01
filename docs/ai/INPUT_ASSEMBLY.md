# AI 입력 조립 - v5 전환 상태 (#24)

최신 기준은 [personas-v5/README.md](personas-v5/README.md) 및 [WIRE_CONTRACT.md](personas-v5/WIRE_CONTRACT.md)이다.

기존 분야별 AI 입력 조립기, 총괄 조립기 및 관련 검증은 활성 소스에서 제외했다. #65 통합 커밋 `589920f`의 공통 조회 및 등록표 연결만 이관한다. #14의 Entity/Repository를 선행으로 사용하며, 해당 매핑 PR 머지 후 이 변경 커밋만 최신 develop에 적용하여 별도 PR을 연다. 참고용 구현은 [archive/v3/integration-baseline](archive/v3/integration-baseline/) 및 이전 커밋 `f8deb257013997713bcfaec215b29c128c7aff09`에서 확인할 수 있다.

- FinancialDataQueryService / FinancialSnapshot의 공통 고객 금융 조회를 v2.1 매핑에 맞춘다. 조회 결과는 서버 내부 자료이며 고객 응답 또는 모델 요청으로 직접 전달하지 않는다.
- V5PromptRegistry가 최신 등록표의 14개 프롬프트 키를 원문 → 공통 부록 → 단계별 부록 순으로 조합한다. 검증기/스키마/등록표는 develop 원본을 사용한다.
- activation_allowed=false 유지. 실제 LLM 요청은 연결하지 않는다.
- #65 일반 CI와 격리 조회 검증 통과 기록은 이전 통합 커밋 기준이다. 분리 PR CI와 #13 통합 조회 검증은 별도로 수행한다.
- 남은 작업: 검증된 공통 fact pack 구성, 결정적 금융 계산과 독립 검산, 역할별 v5 요청/응답 변환 및 가명 처리, 질문/재계산 흐름, 9턴 회의, 세션 상태 전이 및 API 연계.
