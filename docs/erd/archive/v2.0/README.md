# 우리WON 페이데이 ERD v2.0 — 통합 설계 검토안

**기준일:** 2026-11-30 · **상태:** 팀 리뷰용 (미승인) · **DB:** PostgreSQL 17 / Spring Data JPA · **목표:** 12/2 오전 핵심 흐름 구현

## 1. 목적과 범위

은비님 v0.1(18개 테이블)의 도메인 구조를 기반으로 신영님 입출금 ERD 및 MyData_response_specs.xlsx, 금융상품 수집·약정 조사, 피드백, 11/30 회의 및 AI 프롬프트를 통합했다. 34개 테이블(32개 P0 설계, 2개 P1)을 정의하되 전 테이블 CRUD와 금융 API 자동 수집기를 구현하는 것은 목표가 아니다. 우선 합성 고객·상품·약정·조회 상태를 Seed/Mock으로 구성하고 필요한 Repository 조회와 상태 전이만 구현한다. P1의 증권 거래와 공시 옵션은 DDL에 정의되어 있지만 시연 경로에 따라 적재·조회 기능을 미룰 수 있다. 공시 근거 자료와 실제 적용 약정·금리는 P0로 확보한다.

- **월급만** 신규 배분 대상. 성과급·복지금·정산·기존 잔액을 신규 예산으로 합산하지 않는다. 고객은 확인된 월급 중 일부를 선택한다.
- 최근 **3개 급여 주기**의 소비를 분석하고, 다음 급여일까지 날짜·계좌별 의무 출금을 검토한다. 별도 비상금·절약 코칭 없음.
- 금융 계산과 전략 판단은 LLM이 수행. 서버는 조회, 마스킹, 분류·중복 방지, 계약 파싱, 구조·합계·소유권·상태·실행 무결성 검사 담당. 별도 이자·수수료·최적화 엔진 없음. LLM 계산은 독립 검증 완료로 표현하지 않는다.
- 대출 전체 조회 성공, 양수 잔여원금 0건, 미확인 잔액 없음일 때만 대출 AI 생략. 조회 실패는 없음과 다름.
- 저축·투자 역할은 통합한다. 장기 목표 자산 비중은 고객 직접 설정. 투자성향 검사 연동은 11/30 회의에서 제외하는 방향으로 논의됐으며, 최종 AI 구조는 미확정. 개별 상품 매수·환매 및 카드론·리볼빙 최적화는 제외. 카드 청구에 이미 포함된 의무 납부액은 누락하지 않는다.
- 실행은 프로젝트 모의 처리만 허용. 계획·승인·실제 성공액·미실행액을 구분한다.

## 2. 파일 사용 순서

| 파일 | 활용 |
|---|---|
| ERD.md | 전체 관계와 기능별 Mermaid ERD; GitHub에서 열기 |
| DATA_DICTIONARY.md | 전체 테이블/컬럼·타입·제약·업무 의미 |
| schema.sql | PostgreSQL 17 빈 테스트 DB 전용 참고 DDL. 자동 실행 금지 |
| MYDATA_MAPPING.md / .csv | 첨부 Excel 전체 15개 시트 252개 필드 매핑 |
| IMPLEMENTATION.md | 기능별 조회·저장·상태 전이·AI 입력·검증 계약 |
| CHANGELOG.md | v0.1 대비 변경 및 보존·이전 정책 |
| schema_model.json | 동일 정의에서 생성한 기계 판독용 스키마 |
| ERD_OVERVIEW.svg | 도메인 및 주요 관계 한눈에 보기 (전체 FK는 ERD.md) |
| SOURCES.md | 근거 자료와 우선순위·충돌 해소 |
| VALIDATION.md | 이번 생성물 검증 범위 및 미수행 항목 |

## 3. 설계 핵심: 어떤 값이 어디에서 오는가

| 데이터 | 저장 대상 | 출처/책임 |
|---|---|---|
| 회원, 목표 비중, 선택 월급 금액 | users, payday_setting, allocation_plan | 프로젝트/고객 입력 |
| 계좌/거래/카드/보유정보 | bank_account, bank_transaction, card 등 | 제공 명세 기반 Mock, finance_sync 연결 |
| 미래 자동이체 처리일·카드 결제기간·대출 회차 | auto_transfer, planned_cashflow, loan_schedule, card_bill | 원본으로 확인된 값과 생성/가정값 분리 |
| 공개 상품/코드/공시 옵션 | financial_product, product_code, product_rate_option | 실제 공개 정보 오프라인 수집 |
| 공식 약정 | product_terms, savings_benefit | 공식 문서 수동 정규화, 버전 및 근거 조항 |
| 개인 적용 금리/대출 면제/우대 실적 | savings_contract, loan, savings_benefit_progress | 공식 약정에 부합하는 합성 고객 데이터 |
| 원금·날짜별 견적 | loan_repayment_quote | MOCK_BANK 명시, 은행 확정 견적 아님 |
| 신규 배분·금융 효과·비교 | analysis_run, ai_analysis | LLM 추정, source IDs와 확인 상태 보존 |
| 확정 계획 및 모의 실행 | allocation_plan, allocation_item, allocation_execution | 고객 승인/서버 처리 결과 |

