---
id: payday-backend-ai-contract
paths:
  - "src/main/java/**/ai/**"
  - "src/main/resources/prompts/**"
  - "src/main/resources/schemas/**"
---

# AI 계약 및 프롬프트
- 역할별 입력/출력 DTO·JSON Schema·프롬프트가 일치하는지 검토한다.
- 조회 성공 0건과 실패, 미확인/조건부를 구분하고 금리·상품 조건을 임의 확정하지 않는다.
- 파싱·빈 응답·타임아웃·프롬프트 인젝션·개인정보 전송·고객 승인 전 실행을 검토한다.
- 독립 기대값을 운영 입력에 넣지 않고 모델 응답을 검증 없이 실행하지 않는다.
- 중도상환 견적의 날짜·금액·유효기간 및 실행 전 재조회, 기존 확보금 중복 집계 여부를 확인한다.
