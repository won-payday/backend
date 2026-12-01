# 원본 응답 → v2.0 DB 매핑

> 출처: 사용자 첨부 MyData_response_specs.xlsx, 금융분야 마이데이터 표준 API 규격 v260723 발췌 및 우리카드 API 선별 필드. 실제 우리은행/우리카드 운영 API 호출 또는 코드표 확인을 한 것이 아니다.

원본 필드는 API별로 해석하고 필요한 값만 정규화한다. 실제 개인 금융 데이터는 사용하지 않고 합성 mock DTO를 사용한다. 공통 조회 메타·배열 개수·페이지 키는 거래 자체와 구분한다. 코드·번호는 문자열, 날짜/시각이 없는 값은 임의로 채우지 않음. 원본 F(18,3)은 KRW 정수만 수용하고 외화/소수는 제외·PARTIAL 표시. Y는 해당 원본 명세의 필수이지 DB NOT NULL을 뜻하지 않는다.


## 우리카드API_반영값

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| CARD_USER_ID | 카드사용자ID | 미확인 | 가명 고객 매핑에만 사용; 원문 미저장 |
| CD_CSNO_9 | 카드고객번호_9 | 미확인 | 동일 |
| MBR_NO_15 | 회원번호 | 미확인 | 동일 |
| STL_DY | 결제일자 | 미확인 | card.payment_day_of_month (회원 단위인지 확인) |
| DFR_YN_1 | 연체여부 | 미확인 | card.overdue_flag (고객 단위 신호; 카드별 연체 단정 금지) |
| STCRDLN_USE_YN_1 | 단기카드대출이용여부_1 | 미확인 | card.excluded_credit_features (세 플래그 통합 규칙 참조) |
| STCRDLN_APL_IRT_5 | 단기카드대출적용금리_5 | 미확인 | 미저장 — 단기카드대출 제외 |
| LTCRDLN_CDLN_USE_YN | 장기카드대출카드론이용여부 | 미확인 | card.excluded_credit_features (세 플래그 통합 규칙 참조) |
| PT_STL_AM_CROV_AGR_YN_1 | 일부결제금액이월약정약정여부_1 | 미확인 | card.excluded_credit_features (세 플래그 통합 규칙 참조) |
| PT_STL_AM_CROV_AGR_RT_5 | 일부결제금액이월약정약정비율_5 | 미확인 | 미저장 — 리볼빙 제외 |
| PT_STL_AM_CROV_APLY_IRT | 일부결제금액이월약정적용금리_5 | 미확인 | 미저장 — 리볼빙 제외 |
| ISTL_FEE_APLY_IRT_5 | 할부수수료 적용금리 | 미확인 | 후속 — 할부 수수료 산식 확정 전 청구서 실제 수수료 사용 |
| PT_STL_AM_CROV_AGR_CROV_AM | 일부결제금액이월약정이월금액_18 | 미확인 | 미저장 — 리볼빙 제외 |
| R2900_2.CD_NO_16 | 카드번호 | 미확인 | card.source_card_key; 원문 미저장 |
| R2900_2.CD_DIS_1 | 카드구분 | 미확인 | card.card_type (코드표 확인) |
| R2900_2.CUR_CD_STS_16 | 현카드상태 | 미확인 | card.raw_card_status |
| R2900_2.STLBK_CD_3 | 결제은행코드_3 | 미확인 | card.settlement_account_id 연결 |
| R2900_2.STL_USE_ACT_21 | 결제사용계좌 | 미확인 | card.settlement_account_id 연결; 원문 미저장 |
| R2900_2.DMT_CD_YN_1 | 휴면카드여부_1 | 미확인 | card.is_dormant |
| R2900_2.CHK_USE_ACT_21 | 체크사용계좌_21 | 미확인 | card.check_account_id 연결; 원문 미저장 |
| R2900_2.VLD_CD_YN_1 | 유효카드여부 | 미확인 | card.is_valid |
| R2900_2.CHK_USE_BK_3 | 체크사용은행_3 | 미확인 | card.check_account_id 연결 |
| R2900_2.CD_PRD_NM_100 | 카드상품명_100 | 미확인 | card.card_name |
| R2900_2.LIM_CHK_YN | 유신용체크여부 | 미확인 | 후속 — 유신용 체크카드 상세 정책; 유형 불명 시 UNKNOWN |
| R2900_2.IO_OT_STLAC_YN | 타인결제계좌여부 | 미확인 | card.third_party_payment_account |
| TMN_STL_DT_8 | 당월결제일자 | 미확인 | card_bill.payment_due_date (당월 결제일) |
| TMN_STL_DT_AM_18 | 당월결제일금액 | 미확인 | card_bill.confirmed_amount (확정 여부 확인, 미확정이면 estimated_amount) |
| TMN_STL_FEE_AM_18 | 당월결제수수료금액 | 미확인 | card_bill.fee_amount |
| TMN_STL_PRN_AM_18 | 당월결제원금금액_18 | 미확인 | card_bill.principal_amount |
| STL_PLN_AM1_18 | 결제예정금액1_18 | 미확인 | card_bill.estimated_amount (대응 월 확인 후) |
| STL_PLN_AM2_18 | 결제예정금액2_18 | 미확인 | card_bill.estimated_amount (대응 월 확인 후) |
| STL_PLN_AM3_18 | 결제예정금액3_18 | 미확인 | card_bill.estimated_amount (대응 월 확인 후) |
| R2900_3.MCH_NO_9 | 가맹점번호 | 미확인 | 미저장 — 가맹점 번호 제외 |
| R2900_3.MCH_NM_40 | 가맹점명 | 미확인 | 미저장 — 가맹점명 제외 |
| R2900_3.APV_AM_18 | 승인금액_18 | 미확인 | card_usage.amount |
| R2900_3.APV_DY_8 | 승인일자 | 미확인 | card_usage.approval_date |
| R2900_3.CAN_DY_8 | 취소일자 | 미확인 | card_usage.canceled_date (시각 미제공 시 canceled_at은 null) |
| R2900_3.SAL_DIS_2 | 매출구분 | 미확인 | card_usage.raw_sales_type (승인/취소 해석 코드 확인) |
| R2900_3.APV_TM_6 | 승인시간 | 미확인 | card_usage.approval_at (일자+시간) |
| R2900_3.APV_CAN_TM_6 | 승인취소시간 | 미확인 | card_usage.canceled_at (취소일자+시간) |
| R2900_3.CD_NO_16 | 카드번호 | 미확인 | card_usage.card_id: 동일 고객·기관·카드 가명키로 card.id 조회 |

