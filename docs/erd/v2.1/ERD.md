# 우리WON 페이데이 ERD v2.1

> 2026-12-01 11:17 기획안 + 제공 AI 프롬프트 4개 기준. 리뷰용, 미승인, 실제 DB 미적용. 41개 테이블 · 677개 컬럼. v2.0은 이전 설계안.

## 전체 관계

```mermaid
erDiagram
    users ||--o{ bank_account : "user_id"
    finance_sync |o--o{ bank_account : "sync_id"
    users ||--o| payday_setting : "user_id"
    bank_account ||--o{ payday_setting : "salary_account_id"
    users ||--o{ finance_sync : "user_id"
    bank_account ||--o{ bank_transaction : "account_id"
    finance_sync ||--o{ bank_transaction : "sync_id"
    bank_transaction |o--o{ bank_transaction : "reversal_of_id"
    expense_schedule |o--o{ bank_transaction : "expense_schedule_id"
    users ||--o{ expense_schedule : "user_id"
    bank_account |o--o{ expense_schedule : "payment_account_id"
    card |o--o{ expense_schedule : "payment_card_id"
    bank_account ||--o{ auto_transfer : "source_account_id"
    finance_sync ||--o{ auto_transfer : "sync_id"
    bank_account |o--o{ auto_transfer : "destination_bank_account_id"
    financial_product ||--o{ product_code : "product_id"
    financial_product ||--o{ product_terms : "product_id"
    financial_product ||--o{ product_rate_option : "product_id"
    users ||--o{ savings_contract : "user_id"
    bank_account |o--o{ savings_contract : "payment_account_id"
    finance_sync |o--o{ savings_contract : "sync_id"
    product_terms |o--o{ savings_contract : "applied_terms_id"
    financial_product |o--o{ savings_contract : "product_id"
    product_terms ||--o{ savings_benefit : "terms_id"
    savings_contract ||--o{ savings_benefit_progress : "contract_id"
    savings_benefit ||--o{ savings_benefit_progress : "benefit_id"
    product_terms ||--o{ savings_benefit_progress : "terms_id"
    savings_contract ||--o{ savings_deposit : "contract_id"
    finance_sync |o--o{ savings_deposit : "sync_id"
    bank_transaction |o--o{ savings_deposit : "bank_transaction_id"
    savings_deposit |o--o{ savings_deposit : "reversal_of_id"
    users ||--o{ loan : "user_id"
    bank_account |o--o{ loan : "repay_account_id"
    finance_sync |o--o{ loan : "sync_id"
    product_terms |o--o{ loan : "applied_terms_id"
    financial_product |o--o{ loan : "product_id"
    loan ||--o{ loan_schedule : "loan_id"
    loan ||--o{ loan_repayment : "loan_id"
    loan_schedule |o--o{ loan_repayment : "schedule_id"
    finance_sync |o--o{ loan_repayment : "sync_id"
    bank_transaction |o--o{ loan_repayment : "bank_transaction_id"
    loan_repayment |o--o{ loan_repayment : "reversal_of_id"
    loan ||--o{ loan_repayment_quote : "loan_id"
    users ||--o{ card : "user_id"
    finance_sync |o--o{ card : "sync_id"
    bank_account |o--o{ card : "settlement_account_id"
    bank_account |o--o{ card : "check_account_id"
    users ||--o{ card_bill : "user_id"
    finance_sync ||--o{ card_bill : "sync_id"
    bank_account |o--o{ card_bill : "settlement_account_id"
    card ||--o{ card_usage : "card_id"
    finance_sync ||--o{ card_usage : "sync_id"
    card_usage |o--o{ card_usage : "reversal_of_id"
    card_bill ||--o{ card_bill_line : "bill_id"
    card ||--o{ card_bill_line : "card_id"
    card_usage |o--o{ card_bill_line : "card_usage_id"
    users ||--o{ securities_account : "user_id"
    finance_sync |o--o{ securities_account : "sync_id"
    bank_account |o--o{ securities_account : "linked_bank_account_id"
    securities_account ||--o{ securities_holding : "account_id"
    finance_sync ||--o{ securities_holding : "sync_id"
    product_terms |o--o{ securities_holding : "applied_terms_id"
    financial_product |o--o{ securities_holding : "product_id"
    product_score_evidence |o--o{ securities_holding : "score_evidence_id"
    securities_account ||--o{ securities_transaction : "account_id"
    finance_sync ||--o{ securities_transaction : "sync_id"
    bank_transaction |o--o{ securities_transaction : "bank_transaction_id"
    users ||--o{ planned_cashflow : "user_id"
    bank_account |o--o{ planned_cashflow : "payment_account_id"
    expense_schedule |o--o{ planned_cashflow : "expense_schedule_id"
    auto_transfer |o--o{ planned_cashflow : "auto_transfer_id"
    loan_schedule |o--o{ planned_cashflow : "loan_schedule_id"
    card_bill |o--o{ planned_cashflow : "card_bill_id"
    savings_contract |o--o{ planned_cashflow : "savings_contract_id"
    bank_transaction |o--o{ planned_cashflow : "matched_transaction_id"
    bank_transaction ||--o{ transaction_match : "bank_transaction_id"
    bank_transaction |o--o{ transaction_match : "other_bank_transaction_id"
    card_usage |o--o{ transaction_match : "card_usage_id"
    card_bill |o--o{ transaction_match : "card_bill_id"
    loan_repayment |o--o{ transaction_match : "loan_repayment_id"
    savings_deposit |o--o{ transaction_match : "savings_deposit_id"
    securities_transaction |o--o{ transaction_match : "securities_transaction_id"
    planned_cashflow |o--o{ transaction_match : "planned_cashflow_id"
    users ||--o{ allocation_plan : "user_id"
    bank_transaction ||--o| allocation_plan : "deposit_txn_id"
    analysis_run |o--o| allocation_plan : "confirmed_run_id"
    allocation_candidate |o--o| allocation_plan : "selected_candidate_id"
    allocation_plan ||--o{ analysis_run : "plan_id"
    analysis_run |o--o{ analysis_run : "parent_run_id"
    analysis_run ||--o{ ai_analysis : "run_id"
    analysis_run ||--o{ ai_question : "run_id"
    allocation_plan ||--o{ ai_question : "plan_id"
    allocation_plan ||--o{ allocation_item : "plan_id"
    bank_account |o--o{ allocation_item : "payment_account_id"
    planned_cashflow |o--o{ allocation_item : "planned_cashflow_id"
    loan |o--o{ allocation_item : "loan_id"
    savings_contract |o--o{ allocation_item : "savings_contract_id"
    securities_account |o--o{ allocation_item : "securities_account_id"
    loan_repayment_quote |o--o{ allocation_item : "quote_id"
    allocation_item ||--o{ allocation_execution : "item_id"
    analysis_run |o--o{ allocation_execution : "recheck_run_id"
    loan_repayment_quote |o--o{ allocation_execution : "quote_id"
    bank_transaction |o--o{ allocation_execution : "mock_transaction_id"
    users ||--o{ finance_connection : "user_id"
    users ||--o{ payday_notification : "user_id"
    bank_transaction ||--o| payday_notification : "deposit_txn_id"
    financial_product ||--o{ product_score_evidence : "product_id"
    users ||--o{ fund_reservation : "user_id"
    bank_account ||--o{ fund_reservation : "account_id"
    planned_cashflow |o--o{ fund_reservation : "planned_cashflow_id"
    allocation_plan ||--o{ allocation_candidate : "plan_id"
    analysis_run ||--o{ allocation_candidate : "run_id"
    analysis_run ||--o{ ai_meeting_message : "run_id"
    ai_meeting_message |o--o{ ai_meeting_message : "reply_to_message_id"
    allocation_candidate |o--o{ ai_meeting_message : "candidate_id"
    allocation_item ||--o{ allocation_item_funding : "item_id"
    fund_reservation |o--o{ allocation_item_funding : "reservation_id"
    allocation_item |o--o{ allocation_item_funding : "source_item_id"
```

