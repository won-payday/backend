# 금융 데이터 Seed v2.1 — 최신 기획 적용 검토안

## 무엇을 변경했나요?
기획의 기능·정책은 12/01 최종 기획안 및 기능 명세 F04/F05, 개발·시연 금융 데이터는 [기존 구축 P01~P05 원본](https://github.com/won-payday/backend/blob/f9be292b266e2243033347cdcd5648b0e807b0bf/docs/seed/v1/customer/customer_seed.json)을 기준으로 합니다. **금융상품, 잔액, 급여, 거래, 계약, 금리, 고객별 기존 선호 및 독립 검산 정답은 바꾸지 않았습니다.** 기존 v1.1은 v2.0 재현용으로 유지하고 v2.1을 별도 버전으로 등록합니다.

| 변경 | 설명 |
|---|---|
| 로그인 ID | 원본/검증 P01~P05는 비활성 sentinel 유지. F01 시연 시 승인된 기존 DEV DB에서 P01의 동일 내부 ID에 payday 로그인 및 주입된 BCrypt 해시 적용. [시연 운영안](DEMO_SETUP.md) 참고. |
| 기존 확보금 | P01·P04 각 250,000원을 fund_reservation에 저장하고 각자의 300,000원 적금 예정 건에 연결. 예정일 12/05, 처리일 12/07은 기존 원천과 일치. 신규 월급으로 250,000원을 다시 확보하지 않도록 재원 구분. |
| 금융상품 점수 근거 | 기존 공식 투자설명서 위험등급 5(삼성), 1(NH)을 최신 설계의 7-등급 규칙으로 2점, 6점으로 변환하여 근거 테이블 및 보유 종목에 연결. 정책 버전은 리뷰용 식별자. 설명서 기준일의 값이며 현재 판매사 적용 등급/전체 포트폴리오 점수/미래 수익이 아님. 공시 표준펀드코드는 기존 product_code에 보존하고 별도 ISIN 확인은 하지 않았으므로 ISIN은 NULL. 예·적금/미투자 원화 예수금 1점은 최신 기획의 백엔드 서비스 분류 규칙으로 적용하며, 고객의 생활비·대출 대기금 제외 후 전체 점수를 계산합니다. |
| 조회 근거 | 기존 3개 급여 주기 밖의 적금 납입 24건(P01 12, P02 4, P04 8)은 별도 합성 과거 이력 조회 3건에 연결. 기존 거래일·금액·계약·최근 거래 조회 기간을 바꾸지 않고 기존 BANK-004 결과 건수에서 분리한 만큼 차감합니다. 실제 기관 조회를 새로 수행한 것이 아닙니다. |
| 연결 상태 | 기존 P04/P05의 증권 미연결 2건만 저장. 조회 성공·실패를 고객 동의/철회 사실로 바꾸지 않음. 동의 미확인 기관은 새 연결 정보 없음. |
| 최신 설정 | 목표 점수/비중 필드는 최신 ERD에서 제거. 생활비 계좌 및 알림 동의는 미확인 NULL 유지. 원본 비중 데이터는 보존하고 적재 시 폐기된 두 컬럼만 제외. |
| 예정 현금흐름·만기 | 기존 예정 출금은 OUT, 만기 지급액/일자는 미확인, 만기 지급 상태 UNKNOWN. 새 수입·분석·후보·승인·실행 기록을 생성하지 않음. |

## 기존 확보금 처리 경계 (#20 / #24 / #56 / #58)

P01/P04의 250,000원은 기존 합성 프로필과 예정 적금 300,000원에서 가져온 시나리오 재원이다. `source_type=UNKNOWN`, `actualBankOrCustomerConfirmation=false`는 실제 확인 이력이 없음을 뜻한다. DB에서 값을 바꾸거나 실제 은행·고객 확인으로 승격하지 않는다.

- 지정된 테스트/시연 환경에서 신뢰 가능한 합성 스냅샷과 출처, 동일 고객·계좌·예정 납입, ACTIVE 미사용액, 출금 가능 잔액을 검증한 경우에만 기존 확보금으로 인정한다. P01의 계좌 3,450,000원 = 기존 250,000원 + 이번 월급 3,200,000원. 12/07 적금 300,000원을 유지하는 안의 신규 필요액은 50,000원이다.
- #20/#56의 검증 계산값을 #24가 `cashflow.earmarks` → `server_fact_pack.existing_funds` 및 해당 의무/옵션의 기존 재원에 연결한다. 이전 미실행 계획·완료 거래와 중복 차감하지 않는다. 모델 PLAN 금액은 이번 신규 원금만 포함하고 기존 재원은 별도 실행 재원으로 한 번만 연결한다. 적금 유지 선택을 임의로 필수 의무로 바꾸지 않는다.
- 실제 고객의 미확인 확보금은 자동 인정/차감하거나 자유재원으로 전환하지 않는다. 근거를 유지하고 필요한 확인 또는 보류를 수행한다. 실제 계산·투영과 독립 검산은 후속 이슈에서 확인한다.

## 상품 위험등급과 과거 분류 플래그

- F04/F05 및 12/01 최종 기획에 따라 확인된 펀드·ETF 등급 1~6의 내부점수는 `7 - 위험등급`입니다. 삼성 5등급 → 2점, NH 1등급 → 6점은 투자설명서 기준일의 공식 등급으로 계산합니다. 현재 판매사의 적용 등급이나 투자 적합성·미래 손실 확률을 보장하지 않습니다.
- v1 `product_seed.json`의 `asset_class_policy_approved: false`는 구 STABLE/RISK 분류 제안의 승인 상태입니다. 최신 `product_score_evidence`와 별개이며 원본 승인값을 임의로 변경하지 않습니다. `asset_class`는 과거 호환용이며 최신 점수 계산에 사용하지 않습니다.
- 전체 구성은 분류된 원화 평가액으로 가중평균을 산출합니다. 생활비·상환 대기금·대출·미확인 등급은 분모에서 제외하고 분모가 0이면 미산출합니다. 화면에는 개별 위험등급과 전체 위치 막대만 표시하고 숫자 점수·목표 설정은 노출하지 않습니다. 실제 계산 구현과 독립 검산은 #58에서 검증합니다.

## PR #48 리뷰 연동

상품·약정/점수 근거 및 우대조건 연결을 강화한 ERD 리뷰 수정에 맞춰 기존 고객 행 16건에 참조 키만 추가했습니다. 적금 4건·대출 2건·증권 보유 2건의 product_id, 우대 실적 8건의 terms_id는 기존 적용 약정과 원천 연결에서 도출했습니다. 당시 참조 키 수정은 기존 금융 값과 행 수를 유지했습니다. 12/02 조회 근거 수정은 합성 조회 메타데이터 3행만 추가하며 P01~P05의 금융 값 및 독립 검산 값은 유지합니다. 실제 적재 후 [부정 데이터 검증 SQL](verify_integrity.sql)을 격리 DB에서 실행하세요. 이전 커밋 07b0ab0의 격리 검증은 통과했으며 이번 변경의 CI 결과는 별도 확인합니다.

## 데이터 규모
- 원본 상품 24행, 고객 데이터 482행 → 고객 Seed 491행(기존 확보금 2 + 명시 미연결 2 + 상품 점수 근거 2 + 과거 적금 조회 근거 3).
- 총 515행 / 데이터가 있는 31개 테이블. 전체 최신 ERD 39개 테이블 중 계획·AI·실행 등 나머지는 초기 빈 상태.
- [최신 고객 JSON](customer/customer_seed.json), [실행용 고객 SQL](customer/seed_customers.sql) + [보존용 원본 SQL(직접 실행 금지)](customer/seed_customers.source.sql) + [투영 스크립트](../../../scripts/project_seed_v21.py), [상품 적재 SQL](seed_products.sql) (기존 v1.1 공식 상품 SQL 재사용), [검증 SQL](verify_seed_counts.sql), [정적 검증 기록](validation.json). 이전 41개 테이블 정적 기록은 고정 커밋으로 추적하며 현재 39개 참고 DDL의 기대 건수와 구분합니다.
- 기존 마이데이터 필드 투영 및 대출 입력 원천은 v1/customer에 보존합니다. 최신 AI 공통 입력 구조는 PR #52에서 별도로 투영합니다.
- 기존 [독립 검산 자료](../v1/VERIFICATION.md) 58건과 기대값은 그대로 보존. 예외 견적 L09/L11/L-PARTIAL의 테스트 실행 입력은 이미 [debt-inputs.json](../../../src/test/resources/fixtures/verification/v1/debt-inputs.json)에 포함되어 있다. 최신 백엔드 계산 정책에 대한 검증은 실제 계산기 구현 후 수행.
- [프롬프트 주입 테스트 전용 자료](../../../src/test/resources/fixtures/verification/security/README.md)는 별도 #68에서 실행한다. 이 자료를 기본 시연 데이터나 실제 AI 입력의 정답으로 사용하지 않는다. #24 및 서버 계산 구현 후 보안 회귀 테스트, #58 통합 테스트와 병행하며 실제 실행은 NOT_RUN.

## 리뷰 범위 안내

| 우선순위 | 확인할 파일 | 확인할 내용 |
| --- | --- | --- |
| 모든 팀원 | [이 README](README.md), [시연 운영안](DEMO_SETUP.md) | 5명 합성 고객, 시연 준비 및 금지 사항, 담당 범위 |
| 금융 데이터 | [고객 JSON](customer/customer_seed.json), [상품 JSON](../v1/product_seed.json), [독립 검산 안내](../v1/VERIFICATION.md) | 고객별 설정·계약·공식/모의 근거와 미확인 정책 |
| 기술 검토 | [투영 스크립트](../../../scripts/project_seed_v21.py), [계정 활성화](../../../scripts/activate_demo_account.py), [Seed CI](../../../.github/workflows/seed-review.yml), [검증 SQL](verify_seed_counts.sql) | 생성 SQL 일치, 조회 근거·건수·실행 실패와 비밀값 보호 |
| 참고용 | v1 고객 원본·원본 SQL·자동 생성 SQL·기존 검산 fixture | 원천 및 기대값 보존; 전체 수동 중복 리뷰보다 변경 참조와 자동 검증 확인 |

## 개인 검토/CI 초기 적재 (DEV 적용과 구분)
이 PR의 기존 v1.1 SQL을 이미 실행한 DB에 이 버전을 덧붙이지 마세요. 기존 데이터가 들어 있는 DB의 마이그레이션은 별도 변경 SQL·리뷰가 필요합니다. **아래 검토용 SQL은 기존 DEV/PRD에 직접 실행하지 않습니다.** DEV 시연은 별도 인프라 없이 기존 DEV PostgreSQL을 재사용하는 방향으로 진행합니다. 실제 DEV 적용은 [DEV 운영안](DEMO_SETUP.md)에 따라 #13에서 검증된 별도 실행 경로를 사용합니다. 기존 개인 DB를 삭제하거나 덮어쓰지 말고 별도 PostgreSQL 인스턴스/새 빈 개인 DB를 준비하세요. SQL에는 DB 이름 payday_seed_review 및 중복 방지 가드가 있습니다.

최신 [ERD v2.1 참고 DDL](../../erd/v2.1/schema.sql)을 사용합니다. #65의 `589920f` 통합 커밋에서 검증한 5개 설정 행의 폐기된 목표 비중 컬럼 두 개를 적재 시 제외합니다. 추가로 과거 적금 납입 24건의 조회 근거만 3건으로 분리하고 결과 건수를 정합화합니다. 원본 SQL과 v1 JSON, 금융 수치 및 58건 독립 기대값은 보존합니다. 원본 SQL은 `seed_customers.source.sql`로 이름을 변경하여 보존합니다(직접 실행 금지). 최신 스키마에 맞는 생성 결과를 `seed_customers.sql`에 커밋했으므로 이 파일만 실행하면 됩니다. CI에서는 투영 재생성 결과와 실행용 파일을 비교합니다. 기존 검증 기록의 원본 경로는 당시 경로입니다.

```bash
# 저장소 루트; 별도 빈 개인 검토 DB(payday_seed_review)만 사용
psql -d payday_seed_review -v ON_ERROR_STOP=1 -f docs/erd/v2.1/schema.sql &&
psql -d payday_seed_review -v ON_ERROR_STOP=1 -f docs/seed/v1/seed_products.sql &&
psql -d payday_seed_review -v ON_ERROR_STOP=1 -f docs/seed/v2.1/customer/seed_customers.sql &&
psql -d payday_seed_review -v ON_ERROR_STOP=1 -f docs/seed/v2.1/verify_seed_counts.sql &&
psql -d payday_seed_review -v ON_ERROR_STOP=1 -f docs/seed/v2.1/verify_integrity.sql &&
psql -d payday_seed_review -v ON_ERROR_STOP=1 -f docs/seed/v2.1/verify_seed_counts.sql
```

앞 단계가 실패하면 후속 명령은 실행되지 않습니다. DDL·상품 적재가 성공하고 고객 적재가 트랜잭션 전체 롤백되어 고객 행이 없는 상태를 확인한 경우에만 원인 해결 후 고객 SQL부터 재개합니다. 상태가 불명확하거나 이미 고객 데이터가 있으면 재실행·삭제하지 않고 원인을 먼저 확인하세요.

Q001~Q003는 고객 SQL에 포함. 별도 seed_repayment_quotes.sql을 실행하지 마세요. 기존 실제 거래·개인 데이터·비밀값 없음. #60 분리 커밋의 독립 Seed 검증 CI 결과를 확인하세요. 실제 LLM·금융 계산 검산은 별도 #58, JPA 매핑은 #14, 격리 통합 조회는 #13/#24에서 검증합니다.

## 시연 로그인 활성화

기본 적재·검증은 P01~P05 비활성 상태에서 수행합니다. 검토 DB에서는 [활성화 스크립트](../../../scripts/activate_demo_account.py)를 사용합니다. 원본 검토 SQL 및 활성화 스크립트의 기본 실행은 payday_seed_review 전용입니다. 실제 빈 DEV에는 #13의 [명시적 최초 적재 및 복구 절차](../../erd/v2.1/DB_REVIEW_WORKFLOW.md)를 따른 후 승인된 `--dev` 계정 활성화 경로만 사용합니다. 실제 환경 변경 승인 없이 실행 가드를 제거하지 않습니다. F01 실제 로그인은 #15에서 검증합니다. [DEV 운영안](DEMO_SETUP.md) 참고.
