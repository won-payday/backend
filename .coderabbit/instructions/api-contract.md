---
id: payday-backend-api-contract
paths:
  - "docs/api/**"
  - "**/openapi*.yaml"
  - "**/openapi*.yml"
---

# API 계약
- /api/v1, camelCase, {success,data,error}, 필수값·nullable·Enum·오류 응답·고객 소유권을 검토한다.
- FE 호환성과 DTO/실제 구현 일치, 승인·멱등성·부분 실행 상태 보존을 확인한다.