## 신규 핵심 흐름

```mermaid
flowchart TD
  U[고객·급여 입금] --> P[allocation_plan]
  P --> R[analysis_run: snapshot과 fact_pack]
  R --> A[ai_analysis: 공통 분석·준비·검토·최종 정리]
  R --> Q[ai_question: 공통/캐릭터별 답변]
  R --> C[allocation_candidate: 본안·조정 후보]
  R --> M[ai_meeting_message: 공개 회의 발언]
  C --> M
  C --> S[고객 최초 선택 원안 보존]
  S --> E[수정안 비교·검증]
  E --> I[allocation_item: 승인된 항목만]
  F[fund_reservation / 이전 계획 미실행금] --> X[allocation_item_funding]
  X --> I
  I --> O[allocation_execution: 성공·부분·보류]
```

## 사용자·조회 상태

```mermaid
erDiagram
    users {
        BIGINT id PK
        VARCHAR_10_ login_id UK
        VARCHAR_254_ email
        VARCHAR_255_ password_hash
        VARCHAR_100_ name
        TIMESTAMPTZ created_at
    }
    payday_setting {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT salary_account_id FK
        VARCHAR_128_ company_match_token
        INTEGER payday_day_of_month
        VARCHAR_32_ payday_shift_rule
        NUMERIC_12_8_ target_stable_ratio
        NUMERIC_12_8_ target_risk_ratio
        TIMESTAMPTZ updated_at
        NUMERIC_6_4_ target_asset_score
        VARCHAR_128_ score_policy_version
        BOOLEAN salary_notification_enabled
    }
    finance_sync {
        BIGINT id PK
        BIGINT user_id FK
        VARCHAR_64_ institution_code
        VARCHAR_32_ scope
        VARCHAR_128_ scope_key
        VARCHAR_64_ source_system
        VARCHAR_64_ endpoint_code
        VARCHAR_32_ lookup_status
        TIMESTAMPTZ requested_at
        TIMESTAMPTZ data_as_of
        DATE range_start
        DATE range_end
        INTEGER result_count
        BOOLEAN all_pages_fetched
        VARCHAR_64_ response_code
        VARCHAR_64_ error_code
    }
    expense_schedule {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT payment_account_id FK
        BIGINT payment_card_id FK
        VARCHAR_100_ name
        BIGINT amount
        VARCHAR_32_ schedule_type
        INTEGER day_of_month
        DATE expense_date
        DATE start_date
        DATE end_date
        VARCHAR_32_ payment_method
        VARCHAR_32_ source_type
        VARCHAR_32_ confirmation_status
        BOOLEAN active
    }
    finance_connection {
        BIGINT id PK
        BIGINT user_id FK
        VARCHAR_64_ institution_code
        VARCHAR_32_ status
        TIMESTAMPTZ consented_at
        TIMESTAMPTZ revoked_at
        TIMESTAMPTZ updated_at
    }
    payday_notification {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT deposit_txn_id FK
        VARCHAR_32_ status
        TIMESTAMPTZ created_at
        TIMESTAMPTZ sent_at
    }
    users ||--o| payday_setting : "user_id"
    bank_account ||--o{ payday_setting : "salary_account_id"
    users ||--o{ finance_sync : "user_id"
    users ||--o{ expense_schedule : "user_id"
    bank_account |o--o{ expense_schedule : "payment_account_id"
    card |o--o{ expense_schedule : "payment_card_id"
    users ||--o{ finance_connection : "user_id"
    users ||--o{ payday_notification : "user_id"
    bank_transaction ||--o| payday_notification : "deposit_txn_id"
```

