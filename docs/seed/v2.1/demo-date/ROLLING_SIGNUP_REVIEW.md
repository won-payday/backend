# #167 상시 시연 가입 — 동적 원천·불변 약정 및 런타임 검토

## 현재 범위
기존 API-33 및 서버의 P01~P05 균등 랜덤, 고객별 namespace/원자적 가입, 접근/정원/동시성 제한을 그대로 유지한다. 본 PR은 **동적 원천 생성, 날짜별 불변 약정 및 회원가입 런타임 연결 검토 단계**이며 공개 가입을 활성화하지 않는다. 기존 12/06~10 촬영 archive/원본 독립 검산/입금 전 variant는 변경하지 않는다.

- `node scripts/project_demo_date_v21.mjs 2026-12-08 --out NEW_DIRECTORY --rolling-signup`
- `node scripts/project_signup_templates.mjs NEW_DIRECTORY/customer_seed.json NEW_DIRECTORY/seed_customers.sql NEW_DIRECTORY/catalog.json --review`
- `node --test scripts/rolling_signup_review.test.mjs`

2026-12-08~2027-11-30 (358일)만 현재 검증된 급여 영업일 달력 범위로 지원하는 **정적 검토 모드**다. 해당 날짜를 KST 자정 기준 합성 조회시각으로 사용하므로 06:00 이전에도 미래 금융 원천을 만들지 않는다. 가장 최근 합성 급여는 전날 이전의 보정 영업일, 다음 급여는 이후 회차. 합성 원장 거래 순서/잔액, 필수 지출·선택 한도·견적 산식·달력·기간을 재검증한다. 당일 견적의 배타적 만료는 다음 날 00:00. 실제 가입 시점의 재견적/만료 검증은 그대로 필요하다. 기존 상품의 실제 공시/점수 근거는 이동하지 않는다. 후보 날짜 배치 충돌만 제한적으로 재시도하고 금융/원천 불일치 즉시 중단. 2027년 12월 이후는 다음 회차 달력 검증 및 지원 범위 확대가 선행되어야 한다.

## 검증 및 남은 차단 조건

1. 현재 결과는 정적 검산 및 JSON/SQL 변환이다. 실제 PostgreSQL/JPA/HTTP, 기존 계정/동일 시나리오 가입, 실제 Java 수수료/이자·후보·실행/재조회, FE/DEV는 별도 검증한다. 검토 자료를 승인된 자료로 자동 전환하지 않는다. `--approved`는 rolling 생성물을 의도적으로 거부한다. 서버 Catalog도 `rolling-signup-review-` 버전의 approved=true를 거절한다.
2. **날짜별 불변 약정:** rolling 생성물만 기존 `MOCK-CONTRACT-*` 버전에 `-ROLLING-V1-YYYYMMDD`를 붙인다. 같은 날짜·같은 생성기 버전이면 동일 4개 약정 및 4개 우대조건을 재사용하고, 다른 날짜에는 별도 PK/FK를 쓴다. 논리 staging 키는 유지하며 고객의 적용 약정·우대 실적은 해당 날짜의 실제 ID를 참조한다. 원본 약정/공개 공시/점수 근거/기존 고객을 갱신하지 않는다. 기존 SignupProvisioner의 정확 일치 조회와 SQL Guard는 그대로다. 데이터 생성 규칙 변경 시 같은 버전의 값을 덮어쓰지 않고 재검토 후 버전을 올린다.
   - `node scripts/prepare_rolling_signup_review.mjs 2026-12-08 NEW_DIRECTORY` — hash-pinned 원본에서 미승인 `catalog.json`, `master_review.sql`, 검산 보고서를 생성.
   - **격리 PostgreSQL 17 `payday_seed_review` 전용:** 초기 표준 Seed 및 제약 검증 완료 후 `psql -X -w -v ON_ERROR_STOP=1 -f NEW_DIRECTORY/master_review.sql`. 공유 DEV/PRD 실행 금지. 스크립트는 명시적 트랜잭션, DB 이름/버전 가드, 기존 가입 advisory lock, 두 마스터 테이블 잠금, 8행 INSERT ON CONFLICT DO NOTHING 후 각 매핑의 즉시 정확 일치 확인 및 전체 우대 개수 검사로 충돌 시 전체 롤백한다. 실제 고객 행을 생성하거나 기존 행을 수정하지 않는다.
   - 별도 CI에서 두 날짜 추가/재실행, 같은 버전 값 불일치 롤백, 기존 마스터/고객 원장 불변 및 실제 가입 Provisioner로 5종×2일+동일 날짜 P01 재사용을 검증한다. 테스트 전용 시계로 실제 PostgreSQL FK/원천을 검증하며 공개 회원가입 API 성공/실제 Java 전체 금융 분석 검증과 구분한다.
   - 실제 운영 도입 시 공개 상품 카탈로그·마스터 목록에 날짜별 모의 약정이 공식 약정처럼 표시되지 않는지 확인, 고객별 적용 ID 기반 금융 계산 및 #58/#68 독립 검증 필요. 새 DB 컬럼·테이블/의존성은 없다.