## 은행-001 계좌 목록 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부 응답코드 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| search_timestamp | 조회  타임스탬프 | N | finance_sync.data_as_of (0/미회신은 null) |
| reg_date | 고객정보  최초생성일 | Y | 미저장 (고객 최초생성일은 필요 없음) |
| next_page | 다음 페이지  기준개체 | N | 페이지 처리용; 모두 조회 후 finance_sync.all_pages_fetched |
| account_cnt | 보유계좌수 | Y | 페이지별 목록 검증; 완료 시 finance_sync.result_count |
| account_list | 보유계좌목록 | Y | 배열 파싱 |
| account_list.account_num | 계좌번호 | Y | bank_account.source_account_key / savings_contract.source_account_key / loan.source_account_key |
| account_list.is_consent | 전송요구  여부 | Y | 조회 허용 판단 → finance_sync.lookup_status |
| account_list.seqno | 회차번호 | N | 계좌 가명 키의 회차 구성요소 |
| account_list.is_foreign_deposit | 외화계좌여부 | N | KRW MVP 범위 필터 |
| account_list.prod_name | 상품명 | Y | bank_account.product_name / savings_contract.product_name / loan.product_name |
| account_list.is_minus | 마이너스약정  여부 | N | bank_account.is_minus |
| account_list.account_type | 계좌구분  (코드) | Y | bank_account.account_type; 예적금·대출 유형 라우팅 |
| account_list.account_status | 계좌상태  (코드) | Y | bank_account.account_status; 계약 상태 매핑 |

## 은행-002 수신계좌 기본정보 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부  응답코드 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| search_timestamp | 조회  타임스탬프 | N | finance_sync.data_as_of (0/미회신은 null) |
| basic_cnt | 기본정보목록수 | Y | 배열 수 검증 |
| basic_list | 기본정보목록 | Y | 배열 파싱 |
| basic_list.currency_code | 통화코드 | N | KRW 범위 필터 |
| basic_list.saving_method | 저축방법 | Y | savings_contract.accumulation_type |
| basic_list.issue_date | 계좌개설일자 | Y | savings_contract.subscribed_at |
| basic_list.exp_date | 만기일 | N | savings_contract.maturity_date |
| basic_list.commit_amt | 약정액 | N | savings_contract.reported_commit_amount; 정기 의무액과 구분 |
| basic_list.monthly_paid_in_amt | 월 납입액 | N | savings_contract.reported_monthly_amount; 정액 의무 확인 시 required_monthly_amount, 당월 실납입 아님 |

