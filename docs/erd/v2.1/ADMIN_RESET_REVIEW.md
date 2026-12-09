# #67 관리자 고객 초기화 — 별도 운영 스키마 검토안 (미승인)

사용자 12/09 결정: 일반 발표 공지는 제외, 학생/심사위원/발표자/예비/일반 가입 모두 개인·선택·전체 고객 단위 복원. 전체 DB 삭제/공유 상품 변경이 아니다. 기존 user id, login id, name, email, password_hash, created_at을 그대로 둔다.

## 설계 (승인 전 후보)
- 신규 **별도** `payday_reset` 스키마 3개 테이블(baseline, journal, activity), 35개 그래프와 users의 고객별 write fence trigger. public 업무 42테이블/666컬럼과 JPA 자동 DDL을 변경하지 않는다. 운영 스키마 예외 설계·권한 승인 필요. `docs/erd/changes/20261209_admin_reset_review.sql`만 수동 적용 후보로 등록하고 자동 실행하지 않는다.
- baseline(owner_id PK, login_id, user_created_at, business_date, catalog_version, schema_hash, snapshot JSONB, generation, captured_at): 기존 계정 ID 및 생성 시각에 바인딩된 최초 고객 금융 그래프. 검증된 신규 복제 트랜잭션에서만 자동 캡처한다. 기존 고객은 동일 owner/login/created_at의 **검증된 최초 archive**에서 격리 복원·대조하여 DBA가 가져온 자료만 등록한다. 현재 변경된 운영 데이터를 최초 상태로 채택하는 HTTP API 없음.
- journal(operation_id UUID, owner_id FK baseline, previous_generation, business_date, baseline_hash, before_state JSONB, restored_at): 초기화 직전 고객 금융·동의·승인/실행·급여 영수증·푸시 상태의 감사/복구 자료. 복원과 같은 트랜잭션에서 적재. 같은 고객/세대 중복 금지. 사용자 암호 해시/계정 PII 행은 snapshot에서 제외. 밀봉 푸시 값 및 합성 금융 기록이 있으므로 비공개 보관, 로그/REST 공개 금지, 백업·보존기간·접근권한 별도 승인. DB 전체 백업과 복구 검증은 별도 필수.
- 35개 소유 그래프를 FK 순서에 따라 복원, 관계 교차·receipt 소유권·DB schema hash·날짜·동시 DML·미확정 분석/실행/푸시·row count·복원 후 원본 JSON 일치 검증. 미확인 또는 장애 시 전체 배치 rollback. 같은 고객의 원본 지급 전/후 상태를 복원하며 서로 다른 시나리오를 동일값으로 덮지 않는다.
- 12/10 사용자 결정: 전체 서비스 유지보수 대신 대상 고객만 초기화. 승인된 온라인 모드에서 개인/선택은 고객별 exclusive advisory lock과 해당 소유 행 NOWAIT 잠금만 사용. 전체는 모든 등록 고객 대상 일관성을 위해 기존 가입 advisory lock도 짧게 획득. 전역 업무 테이블 잠금은 제거. 날짜 불일치/기준선 없음/비활성/현재 진행 중 요청·미확정 작업은 해당 대상 차단. 전체/선택의 차단 대상이 하나라도 있으면 전체 rollback. 다른 고객의 요청·가입·지급 및 DB 쓰기는 계속 가능해야 한다.
- 세대가 바뀌면 고객 JWT credential tag와 기존 관리자 급여 확인권을 무효화하도록 별도 registry 활성 설정을 모든 WAS에 유지한다. 같은 비밀번호로 다시 로그인 가능. registry를 초기화 사용 후 끄면 과거 JWT가 부활할 수 있으므로 금지. 신규 기준선/스키마·백업·권한·동시성 검증 전 전부 OFF.

