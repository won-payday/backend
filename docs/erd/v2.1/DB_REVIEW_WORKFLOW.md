# DB 검증 및 기존 DEV 최초 적용 (#13)

> 최신 개발 기준: #48 ERD v2.1(39개 테이블/641개 컬럼), #66 Entity/Repository와 #60 Seed(상품 24행 + 고객 관련 491행 = 515행)가 병합된 develop. 최종 설계 승인·실제 DEV 적용 여부는 별도다. 기존 DEV PostgreSQL, DB명·계정·WAS·Gateway·Jenkins 설정을 유지한다. [인프라 README](https://github.com/won-payday/infra/blob/develop/README.md)는 직접 DDL 실행 금지를 명시하므로 승인된 변경 실행 주체·경로를 확인하기 전 DEV 제약을 변경하지 않는다.

## 1. 무엇이 다른가요?

| 단계 | 담당/파일 | 실행 대상 |
| --- | --- | --- |
| 참고 설계 확인 | `schema.sql`, `schema_model.json` | 문서·격리 검증용, DEV 전체 실행 금지 |
| 테이블 생성 | #66 Entity, Hibernate `ddl-auto:update` | 개인/승인된 기존 DEV |
| 자동 생성 불가 제약 | [보완 SQL](../changes/20261202_v21_constraints.sql), #13 초기화 스크립트 | 먼저 격리 검증. 실제 DEV는 인프라와 승인 경로 확정 후만 |
| 최초 합성 데이터 적재 | [Seed 가이드](../../seed/v2.1/README.md), #13 초기화 스크립트 | 승인된 빈 DEV 또는 격리 검토 DB |
| 인증·반복 시연 | #15, #67 | 초기 적재/해시 주입과 실제 로그인·고객별 초기화 API는 별개 |

### 카탈로그 대조

- 39개 테이블, 641개 컬럼(타입·NULL·IDENTITY·DB DEFAULT 8개), PK 39개, 단일 FK 114개, UNIQUE 46개, 일반 인덱스 11개(키·순서·방향), 명명된 CHECK 38개를 확인한다. #66의 Hibernate 생성 테스트는 223개 CHECK 조건의 실제 정의와 UNIQUE 대상까지 비교한다. 초기화 도구의 CHECK는 이름/유효 상태 검사이며 모든 의미가 검증되는 것은 아니다. 실제 DEV는 동일 승인 Entity 및 스키마를 대조하고 변경 이력이 다르면 중단한다.
- 복합 FK 12개(계좌/고객·상품/약정·계획/버전 소유 관계), 부분 UNIQUE INDEX 4개(유효 승인/진행 중 실행/확보금 연결/이전 항목 연결)는 별도 보완 SQL을 사용한다. 정확히 존재하는 것은 생략한다. 잘못된 동일 이름/제약, 기존 데이터, 권한 불일치 시 실패·롤백한다. 참고 DDL 전체 재실행, 제약 임의 삭제 금지.
- 일반 인덱스 11개 및 부분 인덱스 4개는 최신 참고 DDL의 15개 인덱스 기준이다. DB에서 실제로 생성된 것인지 검증한다. 새 확장/의존성은 설치하지 않는다.

## 2. 개인/CI에서 먼저 검증

`JPA Seed 검증`은 PostgreSQL 17 격리 CI에서 다음을 수행한다.

1. 참고 DDL 없이 빈 DB에서 `HibernateSchemaCreationTest` 실행 → 실제 Hibernate update로 테이블 생성 및 #66 카탈로그 대조.
2. 보완 전 Seed 거부 → 복합 FK 12개와 부분 인덱스 4개 보완 → 동일 보완 재실행 → 카탈로그 검증.
3. 합성 P03 삽입을 의도적으로 실패시켜 상품/고객 전체 롤백 확인 → 오류 제거 → 상품/고객/검증을 한 트랜잭션으로 적재(515행). 이미 데이터가 있으면 재적재/초기 보완 거부.
4. #60의 12개 부정 데이터 검증과 [추가 6개 제약 검증](verify_hibernate_constraints.sql)을 수행하고 테스트 행은 롤백.
5. 별도 Spring 테스트 컨텍스트에서 Hibernate update 재기동 및 Repository 읽기/타 고객 접근 거부/금융 데이터 조회/기존 확보금·납입 조회 근거 검증. 재기동 후 카탈로그와 515행 재검증. #24 공통 금융 DTO 및 실제 AI 호출은 포함하지 않는다. 조회 기대값은 [고정 합성 Seed fixture](../../../src/test/resources/fixtures/verification/v2.1/seed-read-expected.json)에서 읽고 저장 값(잔액·확보금·위험등급 점수)을 계산으로 다시 만들지 않는다. 출처는 #60의 validation.json 및 customer_seed.json의 고정 커밋/Blob이며 독립 금융 계산 58건의 기대값과 구분한다.
6. 격리 DB의 pg_dump/pg_restore로 별도 빈 복구 검증 DB에 복원한 뒤 [복원 검증 SQL](verify_backup_roundtrip.sql)로 모든 행의 비교용 해시, 컬럼, 제약, 인덱스, 시퀀스 정의 및 is_called를 대조한다. CHECK는 PostgreSQL 임시 테이블에서 동일한 파서로 다시 해석한 정의와 원래 제약의 상태를 비교한다. 실제 차이를 무시하지 않으며 불일치 시 합성 데이터 해시/카탈로그의 차이를 기록하고 실패한다. 실제 데이터나 비밀값을 출력·업로드하지 않는다.
7. P01 내부 ID 보존 및 시연 계정 활성화, 다른 해시로 재실행 거부와 최초 저장 해시 보존을 확인한다. 실제 로그인 API는 #15에서 검증한다.