## 은행-003 수신계좌 추가정보 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부 응답코드 세부 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| search_timestamp | 조회  타임스탬프 | N | finance_sync.data_as_of (0/미회신은 null) |
| detail_cnt | 추가정보목록수 | Y | 배열 수 검증 |
| detail_list | 추가정보목록 | Y | 배열 파싱 |
| detail_list.currency_code | 통화코드 | N | KRW 범위 필터 |
| detail_list.balance_amt | 현재잔액 | Y | bank_account.balance / savings_contract.balance |
| detail_list.withdrawable_amt | 출금 가능액 | Y | bank_account.withdrawable_amount / savings_contract.withdrawable_amount |
| detail_list.offered_rate | 금리 | Y | savings_contract.reported_offered_rate (기본금리로 임의 사용 금지) |
| detail_list.last_paid_in_cnt | 최종납입회차 | N | savings_contract.last_paid_in_count |

## 은행-004 수신계좌 거래내역 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부 응답코드 세부 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| next_page | 다음 페이지  기준개체 | N | 페이지 처리용; 모두 조회 후 finance_sync.all_pages_fetched |
| trans_cnt | 거래목록수 | Y | 페이지별 배열 수 검증 |
| trans_list | 거래목록 | Y | 배열 파싱 |
| trans_list.trans_dtime | 거래일시 또는  거래일자 | Y | bank_transaction.trans_date / trans_at; savings_deposit.transaction_date / transaction_at |
| trans_list.trans_no | 거래번호 | N | bank_transaction.external_txn_id / savings_deposit.external_txn_id |
| trans_list.trans_type | 거래유형  (코드) | Y | bank_transaction.raw_trans_type; 방향 02/05/07/99 OUT, 03/04/06/98 IN; 01 신규는 별도 확인; savings_deposit.transaction_type 정규화 |
| trans_list.trans_class | 거래구분 | Y | bank_transaction.raw_trans_class (창구/ATM 등 텍스트); direction은 trans_type에서 매핑 |
| trans_list.currency_code | 통화코드 | N | KRW 범위 필터 |
| trans_list.trans_amt | 거래금액 | Y | bank_transaction.amount / savings_deposit.amount (방향·정정 분리) |
| trans_list.balance_amt | 거래 후 잔액 | Y | bank_transaction.balance_after / savings_deposit.balance_after |
| trans_list.paid_in_cnt | 납입회차 | N | savings_deposit.paid_in_count |
| trans_list.trans_memo | 적요 | N | bank_transaction.memo_masked; 저축 납입 방식 근거(필요 시 비식별) |

## 은행-008 대출상품계좌 기본정보 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부 응답코드 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| search_timestamp | 조회  타임스탬프 | N | finance_sync.data_as_of (0/미회신은 null) |
| issue_date | 대출일 | Y | loan.original_loan_date (최초 계약인지 확인 필요) |
| exp_date | 만기일 | Y | loan.maturity_date |
| last_offered_rate | 최종적용금리 | Y | loan.interest_rate |
| repay_date | 월상환일 | N | loan.payment_day_of_month |
| repay_method | 상환방식  (코드) | Y | loan.repayment_method |
| repay_org_code | 자동이체 기관  (코드) | N | loan.repay_account_id 연결에 사용 (가명 키) |
| repay_account_num | 상환계좌번호 (자동이체) | N | loan.repay_account_id 연결에 사용 (번호 미저장) |
| unredeemed_start | 거치기간 시작연월 | N | loan.unredeemed_start_month |
| unredeemed_end | 거치기간 종료연월 | N | loan.unredeemed_end_month |

## 은행-009 대출상품계좌 추가정보 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부 응답코드 세부 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| search_timestamp | 조회  타임스탬프 | N | finance_sync.data_as_of (0/미회신은 null) |
| currency_code | 통화코드 | N | KRW 범위 필터 |
| balance_amt | 대출잔액 | Y | loan.reported_loan_balance; 잔여 원금 확인 후 remaining_principal |
| loan_principal | 대출원금 | Y | loan.reported_loan_principal; 최초 계약 원금 확인 후 original_loan_amount |
| next_repay_date | 다음 이자  상환일 | N | loan.next_interest_repay_date (정기 원리금 예정일로 간주 금지) |