## 입출금·자동이체

```mermaid
erDiagram
    bank_account {
        BIGINT id PK
        BIGINT user_id FK
        VARCHAR_64_ institution_code
        VARCHAR_128_ source_account_key
        VARCHAR_100_ account_number_masked
        VARCHAR_100_ product_name
        VARCHAR_64_ account_type
        VARCHAR_64_ account_status
        BOOLEAN is_minus
        BIGINT balance
        BIGINT withdrawable_amount
        CHAR_3_ currency_code
        TIMESTAMPTZ balance_as_of
        BIGINT sync_id FK
        BOOLEAN is_living_account
    }
    bank_transaction {
        BIGINT id PK
        BIGINT account_id FK
        BIGINT sync_id FK
        VARCHAR_64_ external_txn_id
        VARCHAR_128_ source_row_key
        VARCHAR_32_ dedup_status
        DATE trans_date
        TIMESTAMPTZ trans_at
        VARCHAR_64_ raw_trans_type
        TEXT raw_trans_class
        VARCHAR_32_ direction
        BIGINT amount
        BIGINT balance_after
        TEXT memo_masked
        VARCHAR_32_ category
        VARCHAR_32_ classification_status
        BOOLEAN consumption_included
        BOOLEAN cashflow_included
        BIGINT reversal_of_id FK
        BIGINT expense_schedule_id FK
        VARCHAR_128_ counterparty_token
    }
    auto_transfer {
        BIGINT id PK
        BIGINT source_account_id FK
        BIGINT sync_id FK
        VARCHAR_128_ source_key
        VARCHAR_64_ scheduled_org_code
        VARCHAR_128_ destination_account_key
        BIGINT destination_bank_account_id FK
        BIGINT amount
        VARCHAR_64_ cycle_code
        VARCHAR_64_ cycle_detail_code
        TEXT memo_masked
        DATE start_date
        DATE end_date
        VARCHAR_32_ status
        VARCHAR_32_ rule_status
    }
    users ||--o{ bank_account : "user_id"
    finance_sync |o--o{ bank_account : "sync_id"
    bank_account ||--o{ bank_transaction : "account_id"
    finance_sync ||--o{ bank_transaction : "sync_id"
    bank_transaction |o--o{ bank_transaction : "reversal_of_id"
    expense_schedule |o--o{ bank_transaction : "expense_schedule_id"
    bank_account ||--o{ auto_transfer : "source_account_id"
    finance_sync ||--o{ auto_transfer : "sync_id"
    bank_account |o--o{ auto_transfer : "destination_bank_account_id"
```

## 공개 상품·약정

