# P01 기반 API 화면 테스트 예시

원본: [사용자가 구축한 P01 금융 Seed](https://github.com/won-payday/backend/blob/f9be292b266e2243033347cdcd5648b0e807b0bf/docs/seed/v1/customer/customer_seed.json), P01-20261125. 원본은 수정하지 않았습니다. [원천 선별 데이터](p01-source-facts.json), [기초 합계](p01-baseline.json), [자산](assets.json), [정기지출](expenses.json), [캘린더](calendar.json)부터 사용하세요.

기초 예정금액 단순 합계: 월급 3200000, 생활비 1250000, 예정 대출 500000, 적금 300000, 기존 적금 확보금 250000, 신규 필요 50000, 잔여 1400000. 최신 기획의 계산기를 실행한 값이 아닙니다. candidates/editComparison은 **P01 원천 기준의 화면 표시용 미검증 초안**이며 각 성향의 실제 AI 결과가 아닙니다. 선택·승인·실행 불가, 목표 점수 및 금융 효과는 미확인입니다. 거래가 성공한 것으로 표시하지 마세요. 요청/응답 ID·버전·질문·선택·승인·실행 상태는 화면 동작을 확인하기 위한 별도 가정입니다. 기존 원천에 없는 목표 설정, 로그인, 연결 동의, 생활비 계좌 선택, 알림 동의는 고객 조작 예시이며 저장된 P01 값이 아닙니다. 급여의 trans_at은 null이므로 OpenAPI의 creditedAt/postedAt은 계약 형식 확인용 자료 기준시각이며 실제 급여 입금 시각이 아닙니다. 독립 검산 기대값은 운영 AI에 보내지 않으며 여기에도 복사하지 않았습니다.

- [running](running.json)
- [question](question.json)
- [meeting](meeting.json)
- [blockedComparison](blockedComparison.json)
- [candidates](candidates.json)
- [editComparison](editComparison.json)
- [executionCheck](executionCheck.json)
- [executionPending](executionPending.json)
- [dashboardEmpty](dashboardEmpty.json)
- [conflict](conflict.json)

구조 검사: 48개 operation 요청/응답 예시 및 10개 기존 화면 예시의 제한적 Schema 검증, P01 원천 단순 합계와 후보 원금 합계 검사. 공식 OpenAPI 검증기·실제 계산·LLM·DB/API 실행 미수행.

### 성공 계약 예시 구분

OpenAPI의 `contract-demo-*`는 별도의 합성 계약 테스트로, 검증된 후보 선택 → 승인 → READY 실행 확인 → PENDING 실행 → 결과 조회를 연결한다. `executionPending.json`도 합성 계약용으로 변경했다. P01 원천·독립 검산 결과와 무관하며 P01의 미검증 후보는 선택·승인·실행할 수 없다.