## 은행-010 대출상품계좌 거래내역 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부 응답코드 세부 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| next_page | 다음 페이지  기준개체 | N | 페이지 처리용; 모두 조회 후 finance_sync.all_pages_fetched |
| trans_cnt | 거래목록수 | Y | 페이지별 배열 수 검증 |
| trans_list | 거래목록 | Y | 배열 파싱 |
| trans_list.trans_dtime | 거래일시 또는  거래일자 | Y | loan_repayment.trans_date / trans_at |
| trans_list.trans_no | 거래번호 | N | loan_repayment.external_txn_id |
| trans_list.trans_type | 거래유형 | Y | loan_repayment.transaction_type 코드 변환 |
| trans_list.currency_code | 통화코드 | N | KRW 범위 필터 |
| trans_list.trans_amt | 거래금액 | Y | loan_repayment.amount |
| trans_list.balance_amt | 거래 후  대출잔액 | Y | loan_repayment.balance_after |
| trans_list.principal_amt | 거래금액 중  원금 | Y | loan_repayment.principal_amount |
| trans_list.int_amt | 거래금액 중  이자 | Y | loan_repayment.interest_amount |
| trans_list.ret_int_amt | 환출이자 | N | loan_repayment.refunded_interest_amount |
| trans_list.int_cnt | 이자적용수 | Y | int_list 배열 검증; 미저장 |
| trans_list.int_list | 이자적용목록 | Y | loan_repayment.interest_details |
| trans_list.int_list.int_start_date | 이자적용시작 일 | Y | loan_repayment.interest_details[].startDate |
| trans_list.int_list.int_end_date | 이자적용종료 일 | Y | loan_repayment.interest_details[].endDate |
| trans_list.int_list.int_rate | 적용이율 | Y | loan_repayment.interest_details[].rate |
| trans_list.int_list.applied_int_amt | 이자금액 | Y | loan_repayment.interest_details[].amount |
| trans_list.int_list.int_type | 이자종류  (코드) | Y | loan_repayment.interest_details[].type |

## 은행-014 계좌지정 자동이체 등록정보

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부 응답코드 세부 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| search_timestamp | 조회  타임스탬프 | N | finance_sync.data_as_of (0/미회신은 null) |
| next_page | 다음 페이지  기준개체 | N | 페이지 처리용; 모두 조회 후 finance_sync.all_pages_fetched |
| scheduled_cnt | 자동이체 수 | Y | 페이지별 배열 수 검증 |
| scheduled_list | 자동이체 목록 | Y | 배열 파싱 |
| scheduled_list.scheduled_org_code | 지동이체  기관(코드) | Y | auto_transfer.scheduled_org_code |
| scheduled_list.scheduled_account_num | 자동이체계좌 번호 | Y | auto_transfer.destination_account_key; 본인 확인 후 destination_bank_account_id |
| scheduled_list.currency_code | 통화코드 | N | KRW 범위 필터 |
| scheduled_list.scheduled_amt | 자동이체금액 | Y | auto_transfer.amount |
| scheduled_list.scheduled_cycle | 자동이체주기 | Y | auto_transfer.cycle_code |
| scheduled_list.scheduled_date | 자동이체주기 상세 | N | auto_transfer.cycle_detail_code (날짜 자체가 아닌 지정일/요일 코드) |
| scheduled_list.trans_memo | 적요 | N | auto_transfer.memo_masked |

## 카드-004 청구 기본정보 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부  응답코드 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| next_page | 다음 페이지  기준개체 | N | 페이지 처리용; 모두 조회 후 finance_sync.all_pages_fetched |
| bill_cnt | 청구목록수 | Y | 페이지별 배열 수 검증 |
| bill_list | 청구목록 | Y | 배열 파싱 |
| bill_list.seqno | 결제순번 | N | card_bill.external_seqno; source_bill_key 구성 |
| bill_list.charge_amt | 월별  청구금액 | Y | card_bill.confirmed_amount |
| bill_list.charge_day | 결제일 | Y | card_bill.payment_day_of_month |
| bill_list.charge_month | 청구년월 | Y | card_bill.bill_month |
| bill_list.paid_out_date | 결제년월일 | Y | card_bill.payment_due_date (실제 결제일 필드; 납부 성공 증거 아님) |