## 준비 및 검증
1. 실제 DB 대상·합성 데이터 전용 확인, 현재 DB 백업/격리 복원 및 schema fingerprint 대조. DDL을 **격리 DB에서만** 시험. public 업무 ERD 및 JPA 매핑 변경 없음. 별도 schema 운영 계약은 팀 승인 필요.
2. 기존 고객의 최초 원천은 정확한 archive/가입 pack 및 ID 대응이 입증된 경우만 등록. 격리 원본에서 `payday_reset.capture_initial(owner,date,catalog_version)`을 호출해 생성한 baseline 행을 승인된 보안 경로로 옮겨야 한다. 원본/현재 고객 식별 및 공유 FK 대응 불일치 시 등록 금지. 실제 고객 기준선은 아직 준비되지 않음.
3. 리뷰·격리 PG 전체/선택/개인·롤백·중복·타 고객 불변·JWT 재인증·두 WAS 및 복구 검증. SQL/설정/운영 절차 승인 후 적용한다. 현재 후보는 실제 DEV 적용하지 않음.

### 12/09 후속 격리 검증

기존 rolling 금융/초대/지급 테스트는 합성 고객을 실제 커밋하는 경로도 있으므로 초기화 검증을 별도 CI PostgreSQL 서비스(`admin-reset-postgres`)로 분리한다. 기존 5명 Seed와 신규 P01/P02 두 명의 총 7명 개인/선택/전체 복원, 기존 5명 활성화·기준선 등록은 오직 격리 CI 트랜잭션에서 수행 후 롤백. 기존 해시/공유 상품/고객별 원본 보존 및 저널 증빙을 검증한다. 실제 DEV 기준선 승인·등록이나 초기화 수행이 아님. 기존 모의 카드 원천 `MOCK_WOORI_CARD`는 WOORICARD endpoint/기관 일치 조건으로 허용한다.

### 기존 고정 P01~P05 최초 기준선 등록 경로

- 기존 승인된 5개 계정 활성화 명령 `scripts/activate_demo_accounts.py`에 선택적인 `--capture-reset-baseline` 옵션을 추가. #70의 정확한 대상·초기 Seed·날짜·스키마·잠금 검증과 계정 활성화에 이어, 실제 활성화된 PAYDAY/PAYDAY02~05의 기준선을 **같은 트랜잭션**에서 5개 등록한다. 기준선 등록 실패 시 활성화도 롤백. 기본 옵션 미사용 시 종전 동작 유지. DEV는 날짜 및 variant를 명시 확인한 뒤에만 사용 가능. 초기화 운영 스키마가 이미 별도 승인·검증·적용된 경우에 한한다.
- 확인값 `PAYDAY_DEMO_RESET_BASELINE_CONFIRM=<YYYY-MM-DD>:standard` 또는 `<YYYY-MM-DD>:pre-credit-p02` 등 승인된 정확한 자료 variant. 기존 #70의 전체 백업/복원/스키마 검증 및 나머지 필수 확인값과 승인 조건은 그대로. #70 초기 archive 복원 직후의 초기 비활성 Seed에만 허용되며 이미 활성화되거나 사용한 기존 고객에 대한 임의 재등록은 거절한다. 실제 5인 활성화/기준선 등록은 아직 실행하지 않았다.
- 기존 단일 계정 활성화 경로는 변경하지 않는다. 전체 초기화를 운영하려면 5인 활성화 기준선 옵션을 사용하고 신규 가입 시 registry를 유지한다. 기존 사용 이력이 있는 고객 원본은 격리된 정확한 원본 archive/가입 pack 및 ID/공유 상품 참조 대조 후 별도 승인 등록 필요. 최초 원본이 확인되지 않으면 초기화 차단.

## 12/10 고객별 온라인 초기화 격리 계약 (PR #235, 승인 전)

