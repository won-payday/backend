# DB 검증 및 기존 DEV 최초 적용 경계 (#13)

기존 DEV PostgreSQL을 재사용한다. 백엔드 담당자 확인 기준 기존 업무 테이블·데이터 없음; 적용 직전 직접 확인할 것. 별도 시연 DB·WAS/라우팅 변경은 필수 아님. [Infra README](https://github.com/won-payday/infra/blob/develop/README.md) 및 [DB 관리 규칙](../DB_RULES.md)에 따라 JPA ddl-auto:update를 유지한다. 참고 DDL은 검토용이며 DEV에 통째로 직접 실행하지 않는다. 기존 공유 DEV/PRD 전체 초기화 금지.

## 1. 두 가지 검증을 구분

1. 참고 DDL 선적재 검증: 개인/CI의 빈 payday_seed_review PostgreSQL 17에 schema.sql → 상품 → 최신 실행용 고객 SQL을 적재. #60의 [Seed 사용법](../../seed/v2.1/README.md), 39개 테이블/512행 및 부정 데이터 제약 확인. #60 최신 버전의 생성용 SQL/원본 분리 반영 필요.
2. **실제 Hibernate 생성 검증:** 참고 DDL 없이 빈 격리 DB에서 최신 #14 Entity로 애플리케이션을 기동해 ddl-auto:update로 생성된 스키마를 검사. reference DDL과 실제 컬럼 타입·NULL·DEFAULT·PK/FK·CHECK·UNIQUE·인덱스를 대조하고 Seed 적재/조회 및 재시작 검증. 기존 CI가 참고 DDL을 먼저 생성하고 검증한 것은 이 테스트의 성공 근거가 아니다.
3. #14 Entity/Repository 및 #24 공통 금융조회가 반영된 후 격리 DB에 한해 PAYDAY_JPA_INTEGRATION_TEST=true, PAYDAY_JPA_TEST_DB_URL=localhost 또는 127.0.0.1의 payday_seed_review, 로컬 테스트용 인증정보를 사용한다. `./gradlew test --tests '*ErdJpaMappingTest' --tests '*SeedJpaReadIntegrationTest' --tests '*FinanceEnumMapperTest' --tests '*FinancialLookupStatusTest' --tests '*V5PromptRegistryTest'` 및 실제 테스트 XML 확인. 실제 LLM 호출 없음.

## 2. JPA 자동 생성에서 따로 확인해야 할 항목

#66의 [JPA 매핑 목록](jpa_mapping.json) 기준 39개 테이블/641개 컬럼/단일 FK 114개/223개 CHECK 조건(38개 AND 통합 제약)/46개 UNIQUE. #66의 보강 테스트는 실제 PostgreSQL 카탈로그의 38개 통합 CHECK 정의를 PostgreSQL이 정규화한 참고 표현식과 대조하고 UNIQUE 46개의 대상 컬럼을 확인한다. 아래 항목은 참고 DDL에 있으며 현재 Entity 매핑만으로 생성되는 것을 보장하지 않는다.

| 분류 | 확인 항목 | 이유 |
| --- | --- | --- |
| 복합 FK 12개 | payday_setting 2, savings_contract 1, savings_benefit_progress 2, loan 1, securities_holding 2, allocation_execution 2, execution_check 2 | 단일 @JoinColumn으로 존재 여부는 확인해도 같은 고객/상품/업무 버전인지 강제하지 못함. |
| 부분 UNIQUE INDEX 4개 | ux_execution_pending_item, ux_funding_reservation, ux_funding_source_item, ux_approval_active_plan | 특정 조건(예: 유효 승인 한 건 또는 PENDING 실행 한 건)에서만 중복 방지. 일반 @Index/@UniqueConstraint와 다름. |
| DB DEFAULT 8개 | direction, plan_version, accepted_at, consumed_amount, released_amount, data_version, schema_version, lock_version | #66에서 @ColumnDefault 8개 추가 및 실제 Hibernate 생성 CI 통과. Java 초기값과 SQL DEFAULT 구분. |
| 실제 타입/제약 | JSONB, TIMESTAMPTZ, UUID, CHAR 및 모든 CHECK/UNIQUE/참조 대상 후보 키 | PostgreSQL 실제 카탈로그와 매핑 결과 비교. 복합 FK 추가 전 대상 UNIQUE와 기존 데이터 검사. |

#66에서 Entity 기본값을 보완했다. 복합 FK/부분 인덱스는 [명시적 보완 SQL](../changes/20261202_v21_constraints.sql)로 관리하고 #13 초기화 스크립트에서 실제 PostgreSQL 카탈로그로 확인한다. 기존 복합 FK가 정확히 일치하면 생략하며 같은 이름의 잘못된 인덱스는 실패/롤백한다. 팀/인프라 직접 DDL 금지 원칙과 충돌하지 않도록 실행 주체/승인 경로를 확인한다. 참고 schema.sql 전체 재실행, 임의 FK 삭제 및 공유 DB 초기화 금지.

## 3. 기존 DEV 최초 적용 (후속 구현/검증)

- #60/#66 머지 및 #13의 실제 Hibernate 생성 검증/보완 후 기존 Jenkins/DEV 배포 흐름 사용. 기존 DB_URL, DB_USERNAME, DB_PASSWORD, 컨테이너, DB명, 계정, 인프라 파일을 임의 수정하지 않는다.
- BE 담당자가 승인된 PC 접속 경로와 변경 권한을 보유하면 직접 작업 가능. 서버 주소/DB명/스키마 및 비어 있는 업무 데이터 확인. DBeaver 등의 기존 접속으로 SELECT current_database(), current_user, current_schema() 및 information_schema.tables/columns, pg_constraint, pg_indexes를 읽기 전용 확인한다.
- 실제 DB의 필수 제약·기본값을 확인하고, #60의 최신 실행용 Seed를 승인된 DEV용 경로로 상품→고객 순서로 1회 적재. 기존 검토 SQL은 payday_seed_review 가드를 유지한다. #13의 DEV 명시 모드에서 대상 확인·전체 스키마/제약·빈 데이터·중복·참조를 점검하고 상품/고객 적재 및 검증을 한 트랜잭션에 수행한다. DEV 모드는 review DB 및 이름상 명백한 PRD를 거절하지만 이름만으로 환경을 증명할 수 없으므로 실제 승인된 대상과 계정을 운영자가 확인한다. #60의 원본 및 독립 검산 데이터 수정 금지.
- #15에서 BCrypt 규격 및 인증 구현과 맞추고 원본 P01의 내부 ID/금융 데이터 유지, 시연 계정 payday로 활성화한다. 해시 생성·임시 주입은 BE가 처리하며 새 영구 WAS 환경변수는 필요하지 않다. 비밀값 로그 금지.
- 반복 시연은 고객 단위 초기화 API/FE 버튼을 후속 구현한다(#67, won-payday/frontend#35). 합성 데이터 시연 서비스의 로컬·DEV·발표용 배포 환경 공통 기능으로 설계하며 별도 시연 모드 환경 변수는 추가하지 않는다. 현재 적재 스크립트의 DEV 한정 가드는 #67의 발표용 적용 정비 전까지 유지한다. 실제 DB 전체 초기화 금지. 상세는 최신 #60의 DEMO_SETUP.md를 참조한다.

## 4. 상태

#66 커밋 cb4b61f의 [실제 Hibernate 생성 CI](https://github.com/won-payday/backend/actions/runs/46688019012) 통과. #13의 보완 SQL/최초 적재/활성화/조회 통합 CI는 준비 브랜치 push에서 먼저 수행하고, 선행 PR 머지 후 최신 develop 대상 #13 PR에서 다시 검증한다. 준비 브랜치 push 트리거는 배포를 수행하지 않는다. 실제 DEV 접속·변경·적재·로그인 및 초기화 API는 아직 실행/완료하지 않았다.

## 5. 기존 DEV 최초 적재 실행안 (검증 및 승인 후)

별도 서버, DB 생성, Jenkins 수정 없이 현재 승인된 접속 설정을 사용한다. Python 3 및 PostgreSQL psql 클라이언트가 필요하다. DB명은 실제 DEV의 값으로 확인하고 로컬 예시 값을 복사하지 않는다. 스크립트는 현재 DEV 대상을 추정하거나 비밀번호를 읽어 출력하지 않는다.

PowerShell 예시 (값은 실제 승인된 기존 접속 정보로 교체):

```powershell
$env:PGHOST = "<approved-dev-host-or-local-tunnel>"
$env:PGPORT = "<approved-dev-port>"
$env:PGDATABASE = "<actual-dev-db>"
$env:PGUSER = "<approved-db-user>"
# libpq 인증은 기존 승인 경로(.pgpass/승인된 비밀 주입 등) 사용.
$env:PAYDAY_DEV_SEED_CONFIRM = "DEV:${env:PGHOST}:${env:PGPORT}/${env:PGDATABASE}"

# 1. 읽기 전용: 실제 JPA 생성 스키마 대조
python scripts/dev_seed_v21.py --mode dev --action inspect
# 2. #13 승인 경로가 확정된 경우에만 부족한 12 복합 FK / 4 부분 인덱스 적용
python scripts/dev_seed_v21.py --mode dev --action constraints
# 3. 읽기 전용: 필수 제약 확인
python scripts/dev_seed_v21.py --mode dev --action check
# 4. 39개 업무 테이블이 비어 있을 때만 상품+고객+검증을 한 트랜잭션으로 수행
python scripts/dev_seed_v21.py --mode dev --action seed
python scripts/dev_seed_v21.py --mode dev --action verify
# 5. #15 BCrypt 계약 및 승인된 임시 해시 주입 확인 후 활성화
python scripts/activate_demo_account.py --dev
Remove-Item Env:PAYDAY_DEMO_PASSWORD_HASH -ErrorAction SilentlyContinue
Remove-Item Env:PAYDAY_DEV_SEED_CONFIRM
```

- `inspect`: 39개 테이블/641개 컬럼의 타입·NULL·IDENTITY·8개 DEFAULT, PK·단일 FK·고유 키 및 이름 있는 CHECK 존재를 확인. `check`는 복합 FK·부분 인덱스까지 확인한다. CHECK 의미 검증은 격리 부정 데이터 테스트와 Entity 계약 확인으로 수행한다.
- `constraints`: 승인된 최소 변경 SQL만 실행. 39개 테이블에 행이 있으면 중단; 같은 제약이 정확히 존재하면 생략; 실패 시 전체 트랜잭션 롤백. 팀의 직접 DDL 금지 원칙에 따른 적용 승인/권한을 먼저 확인한다.
- `seed`: 원본·검증 SQL의 외부 트랜잭션 경계 및 정확한 DB 가드만 적응시켜 상품·고객·512행 검증을 원자적으로 처리한다. 실행 중 오류 시 롤백. 중복/기존 행이면 거절. 연결 단절 등 결과가 불확실하면 먼저 상태를 조회하고 무작정 재실행하지 않는다.
- `verify`: 비활성 P01~P05 초기 Seed 상태의 읽기 전용 검증. 활성화/시연 진행 후에는 이 초기상태 검증을 다시 실행하지 않는다.
- `activate_demo_account.py --dev`: 동일한 DEV 대상 확인, 전체 제약·초기 512행 검증 후 P01 내부 ID 보존 및 주입된 BCrypt 해시만 반영. 실제 해시·평문을 출력하지 않는다. DEV에서 활성화 후 실제 #15 API 로그인 검증 필요.
- `--mode review`는 localhost/127.0.0.1의 payday_seed_review만 허용한다. CI는 실제 Hibernate 생성 → 보완 → 원자적 적재 → 중복 방지 → 기존 12개 부정 데이터 검증 + [금리·소유권·부분 UNIQUE 4개 거절 테스트](verify_hibernate_constraints.sql) → JPA 재시작 조회 → 계정 활성화 검증을 수행한다. 기존 검토용 Seed 직접 실행 경로는 보존한다.

- #66 리뷰 보강: CHECK 수만 비교하지 않고 223개 조건의 실제 정의를 비교한다. #13에서 금리 4.5, 다른 고객 계좌, 유효 승인/진행 중 실행/확보금 연결/재원 항목 중복의 6개 부정 사례를 격리 DB에서 검증하고 전체 테스트 행을 롤백한다. 철회된 승인과 현재 유효 승인이 함께 저장되는 정상 사례도 확인한다. 실제 DEV에서는 부정 데이터 테스트를 실행하지 않는다.