## 카드-005 청구 추가정보 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부  응답코드 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| next_page | 다음 페이지  기준개체 | N | 페이지 처리용; 모두 조회 후 finance_sync.all_pages_fetched |
| bill_detail_cnt | 청구상세목록 수 | Y | 페이지별 배열 수 검증 |
| bill_detail_list | 청구상세목록 | Y | 배열 파싱 |
| bill_detail_list.card_id | 카드 식별자 | Y | card_bill_line.card_id: 카드 식별자 매핑 검증 후 card.id 조회 |
| bill_detail_list.paid_dtime | 사용일시  또는  사용일자 | Y | card_bill_line.used_date / used_at |
| bill_detail_list.trans_no | 거래번호 | N | card_bill_line.external_txn_id; 원거래 매칭 후보 |
| bill_detail_list.paid_amt | 이용금액 | Y | card_bill_line.reported_paid_amount (회차 청구액으로 단정 금지) |
| bill_detail_list.currency_code | 통화코드 (이용금액) | N | KRW 범위 필터 |
| bill_detail_list.merchant_name | 가맹점명 | N | 미저장·미전달 (11/30 회의) |
| bill_detail_list.merchant_regno | 가맹점  사업자등록번호 | N | 미저장·미전달 (11/30 회의) |
| bill_detail_list.credit_fee_amt | 신용판매  수수료 | Y | card_bill_line.credit_fee_amount |
| bill_detail_list.total_install_cnt | 전체  할부회차 | N | card_bill_line.installment_total |
| bill_detail_list.cur_install_cnt | 현재  할부회차 | N | card_bill_line.installment_current |
| bill_detail_list.balance_amt | 할부 결제 후  잔액 | N | card_bill_line.remaining_principal |
| bill_detail_list.prod_type | 상품구분  (코드) | Y | card_bill_line.product_type_code; 카드론/리볼빙 상세 전략 제외 플래그 |

## 금투-001 증권 계좌 목록 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부 응답코드 세부 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| search_timestamp | 조회  타임스탬프 | N | finance_sync.data_as_of (0/미회신은 null) |
| next_page | 다음 페이지  기준개체 | N | 페이지 처리용; 모두 조회 후 finance_sync.all_pages_fetched |
| account_cnt | 보유계좌수 | Y | 페이지별 목록 검증; 완료 시 finance_sync.result_count |
| account_list | 보유계좌목록 | Y | 배열 파싱 |
| account_list.account_num | 계좌번호 | Y | securities_account.source_account_key |
| account_list.is_consent | 전송요구 여부 | Y | 조회 허용 판단 → finance_sync.lookup_status |
| account_list.account_name | 계좌명 | Y | 미저장 (실명 포함 가능) |
| account_list.account_type | 계좌종류  (코드) | Y | securities_account.account_type |
| account_list.issue_date | 계좌개설일 | Y | 미저장 (MVP에 필요 없음) |
| account_list.is_tax_benefits | 세제혜택  적용여부 (계좌) | Y | 후속 (계좌 세제혜택) |
| account_list.is_cma | CMA상품포함 여부 | Y | securities_account.is_cma |
| account_list.is_stock_trans | 주식거래가능 여부 | Y | 후속 (개별 매수 미구현) |
| account_list.is_account_link | 은행예수금 방식계좌여부 | Y | securities_account.is_account_link |

## 금투-002 증권 계좌 기본정보 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부 응답코드 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| search_timestamp | 조회  타임스탬프 | N | finance_sync.data_as_of (0/미회신은 null) |
| base_date | 기준일자 | Y | securities_account.base_date |
| basic_cnt | 기본정보목록수 | Y | 배열 수 검증 |
| basic_list | 기본정보목록 | Y | 배열 파싱 |
| basic_list.currency_code | 통화코드 | N | securities_account.currency_code; KRW 외 분석 제외 |
| basic_list.withholdings_amt | 예수금 | Y | securities_account.cash_balance |
| basic_list.credit_loan_amt | 신용 융자 | Y | securities_account.credit_loan_amount (부채 상세 전략 제외) |
| basic_list.mortgage_amt | 대출금 | Y | securities_account.mortgage_amount |
| basic_list.avail_balance | 출금가능금액 | Y | securities_account.withdrawable_amount |

