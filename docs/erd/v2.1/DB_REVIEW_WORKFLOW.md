# DB 검증 및 기존 DEV 최초 적용 (#13)

> 최신 적용 준비 기준: develop e274b9b (39테이블/641컬럼, 초기 551행). [#70 운영 가이드](dev-apply/README.md)는 실제 DEV 조사·승인·보존·날짜별 적용·롤백의 우선 실행 절차다. 이 문서의 과거 PR별 변경 기록 및 예시 명령은 역사적 조건에 한정하며 일괄 실행 금지. 직접 DDL은 승인 경로에서만 수행. 실제 DEV 미확인.

## 1. 무엇이 다른가요?

| 단계 | 담당/파일 | 실행 대상 |
| --- | --- | --- |
| 참고 설계 확인 | `schema.sql`, `schema_model.json` | 문서·격리 검증용, DEV 전체 실행 금지 |
| 테이블 생성 | #66 Entity, Hibernate `ddl-auto:update` | 개인/승인된 기존 DEV |
| 자동 생성 불가 제약 | [보완 SQL](../changes/20261202_v21_constraints.sql), #13 초기화 스크립트 | 먼저 격리 검증. 실제 DEV는 인프라와 승인 경로 확정 후만 |
| 최초 합성 데이터 적재 | [Seed 가이드](../../seed/v2.1/README.md), #13 초기화 스크립트 | 승인된 빈 DEV 또는 격리 검토 DB |
| 인증·반복 시연 | #15, #67 | 초기 적재/해시 주입과 실제 로그인·고객별 초기화 API는 별개 |

### 카탈로그 대조

- 39개 테이블, 641개 컬럼(타입·NULL·IDENTITY·DB DEFAULT 7개), PK 39개, 단일 FK 110개, UNIQUE 49개, 일반 인덱스 11개(키·순서·방향), 명명된 테이블 CHECK 38개를 확인한다. #66의 Hibernate 생성 테스트는 224개 CHECK 조건의 실제 정의와 UNIQUE 대상까지 비교한다. 초기화 도구도 모델의 224개 조건을 같은 타입의 빈 TEMP 테이블에서 파싱하여 실제 CHECK 이름·검증 상태·표현식을 대조한다. FK는 키뿐 아니라 NO ACTION(삭제/갱신)·MATCH SIMPLE·비지연·검증 상태를 비교하며, 부분 인덱스는 TEMP 인덱스와 PostgreSQL 파서의 실제 조건을 비교한다. 같은 이름 또는 키의 잘못된 정의가 있으면 자동 삭제·수정하지 않고 중단한다.
- 복합 FK 12개(계좌/고객·상품/약정·계획/버전 소유 관계), 부분 UNIQUE INDEX 2개(유효 승인/진행 중 실행)는 별도 보완 SQL을 사용한다. 정확히 존재하는 것은 생략한다. 잘못된 동일 이름/제약, 기존 데이터, 권한 불일치 시 실패·롤백한다. 참고 DDL 전체 재실행, 제약 임의 삭제 금지.
- 일반 인덱스 11개 및 부분 인덱스 2개는 최신 참고 DDL의 13개 인덱스 기준이다. DB에서 실제로 생성된 것인지 검증한다. 새 확장/의존성은 설치하지 않는다.

## 2. 개인/CI에서 먼저 검증

`JPA Seed 검증`은 PostgreSQL 17 격리 CI에서 다음을 수행한다.

1. 참고 DDL 없이 빈 DB에서 `HibernateSchemaCreationTest` 실행 → 실제 Hibernate update로 테이블 생성 및 #66 카탈로그 대조.
2. 보완 전 Seed 거부 → 복합 FK 12개와 부분 인덱스 2개 보완 → 동일 보완 재실행 → 카탈로그 검증. 합성 CI에서만 CHECK(true), 동일 키 CASCADE/지연 FK, 'PEN DING' 부분 인덱스를 의도적으로 구성하여 검사/보완 거부 및 기존 정의 보존을 재현한다. 접속 모드/TLS/식별값의 단위 테스트도 실행한다.
3. 합성 P03 삽입을 의도적으로 실패시켜 상품/고객 전체 롤백 확인 → 오류 제거 → 상품/고객/검증을 한 트랜잭션으로 적재(현재 551행). 이미 데이터가 있으면 재적재/초기 보완 거부.
4. #60의 12개 부정 데이터 검증과 [추가 6개 제약 검증](verify_hibernate_constraints.sql)을 수행하고 테스트 행은 롤백.
5. 별도 Spring 테스트 컨텍스트에서 Hibernate update 재기동 및 Repository 읽기/타 고객 접근 거부/금융 데이터 조회/기존 확보금·납입 조회 근거 검증. 재기동 후 카탈로그와 초기 551행 재검증. #24 공통 금융 DTO 및 실제 AI 호출은 포함하지 않는다. 조회 기대값은 [고정 합성 Seed fixture](../../../src/test/resources/fixtures/verification/v2.1/seed-read-expected.json)에서 읽고 저장 값(잔액·확보금·위험등급 점수)을 계산으로 다시 만들지 않는다. 출처는 #60의 validation.json 및 customer_seed.json의 고정 커밋/Blob이며 독립 금융 계산 58건의 기대값과 구분한다.
6. 격리 DB의 pg_dump/pg_restore로 별도 빈 복구 검증 DB에 복원한 뒤 [복원 검증 SQL](verify_backup_roundtrip.sql)로 모든 행의 비교용 해시, 컬럼, 제약, 인덱스, 시퀀스 정의 및 is_called를 대조한다. CHECK는 PostgreSQL 임시 테이블에서 동일한 파서로 다시 해석한 정의와 원래 제약의 상태를 비교한다. 실제 차이를 무시하지 않으며 불일치 시 합성 데이터 해시/카탈로그의 차이를 기록하고 실패한다. 실제 데이터나 비밀값을 출력·업로드하지 않는다.
7. #15의 격리 PostgreSQL 인증 통합 테스트는 동일 P01을 테스트 트랜잭션에서 일시적으로 활성화해 실제 로그인·JWT·초기 CONNECT·계정 비활성화 후 기존 토큰 거절을 검사하고 롤백한다. 최신 원본 551행 검증 후 대문자 PAYDAY 및 PAYDAY02~PAYDAY05 계정의 내부 ID 보존, 시연 계정 활성화(cost 12), 다른 해시로 재실행 거부를 확인한다. #15 새 login_id CHECK를 실제 격리 DB에서 검증한다.

개인 환경에서 아래 기본 적재·조회 및 18개 부정 데이터 검증을 수행하려면 반드시 별도의 빈 PostgreSQL 17 `payday_seed_review`를 준비한다. 참고 DDL을 먼저 실행하지 않는다. 검증용 환경변수 `PAYDAY_JPA_TEST_DB_URL`은 localhost 또는 127.0.0.1:5432의 payday_seed_review만 허용하고, 사용자/비밀번호는 개인 격리 DB 값만 사용한다. `PAYDAY_JPA_CREATE_TEST=true`로 생성 테스트를 실행하고, 검토 모드로 보완/적재/verify 후 `PAYDAY_JPA_INTEGRATION_TEST=true`로 조회 테스트를 실행한다.

```bash
./gradlew test --tests '*HibernateSchemaCreationTest'
python scripts/dev_seed_v21.py --mode review --action inspect
python scripts/dev_seed_v21.py --mode review --action constraints
python scripts/dev_seed_v21.py --mode review --action check
python scripts/dev_seed_v21.py --mode review --action seed
python scripts/dev_seed_v21.py --mode review --action verify
psql -X -w -v ON_ERROR_STOP=1 -f docs/seed/v2.1/verify_integrity.sql
psql -X -w -v ON_ERROR_STOP=1 -f docs/erd/v2.1/verify_hibernate_constraints.sql
./gradlew test --tests '*SeedJpaReadIntegrationTest'
python scripts/dev_seed_v21.py --mode review --action check
python scripts/dev_seed_v21.py --mode review --action verify
```

위 명령은 단계별 성공 확인 후 다음 단계로 진행한다. Windows에서는 `gradlew.bat` 사용. Python 3, psql 및 개인 격리 DB 접속 환경변수가 필요하다. 테스트 실행 조건이 충족되지 않아 skipped이면 통과가 아니다. 12개 기존 부정 검증은 verify_integrity.sql, 추가 제약 검증은 verify_hibernate_constraints.sql에서 실행한다(#15 소문자 ID 거절 추가). 위 로컬 명령은 잘못된 스키마 정의 유도, P03 적재 실패 유도 및 백업/복원 비교·계정 활성화/중복 거절을 포함하지 않는다. 이 추가 검증의 실행 절차는 [JPA Seed CI](../../../.github/workflows/jpa-review.yml)에 있으며, 기본 로컬 검증 성공을 전체 CI 성공으로 간주하지 않는다. 실제 #13 CI 결과는 PR에서 확인한다.

## 3. 기존 DEV 최초 적용 (운영자 절차, 미실행)

> 아래는 승인된 빈 DB에만 적용하는 #13 예시다. 실제 날짜별 #70 운영에는 [새 가이드](dev-apply/README.md)의 대상별 판단·5인 계정 활성화 절차를 우선한다.

**실제 승인된 DEV 대상·접속 권한·변경 승인·작업 시간 및 백업/복구 경로를 먼저 확인한다.** 로컬 예시 DB명/계정, PRD 접속 정보, 실제 비밀번호를 이 문서나 Git/채팅에 넣지 않는다. 업무 쓰기를 중단한 상태에서 Hibernate 기동 및 보완·적재를 수행하며 애플리케이션 재시작마다 자동 실행하지 않는다. DBA/인프라의 직접 DDL 금지 규칙을 우회하지 않는다.

PowerShell 예시(승인된 기존 환경으로 바꾼 후, 한 단계씩 실행):

```powershell
$env:PGHOST = "<approved-dev-host-or-local-tunnel>"
$env:PGPORT = "<approved-dev-port>"
$env:PGDATABASE = "<actual-dev-db>"
$env:PGUSER = "<approved-db-user>"
# 기존 승인된 libpq 인증/접속 경로 사용. 실제 비밀값은 출력하지 않는다.
# 원격 직접 연결은 inventory부터 TLS 서버 인증을 강제한다.
# 승인된 SSH 터널/루프백은 이 원격 TLS 설정을 적용하지 않는다.
if ($env:PGHOST -notin @("127.0.0.1", "localhost", "::1")) {
    $env:PGSSLMODE = "verify-full"
    $env:PGSSLROOTCERT = "<approved-ca-file-path>"
}
$env:PAYDAY_DEV_SEED_CONFIRM = "DEV:${env:PGHOST}:${env:PGPORT}/${env:PGDATABASE}"

# 읽기 전용: 기존 DB의 테이블/컬럼/행 수 조사 (Hibernate 기동 전에 수행)
python scripts/dev_seed_v21.py --mode dev --action inventory
# 실제 빈 DB 확인 후 승인된 기존 WAS 배포/기동 경로로 JPA 스키마 생성.
# 인프라가 독립적으로 확인한 클러스터 식별자/DB OID 및 TEMP/DDL 권한이 필요하다.
# 직접 DDL 금지 정책의 승인 경로를 확인하기 전에는 inventory 이후 실행하지 않는다.
$env:PAYDAY_DEV_SYSTEM_IDENTIFIER = "<infra-verified-system-identifier>"
$env:PAYDAY_DEV_DATABASE_OID = "<infra-verified-database-oid>"
$env:PAYDAY_DEV_DDL_CONFIRM = "APPROVED:$env:PAYDAY_DEV_SEED_CONFIRM"
# public 읽기 + TEMP 파서 검증(ROLLBACK)
python scripts/dev_seed_v21.py --mode dev --action inspect
python scripts/dev_seed_v21.py --mode dev --action constraints
python scripts/dev_seed_v21.py --mode dev --action check
python scripts/dev_seed_v21.py --mode dev --action seed
python scripts/dev_seed_v21.py --mode dev --action verify
# #15 인코더/폐기된 계정·토큰 거절 검증 및 #70 활성화 승인·종료 절차 확정 후에만 실행.
# 승인된 시연용 해시 임시 주입 필요. 최초 적재와 활성화는 별개.
python scripts/activate_demo_account.py --dev
Remove-Item Env:PAYDAY_DEMO_PASSWORD_HASH -ErrorAction SilentlyContinue
Remove-Item Env:PAYDAY_DEV_SEED_CONFIRM -ErrorAction SilentlyContinue
Remove-Item Env:PAYDAY_DEV_DDL_CONFIRM -ErrorAction SilentlyContinue
Remove-Item Env:PAYDAY_DEV_SYSTEM_IDENTIFIER -ErrorAction SilentlyContinue
Remove-Item Env:PAYDAY_DEV_DATABASE_OID -ErrorAction SilentlyContinue
```

- `inventory`는 `BEGIN READ ONLY`로 테이블·컬럼·행 수만 조회한다. `inspect`/`check`/`verify`는 public 업무 테이블을 조회하고 기대 제약 파싱용 세션 TEMP 테이블·인덱스만 생성/삭제하며 마지막에 ROLLBACK한다(엄밀한 READ ONLY 트랜잭션은 아님). TEMP 권한 및 인프라 승인 없이 DEV에서 실행하지 않는다. `inspect`는 Hibernate 기본 스키마, `check`는 보완 제약 포함 검사다. `constraints`/ `seed`는 모든 업무 테이블에 락을 잡고 39개 테이블의 빈 상태를 검사한 후 실행한다. `seed`의 상품·고객·검증은 원자적이다. 오류 시 중단, 연결 단절/커밋 여부 미확인 시 먼저 대상과 데이터 상태 조회. 자동 삭제·재적재 금지.
- 대상 확인값과 별도 TEMP/DDL 확인값에 더해 PostgreSQL 17·Primary·DB명/role 및 인프라가 독립 확인한 클러스터 system_identifier·DB OID를 대조한다(inventory 제외). pg_control_system() 실행 권한이 없거나 값이 다르면 중단하며 이 PR에서 권한을 자동 부여하지 않는다. 직접 원격 접속은 PGSSLMODE=verify-full 및 승인 CA가 필요하고 루프백/승인된 SSH 터널은 유지한다. 이 값들은 오입력 방지용이며 실제 승인이나 서버 권한 자체의 증명이 아니다. 식별값의 신뢰 가능한 제공/실행 주체 및 권한 확인은 #70의 실제 적용 선행 조건이다. PRD에서 쓰지 않는다. `review`는 로컬 전용 DB만 허용한다.
- `verify`는 활성화 전 초기 Seed 전용이다. 활성화/시연 후에는 초기 행 수와 상태를 강제하지 않는다. 반복 시연의 고객 단위 복원은 #67, 실제 인증은 #15에서 별도 구현한다.
- 승인된 원격 접속에서는 첫 inventory 이전에 verify-full과 승인 CA 파일의 실제 경로를 설정한다. 위 PowerShell 예시는 새 전용 터미널에서 사용하고 작업 종료 시 임시 접속/인증 설정을 제거하거나 터미널을 닫는다.
- **시연 계정 수명 관리:** 해시 입력 환경변수를 지워도 DB에 저장된 해시는 남는다. `activate_demo_account.py`는 초기 P01 1회 활성화용이며 회전/폐기 도구가 아니다. DEV 활성화 전에 [시연 운영안의 계정 종료 절차](../../seed/v2.1/DEMO_SETUP.md#3-f01-시연-계정)와 #15·#67·#70의 승인된 담당자, 종료 시점, 기존 인증 토큰 무효화 및 확인 절차를 확정·검증한다. 미확정이면 초기 Seed 검증까지만 수행하고 계정 활성화를 보류한다.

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

## 과거 PR별 업그레이드 기록 (실행 지침 아님)

아래는 당시 기준의 기록이다. 실제 배포 SHA와 스키마를 확인하지 않은 상태로 과거 명령을 실행하지 않는다. #114 등은 이미 병합되었고 실제 서버 배포는 미확인이다. 기존 변경 순서와 41/660·515는 당시 기준이다.

#16 추가 테이블은 당시 미승인 검토안이었다. 기존 DEV에 39개 스키마가 있다면 초기 적재/전체 초기화로 처리하지 않는다. #70의 독립 확인 및 승인된 JPA 변경 경로·백업/복구·기존 행 보존 검증을 먼저 확정한다. 515행 초기 Seed 수는 동일하고 요청 기록은 초기 0행이다.

## #81 기존 CHECK 확장

#78 배포 여부에 따라 `finance_access_request`가 이미 존재할 수 있다. 데이터가 0행이어도 기존 CHECK는 Hibernate update만으로 변경된다고 가정하지 않는다. 기존 CONSENT/SYNC 행과 제약의 나머지 조건을 보존한다. 또한 expense_schedule의 목적과 원천 연결 컬럼 두 개와 #17의 세부 항목·거래처 표시 컬럼 두 개를 추가한다. Hibernate가 자동 생성하는 알려진 enum 단일 컬럼 CHECK(정확한 허용값 및 표현식)만 기존 복합 CHECK와 함께 허용하며 다른 추가 제약은 거부한다. 기존 15개 지출 행은 LIVING, 원천 연결·세부 항목·거래처 NULL로 유지한다.

1. #70의 승인된 실행 주체/대상 및 배포 순서, DEV 쓰기 중단, 독립 클러스터 식별자/DB OID, TEMP·DDL 권한 및 백업/복원 경로를 먼저 확인한다. `inventory`와 승인된 읽기 전용 카탈로그 조사로 실제 테이블과 기존 제약 이름·정의·검증 상태를 확인한다.
2. **기존 테이블이 있다면 #81 머지/자동 배포 전에** 승인받은 최신 #81 브랜치의 [변경 SQL](../changes/20261202_finance_access_request_operation.sql)을 다음 전용 도구로 적용한다. 위 DEV 대상 설정 및 독립 식별값·DDL 승인 확인값을 그대로 사용한다. 직접 psql 적용, 기존 DB 초기화, 자동 앱 실행은 금지한다.
   ```powershell
   python scripts/expand_finance_access_request_operation.py --mode dev
   python scripts/expand_expense_schedule.py --mode dev
   ```
   기존 #78의 정확한 CHECK만 단일 트랜잭션에서 변경하고 새 정의 및 기존 행 수를 확인한다. 5초 잠금 제한/120초 문장 제한, 예기치 않은 정의·허용 목록 외 추가 CHECK·권한·대상 불일치 시 중단, 이미 확장되어 있으면 변경하지 않는다. 다음 [지출 컬럼 변경 SQL](../changes/20261202_expense_schedule_purpose.sql)은 기존 지출 CHECK의 정확한 정의를 확인하고 purpose·origin_cashflow_id와 FK/UNIQUE/CHECK, #17의 item_type·counterparty_label(NULL 허용, 이미 있으면 유지)을 추가한다. 41개/660개 최신 기본 스키마 전체 및 원천 소유권 검증까지 한 트랜잭션으로 수행한다. 두 명령은 각각 원자적이며 첫 명령 성공 후 두 번째 명령에 실패하면 실제 상태를 확인하고 보완한다. 부분 적용/예상 밖 정의는 중단한다. 전체 업무 테이블이 아직 없는 빈 DB라면 승인된 최신 스키마 최초 생성 경로를 사용한다. 일부 테이블만 존재하면 자동 초기화하지 말고 인프라와 별도 변경 순서를 합의한다.
3. 적용 후 승인된 경로에서 `pg_get_constraintdef` 및 `convalidated`를 확인하고 최신 기준 `python scripts/dev_seed_v21.py --mode dev --action check`로 실제 스키마를 대조한다. 초기 Seed 상태가 아닌 DB에 `seed` 또는 초기화용 `verify`를 적용하지 않는다. 기존 증빙 행 보존 여부는 승인된 백업/카탈로그·건수 확인으로 대조한다. 적용 확인 후 CI/리뷰 승인 및 작성자 머지, 배포 후 API-09/11과 로그인·기존 동의/조회의 정상 동작을 확인한다.
4. 오류/잠금 초과 시 트랜잭션 롤백. 연결 단절 등 커밋 여부가 불확실하면 먼저 실제 제약 상태를 확인한다. 새 유형의 행이 존재하는 경우 기존 CHECK로 되돌리면 실패하므로 자동 역변경·행 삭제를 금지한다. 복구는 승인된 백업과 배포/데이터 상태에 따라 인프라 담당자와 결정한다. 확장 제약 자체는 기존 유형과 호환되지만 **애플리케이션 롤백의 금융 계산 의미까지 호환되지는 않는다.** #81이 고객 원천 수정안/예상 지급을 저장한 뒤 이전 #78/#79 코드로 돌아가면 수정안을 일반 지출로 합산해 원래 의무와 이중 집계할 수 있다. 원천 수정안이 있으면 이전 버전에서 분석/실행을 차단하고, 쓰기 중단 상태에서 영향 고객·기존 계획·참조를 검토한다. 승인된 호환 코드의 forward-fix 또는 검증된 백업/복원·데이터 전환 계획만 사용한다. 임의 행 삭제·실제 지급 롤백 금지.

격리 CI에서는 새 스키마에 #78의 정확한 CHECK와 기존 합성 CONSENT/SYNC 증빙 두 건을 재현한 후 변경 도구를 실행한다. 신규 유형 허용, 기존 행 보존, 재실행, 기존 제한 유지 및 예상 밖 CHECK 거부를 확인하고 테스트용 행만 제거한다. 지출 변경 테스트는 기존 15행·구 CHECK를 격리 DB에 재현한 뒤 원본 값 해시 보존, 기본값·FK·CHECK·재실행 및 예상 밖 정의 거부를 확인한다. 이후 기존 JPA/API 검증을 수행한다. 실제 #78 애플리케이션을 별도로 빌드/배포하는 검증은 아니다.

## #54 급여 이벤트 증빙 테이블

기존 DEV에는 인프라 승인 경로에서 [테이블 추가 SQL](../changes/20261202_payroll_event_receipt.sql)을 적용하고 최신 모델의 스키마와 Seed를 대조한다. 기존 데이터 변경은 없다. #81 지출 확장이 함께 필요하면 최신 모델 전체를 검사하는 #81 지출 변경 절차 전에 이 테이블을 준비한다. 기관 Bearer 설정과 모의 발송 경로는 [급여 구현 가이드](../../api/PAYROLL_IMPLEMENTATION.md)를 따른다.

## #15 대문자 로그인 제약

최신 신규 DB는 Entity의 대문자 영문·숫자 CHECK로 생성한다. 기존 DB의 CHECK 및 활성 소문자 ID는 자동 변경하지 않는다. 대상·기존 ID·대문자 충돌 확인, 백업, 승인된 명시 변경 SQL 및 복원 검증 후 처리한다. #70의 빈 DEV 최초 적용 기준은 최신 머지 스키마 및 P01~P05 원본 Seed, 승인된 PAYDAY 계열 활성화 스크립트다. 공유 DB 적용 미수행.

## #91 KEEP 및 적용 원천 시각 업그레이드 (승인 전 실행 금지)
1. 기존 WAS/Jenkins 배포 정지 및 작업 drain, DB명·호스트·접속 역할/대상 확인, 전체 백업 및 복원 검증. 신규 스키마 기준으로 전체 초기화하지 않는다.
2. 현재 allocation_plan/진행 실행 및 승인 기록, allocation_item CHECK 정의, applied_source_as_of 유무를 확인한다. 신규 컬럼은 nullable, 기존 미확인 행은 NULL 유지.
3. 격리 PostgreSQL에서 최신 Hibernate 생성·구 CHECK/컬럼의 재현·변경 SQL 두 번 실행·전체 CI 및 실제 적용 HTTP 테스트를 통과시킨다. **기존 DEV DB에서는 Hibernate ddl-auto=update가 기존 CHECK 정의를 교체하지 않으므로 SQL 선적용이 필수다.** 새 컬럼의 자동 추가 여부와 별개다. 기존 CHECK인 상태로 신규 WAS가 동작하면 기관 KEEP 저장에서 제약 위반/전체 적용 롤백 및 공통 500이 발생할 수 있다. 이를 고객 입력 오류로 숨기지 않는다.
   - Jenkins가 develop 병합 즉시 자동 배포한다면 배포를 정지/보류하고 기존 WAS 작업을 drain한 뒤, 승인된 SQL을 먼저 적용·검증하고 #114 병합 및 신규 WAS 배포를 진행한다. 병합/배포 순서를 별도로 제어할 수 있어도 SQL 검증 전 신규 WAS 기동 금지.
   - 예시: 아래 환경 변수에는 승인된 libpq 접속 정보 및 실제 DB명을 설정한다. 공유 접속 정보/비밀값은 채팅·GitHub·로그에 기록하지 않는다. 백업 파일은 DB 접근 권한과 동일하게 보호한다.

```bash
# 대상과 현재 CHECK 확인 (DB 관리자와 교차 확인)
psql "$DEV_DB_URL" -X -w -v ON_ERROR_STOP=1 -c "SELECT current_database(), current_user, now();"
psql "$DEV_DB_URL" -X -w -v ON_ERROR_STOP=1 -c "SELECT c.convalidated, pg_get_expr(c.conbin,c.conrelid) FROM pg_constraint c WHERE c.conrelid='public.allocation_item'::regclass AND c.conname='ck_allocation_item_erd_v21';"
# FK/승인·실행 의존 데이터까지 포함한 전체 백업. 별도 격리 복원/검증 완료 후 진행
pg_dump "$DEV_DB_URL" -w -Fc -f backup_payday_before_91.dump
# 승인된 대상 확인, 모든 WAS drain 및 배포 보류 이후에만 실행
psql "$DEV_DB_URL" -X -w -v ON_ERROR_STOP=1 -v approved_db="$APPROVED_DEV_DB" -f docs/erd/changes/20261206_apply_keep.sql
# 컬럼과 CHECK 실제 정의·검증 상태 확인. 변경 SQL은 이전/신규 식 전체를 대조한다.
psql "$DEV_DB_URL" -X -w -v ON_ERROR_STOP=1 -c "SELECT data_type,is_nullable,column_default FROM information_schema.columns WHERE table_schema='public' AND table_name='allocation_plan' AND column_name='applied_source_as_of';"
psql "$DEV_DB_URL" -X -w -v ON_ERROR_STOP=1 -c "SELECT c.convalidated, pg_get_expr(c.conbin,c.conrelid) FROM pg_constraint c WHERE c.conrelid='public.allocation_item'::regclass AND c.conname='ck_allocation_item_erd_v21';"
# 승인된 최신 스키마 검사, 기존 행/승인/실행 보존 확인 후 머지·WAS 배포
```

   - DB명 변수는 승인 자체를 대체하지 않는다. 단순히 KEEP 문자열 포함 여부만 확인하지 말고 전체 제약 정의·검증 상태와 실제 회귀 결과를 대조한다.
4. SQL은 정확한 기존/신규 명명 CHECK만 허용하고 행 보존 및 제약 검증, 대상 컬럼 타입 확인. 예기치 않은 정의·잠금 초과 시 롤백. 배포 전 최신 DB 검사 및 기존 Seed/기존 거래 보존 확인. 이미 신규 KEEP 행이 있으면 이전 CHECK로 역변경이 불가능할 수 있으므로 자동 삭제/역변경 금지; 승인된 복구 계획 사용.
5. 신규 WAS 배포 후 API-30/31, API-24/27, #57/#92를 격리/DEV에서 각각 검증. 기존 DEV에 변경 SQL을 선적용하지 않으면 신규 WAS 배포를 중단한다. 실제 DEV 작업은 미수행.

## #116 날짜별 시연 DB의 복원 검증 (12/06)

- PostgreSQL 17의 덤프 복원 뒤 원본과 같은 CHECK가 표기 차이로 기존 raw `pg_get_expr` 비교에서 불일치할 수 있다. 최신 초기 적재/검사 도구는 raw 정의가 다를 때만 실제/모델 CHECK를 동일한 TEMP 테이블의 컬럼 타입과 PostgreSQL 출력·재파싱으로 대조한다. 제약 이름·검증 상태·NO INHERIT 및 다른 FK/인덱스/컬럼 가드를 유지하고, 임의 문자열 치환이나 조건 완화를 하지 않는다. 잘못된 CHECK(true)는 계속 거절한다.
- 날짜별 격리 CI는 기존 백업 왕복 검증 SQL을 재사용하여 전체 행 해시·제약·컬럼·인덱스·시퀀스를 원본과 대조하고, 데이터 변경이 들어 있는 동일 일회용 DB에 복원하여 실제 교체를 검증한다. 복원 후 최초 Seed·독립 금융 산술·부정 무결성 검사까지 통과한 백업만 artifact로 보관한다.
- 실제 DEV에 대한 백업/복원 실행은 별도 승인·대상 검증·격리 복구 시험 후에만 가능하다. 공유 DEV 초기화 금지, B안 합성 전용 DB 운영 가이드와 #70 참조.

### #152 추가 검토

신규 기준 39/642, CHECK 225조건(객체 38). `20261207_plan_unallocated.sql`은 기존 계획을 유지하는 nullable 컬럼과 정확한 구/신 CHECK만 교체한다. 구 39/641 기록은 당시 기준이며, 새 버전의 CI 및 #70 승인 없이 DEV에 적용하지 않는다.

## #154 PWA 추가 후보 (#153 머지 이후, 실제 운영 미적용)

- 최신 develop 41e4e1c은 39/642, 본 PR 후보는 42/665. 위 39/641 및 #153 39/642는 기존 단계별 기준 기록이다. 현재 후보 검증 도구의 전체 기대값은 PK 42, 단일 FK 114, 복합 FK 12, UNIQUE 54, 일반 인덱스 13, 부분 UNIQUE INDEX 2, CHECK 231조건(명명 객체 41), 기존 초기 551행(신규 3테이블은 0행).
- #153의 `20261207_plan_unallocated.sql` 및 기존 스키마 업그레이드 회귀를 유지한다. #154 추가 DDL은 정확한 #153 선행 스키마에서만 실행; 빈 격리 CI에서 재현·잘못된 대상 거절·적용·중복 적용 거절·전체 카탈로그 대조를 수행한다. 실제 DEV는 [#70](dev-apply/README.md) 승인 경로에서만 적용하며 촬영 이후 진행한다.

- #155: 현행 최종 스키마 42/666, #154 선행 42/665. 별도 승인 SQL의 대상 식별자 및 재실행 검증 후 기존 자료 보존. #154 과거 스키마 재현 검증은 그대로 유지.