```mermaid
erDiagram
    financial_product {
        BIGINT id PK
        VARCHAR_64_ institution_code
        VARCHAR_100_ product_name
        VARCHAR_32_ product_type
        VARCHAR_32_ sale_status
        TEXT source_url
        TIMESTAMPTZ fetched_at
        VARCHAR_32_ verification_status
    }
    product_code {
        BIGINT id PK
        BIGINT product_id FK
        VARCHAR_64_ source_system
        VARCHAR_64_ source_institution_code
        VARCHAR_128_ source_product_code
        VARCHAR_32_ code_kind
        TIMESTAMPTZ verified_at
    }
    product_terms {
        BIGINT id PK
        BIGINT product_id FK
        VARCHAR_64_ terms_version
        DATE effective_from
        DATE effective_to
        BOOLEAN applies_to_existing
        TEXT existing_customer_rule
        TEXT source_url
        VARCHAR_100_ source_document
        VARCHAR_100_ source_clause
        TIMESTAMPTZ verified_at
        VARCHAR_32_ verification_status
        JSONB rules_json
    }
    product_rate_option {
        BIGINT id PK
        BIGINT product_id FK
        VARCHAR_64_ source_system
        VARCHAR_128_ source_option_key
        CHAR_6_ disclosure_month
        INTEGER term_months
        VARCHAR_32_ accumulation_type
        VARCHAR_64_ rate_type
        VARCHAR_64_ repayment_type
        NUMERIC_12_8_ base_rate
        NUMERIC_12_8_ max_rate
        NUMERIC_12_8_ min_loan_rate
        NUMERIC_12_8_ max_loan_rate
        TEXT source_url
        TIMESTAMPTZ fetched_at
    }
    savings_benefit {
        BIGINT id PK
        BIGINT terms_id FK
        VARCHAR_64_ condition_code
        VARCHAR_100_ condition_name
        VARCHAR_32_ condition_type
        BIGINT threshold_amount
        INTEGER threshold_count
        BIGINT minimum_eligible_amount
        NUMERIC_12_8_ bonus_rate
        VARCHAR_64_ bonus_group_code
        NUMERIC_12_8_ group_bonus_cap
        NUMERIC_12_8_ total_bonus_cap
        TEXT performance_period_rule
        TEXT assessment_date_rule
        TEXT bonus_principal_scope
        TEXT bonus_interest_period_rule
        BOOLEAN maturity_required
        VARCHAR_32_ verification_status
        TEXT source_clause
    }
    product_score_evidence {
        BIGINT id PK
        BIGINT product_id FK
        VARCHAR_64_ policy_version
        VARCHAR_32_ instrument_kind
        VARCHAR_64_ isin
        VARCHAR_64_ bond_issue_no
        INTEGER official_risk_grade
        VARCHAR_32_ credit_rating
        VARCHAR_100_ rating_agency
        VARCHAR_32_ rating_status
        SMALLINT internal_score
        VARCHAR_32_ score_status
        VARCHAR_32_ basis_type
        TEXT source_url
        DATE source_as_of
        VARCHAR_128_ evidence_key
        TIMESTAMPTZ created_at
    }
    financial_product ||--o{ product_code : "product_id"
    financial_product ||--o{ product_terms : "product_id"
    financial_product ||--o{ product_rate_option : "product_id"
    product_terms ||--o{ savings_benefit : "terms_id"
    financial_product ||--o{ product_score_evidence : "product_id"
```

## 예적금

```mermaid
erDiagram
    savings_contract {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT payment_account_id FK
        BIGINT sync_id FK
        BIGINT applied_terms_id FK
        VARCHAR_64_ institution_code
        VARCHAR_128_ source_account_key
        VARCHAR_100_ product_name
        VARCHAR_32_ product_type
        VARCHAR_32_ accumulation_type
        DATE subscribed_at
        DATE maturity_date
        BIGINT balance
        BIGINT withdrawable_amount
        TIMESTAMPTZ balance_as_of
        NUMERIC_12_8_ applied_base_rate
        NUMERIC_12_8_ reported_offered_rate
        BIGINT reported_commit_amount
        BIGINT reported_monthly_amount
        BIGINT required_monthly_amount
        BIGINT planned_monthly_amount
        BIGINT monthly_deposit_limit
        BOOLEAN additional_deposit_allowed
        BOOLEAN catch_up_allowed
        INTEGER last_paid_in_count
        INTEGER missed_count
        VARCHAR_32_ tax_type
        NUMERIC_12_8_ tax_rate
        VARCHAR_32_ maturity_handling
        VARCHAR_32_ status
        BIGINT maturity_payout_amount
        DATE maturity_payout_date
        VARCHAR_32_ maturity_payout_status
        BIGINT product_id FK
    }
    savings_benefit_progress {
        BIGINT id PK
        BIGINT contract_id FK
        BIGINT benefit_id FK
        DATE recognition_start_date
        DATE recognition_end_date
        DATE deadline
        DATE assessment_date
        BIGINT recognized_amount
        INTEGER recognized_count
        VARCHAR_32_ status
        JSONB evidence_json
        TIMESTAMPTZ evaluated_at
        VARCHAR_32_ source_type
        BIGINT terms_id FK
    }
    savings_deposit {
        BIGINT id PK
        BIGINT contract_id FK
        BIGINT sync_id FK
        VARCHAR_128_ source_row_key
        VARCHAR_64_ external_txn_id
        BIGINT bank_transaction_id FK
        DATE transaction_date
        TIMESTAMPTZ transaction_at
        VARCHAR_32_ transaction_type
        BIGINT amount
        BIGINT balance_after
        INTEGER paid_in_count
        VARCHAR_32_ transfer_method
        VARCHAR_32_ status
        BIGINT reversal_of_id FK
    }
    users ||--o{ savings_contract : "user_id"
    bank_account |o--o{ savings_contract : "payment_account_id"
    finance_sync |o--o{ savings_contract : "sync_id"
    product_terms |o--o{ savings_contract : "applied_terms_id"
    financial_product |o--o{ savings_contract : "product_id"
    savings_contract ||--o{ savings_benefit_progress : "contract_id"
    savings_benefit ||--o{ savings_benefit_progress : "benefit_id"
    product_terms ||--o{ savings_benefit_progress : "terms_id"
    savings_contract ||--o{ savings_deposit : "contract_id"
    finance_sync |o--o{ savings_deposit : "sync_id"
    bank_transaction |o--o{ savings_deposit : "bank_transaction_id"
    savings_deposit |o--o{ savings_deposit : "reversal_of_id"
```

## 대출