## 금투-003 증권 계좌 거래내역 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부 응답코드 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| next_page | 다음 페이지  기준개체 | N | 페이지 처리용; 모두 조회 후 finance_sync.all_pages_fetched |
| trans_cnt | 거래목록수 | Y | 페이지별 배열 수 검증 |
| trans_list | 거래목록 | Y | 배열 파싱 |
| trans_list.prod_name | 종목명(상품명) | N | 미저장 (코드로 참조) |
| trans_list.prod_code | 종목코드(상품 코드) | N | securities_transaction.product_code |
| trans_list.trans_dtime | 거래일시 또는  거래일자 | Y | securities_transaction.trans_date / trans_at |
| trans_list.trans_no | 거래번호 | N | securities_transaction.external_txn_id |
| trans_list.trans_type | 거래종류  (코드) | Y | securities_transaction.trans_type |
| trans_list.trans_type_detail | 거래종류 상세 | Y | securities_transaction.trans_type_detail |
| trans_list.trans_num | 거래수량 | N | securities_transaction.quantity |
| trans_list.trans_unit | 수량단위명 | N | securities_transaction.quantity_unit |
| trans_list.base_amt | 거래단가 | N | securities_transaction.unit_price |
| trans_list.trans_amt | 거래금액 | N | securities_transaction.amount |
| trans_list.settle_amt | 정산금액 | N | securities_transaction.settlement_amount |
| trans_list.balance_amt | 거래후잔액 | N | securities_transaction.balance_after |
| trans_list.currency_code | 통화코드 | N | KRW 범위 필터 |
| trans_list.trans_memo | 적요 | N | 미저장; 이체 매칭에만 필요한 경우 비식별 처리 |
| trans_list.ex_code | 거래소 코드 | N | 후속 (거래 식별 보강) |

## 금투-004 증권 계좌 상품정보 조회

| 원본 필드 | 뜻 | 원본 필수 | v2.0 처리 |
|---|---|---|---|
| x-api-tran-id | 거래고유번호 | Y | 조회 요청 추적용 (거래 PK 아님); 필요 시 가명 추적 로그 |
| rsp_code | 세부 응답코드 | Y | finance_sync.response_code |
| rsp_msg | 세부  응답메시지 | Y | 미저장; 정규화 error_code만 |
| search_timestamp | 조회  타임스탬프 | N | finance_sync.data_as_of (0/미회신은 null) |
| next_page | 다음 페이지  기준개체 | N | 페이지 처리용; 모두 조회 후 finance_sync.all_pages_fetched |
| base_date | 기준일자 | Y | securities_holding.base_date |
| prod_cnt | 상품수 | Y | 페이지별 배열 수 검증 |
| prod_list | 상품목록 | Y | 배열 파싱 |
| prod_list.prod_type | 상품종류  (코드) | Y | securities_holding.product_type |
| prod_list.prod_type_detail | 상품종류 상세 | Y | securities_holding.product_type_detail |
| prod_list.prod_code | 종목코드 (상품코드) | Y | securities_holding.product_code |
| prod_list.ex_code | 거래소 코드 | N | securities_holding.exchange_code |
| prod_list.prod_name | 종목명 | Y | securities_holding.product_name |
| prod_list.pos_type | 파생상품포지 션구분(코드) | N | securities_holding.position_type |
| prod_list.credit_type | 신용구분  (코드) | Y | securities_holding.credit_type |
| prod_list.is_tax_benefits | 세제혜택  적용여부 (상품) | Y | 후속 (상품 세제혜택) |
| prod_list.purchase_amt | 매입금액 | Y | securities_holding.acquisition_amount |
| prod_list.holding_num | 보유수량 | Y | securities_holding.holding_quantity |
| prod_list.trans_unit | 수량단위명 | N | securities_holding.quantity_unit |
| prod_list.eval_amt | 평가금액 | Y | securities_holding.valuation_amount |
| prod_list.is_execution | 체결기준여부 | Y | securities_holding.is_execution |
| prod_list.currency_code | 통화코드 | N | KRW 범위 필터 |

## 원본에 없거나 의미가 확정되지 않은 주요 값