- `activity(owner_id, token, started_at)`: JWT 서명 검증 직후부터 응답까지, 그리고 AI 작업 enqueue부터 종료까지 REQUIRES_NEW로 활동 등록/해제. 긴 모델 호출 동안 DB 연결은 점유하지 않는다. 인증 credential 세대 확인은 활동 등록 이후 수행. 기존 학생/J9 복구는 계정을 보존하므로 새 JWT 발급 가능; 복원 잠금 중에는 세대 조회도 실패하고 이전 JWT는 복원 후 무효. 동시 요청이나 큐 작업이 남아 있으면 `WORK_UNRESOLVED`. 이미 시작한 작업을 임의 취소하지 않으며 관리자에게 다시 조회·검산하도록 한다.
- 소유자별 고정 advisory 키의 exclusive reset vs shared transactional writer/활동 등록 fence. 모든 35개 그래프와 users의 BEFORE INSERT/UPDATE/DELETE trigger에서 구/신 소유자를 검증해 잠긴 대상의 쓰기를 fail closed. 새 기관 급여 이벤트/관리자 입금은 금융 처리 시작 전에 shared guard, 관리자 preview/confirm은 활동과 generation에 바인딩. 초기화는 대상의 users 및 실제 그래프 행만 FOR UPDATE NOWAIT, FK의 CASCADE/SET NULL 등 비제한 삭제 정책·외부 고객의 교차 FK 참조·누락/비활성 trigger를 거절한다. 자체 복원 트랜잭션은 exclusive/shared 동시 소유 가능. 공유 상품/AI 예산 장부는 초기화하지 않는다.
- 기존 분석 RUNNING/작업 토큰/의견 PENDING, 미확정 금융 실행 및 푸시 CLAIMED/SENDING/UNKNOWN 차단 유지. push/recovery의 트랜잭션 쓰기도 DB trigger가 보호한다. 짧은 대상 경쟁으로 scheduler 한 번 실패할 수 있으나 다른 고객의 HTTP 처리를 일괄 차단하지 않는다. 이전 push 원본이 없는 최초 기준선만 사용; 불명확 외부 발송은 자동 재시도/초기화하지 않는다.
- `APP_ADMIN_RESET_REGISTRY_ACTIVE`, `APP_ADMIN_RESET_ENABLED`, 신규 `APP_ADMIN_RESET_ONLINE_APPROVED` 모두 기본 false. 기존 `APP_ADMIN_RESET_MAINTENANCE=false` 유지(비상 전체 중단 전용, 일반 온라인 복원에는 불필요). 이전 drain 승인 플래그를 온라인 승인으로 자동 상속하지 않는다. 실제 DB DDL, 권한, 전체 DB 백업 및 격리 복구, 양 WAS/모든 writer 동일 버전과 registry 활성, 원본 등록 및 새 온라인 검증·승인 전 활성화 금지. 최초 사용 이후 registry OFF/구버전 혼용/이전 JWT 부활 금지.
- 운영 DB 역할: 스키마 USAGE, 관련 함수 EXECUTE, activity 최소 SELECT/INSERT/DELETE, baseline 필요한 SELECT/INSERT/세대 UPDATE, journal INSERT/필요한 감사 조회만 검토. baseline DELETE, journal UPDATE/DELETE, trigger disable 및 TRUNCATE 금지. activity 해제 실패·프로세스 중단 시 잔류 기록으로 해당 고객 초기화만 안전 차단; TTL·자동 정리·운영자 임의 해제 API 없음. DBA가 관련 프로세스 종료와 DB/외부 작업 완결을 확인한 경우에만 별도 승인 정리. DDL은 자동 실행하지 않는다. 공개 QR 사용 중에는 대상 초기화에만 잠금이 생기며 운영 도입 시 DDL/기준선 준비를 먼저 별도 승인해야 한다.
- 격리 테스트: 기존 최초 Seed 5명+신규 2명 개인·선택·전체/롤백·저널·세대 단언 보존, A 작업 중 미리보기 및 확인권 차단/B 활동 중 A 복원 허용. 독립 트랜잭션 A 잠금 동안 A 인증 503·DB 쓰기 실패, B 인증 200 및 실제 금융 행 DML 성공(테스트 rollback) 확인. 실제 다중 WAS·대규모 동시 사용/100명 전체 복원 시간, push/실모델 in-flight 및 PRD 검증은 별도이며 CI 미통과 시 운영 금지.