```mermaid
erDiagram
    loan {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT repay_account_id FK
        BIGINT sync_id FK
        BIGINT applied_terms_id FK
        VARCHAR_64_ institution_code
        VARCHAR_128_ source_account_key
        VARCHAR_100_ product_name
        DATE original_loan_date
        BIGINT reported_loan_principal
        BIGINT original_loan_amount
        DATE renewed_at
        VARCHAR_32_ contract_event_type
        DATE fee_rate_reference_date
        DATE maturity_date
        BIGINT reported_loan_balance
        BIGINT remaining_principal
        TIMESTAMPTZ balance_as_of
        NUMERIC_12_8_ interest_rate
        VARCHAR_32_ interest_rate_type
        VARCHAR_64_ repayment_method
        INTEGER payment_day_of_month
        DATE next_interest_repay_date
        CHAR_6_ unredeemed_start_month
        CHAR_6_ unredeemed_end_month
        BIGINT overdue_amount
        BOOLEAN partial_repayment_allowed
        BIGINT minimum_partial_repayment
        BIGINT maximum_partial_repayment
        NUMERIC_12_8_ prepayment_fee_rate
        DATE fee_exempt_date
        DATE exemption_period_start
        DATE exemption_period_end
        BIGINT exemption_limit_total
        BIGINT exemption_limit_used
        BIGINT exemption_remaining_amount
        DATE next_exemption_date
        VARCHAR_32_ exemption_rule_status
        VARCHAR_32_ status
        DATE interest_rate_effective_from
        DATE interest_rate_effective_to
        BIGINT overdue_principal
        BIGINT overdue_interest
        BIGINT overdue_fee
        BOOLEAN overdue_in_scheduled_amount
        BIGINT product_id FK
    }
    loan_schedule {
        BIGINT id PK
        BIGINT loan_id FK
        INTEGER installment_no
        DATE due_date
        BIGINT principal_due
        BIGINT interest_due
        BIGINT other_due
        VARCHAR_32_ status
        VARCHAR_32_ source_type
        TIMESTAMPTZ as_of
    }
    loan_repayment {
        BIGINT id PK
        BIGINT loan_id FK
        BIGINT schedule_id FK
        BIGINT sync_id FK
        VARCHAR_128_ source_row_key
        VARCHAR_64_ external_txn_id
        BIGINT bank_transaction_id FK
        DATE trans_date
        TIMESTAMPTZ trans_at
        VARCHAR_32_ transaction_type
        BIGINT amount
        BIGINT principal_amount
        BIGINT interest_amount
        BIGINT refunded_interest_amount
        BIGINT prepayment_fee_amount
        BIGINT exempt_principal_amount
        BIGINT balance_after
        JSONB interest_details
        VARCHAR_32_ status
        BIGINT reversal_of_id FK
    }
    loan_repayment_quote {
        BIGINT id PK
        BIGINT loan_id FK
        VARCHAR_128_ quote_key
        DATE execution_date
        BIGINT principal_amount
        BIGINT prepayment_fee_amount
        BIGINT accrued_interest_amount
        BIGINT settlement_interest_amount
        BIGINT other_settlement_amount
        BIGINT total_debit_amount
        DATE comparison_end_date
        BIGINT comparison_interest_amount
        TIMESTAMPTZ quote_as_of
        TIMESTAMPTZ quote_valid_until
        VARCHAR_32_ quote_source
        VARCHAR_32_ verification_status
        JSONB assumptions_json
    }
    users ||--o{ loan : "user_id"
    bank_account |o--o{ loan : "repay_account_id"
    finance_sync |o--o{ loan : "sync_id"
    product_terms |o--o{ loan : "applied_terms_id"
    financial_product |o--o{ loan : "product_id"
    loan ||--o{ loan_schedule : "loan_id"
    loan ||--o{ loan_repayment : "loan_id"
    loan_schedule |o--o{ loan_repayment : "schedule_id"
    finance_sync |o--o{ loan_repayment : "sync_id"
    bank_transaction |o--o{ loan_repayment : "bank_transaction_id"
    loan_repayment |o--o{ loan_repayment : "reversal_of_id"
    loan ||--o{ loan_repayment_quote : "loan_id"
```

## 카드

