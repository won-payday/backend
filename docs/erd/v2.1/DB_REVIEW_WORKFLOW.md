# DB 검증 및 기존 DEV 최초 적용 경계 (#13)

기존 DEV PostgreSQL을 재사용한다. 백엔드 담당자 확인 기준 기존 업무 테이블·데이터 없음; 적용 직전 직접 확인할 것. 별도 시연 DB·WAS/라우팅 변경은 필수 아님. [Infra README](https://github.com/won-payday/infra/blob/develop/README.md) 및 [DB 관리 규칙](../DB_RULES.md)에 따라 JPA ddl-auto:update를 유지한다. 참고 DDL은 검토용이며 DEV에 통째로 직접 실행하지 않는다. 기존 공유 DEV/PRD 전체 초기화 금지.

## 1. 두 가지 검증을 구분

1. 참고 DDL 선적재 검증: 개인/CI의 빈 payday_seed_review PostgreSQL 17에 schema.sql → 상품 → 최신 실행용 고객 SQL을 적재. #60의 [Seed 사용법](../../seed/v2.1/README.md), 39개 테이블/512행 및 부정 데이터 제약 확인. #60 최신 버전의 생성용 SQL/원본 분리 반영 필요.
2. **실제 Hibernate 생성 검증(추가 필요):** 참고 DDL 없이 빈 격리 DB에서 최신 #14 Entity로 애플리케이션을 기동해 ddl-auto:update로 생성된 스키마를 검사. reference DDL과 실제 컬럼 타입·NULL·DEFAULT·PK/FK·CHECK·UNIQUE·인덱스를 대조하고 Seed 적재/조회 및 재시작 검증. 기존 CI가 참고 DDL을 먼저 생성하고 검증한 것은 이 테스트의 성공 근거가 아니다.
3. #14 Entity/Repository 및 #24 공통 금융조회가 반영된 후 격리 DB에 한해 PAYDAY_JPA_INTEGRATION_TEST=true, PAYDAY_JPA_TEST_DB_URL=localhost 또는 127.0.0.1의 payday_seed_review, 로컬 테스트용 인증정보를 사용한다. `./gradlew test --tests '*ErdJpaMappingTest' --tests '*SeedJpaReadIntegrationTest' --tests '*FinanceEnumMapperTest' --tests '*FinancialLookupStatusTest' --tests '*V5PromptRegistryTest'` 및 실제 테스트 XML 확인. 실제 LLM 호출 없음.

## 2. JPA 자동 생성에서 따로 확인해야 할 항목

#66의 [JPA 매핑 목록](jpa_mapping.json) 기준 39개 테이블/641개 컬럼/단일 FK 114개/223개 CHECK. 아래 항목은 참고 DDL에 있으며 현재 Entity 매핑만으로 생성되는 것을 보장하지 않는다.

| 분류 | 확인 항목 | 이유 |
| --- | --- | --- |
| 복합 FK 12개 | payday_setting 2, savings_contract 1, savings_benefit_progress 2, loan 1, securities_holding 2, allocation_execution 2, execution_check 2 | 단일 @JoinColumn으로 존재 여부는 확인해도 같은 고객/상품/업무 버전인지 강제하지 못함. |
| 부분 UNIQUE INDEX 4개 | ux_execution_pending_item, ux_funding_reservation, ux_funding_source_item, ux_approval_active_plan | 특정 조건(예: 유효 승인 한 건 또는 PENDING 실행 한 건)에서만 중복 방지. 일반 @Index/@UniqueConstraint와 다름. |
| DB DEFAULT 8개 | direction, plan_version, accepted_at, consumed_amount, released_amount, data_version, schema_version, lock_version | Java 필드 초기화와 SQL DEFAULT는 별개. 실제 자동 생성 스키마와 비교 필요. 특히 PlannedCashflow.direction은 Java 초기값 OUT만 있으며 고객 Seed는 SQL DEFAULT OUT에 의존함. |
| 실제 타입/제약 | JSONB, TIMESTAMPTZ, UUID, CHAR 및 모든 CHECK/UNIQUE/참조 대상 후보 키 | PostgreSQL 실제 카탈로그와 매핑 결과 비교. 복합 FK 추가 전 대상 UNIQUE와 기존 데이터 검사. |

우선 Entity에 반영 가능한 제약/기본값을 정합화한다. JPA로 표현되지 않는 항목은 #13에서 승인된 최소 변경 SQL 및 실행 방법을 마련한다. 팀/인프라 직접 DDL 금지 원칙과 충돌하지 않도록 실행 주체/승인 경로를 확인한다. 참고 schema.sql 전체 재실행, 임의 FK 삭제 및 공유 DB 초기화 금지.

## 3. 기존 DEV 최초 적용 (후속 구현/검증)

- #60/#66 머지 및 #13의 실제 Hibernate 생성 검증/보완 후 기존 Jenkins/DEV 배포 흐름 사용. 기존 DB_URL, DB_USERNAME, DB_PASSWORD, 컨테이너, DB명, 계정, 인프라 파일을 임의 수정하지 않는다.
- BE 담당자가 승인된 PC 접속 경로와 변경 권한을 보유하면 직접 작업 가능. 서버 주소/DB명/스키마 및 비어 있는 업무 데이터 확인. DBeaver 등의 기존 접속으로 SELECT current_database(), current_user, current_schema() 및 information_schema.tables/columns, pg_constraint, pg_indexes를 읽기 전용 확인한다.
- 실제 DB의 필수 제약·기본값을 확인하고, #60의 최신 실행용 Seed를 승인된 DEV용 경로로 상품→고객 순서로 1회 적재. 현재 검토 SQL/계정 활성화 스크립트는 payday_seed_review 가드가 있으므로 그대로 DEV에 실행하지 않는다. #13에서 대상 명시 확인, PRD 거절, 빈 데이터/중복/참조 검증, 트랜잭션·부분 실패 중단/복구, 읽기 전용 검증을 갖춘 적재 경로를 구현한다. #60의 원본 및 독립 검산 데이터 수정 금지.
- #15에서 BCrypt 규격 및 인증 구현과 맞추고 원본 P01의 내부 ID/금융 데이터 유지, 시연 계정 payday로 활성화한다. 해시 생성·임시 주입은 BE가 처리하며 새 영구 WAS 환경변수는 필요하지 않다. 비밀값 로그 금지.
- 반복 시연은 고객 단위 DEV 전용 초기화 API/FE 버튼을 후속 합의·구현한다. 실제 DB 전체 초기화 금지. 상세는 최신 #60의 DEMO_SETUP.md를 참조한다.

## 4. 상태

이 문서는 기존 DEV를 활용하는 방향과 추가 검증 요구를 정리한 것이다. #65 통합 검증 및 #60 참고 DDL 적재 성공을 실제 DEV/Hibernate 생성 스키마 적용 성공으로 해석하지 않는다. #13 전용 변경 커밋을 최신 develop에 이관할 때 최신 #60의 SQL/스크립트와 CI 경로도 함께 정합화한다. 실제 DEV 연결/적재/변경 SQL, 인증·초기화 기능 및 실패 복구는 미실행·미구현이다.