## 12/10 PRD 활성화 요청과 선행 점검 (#67, #235 후속 — 첫 후보 이력, 아래 최신 후보 우선)

사용자 요청에 따라 prod의 `APP_ADMIN_RESET_ENABLED` 기본값만 true 후보로 변경한다. 기존 명시 env(false 포함)가 우선한다. 이것은 초기화 사용 의사를 코드로 설정한 것이지 실제 DB 적용 또는 운영 승인 완료가 아니다. 일반 관리자 인증/행사 승인, `APP_ADMIN_RESET_REGISTRY_ACTIVE`, `APP_ADMIN_RESET_ONLINE_APPROVED`는 기존 독립 게이트를 유지한다. 후자의 기본값은 false이며, 둘 다 승인된 런타임 설정 true가 아니면 초기화 API는 503으로 차단된다. `APP_ADMIN_RESET_MAINTENANCE=false` 유지. local/DEV 기본 설정, 학생/심사위원 QR 및 AI 설정은 변경하지 않는다.

**registry를 준비 없이 활성화하지 않는다.** 활성 상태에서 JWT 발급·검증, 보호 요청 활동 등록, 신규 가입 원본 캡처 및 급여 처리가 payday_reset 함수/테이블을 직접 호출한다. 스키마/권한이 없으면 일반 로그인·신규 QR·지급까지 실패할 수 있다. 승인된 운영 DB에서 기존 검토 DDL을 수동 적용하고 백업/격리 복구, 모든 writer 동일 버전 및 권한/원본을 확인해야 한다. GitHub main 자동 배포는 별도 SQL 적용을 의미하지 않는다. 자동 DDL/현재 DB의 임의 최초 기준선 캡처는 추가하지 않는다.

### 운영 담당자의 읽기 전용 확인 (미실행)

운영 연결 권한이 있는 담당자가 승인된 PRD의 애플리케이션 DB 역할로 아래 첫 쿼리를 실행한다. 모두 true가 아니면 후속 조회/활성화 금지. 결과는 여부/집계만 공유한다. 실제 DB/역할·전체 함수/trigger 정의 및 권한은 승인 DDL과 별도로 대조한다.

```sql
BEGIN READ ONLY;
SELECT
  to_regnamespace('payday_reset') IS NOT NULL AS reset_schema,
  to_regclass('payday_reset.baseline') IS NOT NULL AS baseline,
  to_regclass('payday_reset.journal') IS NOT NULL AS journal,
  to_regclass('payday_reset.activity') IS NOT NULL AS activity,
  to_regprocedure('payday_reset.begin_activity(bigint,uuid)') IS NOT NULL AS begin_activity,
  to_regprocedure('payday_reset.current_generation(bigint)') IS NOT NULL AS current_generation,
  to_regprocedure('payday_reset.capture_initial(bigint,date,text)') IS NOT NULL AS capture_initial,
  to_regprocedure('payday_reset.fences_ready()') IS NOT NULL AS fences_ready_function,
  to_regprocedure('payday_reset.eligibility(bigint,date)') IS NOT NULL AS eligibility,
  to_regprocedure('payday_reset.restore_one(bigint,bigint,date,uuid)') IS NOT NULL AS restore_one;
COMMIT;
```

존재/권한·정확한 DDL 확인 후 다음 집계만 수행한다. snapshot/고객 ID/해시/비밀값을 출력하지 않는다. READY는 조회 당시 상태이며 confirm의 실제 잠금 획득을 보장하지 않는다.