```mermaid
erDiagram
    card {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT sync_id FK
        VARCHAR_64_ institution_code
        VARCHAR_128_ source_card_key
        VARCHAR_100_ card_number_masked
        VARCHAR_100_ card_name
        VARCHAR_32_ card_type
        VARCHAR_64_ raw_card_status
        BIGINT settlement_account_id FK
        BIGINT check_account_id FK
        INTEGER payment_day_of_month
        INTEGER billing_cutoff_day
        BOOLEAN is_dormant
        BOOLEAN is_valid
        BOOLEAN third_party_payment_account
        BOOLEAN overdue_flag
        BOOLEAN excluded_credit_features
    }
    card_bill {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT sync_id FK
        VARCHAR_64_ institution_code
        VARCHAR_128_ source_bill_key
        VARCHAR_64_ external_seqno
        BIGINT settlement_account_id FK
        CHAR_6_ bill_month
        INTEGER payment_day_of_month
        DATE payment_due_date
        DATE period_start
        DATE period_end
        BIGINT confirmed_amount
        BIGINT estimated_amount
        BIGINT principal_amount
        BIGINT fee_amount
        BIGINT paid_amount
        BIGINT unpaid_amount
        VARCHAR_32_ status
        TIMESTAMPTZ as_of
        BOOLEAN unpaid_in_confirmed_amount
    }
    card_usage {
        BIGINT id PK
        BIGINT card_id FK
        BIGINT sync_id FK
        VARCHAR_128_ source_row_key
        VARCHAR_64_ external_txn_id
        VARCHAR_32_ dedup_status
        DATE approval_date
        TIMESTAMPTZ approval_at
        DATE canceled_date
        TIMESTAMPTZ canceled_at
        BIGINT amount
        VARCHAR_64_ raw_sales_type
        VARCHAR_32_ status
        INTEGER installment_count
        VARCHAR_32_ category
        VARCHAR_32_ classification_status
        BOOLEAN consumption_included
        BIGINT reversal_of_id FK
        VARCHAR_128_ merchant_token
        BIGINT unbilled_amount
        DATE expected_payment_date
    }
    card_bill_line {
        BIGINT id PK
        BIGINT bill_id FK
        BIGINT card_id FK
        BIGINT card_usage_id FK
        VARCHAR_128_ source_row_key
        VARCHAR_64_ external_txn_id
        DATE used_date
        TIMESTAMPTZ used_at
        BIGINT reported_paid_amount
        BIGINT credit_fee_amount
        BIGINT billed_principal_amount
        BIGINT billed_total_amount
        VARCHAR_64_ product_type_code
        INTEGER installment_total
        INTEGER installment_current
        BIGINT remaining_principal
        VARCHAR_32_ match_status
        BOOLEAN excluded_from_strategy
    }
    users ||--o{ card : "user_id"
    finance_sync |o--o{ card : "sync_id"
    bank_account |o--o{ card : "settlement_account_id"
    bank_account |o--o{ card : "check_account_id"
    users ||--o{ card_bill : "user_id"
    finance_sync ||--o{ card_bill : "sync_id"
    bank_account |o--o{ card_bill : "settlement_account_id"
    card ||--o{ card_usage : "card_id"
    finance_sync ||--o{ card_usage : "sync_id"
    card_usage |o--o{ card_usage : "reversal_of_id"
    card_bill ||--o{ card_bill_line : "bill_id"
    card ||--o{ card_bill_line : "card_id"
    card_usage |o--o{ card_bill_line : "card_usage_id"
```

## 증권

```mermaid
erDiagram
    securities_account {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT sync_id FK
        VARCHAR_64_ institution_code
        VARCHAR_128_ source_account_key
        VARCHAR_64_ account_type
        BOOLEAN is_cma
        BOOLEAN is_account_link
        BIGINT linked_bank_account_id FK
        BIGINT cash_balance
        BIGINT withdrawable_amount
        BIGINT credit_loan_amount
        BIGINT mortgage_amount
        DATE base_date
        TIMESTAMPTZ valuation_at
        CHAR_3_ currency_code
    }
    securities_holding {
        BIGINT id PK
        BIGINT account_id FK
        BIGINT sync_id FK
        BIGINT applied_terms_id FK
        VARCHAR_128_ source_holding_key
        VARCHAR_64_ product_code
        VARCHAR_100_ product_name
        VARCHAR_64_ product_type
        VARCHAR_100_ product_type_detail
        VARCHAR_64_ exchange_code
        VARCHAR_64_ credit_type
        VARCHAR_64_ position_type
        NUMERIC_30_8_ holding_quantity
        VARCHAR_100_ quantity_unit
        BIGINT acquisition_amount
        BIGINT valuation_amount
        DATE base_date
        TIMESTAMPTZ valuation_at
        BOOLEAN is_execution
        VARCHAR_32_ asset_class
        VARCHAR_64_ classification_policy_version
        INTEGER risk_grade
        VARCHAR_100_ risk_grade_source
        BOOLEAN principal_guaranteed
        BIGINT score_evidence_id FK
        NUMERIC_16_8_ historical_return_ratio
        BIGINT product_id FK
    }
    securities_transaction {
        BIGINT id PK
        BIGINT account_id FK
        BIGINT sync_id FK
        VARCHAR_128_ source_row_key
        VARCHAR_64_ external_txn_id
        BIGINT bank_transaction_id FK
        VARCHAR_64_ product_code
        DATE trans_date
        TIMESTAMPTZ trans_at
        VARCHAR_64_ trans_type
        VARCHAR_100_ trans_type_detail
        NUMERIC_30_8_ quantity
        VARCHAR_100_ quantity_unit
        NUMERIC_30_8_ unit_price
        BIGINT amount
        BIGINT settlement_amount
        BIGINT balance_after
        VARCHAR_32_ status
    }
    users ||--o{ securities_account : "user_id"
    finance_sync |o--o{ securities_account : "sync_id"
    bank_account |o--o{ securities_account : "linked_bank_account_id"
    securities_account ||--o{ securities_holding : "account_id"
    finance_sync ||--o{ securities_holding : "sync_id"
    product_terms |o--o{ securities_holding : "applied_terms_id"
    financial_product |o--o{ securities_holding : "product_id"
    product_score_evidence |o--o{ securities_holding : "score_evidence_id"
    securities_account ||--o{ securities_transaction : "account_id"
    finance_sync ||--o{ securities_transaction : "sync_id"
    bank_transaction |o--o{ securities_transaction : "bank_transaction_id"
```

## 예정 지출·중복 매칭

