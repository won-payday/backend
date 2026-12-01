# 격리 DB 검증 및 실제 변경 경계 (#13)

최신 ERD v2.1 참고 DDL은 실제 운영용 migration이 아니다. 개인 또는 CI의 새 빈 `payday_seed_review` PostgreSQL 17에서만 실행한다. 공유 DEV/PRD에서는 자동 적용, 전체 초기화, 데이터 삭제를 하지 않는다.

## 실행 순서

1. #60에서 관리하는 [Seed 사용법](../../seed/v2.1/README.md)대로 빈 검토 DB에 참고 DDL → 상품 → 최신 투영 고객 SQL을 적재한다. 39개 테이블, 512행의 행 수와 기존 확보금·상품 근거·미확인 동의, 부정 데이터 제약을 SQL로 확인한다.
2. #14 Entity/Repository와 #24 공통 금융조회가 모두 반영된 이후 JPA 통합 검증을 실행한다. 환경 변수 PAYDAY_JPA_INTEGRATION_TEST=true, PAYDAY_JPA_TEST_DB_URL은 localhost 또는 127.0.0.1의 payday_seed_review로 제한한다. DB 계정은 로컬 테스트용 환경 변수로 제공한다.
3. `./gradlew test --tests '*ErdJpaMappingTest' --tests '*SeedJpaReadIntegrationTest' --tests '*FinanceEnumMapperTest' --tests '*FinancialLookupStatusTest' --tests '*V5PromptRegistryTest'`로 검사한다. 테스트가 생략되지 않았는지 XML 결과도 확인한다. 실제 모델 호출 없음.
4. 참고 DDL에서 표현된 복합 FK 12개, 부분/특수 인덱스 4개를 Hibernate 자동 갱신으로 구현됐다고 간주하지 않는다. 기존 DB에서 실제 제약과 원천 데이터 보존 여부를 확인하고, 명시적 변경 SQL·사전 백업·복원/롤백·팀 리뷰를 별도로 수행한다.

## 아직 확인할 사항

#65의 통합 검증은 통과했지만, 분리 PR의 최신 CI 및 운영 DB 이전/재시작, 동시성, 실패 복구 검증은 별개다. 실제 공유 환경에 대한 변경 SQL은 현행 스키마와 데이터 상태를 확인한 후 승인된 범위에서 작성한다. 현재 작업은 기존 통합 CI와 테스트를 분리한 것이며 #13 전체 완료가 아니다.