```sql
BEGIN READ ONLY;
SELECT payday_reset.fences_ready() AS fences_ready;
SELECT payday_reset.eligibility(id,(clock_timestamp() AT TIME ZONE 'Asia/Seoul')::date) AS state,
       count(*) AS customers
FROM public.users
GROUP BY 1
ORDER BY 1;
COMMIT;
```

- 최초 archive/가입 원천이 입증된 대상만 기준선 등록 승인; NO_BASELINE 등은 계속 차단한다. 기존 고객을 현재 상태로 임의 캡처하지 않는다.
- 운영 승인과 두 WAS 동일 DB/이미지/설정·writer·관리자 권한 및 승인된 접근 경로 확인 뒤 registry와 online-approved를 명시적으로 켜고, 격리 환경 및 승인된 합성 고객으로 검증한다. 실제 초기화 실행은 별도 대상/행위 승인 필요.
- 중단은 reset-enabled=false 또는 reset-online-approved=false로 신규 초기화만 막고 진행 중 작업 결과/저널을 확인한다. 이미 사용한 registry를 OFF하거나 구버전으로 롤백하면 이전 JWT가 부활할 수 있으므로 금지. 승인된 롤백 계획 없이 registry/스키마/저널을 삭제하지 않는다.

실제 운영 DDL, 승인, 환경변수, 기준선, DB 집계, 전체 writer 및 실환경 연동은 현재 미확인이다. 본 PR로 실제 초기화 기능이 열린다고 보장하지 않는다.

## #238 후속 사용자 결정 — 운영 3개 스위치 ON 후보 및 최초 기준선 등록 계획

사용자가 고객별 최초 데이터 등록 및 운영 활성화, 나머지 두 스위치 ON을 명시 요청했다. 이 요청은 기능 사용과 코드 변경 의사에 대한 기록이며 실제 운영 DB 작업/보안·인프라 승인/팀 리뷰가 확인되었다는 의미는 아니다. **Draft 상태에서만 준비; 아래 선행 조건 미충족 시 main 병합 금지.** 이전 절의 기본 OFF 설명은 첫 후보 이력이다.

- 최신 prod 후보: `APP_ADMIN_RESET_ENABLED=true`, `APP_ADMIN_RESET_REGISTRY_ACTIVE=true`, `APP_ADMIN_RESET_ONLINE_APPROVED=true` (각 환경변수 명시값 우선). local/DEV, 일반 관리자 승인/비밀값, 비상 maintenance=false, 학생·심사위원 QR/급여/AI 정책 및 기존 세대 검증 변경 없음.
- 운영 레지스트리는 실제 DB에 함수/trigger가 없으면 인증·신규 가입·금융 쓰기에 영향을 준다. DB 준비 전에 배포하거나, 누락을 감지해 세대 0으로 되돌리는 식의 fallback을 추가하지 않는다. 최초 초기화 이후 registry OFF/구버전 복귀 금지. 초기화 신규 실행을 중단하려면 enabled 또는 online-approved만 OFF로 한다.

### 고객별 최초 기준선 등록 방법과 범위

| 고객 범위 | 등록 방법 | 현재 증거 |
| --- | --- | --- |
| 새 학생/심사위원/일반 합성 계정 | 승인된 registry 활성 이후 `SignupProvisioner`의 최초 복제 트랜잭션에서 `captureNew` → `payday_reset.capture_initial` 자동 등록; 복제와 캡처 중 하나라도 실패하면 가입도 롤백 | 구현 있음, 실제 PRD 활성/등록 미확인 |
| 고정 PAYDAY~PAYDAY05의 검증된 최초 Seed | 정확한 날짜·variant의 최초 archive를 별도 격리 DB `payday_seed_review`에 복원, 기존 검증 및 `scripts/activate_demo_accounts.py --review --demo-date 2026-12-10 --capture-reset-baseline` 경로 활용. 승인된 pre-credit variant인 경우 해당 옵션을 함께 사용. 아래 제약에 따름 | 기존 5명 캡처 격리 CI 이력, 현재 운영 등록 미확인 |
| 이미 가입된 STU/J9/일반/기타 | 실제 동일 내부 ID/로그인 ID/생성 시각과 공유 참조가 일치하는 최초 archive/가입 당시 저장된 원본이 있을 때에만 격리 원본에서 캡처 후 승인된 DBA 경로로 baseline 등록 | 실제 고객 수/최초 archive 및 identity 증거 미확인; 원본 없는 계정은 NO_BASELINE으로 유지 |