| 데이터 | 확보 방법 |
|---|---|
| 급여 분류, 상대계좌 본인 여부, 거래번호 없는 경우 안정 식별자 | 모의 ID 및 백엔드 분류, 고객 확인. 금액+날짜 일치만으로 자동 삭제 금지 |
| 카드 결제 이용기간 마감일, 예정 청구월 오프셋, 실제 회차 청구 원금 | 명세로 확인하지 못했으므로 모의 또는 확인값; 미확인 null |
| 자동이체 처리 예정일·성공·재처리 | 등록 주기와 지정일 기반 프로젝트 생성 일정 + 실제 모의 거래 매칭; 휴일 규칙 확인 |
| 대출 미래 원리금 예정표, 미납·수수료 면제·부분상환 한도·견적 | 고객 모의 계약 및 공식 약정·모의 견적, 실제 API 응답이라고 표시하지 않음 |
| 적금 실제 적용 기본금리, 우대 실적/인정액, 실적 판정일 | 고객 모의 계약·약정 및 납입별 근거; offered_rate와 구분 |
| 보유자산 안정/위험 분류, 위험등급 및 원금 보장 여부 | 프로젝트 분류 정책 및 공식 투자설명서; 미분류 UNKNOWN |
| 현재 배분 원금, 기존 확보금, 확정 계획·실행 | 고객 입력 및 페이데이 자체 데이터 |

## ID 정규화 및 매칭 규칙

- 원본 계좌·카드번호는 연결 시 가명 키로 치환. 표시 번호와 매칭 키 분리; mock 식별자를 고정하여 재조회해도 동일하게 매핑. 실제 API 연동 시 안전한 가명키 정책 별도 설계.
- 은행/증권/대출 거래번호는 기관+계좌+거래일 내의 식별자일 수 있다. source_row_key = 검증된 원본 식별 범위 또는 mock 고정 키. 원본 번호 없을 때 날짜·금액·적요 해시 하나로 UNIQUE 처리 금지. 다건 동일 거래는 순서/원본 위치/목록 버전 등 추가 확인 후 안정 키 할당; 모호하면 AMBIGUOUS 및 소비·급여 반영 보류.
- 우리카드 승인에는 제공된 승인번호가 없다. 카드 가명키+원본 행 안정 식별자/승인시각을 후보로 사용하고 원 승인과 취소 매칭을 확정하기 전 이중 제거하지 않는다.
- 신용카드 승인(소비)과 청구·출금(현금흐름)은 서로 다른 사건. 청구 확정/예상 중 하나만 사용. 체크카드 승인과 은행 출금은 동일 소비 한 건으로 매칭.
- 카드-005 청구 상세는 사용 금액과 수수료, 총/현재 할부회차를 별도 제공한다. paid_amt를 매월 청구액으로 간주하거나 원 구매액을 모든 회차에 반복 합산하지 않는다.
- 결제일/납부일·취소일만 있는 경우 시간 null 유지(card_usage.canceled_date에 저장).
- 모든 API 상태와 페이지 완료를 확인한다. LOAN 조회 완전 성공 및 양수 잔액 0건일 때만 대출 역할 생략. 실패·미연결·부분조회·잔여원금 미확인은 생략 조건이 아니다.


## 카드 연결 및 범위 제외 플래그 (v2.1에도 적용)

- 단기카드대출·장기카드대출·리볼빙 플래그는 어느 하나라도 확인된 true이면 excluded_credit_features=true, 세 개 모두 확인된 false이면 false, 그 외 누락/미확인 조합은 NULL. 제외 기능이 포함되어 있어도 확인된 실제 카드 청구 의무를 제거하지 않는다.
- 카드 목록 R2900_2.CD_NO_16과 카드 승인 R2900_3.CD_NO_16은 동일 원천 식별자임을 확인한 경우 동일 정규화/가명화 규칙을 사용한다. 카드-005 bill_detail_list.card_id가 카드번호 기반인지 별도 카드 식별자인지는 원본 명세로 확인되지 않았다. 같은 값이라고 가정하지 않는다. 모의 입력에서는 기존 명시적 매핑을 사용하고, 실제 원천 연동 시 제공자 식별자 대조 또는 검증된 매핑을 확보한다.
- 현재 고객 user_id + institution_code + 검증된 source_card_key로 card 행을 조회하고 정확히 1건일 때 내부 BIGINT card.id를 card_usage.card_id 또는 card_bill_line.card_id에 저장한다. 0건이면 해당 상세를 보류/불완전 조회로 기록, 다건이면 매핑 오류로 보류한다. 임의 카드 생성·다른 고객 연결·원문 카드번호 저장 금지. 확인된 청구 총액은 상세 실패와 구분한다.