```mermaid
erDiagram
    planned_cashflow {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT payment_account_id FK
        BIGINT expense_schedule_id FK
        BIGINT auto_transfer_id FK
        BIGINT loan_schedule_id FK
        BIGINT card_bill_id FK
        BIGINT savings_contract_id FK
        VARCHAR_32_ source_kind
        VARCHAR_128_ occurrence_key
        DATE scheduled_date
        DATE expected_processing_date
        TIMESTAMPTZ processed_at
        TIMESTAMPTZ change_deadline
        BIGINT amount
        VARCHAR_32_ status
        VARCHAR_32_ certainty
        VARCHAR_32_ source_type
        BIGINT matched_transaction_id FK
        VARCHAR_32_ retry_status
        VARCHAR_8_ direction
    }
    transaction_match {
        BIGINT id PK
        BIGINT bank_transaction_id FK
        BIGINT other_bank_transaction_id FK
        BIGINT card_usage_id FK
        BIGINT card_bill_id FK
        BIGINT loan_repayment_id FK
        BIGINT savings_deposit_id FK
        BIGINT securities_transaction_id FK
        BIGINT planned_cashflow_id FK
        VARCHAR_32_ match_type
        BIGINT matched_amount
        VARCHAR_32_ match_status
        TIMESTAMPTZ matched_at
    }
    fund_reservation {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT account_id FK
        BIGINT planned_cashflow_id FK
        VARCHAR_128_ reservation_key
        VARCHAR_32_ purpose
        BIGINT reserved_amount
        BIGINT remaining_amount
        VARCHAR_32_ status
        VARCHAR_32_ source_type
        JSONB evidence_json
        TIMESTAMPTZ as_of
    }
    users ||--o{ planned_cashflow : "user_id"
    bank_account |o--o{ planned_cashflow : "payment_account_id"
    expense_schedule |o--o{ planned_cashflow : "expense_schedule_id"
    auto_transfer |o--o{ planned_cashflow : "auto_transfer_id"
    loan_schedule |o--o{ planned_cashflow : "loan_schedule_id"
    card_bill |o--o{ planned_cashflow : "card_bill_id"
    savings_contract |o--o{ planned_cashflow : "savings_contract_id"
    bank_transaction |o--o{ planned_cashflow : "matched_transaction_id"
    bank_transaction ||--o{ transaction_match : "bank_transaction_id"
    bank_transaction |o--o{ transaction_match : "other_bank_transaction_id"
    card_usage |o--o{ transaction_match : "card_usage_id"
    card_bill |o--o{ transaction_match : "card_bill_id"
    loan_repayment |o--o{ transaction_match : "loan_repayment_id"
    savings_deposit |o--o{ transaction_match : "savings_deposit_id"
    securities_transaction |o--o{ transaction_match : "securities_transaction_id"
    planned_cashflow |o--o{ transaction_match : "planned_cashflow_id"
    users ||--o{ fund_reservation : "user_id"
    bank_account ||--o{ fund_reservation : "account_id"
    planned_cashflow |o--o{ fund_reservation : "planned_cashflow_id"
```

## 분석·확정·실행