개인 환경에서도 동일한 검증이 필요하면 반드시 별도의 빈 PostgreSQL 17 `payday_seed_review`를 준비한다. 참고 DDL을 먼저 실행하지 않는다. 검증용 환경변수 `PAYDAY_JPA_TEST_DB_URL`은 localhost 또는 127.0.0.1:5432의 payday_seed_review만 허용하고, 사용자/비밀번호는 개인 격리 DB 값만 사용한다. `PAYDAY_JPA_CREATE_TEST=true`로 생성 테스트를 실행하고, 검토 모드로 보완/적재/verify 후 `PAYDAY_JPA_INTEGRATION_TEST=true`로 조회 테스트를 실행한다.

```bash
./gradlew test --tests '*HibernateSchemaCreationTest'
python scripts/dev_seed_v21.py --mode review --action inspect
python scripts/dev_seed_v21.py --mode review --action constraints
python scripts/dev_seed_v21.py --mode review --action check
python scripts/dev_seed_v21.py --mode review --action seed
python scripts/dev_seed_v21.py --mode review --action verify
./gradlew test --tests '*SeedJpaReadIntegrationTest'
python scripts/dev_seed_v21.py --mode review --action verify
```

위 명령은 단계별 성공 확인 후 다음 단계로 진행한다. Windows에서는 `gradlew.bat` 사용. Python 3, psql 및 개인 격리 DB 접속 환경변수가 필요하다. 테스트 실행 조건이 충족되지 않아 skipped이면 통과가 아니다. 실제 #13 CI 결과는 PR에서 확인한다.

## 3. 기존 DEV 최초 적용 (운영자 절차, 미실행)

**실제 승인된 DEV 대상·접속 권한·변경 승인·작업 시간 및 백업/복구 경로를 먼저 확인한다.** 로컬 예시 DB명/계정, PRD 접속 정보, 실제 비밀번호를 이 문서나 Git/채팅에 넣지 않는다. 업무 쓰기를 중단한 상태에서 Hibernate 기동 및 보완·적재를 수행하며 애플리케이션 재시작마다 자동 실행하지 않는다. DBA/인프라의 직접 DDL 금지 규칙을 우회하지 않는다.

PowerShell 예시(승인된 기존 환경으로 바꾼 후, 한 단계씩 실행):

```powershell
$env:PGHOST = "<approved-dev-host-or-local-tunnel>"
$env:PGPORT = "<approved-dev-port>"
$env:PGDATABASE = "<actual-dev-db>"
$env:PGUSER = "<approved-db-user>"
# 기존 승인된 libpq 인증/접속 경로 사용. 실제 비밀값은 출력하지 않는다.
$env:PAYDAY_DEV_SEED_CONFIRM = "DEV:${env:PGHOST}:${env:PGPORT}/${env:PGDATABASE}"

# 읽기 전용: 기존 DB의 테이블/컬럼/행 수 조사 (Hibernate 기동 전에 수행)
python scripts/dev_seed_v21.py --mode dev --action inventory
# 실제 빈 DB 확인 후 승인된 기존 WAS 배포/기동 경로로 JPA 스키마 생성.
# 읽기 전용: Hibernate가 생성한 스키마 확인
python scripts/dev_seed_v21.py --mode dev --action inspect
# 인프라가 명시적 보완 SQL 적용 경로와 담당자를 승인한 경우에만 아래 설정/실행.
# 직접 DDL 금지 정책이 유지되는 경우 실행하지 말고 승인된 실행 방식 확정.
$env:PAYDAY_DEV_DDL_CONFIRM = "APPROVED:$env:PAYDAY_DEV_SEED_CONFIRM"
python scripts/dev_seed_v21.py --mode dev --action constraints
Remove-Item Env:PAYDAY_DEV_DDL_CONFIRM -ErrorAction SilentlyContinue
python scripts/dev_seed_v21.py --mode dev --action check
python scripts/dev_seed_v21.py --mode dev --action seed
python scripts/dev_seed_v21.py --mode dev --action verify
# #15 인코더 규격 확정 및 승인된 임시 해시 주입 후에만 실행
python scripts/activate_demo_account.py --dev
Remove-Item Env:PAYDAY_DEMO_PASSWORD_HASH -ErrorAction SilentlyContinue
Remove-Item Env:PAYDAY_DEV_SEED_CONFIRM -ErrorAction SilentlyContinue
```