## 4. DB 설계 선택 및 이유

1. `savings_product`는 이름상 마스터로 오해되므로 `savings_contract`로 변경한다. 계약은 실제 적용 약정 FK를 갖고, 미매핑은 null로 남긴다. `savings_benefit`는 상품 약정 조건, `savings_benefit_progress`는 계약별 실적으로 분리한다. 상품 약정 ID가 다른 우대조건을 계약에 연결하지 않는지 서버 검증한다.
2. 금리 옵션(`intr_rate`, `intr_rate2` 등)은 공시값이며 실제 고객 계약금리를 덮지 않는다. `intr_rate2`가 최고금리라면 가산폭으로 저장하지 않는다. 상품 외부 코드가 확인되지 않은 경우 product_code에 가짜 값을 추가하지 않는다. 우리은행 자체 코드와 금감원 코드, 펀드 표준코드·클래스코드는 별도 namespace다.
3. `card_bill`은 카드별 청구서가 아니라 고객·카드사 단위 청구서. `card_bill_line`에서 카드와 원 승인 거래를 연결한다. 하나의 승인 거래가 여러 할부 청구서에 나타날 수 있다. 원본 paid_amt가 실제 회차 청구금액이라는 보장이 없으므로 회차 원금/총액은 확인 시에만 별도 저장한다.
4. `planned_cashflow`는 동일 의무의 예상 출금 건을 한 번만 만든다. 정기 상환·청구서·적금 자동이체가 같은 출금이라면 원천 우선순위(확정 청구/대출 회차/적금 자동이체 > 추론 지출)에 따라 하나로 통합한다. 같은 계좌의 같은 날짜·금액이라는 이유만으로 별개 거래를 통합하지 않는다.
5. `transaction_match`는 서로 다른 원본의 실제 연결 및 금액을 기록한다. 거래 후 잔액은 계좌 현재 잔액과 별개다. 원본에 거래번호가 없으면 합성 데이터의 안정 ID를 사용하고, 실제 연동 때 임의 해시 중복 제거는 금지한다.
6. `analysis_run`은 같은 기준시점의 조회 상태/입력 스냅샷/프롬프트 버전/개정 번호를 관리한다. `ai_analysis`는 호출 역할을 컬럼으로 두어 전문 3+총괄, 단일, 성향별 구조를 모두 수용한다. 전체 영구 이력 저장은 별도 정책으로 확정해야 한다. 최초 추천 요약과 확정 근거, 현재 분석은 우선 유지하고 원본 프롬프트·비식별되지 않은 결과는 저장하지 않는다.
7. 기존 배분 항목의 `target_id` 단일 숫자 대신 구체적 FK를 사용한다. `allocation_item`은 신규 예산 배분, `allocation_execution`은 실제 성공 처리 이력이다. `reserved_amount`는 계획에서 실제로 확보해 아직 사용하지 않은 금액으로, 잔액 조회 없이 단순히 계획액과 같게 표시하지 않는다. 기존 확보액은 이전 미실행 항목에서 조회하며 새 금액으로 재배정하지 않는다.
8. 새 제약/PK/FK를 문서·Entity에 함께 반영한다. 스키마의 일부 제약(복합 FK, 부분 유니크 인덱스, CHECK)은 단순 JPA ddl-auto만으로 반영된다고 가정하지 말고 테스트 DB에서 검증한다. 공유 DB의 destructive 변경은 금지한다.

## 5. 제품별 약정 JSON 계약 (P0)

복잡한 금융 산식이나 약정 문구까지 수십 개 테이블로 정규화하면 마감 전 구현이 어렵다. 반복 조회·JOIN·유니크·상태 검증이 필요한 필드는 컬럼으로, 상품 특유의 조건 및 원문은 `product_terms.rules_json`으로 관리한다. 아래 키는 v2.0의 제안 계약이며 필수 조건이 불명확한 값은 null과 확인 상태를 동반한다.

```json
{
  "termsType": "SAVINGS | LOAN | FUND",
  "evidence": [{"field":"ruleName","sourceUrl":null,"clause":null,"verifiedAt":null,"status":"UNKNOWN"}],
  "savings": {
    "accumulationType": null, "monthlyDepositLimit": null,
    "minimumDepositAmount": null, "monthlyLimitPeriodRule": null,
    "latePeriodLimitRule": null, "maxDepositCount": null,
    "additionalDepositAllowed": null, "dayCountBasis": null,
    "roundingRule": null, "earlyTerminationRule": null,
    "maturityHandlingRule": null
  },
  "loan": {
    "feeRule": null, "feePeriodMonths": null,
    "exemptionLimitRatio": null, "exemptionDateRule": null,
    "partialRepaymentRule": null, "scheduleAfterRepaymentRule": null
  },
  "fund": {
    "fundClass": null, "managementCompany": null,
    "assetManagerRiskGrade": null, "distributorRiskGrade": null,
    "riskGradeAsOf": null, "principalGuaranteed": null,
    "depositProtected": null, "totalFeeRate": null,
    "totalExpenseRate": null, "purchaseRedemptionRules": null
  }
}
```