```mermaid
erDiagram
    allocation_plan {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT deposit_txn_id FK
        BIGINT deposit_amount
        BIGINT principal_amount
        DATE this_payday
        DATE next_payday
        VARCHAR_32_ status
        BIGINT confirmed_run_id FK
        JSONB initial_proposal_json
        TIMESTAMPTZ confirmed_at
        TIMESTAMPTZ created_at
        TIMESTAMPTZ updated_at
        INTEGER lock_version
        BIGINT selected_candidate_id FK
        TIMESTAMPTZ selected_at
        JSONB current_edit_json
    }
    analysis_run {
        BIGINT id PK
        BIGINT plan_id FK
        INTEGER revision
        VARCHAR_32_ mode
        BIGINT parent_run_id FK
        TIMESTAMPTZ data_as_of
        DATE comparison_end_date
        JSONB input_snapshot_json
        JSONB user_edit_json
        VARCHAR_64_ prompt_version
        VARCHAR_32_ architecture
        VARCHAR_32_ status
        VARCHAR_32_ validation_status
        BOOLEAN is_current
        TIMESTAMPTZ created_at
        TIMESTAMPTZ completed_at
        VARCHAR_128_ snapshot_key
        INTEGER fact_pack_version
        JSONB fact_pack_json
        VARCHAR_32_ stage
        VARCHAR_64_ calculation_policy_version
        JSONB calculation_state_json
        JSONB validation_summary_json
    }
    ai_analysis {
        BIGINT id PK
        BIGINT run_id FK
        VARCHAR_32_ agent_type
        INTEGER attempt_no
        VARCHAR_100_ model_name
        VARCHAR_32_ status
        JSONB result_json
        VARCHAR_64_ error_code
        TEXT one_line_reason
        TIMESTAMPTZ created_at
        VARCHAR_32_ phase
        INTEGER fact_pack_version
        JSONB public_result_json
    }
    ai_question {
        BIGINT id PK
        BIGINT run_id FK
        BIGINT plan_id FK
        VARCHAR_32_ asked_by
        VARCHAR_128_ question_key
        TEXT question_text
        JSONB answer_json
        VARCHAR_32_ status
        TIMESTAMPTZ asked_at
        TIMESTAMPTZ answered_at
        VARCHAR_32_ phase
        VARCHAR_32_ answer_scope
        VARCHAR_32_ owner_agent
        JSONB options_json
        JSONB affects_json
        INTEGER applied_fact_version
    }
    allocation_item {
        BIGINT id PK
        BIGINT plan_id FK
        BIGINT payment_account_id FK
        BIGINT planned_cashflow_id FK
        BIGINT loan_id FK
        BIGINT savings_contract_id FK
        BIGINT securities_account_id FK
        BIGINT quote_id FK
        VARCHAR_32_ category
        VARCHAR_32_ purpose
        BIGINT planned_amount
        BIGINT reserved_amount
        BIGINT released_amount
        VARCHAR_32_ execution_timing
        DATE scheduled_date
        VARCHAR_32_ status
        TEXT reason
        VARCHAR_32_ effect_status
        TIMESTAMPTZ created_at
        BIGINT execution_total_amount
    }
    allocation_execution {
        BIGINT id PK
        BIGINT item_id FK
        VARCHAR_32_ execution_kind
        BIGINT recheck_run_id FK
        BIGINT quote_id FK
        VARCHAR_128_ idempotency_key
        VARCHAR_64_ request_fingerprint
        TIMESTAMPTZ accepted_at
        BIGINT requested_amount
        BIGINT available_amount_at_check
        BIGINT executed_amount
        BIGINT principal_amount
        BIGINT fee_amount
        BIGINT settlement_interest_amount
        BIGINT other_settlement_amount
        VARCHAR_32_ status
        BIGINT mock_transaction_id FK
        VARCHAR_128_ mock_result_key
        TIMESTAMPTZ approved_at
        TIMESTAMPTZ checked_at
        TIMESTAMPTZ executed_at
        VARCHAR_64_ failure_code
    }
    allocation_candidate {
        BIGINT id PK
        BIGINT plan_id FK
        BIGINT run_id FK
        INTEGER fact_pack_version
        VARCHAR_32_ agent_type
        VARCHAR_128_ candidate_key
        BIGINT total_amount
        JSONB candidate_json
        VARCHAR_32_ validation_status
        JSONB validation_json
        BOOLEAN is_preferred
        BOOLEAN is_final
        TEXT final_reason
        TIMESTAMPTZ created_at
    }
    ai_meeting_message {
        BIGINT id PK
        BIGINT run_id FK
        INTEGER fact_pack_version
        VARCHAR_32_ agent_type
        VARCHAR_32_ phase
        INTEGER sequence_no
        BIGINT reply_to_message_id FK
        BIGINT candidate_id FK
        TEXT message_text
        JSONB evidence_refs_json
        TIMESTAMPTZ created_at
    }
    allocation_item_funding {
        BIGINT id PK
        BIGINT item_id FK
        BIGINT reservation_id FK
        BIGINT source_item_id FK
        BIGINT amount
        TIMESTAMPTZ created_at
        BIGINT consumed_amount
        BIGINT released_amount
    }
    users ||--o{ allocation_plan : "user_id"
    bank_transaction ||--o| allocation_plan : "deposit_txn_id"
    analysis_run |o--o| allocation_plan : "confirmed_run_id"
    allocation_candidate |o--o| allocation_plan : "selected_candidate_id"
    allocation_plan ||--o{ analysis_run : "plan_id"
    analysis_run |o--o{ analysis_run : "parent_run_id"
    analysis_run ||--o{ ai_analysis : "run_id"
    analysis_run ||--o{ ai_question : "run_id"
    allocation_plan ||--o{ ai_question : "plan_id"
    allocation_plan ||--o{ allocation_item : "plan_id"
    bank_account |o--o{ allocation_item : "payment_account_id"
    planned_cashflow |o--o{ allocation_item : "planned_cashflow_id"
    loan |o--o{ allocation_item : "loan_id"
    savings_contract |o--o{ allocation_item : "savings_contract_id"
    securities_account |o--o{ allocation_item : "securities_account_id"
    loan_repayment_quote |o--o{ allocation_item : "quote_id"
    allocation_item ||--o{ allocation_execution : "item_id"
    analysis_run |o--o{ allocation_execution : "recheck_run_id"
    loan_repayment_quote |o--o{ allocation_execution : "quote_id"
    bank_transaction |o--o{ allocation_execution : "mock_transaction_id"
    allocation_plan ||--o{ allocation_candidate : "plan_id"
    analysis_run ||--o{ allocation_candidate : "run_id"
    analysis_run ||--o{ ai_meeting_message : "run_id"
    ai_meeting_message |o--o{ ai_meeting_message : "reply_to_message_id"
    allocation_candidate |o--o{ ai_meeting_message : "candidate_id"
    allocation_item ||--o{ allocation_item_funding : "item_id"
    fund_reservation |o--o{ allocation_item_funding : "reservation_id"
    allocation_item |o--o{ allocation_item_funding : "source_item_id"
```

복합 외래키, NULL, CHECK, UNIQUE, 부분 인덱스는 [데이터 사전](DATA_DICTIONARY.md) 및 [참고 DDL](schema.sql) 참조. 동일 고객 소유권과 상태 전이는 서비스에서 검증. 상품/약정/점수 근거와 우대실적은 복합 FK로 일치 강제. 확정 분석·선택 후보는 같은 계획의 지연 복합 FK만 사용. 원천 사용 누계와 잠금 계약은 [INTEGRITY_RULES.md](INTEGRITY_RULES.md) 참조.
