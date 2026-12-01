# 프론트 화면용 Mock (v0.2.0-review)

모든 파일은 합성 예시. 실제 API 호출/금융 기대값/실행 가능성 검증이 아니다. candidates의 금액은 12/01 기획안의 설명용 가상 예시이며 P01 seed와 다르다. **실제 개발·발표 시연용 데이터가 아니다.** 실제 시연은 기존 P01 금융 데이터 기준으로 진행하며 별도 시연 Mock을 정합화해야 한다. 모든 후보 selectable=false. 실제 검증값이 없으므로 조건부/보류를 표시한다. 선택·승인·실행의 요청 및 응답 형태는 OpenAPI를 참고(각 예시는 독립 구조 예시로 한 번의 실제 연속 성공 시나리오가 아님). MSW에서는 HTTP 상태와 envelope를 함께 모의하고 성공 UI 테스트에는 실제 실행을 하지 않는 별도 fixture를 사용한다.

- [running](./running.json)
- [question](./question.json)
- [meeting](./meeting.json)
- [blockedComparison](./blockedComparison.json)
- [candidates](./candidates.json)
- [editComparison](./editComparison.json)
- [executionCheck](./executionCheck.json)
- [executionPending](./executionPending.json)
- [dashboardEmpty](./dashboardEmpty.json)
- [conflict](./conflict.json)