- 실제 적용하는 약정 유형의 JSON만 채운다. `savings_benefit` 조건과 중복되는 우대금리·인정 기준은 조건 테이블을 우선한다. 출처별 확인 상태가 다를 수 있으므로 evidence에 필드별 근거를 남긴다.
- 공식 상품 조사에 기반한 P0 시연 후보: 우리자유적금(P010000301), WON 적금(P010002353), 우리 플랫폼WON주택대출, 삼성 단기채권 S, NH-Amundi 필승코리아 S. 우리금융 다함께 적금 2는 보조(P1). 해당 상품의 실제 고객 계약/판매 여부/코드 매핑은 별도 확인한다.
- 우리자유적금: 자동이체 11회·12개월 이상 및 계약 후반부 적립 제한 조사 결과를 `savings_benefit`, `rules_json`, 납입/실적에 분리. 미확인 최소 인정액을 0원으로 만들지 않는다.
- WON 적금: 적립방식과 월 한도, 실제 납입 이력, 실제 계약금리로 일반 추가 납입 효과를 계산. 추가 납입 자체를 우대조건 충족으로 처리하지 않는다.
- 플랫폼WON주택대출: 계약 이벤트/수수료 기준일/면제기간·잔여액과 모의 견적을 분리. 발생 이자와 정산 이자를 중복 합산하지 않는다. 견적은 동일 원금·날짜·조건으로 재조회한다.
- 펀드: 클래스/위험등급/평가액 근거와 원금보장 여부를 구분. 단기채권 펀드가 안정 중심으로 분류될 수 있어도 원금 보장을 의미하지 않는다. 개별 매수·환매 조건/판매수수료의 자세한 구조는 후속으로 두되 원문 근거는 보존 가능.

## 6. 우선 개발 순서 (실제 마감 대응)

1. 공통 회원·급여계좌·설정, `finance_sync`와 mock JSON import. 하나의 합성 페르소나로 최소 조회/등록을 먼저 구현.
2. 은행 거래·카드 청구/상세·자동이체·예정출금·매칭(전용 CRUD는 만들지 않고 seed 및 DTO 조회). 급여·3개 주기·결제 중복 테스트.
3. 공개 상품/적용 약정/적금 계약·납입·우대 실적, 대출 계약·회차·상환·날짜/금액별 모의 견적, 증권 보유 평가값을 Seed로 연결.
4. 급여 1건당 계획 1건, 공통 분석 스냅샷, AI 결과/질문/수정, 고객 확인 API. AI가 전달한 가명 ID를 서버 내부 ID에 매핑하고 현재 입력·유효 상태 확인.
5. 확정 항목 생성 → 실행 재확인 → 고객 승인 → 모의 실행 및 거래 원본 반영 → 대시보드. 실제 투자 매수와 별도 금융 계산 엔진은 구현하지 않음.

개발 시간 부족 시 P1의 공시 옵션 적재 기능 및 증권 거래 이력 조회를 후순위로 한다. 증권 보유 조회는 P0이고, 개별 매수 확인이 필요하지만 데이터가 없다면 상태는 UNKNOWN/보류다. 다중 기관 실시간 연동, 외화, 카드 대출 최적화, 고급 포트폴리오 매매, 자동 약정 파서, RAG, 독립 계산 엔진을 추가하지 않는다.

## 7. 승인 전 결정할 항목

| 항목 | 이 설계의 기본 제안 |
|---|---|
| 확정 AI 구조 | specialist/supervisor/single/persona 구분을 지원하되 구조 최종 결정 필요 |
| 급여 이후 잔액 감소 | 원금은 확인된 급여 이내; 실제 사용액이 부족하면 제안 축소 또는 보류. 월급 재원 귀속 규칙 팀 확정 필요 |
| 목표 비중 자산 범위 | 총 금융자산 기준. 예수금·생활비/대기금 포함 범위, 연계 예수금 중복 제거 정책은 명시적 정책 버전 필요 |
| 생활비 예측 | 3개 급여 주기 입력; 평균/중앙값 또는 직전 이상치 처리 산식은 프롬프트 합의 |
| 고객 수정 | 확정 전 USER_EDIT 및 최초안 비교. 확정 후 변경/취소/재배분의 세부 정책은 별도 합의 |
| 분석 보존 | 현재/최초 비교/확정 근거 최소 저장. 상세 중간 결과 보존 기간은 팀 합의 |
| 모의 실행 | 잔액·원본 거래·대출/저축 이력의 원자적 갱신 제안; 기존 v0.1 질문에 해당하므로 담당자 승인 필요 |
| 금리 단위 | 0.032=3.2%, 0.002=0.2%p; API/DTO/LLM 계약 확정 필요 |
| DB 적용 | 기존 Entity/실제 DB와 차이 확인 후 적용. Flyway 미사용 유지 |

GitHub 등록 시 `docs/erd/v2.0/`에 복사하고 상위 README의 승인 버전은 팀 승인 후 갱신한다. 원본 v0.1은 별도 보존한다. 이 패키지는 승인된 기존 DB에 바로 적용하는 마이그레이션이 아니다.
