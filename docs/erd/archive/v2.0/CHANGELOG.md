# ERD 변경 이력 — v2.0 (리뷰용)

기준: 2026-11-30 / 은비님 v0.1 18개 테이블, 신영님 입출금 AI ERD 및 최신 기획·리서치. 기존 v0.1을 변경하거나 덮어쓰지 않았다.

| v0.1 | v2.0 | 핵심 변경 |
|---|---|---|
| users | users | 합성 로그인, 고객 식별 및 마스킹 |
| payday_setting | payday_setting | 장기 목표 비중 유지, 투자성향 검사·연결 bool 제거, 조회 상태는 finance_sync |
| expense_schedule | expense_schedule + planned_cashflow | 반복/일회성 지출과 실제 예정 건 분리 |
| bank_account | bank_account | 기관·가명키·잔액·출금가능액·마이너스약정·조회 기준 |
| bank_transaction | bank_transaction + transaction_match | 원본 ID, 거래 유형, 분류 상태, 취소·중복 연결, 소비와 현금 흐름 구분 |
| 없음 | finance_sync | 성공/부분/실패/미연결, 페이지 완료, 기준시각 |
| 없음 | auto_transfer | 은행-014 등록정보와 실제 예정/처리 건 분리 |
| 없음 | financial_product, product_code, product_terms, product_rate_option | 공시/공식 약정/고객 실제 계약 분리, 외부 코드 namespace |
| savings_product | savings_contract | 고객 계약으로 이름 변경, 적용 약정·적립방식·납입한도·실제/보고 금리 구분 |
| savings_benefit | savings_benefit + savings_benefit_progress | 상품 조건과 고객 인정 실적 분리, 그룹 상한·조건 상태 |
| 없음 | savings_deposit | 실제 납입·정정 이력, 회차 및 출금 매칭 |
| loan | loan | 실제 적용 약정, 원금·수수료·면제 기간/잔여한도/미확인 상태 |
| loan_schedule | loan_schedule + loan_repayment | 미래 회차와 실제 원금·이자·해약금·이자 상세 분리 |
| 없음 | loan_repayment_quote | 날짜·원금·유효기간별 모의 상환 견적, 총출금액 |
| card | card | 신용/체크 출금계좌·결제일·유효 상태·타인계좌·범위 제외 플래그 |
| card_bill | card_bill | 고객/카드사 단위 청구서, 확정/예상·지정일·결제일 구분 |
| card_usage | card_usage + card_bill_line | 원 승인·취소와 청구/할부 회차 분리; 다회차 및 복수 카드 대응 |
| securities_account | securities_account | 순수 예수금·출금 가능액·연계 계좌·평가 기준일 |
| securities_holding | securities_holding | 종목·평가·위험등급 출처·분류 정책·원금보장 구분 |
| 없음 | securities_transaction (P1) | 이체와 실제 투자 거래 구분 |
| allocation_plan | allocation_plan + analysis_run | 급여 1건 1계획, 현재 분석 revision, 최초안 비교 및 확정 run |
| ai_analysis | ai_analysis | 실행/역할/시도 단위 응답, 스키마 상태, 모델·프롬프트 추적 |
| ai_question | ai_question | run+plan 참조, 의미 기반 질문 키, 고객 답변/스킵 |
| allocation_item | allocation_item + allocation_execution | 구체적 대상 FK, 신규 계획액과 기존 확보·실제 성공·미실행 분리 |

**삭제/이동한 값:** `risk_profile`, card/securities_linked 단순 bool, 범용 `target_id`, `savings_benefit.expected_extra_interest`, `loan_schedule.paid_amount` 및 `allocation_plan`에 중복된 대분류 합계는 조회/분석 결과로 이동한다. v0.1에 있던 Java 금융 계산 기준은 최신 LLM 계산 기준으로 변경한다. 사용자에게 표시할 예상 이자·효과는 AI 분석 결과 JSON, 확정 항목과 실행 합계는 DB에서 조회한다. 단순 대분류 합계는 항목 조회 또는 API DTO로 구성하고 중복 영구 저장하지 않는다.

**기존 DB 변경:** 이름이 바뀐 savings_product 및 관련 FK는 데이터 보존 매핑 계획이 필요하다. 기존 DDL/JPA 코드와 전체 대조하지 않은 상태에서 ALTER/DROP 실행 금지. 참조 DDL은 빈 로컬 DB 용이며 운영 마이그레이션 스크립트가 아니다. 관련 Entity/DTO/API/AI 계약/fixture 영향 확인 후 별도 PR 및 담당자 리뷰가 필요하다.
