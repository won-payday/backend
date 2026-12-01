---
id: payday-backend-database-finance
paths:
  - "docs/erd/**"
  - "docs/seed/**"
  - "**/*.sql"
  - "src/main/resources/mock/**"
---

# DB 및 금융 데이터
- PK/FK/UNIQUE/NOT NULL/CHECK, 참조 순서, 원본 코드(앞자리 0), 금액·금리 단위 및 출처를 확인한다.
- 공식 상품과 합성 고객/모의 약정을 구분하고 미확인 값을 0으로 바꾸지 않는다.
- 거래·카드 승인/청구/출금·본인 이체·대출 납부·적금 확보금의 중복 집계를 검토한다.
- JSON/SQL 일치, 견적 원금/수수료/정산액/총출금액 및 유효기간을 확인한다.
- 참고 DDL/Seed의 공유 DB 자동 실행, 초기화·덮어쓰기, 데이터 손실을 검토한다. 개인 검증 DB 보호 조건과 롤백을 확인한다.
- 승인 ERD 및 계약과 일치하는지 확인하고 Flyway 도입을 강제하지 않는다.
