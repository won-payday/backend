# #167 상시 시연 가입 — 동적 원천 검토 (1차)

## 현재 범위
기존 API-33 및 서버의 P01~P05 균등 랜덤, 고객별 namespace/원자적 가입, 접근/정원/동시성 제한을 그대로 유지한다. 본 PR은 **동적 원천 생성 및 검토 자료 단계**이며 공개 가입을 활성화하지 않는다. 기존 12/06~10 촬영 archive/원본 독립 검산/입금 전 variant는 변경하지 않는다.

- `node scripts/project_demo_date_v21.mjs 2026-12-08 --out NEW_DIRECTORY --rolling-signup`
- `node scripts/project_signup_templates.mjs NEW_DIRECTORY/customer_seed.json NEW_DIRECTORY/seed_customers.sql NEW_DIRECTORY/catalog.json --review`
- `node --test scripts/rolling_signup_review.test.mjs`

2026-12-08~2027-11-30 (358일)만 현재 검증된 급여 영업일 달력 범위로 지원하는 **정적 검토 모드**다. 해당 날짜를 KST 자정 기준 합성 조회시각으로 사용하므로 06:00 이전에도 미래 금융 원천을 만들지 않는다. 가장 최근 합성 급여는 전날 이전의 보정 영업일, 다음 급여는 이후 회차. 합성 원장 거래 순서/잔액, 필수 지출·선택 한도·견적 산식·달력·기간을 재검증한다. 당일 견적의 배타적 만료는 다음 날 00:00. 실제 가입 시점의 재견적/만료 검증은 그대로 필요하다. 기존 상품의 실제 공시/점수 근거는 이동하지 않는다. 후보 날짜 배치 충돌만 제한적으로 재시도하고 금융/원천 불일치 즉시 중단. 2027년 12월 이후는 다음 회차 달력 검증 및 지원 범위 확대가 선행되어야 한다.

## 검증 및 남은 차단 조건

1. 현재 결과는 정적 검산 및 JSON/SQL 변환이다. 실제 PostgreSQL/JPA/HTTP, 기존 계정/동일 시나리오 가입, 실제 Java 수수료/이자·후보·실행/재조회, FE/DEV는 별도 검증한다. 검토 자료를 승인된 자료로 자동 전환하지 않는다. `--approved`는 rolling 생성물을 의도적으로 거부한다. 서버 Catalog도 `rolling-signup-review-` 버전의 approved=true를 거절한다.
2. **공통 마스터 불일치:** 기존 SignupProvisioner는 기존 product_terms/savings_benefit/product_score_evidence의 정확 일치 조회만 한다. 생성기가 모의 약정 효력일과 P01 면제 갱신일을 날짜별로 이동하므로, 동일 terms_version의 약정이 다른 날짜에는 달라질 수 있다. DEV 기존 공유 약정 UPDATE/삭제, SQL Guard 완화, 기존 고객 계약 변경 금지. 다음 구현에서 날짜별 불변 합성 약정 버전 또는 공통 마스터와 고객 계약의 분리 계약을 검토하고 #58/#68과 Java·DB·공개 상품 조회 영향을 검증한다.
3. **런타임 생성/배포:** 현재 SignupCatalog는 이미지 내부의 당일 승인된 catalog만 허용한다. 동적 생성기를 실제 WAS/운영자 준비 도구와 연결하는 후속 개발이 필요하다. 런타임에서 요청 입력으로 임의 SQL/파일 경로/시나리오를 받지 않는다. 기존 Jenkins/Compose 유지 우선. 기존 고객 재로그인 원천 갱신 정책 및 고객별 원천 provenance는 별도 합의한다.
4. P02~P05 최종 자료 및 독립 기대값의 팀 승인, 공통 마스터 일치, 승인된 원천/생성기 버전·배포 SHA, 게이트/정원/비용/FE Cookie 성공 경로와 실제 #70/#161 인수 검증 전 OFF 유지. 로컬에서도 실제 외부 모델은 승인된 공급자만 사용한다. PRD 활성화 및 DB 전체 교체는 범위 밖.

이 검토 PR의 병합 여부와 상시 시연 실제 완료는 별개다. #167을 열린 상태로 유지한다. #149/#58/#68/#70/#161 및 frontend#75/#85와 연계한다.
