# ERD v2.1 JPA 매핑 구현 (#14)

기준: develop `b57cec375f23576c10100c39316eff1e8e2353f0`의 #48 검토안. 이 작업은 실제 DEV DB 변경이나 기준선 최종 승인을 의미하지 않는다.

- Entity/Repository 39개, 컬럼 641개, 단일 FK 110개를 매핑했다. 각 테이블의 대응은 [jpa_mapping.json](jpa_mapping.json) 참고.
- 복합 FK 12개 및 부분 UNIQUE INDEX 2개는 #13의 승인된 보완 SQL과 실제 PostgreSQL 카탈로그 검증으로 관리한다. JPA 자동 스키마 갱신만으로 구현됐다고 간주하지 않는다.
- 참고 DDL의 DB DEFAULT 9개를 Hibernate @ColumnDefault로 매핑한다. Java 필드 초기값 및 @Version과 구분한다. 특히 planned_cashflow.direction은 SQL DEFAULT 'OUT'을 갖도록 한다. accepted_at은 DB DEFAULT CURRENT_TIMESTAMP를 유지하되 실제 접수 시각은 업무 서비스에서 명시한다. #81은 지출 목적 기본값 LIVING과 기존 예정 지급의 연결 컬럼을 추가한다. 기존 Seed 금융 원천은 변경하지 않는다.
- 참고 DDL의 CHECK 조건 224개는 38개 테이블 수준 `@Check`에 AND로 묶어 매핑한다(조건이 없는 securities_transaction 제외). `ErdJpaMappingTest`는 모든 조건 문자열 및 UNIQUE 키 49개의 컬럼 조합을 확인한다. `HibernateSchemaCreationTest`는 PostgreSQL 자체 파서로 임시 테이블의 참고 CHECK를 정규화하여 실제 생성된 38개 CHECK 정의와 비교하고, 실제 UNIQUE 49개 및 대상 컬럼도 확인한다. Enum 등의 추가 CHECK 개수는 별도로 기록한다. 논리 CHECK 조건 224개와 실제 제약 객체 수를 동일시하지 않는다.
- 이전 통합 브랜치의 34개 매핑에서 analysis_run, ai_analysis, ai_question의 활성 매핑을 제외하고 finance_connection, payday_notification, product_score_evidence, fund_reservation, allocation_item_funding, allocation_approval, analysis_session, execution_check의 매핑을 추가했다. 구버전 문서 14개는 PR에서 중복 추가하지 않고 [보존된 통합 커밋](https://github.com/won-payday/backend/tree/589920f8c1c2f4f24a36401fbbaee54bd8bcdcb4/docs/erd/archive/v2.0/integration-baseline)에 연결한다. 원본은 보존 브랜치 chore/#64-integration-archive에도 남아 있다.
- 업무 버전과 JPA 낙관적 잠금 버전은 분리한다. analysis_session의 UUID는 생성 서비스가 부여해야 하며, 신규 Entity의 @Version 값은 영속화 시 관리한다.
- 시간 매핑 예외: analysis_session은 생성·갱신·유휴/절대 만료·작업권 시각을 서비스에서 같은 DB 기준 시각과 조건 갱신(CAS)으로 제어하기 위해 BaseTimeEntity/일반 Auditing을 상속하지 않는다. 조회/폴링은 TTL을 연장하지 않으며 구체 동작은 [저장 계약](STORAGE_CONTRACT.md)에 따라 #21/#22에서 검증한다.
- Entity 39개의 JPA 기본 생성자는 protected로 제한한다. 매핑 단계의 클래스 단위 Setter는 임시로 유지하되, 후속 업무 구현에서 생성 팩터리와 의미 있는 상태 변경 메서드를 제공하고 관련 Setter의 공개 범위를 축소한다. 특히 analysis_session(#21/#22), allocation_plan·allocation_item·allocation_approval·allocation_execution(#22/#57), 금융기관 동의·고객 설정(#16/#18)에서 상태·버전·소유권·금액·시각의 불변조건과 허용/거절 전이를 테스트한다. 단순 setStatus 호출로 승인·완료·재시도를 처리하지 않는다.
- users 로그인 ID 조회와 급여/생활비 계좌 설정, 동의 및 만기금 미확인 값, 점수 근거와 목적성 재원, 현재 계획 버전 및 과거 실행 증빙을 구분한다.
- 세션 만료/lease/CAS, 승인 및 실행의 트랜잭션, 계좌별 재원 잠금, 운영 데이터 이전은 별도 서비스 구현 및 검증이 필요하다.
- 12/03 정상 시연 데이터 551행으로 개정. 기존 목적성 확보금 2종 Entity/Repository 제거. 이전 wire 호환용 목록은 빈 값으로만 조회; 전체 AI 계약 개정 및 실제 검증은 별도.
- #65 통합 커밋 `589920f`에서 최신 참고 DDL/Seed 및 JPA 조회 CI를 통과한 매핑을 #14로 분리했다. #14의 새 CI와 별개다. #13 준비 브랜치의 [실제 Hibernate 생성→제약 보완→Seed→기존 12개 부정 데이터→JPA 조회→계정 활성화 CI](https://github.com/won-payday/backend/actions/runs/46688847984)는 통과했다. 최신 보강 커밋은 별도로 재검증한다. 선행 PR 머지 후 최신 develop에서 재검증한다. 운영 DB에 참고 DDL을 적용하지 않는다.

- #13의 [DB 최초 적용·검증 절차](DB_REVIEW_WORKFLOW.md)에서 참고 DDL 선적재 검증과 별도로 빈 PostgreSQL에 Hibernate가 생성하는 실제 스키마, 제약 보완 및 Seed 적재, 재기동 후 Repository 조회, 실패 롤백과 격리 백업/복원을 검증한다. #24 금융 조회 DTO 구현은 분리한다. 기존 DEV 인프라는 그대로 사용하며 DEV 적용 권한 및 승인 경로를 확인한다.

#16의 초기 추가 제안은 과거 기록이다. 현행 develop e274b9b는 #114의 applied_source_as_of 및 KEEP CHECK를 포함한다. [#70 운영 가이드](dev-apply/README.md) 참조. 실제 DEV 적용은 별도 승인 후 수행한다.

### #206 운영 상태 검토 후보
`presentation_state`는 `PresentationState` Entity(4컬럼, 단일 BIGINT PK, 2 CHECK)로 스키마를 관리한다. 전용 `PresentationBroadcastService`는 JdbcTemplate + transaction template에서 PK=1의 잠금을 취한 후 상태만 갱신한다. 다른 고객 Entity/Repository, 금융 계산 및 AI에 접근하지 않는다. ORM/참고 DDL 일치 및 신규 스키마의 실제 CI 검증 필요.
