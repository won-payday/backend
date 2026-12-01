> **최신 ERD v2.1용 Seed:** [v2.1 검토안](../v2.1/README.md). 아래 v1.1은 이전 ERD v2.0 재현용입니다. 금융 원천과 독립 검산은 보존했습니다.

# 우리WON 페이데이 P0 데이터 Seed (review)

- 관련 이슈: #53, #3, #48, #52. ERD v2.0 review commit `2197b624f7ae956f2a2bf4eaedd4e4fe1c9fb0ec` (`docs/erd/v2.0/schema.sql`). 이전 ERD v2.0 재현용 보존본입니다. 현행 개발·적재는 v2.1 가이드를 사용하세요.
- 공개 금융상품 5종, 외부 코드 8건, 약정 5건, 금리 옵션 2건, 우대 조건 4건. 원본 API 응답은 재배포 이용조건 확인 전 커밋하지 않습니다. 출처명과 확인값은 JSON에 보존합니다. 팀 컨벤션에 따라 내부 Notion URL은 제외했습니다.
- 금리는 DECIMAL_RATIO, KRW 정수, null=미확인. WON 적금 및 두 S 클래스의 API 코드는 실제 일치. 우리자유적금/플랫폼WON주택대출은 해당 공시 응답에 미포함; 다른 상품 금리 대체 금지.
- `seed_products.sql`은 승인 전 공유 DB에 실행하지 않습니다. 격리된 PostgreSQL 17 리뷰 DB(payday_seed_review)에 PR #48의 참고 스키마를 먼저 적용한 뒤 `psql -d payday_seed_review -v ON_ERROR_STOP=1 -f seed_products.sql`. 기존 상품코드 매핑과 약정 충돌 검사, 기존 데이터 덮어쓰기 없음.
- 개인 PostgreSQL 참고 DDL·상품·고객 SQL 적재: 작성자 제공 실행 로그 PASS. JPA/Repository 조회: NOT_RUN. 고객 계약과 독립 검산 정답은 공개 상품과 별도 관리합니다.

- v1.1: 상품 Enum 정규화 및 검증 근거 보존. 기존 구 코드가 존재하면 적재 중단. 고객 Seed도 동일 버전 사용. 작성자 로컬 적재 COMMIT 확인. 전체 개별 건수 조회는 별도.

## 팀 공통 검증

과거 v1.1 재현이 필요한 경우에만 [고객 README의 고정 커밋 DDL 절차](customer/README.md)를 따릅니다. 최신 개발·CI는 [v2.1 가이드](../v2.1/README.md)를 사용합니다. 506행(28개 고유 테이블) 기대 건수 및 P01 잔액 확인: [조회 전용 SQL](verify_seed_counts.sql). [로컬 실행 기록/계약 대조](review/INTEGRATION_CHECK_2026-12-01.md). 실제 LLM 검산과 공유 환경 적용은 별도입니다.
