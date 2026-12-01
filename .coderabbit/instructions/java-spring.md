---
id: payday-backend-java-spring
paths:
  - "src/main/java/**/*.java"
---

# Java / Spring / JPA
- 생성자 주입, Controller/Service/Repository 책임, DTO Bean Validation, 공통 응답 및 예외 처리를 검토한다.
- 인증·인가와 고객 소유권, 트랜잭션 경계, N+1, 동시성·멱등성을 확인한다.
- 원화 Long, 비율 BigDecimal, DATE/LocalDate와 TIMESTAMPTZ/OffsetDateTime, null/UNKNOWN을 유지한다.
- Entity/ERD/Enum/DTO 일치, EnumType.STRING, 필요한 감사 컬럼만 상속하는지 최신 승인 기준과 대조한다.
- MVP 계산·전략은 LLM 담당이며 백엔드는 형식·합계·잔액·중복·ID 검증과 승인 및 모의 실행을 담당한다.