위 고정 Seed 명령은 **격리 검토 DB에서만** 실행한다. 기존 스크립트의 대상/검증 조건과 독립 BCrypt 합성 해시·`PAYDAY_DEMO_DB_CONFIRM=payday_seed_review`·`PAYDAY_DEMO_RESET_BASELINE_CONFIRM=2026-12-10:standard`(전용 variant이면 해당 variant) 등의 확인값은 기존 계약 그대로다. 운영 DB를 초기 Seed로 덮거나 기존 계정의 비밀번호를 교체하지 않는다. 격리 결과의 owner/login/created_at, 승인된 원천/날짜/variant, 공유 FK ID 및 실제 공유 상품 내용, schema hash, 그래프/PK 소유권을 운영 대상과 대조하여 정확히 일치하는 행만 보안 경로로 DBA가 등록한다. 새로 활성화한 격리 계정이 기존 운영 계정과 같은 identity라고 가정하지 않는다. 세대/기존 baseline 갱신·덮어쓰기 금지. 최초 자료를 입증할 수 없는 기존 고객을 현재 DB에서 `capture_initial`하는 우회 금지.

### 운영 승인 및 적용 순서 (미실행)

1. 승인된 PRD DB 연결·합성 전용·현재 전체 백업/별도 복구 검증, 실제 public schema와 승인 SQL 대조. DDL은 운영 인가 DBA가 적용(이미 적용됐으면 중복 실행하지 않음). 기존 writer·신규 가입 경합/DDL 잠금 영향 통제. 스키마 소유/역할 권한 검증.
2. 위 기준에 맞는 기존 고객 baseline을 별도 승인 등록. 최초 원본·identity·공유 참조·schema hash 미확인 계정은 제외하고 상태 집계를 확인. 새 가입은 3스위치 적용 뒤 자동 등록. 전체 초기화는 모든 고객이 READY이고 100명 이하일 때만 가능하며 NO_BASELINE 1명이라도 포함하면 전체 승인 불가. 개별/선택은 READY만 명시적으로 선택.
3. [신규 읽기 전용 점검 SQL](../../../scripts/check_reset_prd_readonly.sql)을 실제 애플리케이션 DB 역할로 실행하여 존재/권한·fence·상태 집계 결과를 확인. 대상 DB와 결과 시각, 승인된 백업/원본 근거, 운영 담당자 및 팀 승인자/시각(KST), 두 WAS/worker 동일 이미지·프로필·설정·관리자 접근 승인 기록. 실제 값은 아직 없으므로 승인 완료로 기재하지 않는다.
4. #235 최신 전문 검사 및 #238 최신 CI·리뷰 완료 후에만 승인된 main 배포. 구·신 WAS 혼용 중 초기화 요청을 막고 모든 writer 동일 버전 확인 후 개방. 명시적인 OFF 환경변수는 우선하므로 GitHub 기본값만으로 변경되지 않는 경우 기존 승인된 설정 관리 절차 사용.
5. 운영 검증은 승인된 합성 테스트 계정에서 신규 가입/자동 기준선, 관리자 목록, preview, 별도 승인된 대상의 confirm, 재로그인/타 고객 불변 확인 순. 실제 초기화 실행은 별도 대상 승인 필수. 검증 실패 시 신규 초기화만 OFF; 사용한 registry/스키마/저널 유지.

**실제 운영 승인, 스키마 적용, baseline 등록 및 AWS 배포는 미실행.** GitHub 작업은 코드/검증/절차의 준비에 한한다.
