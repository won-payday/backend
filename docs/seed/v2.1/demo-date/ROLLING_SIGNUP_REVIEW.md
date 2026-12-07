# #167 상시 시연 가입 — 동적 원천 및 날짜별 불변 약정 검토

## 현재 범위
기존 API-33 및 서버의 P01~P05 균등 랜덤, 고객별 namespace/원자적 가입, 접근/정원/동시성 제한을 그대로 유지한다. 본 PR은 **동적 원천 생성 및 날짜별 불변 약정 검토 단계**이며 공개 가입을 활성화하지 않는다. 기존 12/06~10 촬영 archive/원본 독립 검산/입금 전 variant는 변경하지 않는다.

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
3. **런타임 생성/배포:** 현재 SignupCatalog는 이미지 내부의 당일 승인된 catalog만 허용한다. 동적 생성기를 실제 WAS/운영자 준비 도구와 연결하는 후속 개발이 필요하다. 런타임에서 요청 입력으로 임의 SQL/파일 경로/시나리오를 받지 않는다. 기존 Jenkins/Compose 유지 우선. 기존 고객 재로그인 원천 갱신 정책 및 고객별 원천 provenance는 별도 합의한다.
4. P02~P05 최종 자료 및 독립 기대값의 팀 승인, 공통 마스터 일치, 승인된 원천/생성기 버전·배포 SHA, 게이트/정원/비용/FE Cookie 성공 경로와 실제 #70/#161 인수 검증 전 OFF 유지. 로컬에서도 실제 외부 모델은 승인된 공급자만 사용한다. PRD 활성화 및 DB 전체 교체는 범위 밖.

이 검토 PR의 병합 여부와 상시 시연 실제 완료는 별개다. #167을 열린 상태로 유지한다. #149/#58/#68/#70/#161 및 frontend#75/#85와 연계한다.