3. **런타임 연결:** WAS 안에 Node/새 의존성을 넣지 않고, 해시 고정된 원본으로 지원 기간 전체의 날짜별 gzip 가입 자료와 SHA-256 manifest를 사전 생성한다. 승인된 pack을 이미지에 포함하면 일일 배포나 DB 전체 복원 없이 DB 시계의 KST 날짜를 선택한다. 기존 API-33/랜덤 선택/인증/정원/접근 제한 유지. `APP_SIGNUP_ROLLING_ENABLED=false`가 기본이며 기존 고정 자료 경로를 사용한다. true이면 승인된 rolling pack만 사용하고 자료 누락·손상·범위 밖·미승인 시 503, 다른 날짜/고정 경로 fallback 금지. 고객별 복제 SQL 문법 검증, 일일 리소스 SHA-256/압축·해제 크기 상한, KST 자정 원천 및 가입 트랜잭션 시작·종료 시 날짜 일치 검증. 검산 기준은 2026-12-08~2027-11-30.
   - `node scripts/package_rolling_signup_review.mjs NEW_DIRECTORY`는 358개 `YYYY-MM-DD.json.gz` 및 `manifest.json`을 생성하며 반드시 approved=false. 생성기나 런타임 설정이 자료를 자동 승인하지 않는다. 검토 자료 자체는 여전히 catalog.approved=false이고 일반 --approved 경로는 막는다. 별도 팀 승인 PR에서만 5종 원천/독립 검산·승인된 최종 SHA와 pack digest를 검토하여 `src/main/resources/mock/signup/rolling/` 아래 자료와 manifest.approved=true를 등록한다. 지금 해당 승인 pack은 미등록이다. CI는 승인 상태를 테스트 메모리에서만 시뮬레이션하며 운영 리소스에 기록하지 않는다.
   - 기존 API 가입 트랜잭션에서 허용된 정확 일치 마스터 SELECT의 조건으로부터 **고정 컬럼·파라미터 바인딩된** 모의 약정/우대 INSERT만 파생한다. 날짜·모의 출처·UNKNOWN 검증/공시 URL 없음, 4개 약정/4개 우대 및 종속 참조를 검사한다. 공통 FK 조회, advisory lock, 마스터 테이블 잠금, ON CONFLICT DO NOTHING + 정확 일치 검사, 기존 replay를 유지한다. 이미 존재하는 날짜는 재사용, 실패 시 신규 고객과 신규 마스터 함께 롤백. 기존 공개 상품/점수 근거는 읽기 전용이다. 기존 가입자 원천 자동 갱신/provenance는 별도 합의한다. 실제 DEV/PRD 설정, 배포, DDL 및 기존 데이터 변경 없음.
4. P02~P05 최종 자료 및 독립 기대값의 팀 승인, 공통 마스터 일치, 승인된 원천/생성기 버전·배포 SHA, 게이트/정원/비용/FE Cookie 성공 경로와 실제 #70/#161 인수 검증 전 OFF 유지. 로컬에서도 실제 외부 모델은 승인된 공급자만 사용한다. PRD 활성화 및 DB 전체 교체는 범위 밖.

CI는 격리 PostgreSQL에서 실제 HTTP 가입·Cookie 세션·같은 날짜 재사용·날짜 전환·마스터 충돌·후반 고객 삽입 실패 롤백을 검증한다. 실제 전체 금융 분석/모델 호출 및 DEV/FE는 별도다. 이 검토 PR의 병합 여부와 상시 시연 실제 완료는 별개다. #167을 열린 상태로 유지한다. #149/#58/#68/#70/#161 및 frontend#75/#85와 연계한다.


## #58 신규 가입자 금융 인수 회귀 (추가)

격리 PostgreSQL 서비스의 마지막 CI 단계에서 `RollingSignupFinancialPostgresTest`를 실행한다. 기존 고정 촬영 자료와 독립 `selected-principal-remaining-expected.json`은 수정하지 않는다. 네 날짜(12/08, 12/31, 02/09, 02/28)의 고정된 독립 달력 기대값으로 5종×4일 신규 고객을 결정적으로 생성하고 실제 3기관 동의, 조회, 급여 설정, 온보딩, API-13 원금/필수/여유/권장, 서버 금융 준비를 대조한다. 임시 승인 테스트/고정 시계만 사용하며 랜덤 실제 HTTP 가입 검증과 구분한다. 관측 급여일이 모호하면 정상적으로 수동 입력한다. P01 모의 중도상환 수수료는 저장 원금·기간·0.73%로 독립 Decimal 산술, 적금 우대 차액은 저장된 납입일/금액 및 2.5%/2.7%로 독립 산술하여 후보 조건부 효과와 대조한다. 실제 #58 서버 준비/후보 검증, 배분안 적용·승인·모의 증권 입금·잔액/재로그인·중복 실행 및 다른 고객 원천 불변을 확인하는 회귀다. 합성 모델 응답은 실제 외부 LLM과 구분. 최초 20개 고객은 테스트 트랜잭션 롤백, P01 실행은 CI 격리 DB에서만 커밋(운영 DB에는 실행 금지). 최신 CI 결과는 PR에 별도 기록한다. 팀 최종 승인, 실제 demo-v2 약관 활성화 및 FE/DEV/실제 모델은 별도 게이트다.

### 신규 금융 회귀에서 발견한 기존 가입 호환성 결함

`5589c6d`의 실제 금융 CI에서 두 테스트 모두 자산 조회 급여 추천 null(146행)로 실패했다. 원인은 기존 MockAssetReader의 P01~P05 고정 참조 문법이 가입자의 SG<고객 ID>- 원천 참조를 거부한 것이다. 기존 원천 문법, DB 소유권, 조회 증빙 검증을 유지하며 인증 고객의 정확한 namespace 및 최대 길이/문법만 추가 허용한다. 다른 고객 namespace, 비정상 문자열 및 범위 밖 시나리오는 거절한다. 기존/신규 고객 자산 조회와 급여 추천 회귀를 포함한다. 새 head 금융 CI는 별도 확인한다.