- `inventory`는 읽기 전용 테이블·컬럼·행 수 조회다. `inspect`는 Hibernate 기본 스키마, `check`는 보완 제약 포함 검사다. `constraints`/ `seed`는 모든 업무 테이블에 락을 잡고 39개 테이블의 빈 상태를 검사한 후 실행한다. `seed`의 상품·고객·검증은 원자적이다. 오류 시 중단, 연결 단절/커밋 여부 미확인 시 먼저 대상과 데이터 상태 조회. 자동 삭제·재적재 금지.
- 대상 확인값, 별도의 DDL 승인 확인값, PostgreSQL 17·Primary·DB명/role 검사는 오입력 방지용이지 실제 승인이나 서버 환경 인증을 대체하지 않는다. PRD에서 쓰지 않는다. 이름이 운영용인지 판별할 수 없는 호스트/DB는 담당자가 직접 확인한다. `review`는 로컬 전용 DB만 허용한다.
- `verify`는 활성화 전 초기 Seed 전용이다. 활성화/시연 후에는 초기 행 수와 상태를 강제하지 않는다. 반복 시연의 고객 단위 복원은 #67, 실제 인증은 #15에서 별도 구현한다.

## 4. 기존 데이터가 있는 DB의 변경/복구

이 PR은 **빈 DB 최초 적용 도구**이며 과거 버전이 이미 사용 중인 DB를 자동 변환하지 않는다. `inventory`에서 v2.0/이전 프로젝트 테이블·컬럼 또는 기존 행이 발견되면 Hibernate update도 바로 실행하지 않는다. 담당자와 별도 변경 계획을 만들고 승인된 시간에 진행한다.

| 변화 | 보존·전환 원칙 |
| --- | --- |
| 목표 비중·점수 컬럼 제거 | 과거 설정/출처는 승인된 백업에 보존. 새 목표값으로 변환하지 않고 앱이 읽지 않게 한다. 삭제는 별도 검토·승인 SQL에서만 수행. |
| 이전 계좌 생활비 플래그 | 기존 고객 선택·소유 계좌 근거가 있으면 새 단일 living_account_id 매핑 검토. 모르면 NULL, 급여계좌로 임의 지정 금지. |
| 영구 분석/후보/질문/회의 테이블 | 최신 앱에서 영구 이력을 쓰지 않되 기존 승인·실행·실패 증빙에 필요한 참조를 먼저 보존 및 대조. 승인된 보존/폐기 정책 없이 DROP 또는 새 세션으로 일괄 이전 금지. |
| 계획·승인·실행·재원 및 상품/금융 원천 | 완료/실패/UNKNOWN 실행, 소유권, 버전, 잔액·거래·약정·근거와 ID 보존. 행 수 및 필수 참조 대조, 중복/미확인 데이터 자동 수정 금지. |

1. 변경 대상과 데이터/서비스 영향, SQL·적용 주체·작업 시간·되돌리기 조건을 Issue/PR에 남기고 Slack으로 사전 공유한다. 운영 쓰기 중단, 실행 중 거래/세션 확인, 인프라 승인 필요.
2. 승인된 백업 도구/저장 위치에 작업 전 논리 백업(`pg_dump -Fc`, 실제 계정은 권한에 맞게) 및 필요한 인프라 스냅샷을 확보한다. 실제 덤프는 Git/채팅/CI artifact에 업로드하지 않는다. 별도 격리 복구 DB에서 `pg_restore --exit-on-error --single-transaction` 및 데이터·참조·제약·서비스 조회 확인. 실제 운영 백업·복구 성공은 담당자의 기록으로 확인한다.
3. 기존 DB에는 빈 DB용 최초 적재/제약 스크립트를 사용하지 않는다. 실제 데이터 기반의 변경 SQL과 반대 변경 또는 복구 계획을 별도 리뷰한다. 이름 변경, 컬럼/테이블 제거, 타입/NOT NULL 변경은 Hibernate update에 맡기지 않는다. 가능한 변경은 트랜잭션 내에 수행하고 제약 검증 후 커밋한다.
4. 실패 시 커밋 이전은 롤백하고 원인을 확인한다. 커밋 여부 불확실하면 실제 상태 조회. 커밋 후에는 승인된 변경 복구 또는 검증된 백업 복원/애플리케이션 버전 복구를 담당자와 진행한다. 기존 DB에 `pg_restore --clean`, 전체 TRUNCATE/DROP, 검토 DDL 재적용 금지. 필요 시 별도 복구 인스턴스에서 검증 후 승인된 전환 계획 사용.
5. 실제 DEV/PRD 변경, 백업 보관, 복구 승인, 서버 권한 검증은 이 PR에서 실행하지 않는다.

관련: [DB 관리 규칙](../DB_RULES.md) · [JPA 매핑](JPA_IMPLEMENTATION.md) · [시연 운영안](../../seed/v2.1/DEMO_SETUP.md) · #13/#14/#53/#64/#67.
