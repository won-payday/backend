# 우리WON 페이데이 ERD v2.0

> 리뷰용 설계안 | 2026-11-30 | 확정된 설계 아님

총 34개 테이블 제안. 핵심 테이블 32개, P1 2개. 전체 관계도는 컬럼 없이 제공하고 도메인별 상세 ERD에서 핵심 컬럼/모든 FK를 확인한다. 전체 컬럼·제약은 DATA_DICTIONARY.md 및 schema.sql 기준.

## 전체 관계도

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
    product_terms ||--o{ savings_benefit : "terms_id"
    savings_contract ||--o{ savings_benefit_progress : "contract_id"
    savings_benefit ||--o{ savings_benefit_progress : "benefit_id"
    savings_contract ||--o{ savings_deposit : "contract_id"
    finance_sync |o--o{ savings_deposit : "sync_id"
    bank_transaction |o--o{ savings_deposit : "bank_transaction_id"
    savings_deposit |o--o{ savings_deposit : "reversal_of_id"
    users ||--o{ loan : "user_id"
    bank_account |o--o{ loan : "repay_account_id"
    finance_sync |o--o{ loan : "sync_id"
    product_terms |o--o{ loan : "applied_terms_id"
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
```

## A. 사용자·조회 상태

```mermaid
erDiagram
    users ||--o| payday_setting : "user_id"
    bank_account ||--o{ payday_setting : "salary_account_id"
    users ||--o{ finance_sync : "user_id"
    users ||--o{ expense_schedule : "user_id"
    bank_account |o--o{ expense_schedule : "payment_account_id"
    card |o--o{ expense_schedule : "payment_card_id"
    users {
        bigint id PK
        varchar email
        varchar password_hash
        varchar name
        timestamptz created_at
    }
    payday_setting {
        bigint id PK
        bigint user_id FK
        bigint salary_account_id FK
        varchar company_match_token
        integer payday_day_of_month
        varchar payday_shift_rule
        numeric target_stable_ratio
        numeric target_risk_ratio
        timestamptz updated_at
    }
    finance_sync {
        bigint id PK
        bigint user_id FK
        varchar institution_code
        varchar scope
        varchar scope_key
        varchar source_system
        varchar endpoint_code
        varchar lookup_status
        timestamptz requested_at
        timestamptz data_as_of
        date range_start
        date range_end
        integer result_count
        boolean all_pages_fetched
        varchar response_code
        varchar error_code
    }
    expense_schedule {
        bigint id PK
        bigint user_id FK
        bigint payment_account_id FK
        bigint payment_card_id FK
        varchar name
        bigint amount
        varchar schedule_type
        integer day_of_month
        date expense_date
        date start_date
        date end_date
        varchar payment_method
        varchar source_type
        varchar confirmation_status
        boolean active
    }
```

## B. 입출금·자동이체

```mermaid
erDiagram
    users ||--o{ bank_account : "user_id"
    finance_sync |o--o{ bank_account : "sync_id"
    bank_account ||--o{ bank_transaction : "account_id"
    finance_sync ||--o{ bank_transaction : "sync_id"
    bank_transaction |o--o{ bank_transaction : "reversal_of_id"
    expense_schedule |o--o{ bank_transaction : "expense_schedule_id"
    bank_account ||--o{ auto_transfer : "source_account_id"
    finance_sync ||--o{ auto_transfer : "sync_id"
    bank_account |o--o{ auto_transfer : "destination_bank_account_id"
    bank_account {
        bigint id PK
        bigint user_id FK
        varchar institution_code
        varchar source_account_key
        varchar account_number_masked
        varchar product_name
        varchar account_type
        varchar account_status
        boolean is_minus
        bigint balance
        bigint withdrawable_amount
        char currency_code
        timestamptz balance_as_of
        bigint sync_id FK
    }
    bank_transaction {
        bigint id PK
        bigint account_id FK
        bigint sync_id FK
        varchar external_txn_id
        varchar source_row_key
        varchar dedup_status
        date trans_date
        timestamptz trans_at
        varchar raw_trans_type
        text raw_trans_class
        varchar direction
        bigint amount
        bigint balance_after
        text memo_masked
        varchar category
        varchar classification_status
        boolean consumption_included
        boolean cashflow_included
        bigint reversal_of_id FK
        bigint expense_schedule_id FK
    }
    auto_transfer {
        bigint id PK
        bigint source_account_id FK
        bigint sync_id FK
        varchar source_key
        varchar scheduled_org_code
        varchar destination_account_key
        bigint destination_bank_account_id FK
        bigint amount
        varchar cycle_code
        varchar cycle_detail_code
        text memo_masked
        date start_date
        date end_date
        varchar status
        varchar rule_status
    }
```

## C. 공개 상품·약정

```mermaid
erDiagram
    financial_product ||--o{ product_code : "product_id"
    financial_product ||--o{ product_terms : "product_id"
    financial_product ||--o{ product_rate_option : "product_id"
    product_terms ||--o{ savings_benefit : "terms_id"
    financial_product {
        bigint id PK
        varchar institution_code
        varchar product_name
        varchar product_type
        varchar sale_status
        text source_url
        timestamptz fetched_at
        varchar verification_status
    }
    product_code {
        bigint id PK
        bigint product_id FK
        varchar source_system
        varchar source_institution_code
        varchar source_product_code
        varchar code_kind
        timestamptz verified_at
    }
    product_terms {
        bigint id PK
        bigint product_id FK
        varchar terms_version
        date effective_from
        date effective_to
        boolean applies_to_existing
        text existing_customer_rule
        text source_url
        varchar source_document
        varchar source_clause
        timestamptz verified_at
        varchar verification_status
        jsonb rules_json
    }
    product_rate_option {
        bigint id PK
        bigint product_id FK
        varchar source_system
        varchar source_option_key
        char disclosure_month
        integer term_months
        varchar accumulation_type
        varchar rate_type
        varchar repayment_type
        numeric base_rate
        numeric max_rate
        numeric min_loan_rate
        numeric max_loan_rate
        text source_url
        timestamptz fetched_at
    }
    savings_benefit {
        bigint id PK
        bigint terms_id FK
        varchar condition_code
        varchar condition_name
        varchar condition_type
        bigint threshold_amount
        integer threshold_count
        bigint minimum_eligible_amount
        numeric bonus_rate
        varchar bonus_group_code
        numeric group_bonus_cap
        numeric total_bonus_cap
        text performance_period_rule
        text assessment_date_rule
        text bonus_principal_scope
        text bonus_interest_period_rule
        boolean maturity_required
        varchar verification_status
        text source_clause
    }
```

## D. 예적금

```mermaid
erDiagram
    users ||--o{ savings_contract : "user_id"
    bank_account |o--o{ savings_contract : "payment_account_id"
    finance_sync |o--o{ savings_contract : "sync_id"
    product_terms |o--o{ savings_contract : "applied_terms_id"
    savings_contract ||--o{ savings_benefit_progress : "contract_id"
    savings_benefit ||--o{ savings_benefit_progress : "benefit_id"
    savings_contract ||--o{ savings_deposit : "contract_id"
    finance_sync |o--o{ savings_deposit : "sync_id"
    bank_transaction |o--o{ savings_deposit : "bank_transaction_id"
    savings_deposit |o--o{ savings_deposit : "reversal_of_id"
    savings_contract {
        bigint id PK
        bigint user_id FK
        bigint payment_account_id FK
        bigint sync_id FK
        bigint applied_terms_id FK
        varchar institution_code
        varchar source_account_key
        varchar product_name
        varchar product_type
        varchar accumulation_type
        date maturity_date
        bigint balance
        bigint withdrawable_amount
        timestamptz balance_as_of
        numeric applied_base_rate
        numeric reported_offered_rate
        bigint reported_commit_amount
        bigint reported_monthly_amount
        bigint required_monthly_amount
        bigint planned_monthly_amount
        numeric tax_rate
        varchar status
    }
    savings_benefit_progress {
        bigint id PK
        bigint contract_id FK
        bigint benefit_id FK
        date recognition_start_date
        date recognition_end_date
        date deadline
        date assessment_date
        bigint recognized_amount
        integer recognized_count
        varchar status
        jsonb evidence_json
        timestamptz evaluated_at
        varchar source_type
    }
    savings_deposit {
        bigint id PK
        bigint contract_id FK
        bigint sync_id FK
        varchar source_row_key
        varchar external_txn_id
        bigint bank_transaction_id FK
        date transaction_date
        timestamptz transaction_at
        varchar transaction_type
        bigint amount
        bigint balance_after
        integer paid_in_count
        varchar transfer_method
        varchar status
        bigint reversal_of_id FK
    }
```

## E. 대출

```mermaid
erDiagram
    users ||--o{ loan : "user_id"
    bank_account |o--o{ loan : "repay_account_id"
    finance_sync |o--o{ loan : "sync_id"
    product_terms |o--o{ loan : "applied_terms_id"
    loan ||--o{ loan_schedule : "loan_id"
    loan ||--o{ loan_repayment : "loan_id"
    loan_schedule |o--o{ loan_repayment : "schedule_id"
    finance_sync |o--o{ loan_repayment : "sync_id"
    bank_transaction |o--o{ loan_repayment : "bank_transaction_id"
    loan_repayment |o--o{ loan_repayment : "reversal_of_id"
    loan ||--o{ loan_repayment_quote : "loan_id"
    loan {
        bigint id PK
        bigint user_id FK
        bigint repay_account_id FK
        bigint sync_id FK
        bigint applied_terms_id FK
        varchar institution_code
        varchar source_account_key
        varchar product_name
        date original_loan_date
        bigint original_loan_amount
        date fee_rate_reference_date
        date maturity_date
        bigint reported_loan_balance
        timestamptz balance_as_of
        numeric interest_rate
        varchar interest_rate_type
        date next_interest_repay_date
        bigint overdue_amount
        numeric prepayment_fee_rate
        date fee_exempt_date
        bigint exemption_remaining_amount
        date next_exemption_date
        varchar exemption_rule_status
        varchar status
    }
    loan_schedule {
        bigint id PK
        bigint loan_id FK
        integer installment_no
        date due_date
        bigint principal_due
        bigint interest_due
        bigint other_due
        varchar status
        varchar source_type
        timestamptz as_of
    }
    loan_repayment {
        bigint id PK
        bigint loan_id FK
        bigint schedule_id FK
        bigint sync_id FK
        varchar source_row_key
        varchar external_txn_id
        bigint bank_transaction_id FK
        date trans_date
        timestamptz trans_at
        varchar transaction_type
        bigint amount
        bigint principal_amount
        bigint interest_amount
        bigint refunded_interest_amount
        bigint prepayment_fee_amount
        bigint exempt_principal_amount
        bigint balance_after
        jsonb interest_details
        varchar status
        bigint reversal_of_id FK
    }
    loan_repayment_quote {
        bigint id PK
        bigint loan_id FK
        varchar quote_key
        date execution_date
        bigint principal_amount
        bigint prepayment_fee_amount
        bigint accrued_interest_amount
        bigint settlement_interest_amount
        bigint other_settlement_amount
        bigint total_debit_amount
        date comparison_end_date
        bigint comparison_interest_amount
        timestamptz quote_as_of
        timestamptz quote_valid_until
        varchar quote_source
        varchar verification_status
        jsonb assumptions_json
    }
```

## F. 카드

```mermaid
erDiagram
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
    card {
        bigint id PK
        bigint user_id FK
        bigint sync_id FK
        varchar institution_code
        varchar source_card_key
        varchar card_number_masked
        varchar card_name
        varchar card_type
        varchar raw_card_status
        bigint settlement_account_id FK
        bigint check_account_id FK
        integer payment_day_of_month
        integer billing_cutoff_day
        boolean is_dormant
        boolean is_valid
        boolean third_party_payment_account
        boolean overdue_flag
        boolean excluded_credit_features
    }
    card_bill {
        bigint id PK
        bigint user_id FK
        bigint sync_id FK
        varchar institution_code
        varchar source_bill_key
        varchar external_seqno
        bigint settlement_account_id FK
        char bill_month
        integer payment_day_of_month
        date payment_due_date
        date period_start
        date period_end
        bigint confirmed_amount
        bigint estimated_amount
        bigint principal_amount
        bigint fee_amount
        bigint paid_amount
        bigint unpaid_amount
        varchar status
        timestamptz as_of
    }
    card_usage {
        bigint id PK
        bigint card_id FK
        bigint sync_id FK
        varchar source_row_key
        varchar external_txn_id
        varchar dedup_status
        date approval_date
        timestamptz approval_at
        date canceled_date
        timestamptz canceled_at
        bigint amount
        varchar raw_sales_type
        varchar status
        integer installment_count
        varchar category
        varchar classification_status
        boolean consumption_included
        bigint reversal_of_id FK
    }
    card_bill_line {
        bigint id PK
        bigint bill_id FK
        bigint card_id FK
        bigint card_usage_id FK
        varchar source_row_key
        varchar external_txn_id
        date used_date
        timestamptz used_at
        bigint reported_paid_amount
        bigint credit_fee_amount
        bigint billed_principal_amount
        bigint billed_total_amount
        varchar product_type_code
        integer installment_total
        integer installment_current
        bigint remaining_principal
        varchar match_status
        boolean excluded_from_strategy
    }
```

## G. 증권

```mermaid
erDiagram
    users ||--o{ securities_account : "user_id"
    finance_sync |o--o{ securities_account : "sync_id"
    bank_account |o--o{ securities_account : "linked_bank_account_id"
    securities_account ||--o{ securities_holding : "account_id"
    finance_sync ||--o{ securities_holding : "sync_id"
    product_terms |o--o{ securities_holding : "applied_terms_id"
    securities_account ||--o{ securities_transaction : "account_id"
    finance_sync ||--o{ securities_transaction : "sync_id"
    bank_transaction |o--o{ securities_transaction : "bank_transaction_id"
    securities_account {
        bigint id PK
        bigint user_id FK
        bigint sync_id FK
        varchar institution_code
        varchar source_account_key
        varchar account_type
        boolean is_cma
        boolean is_account_link
        bigint linked_bank_account_id FK
        bigint cash_balance
        bigint withdrawable_amount
        bigint credit_loan_amount
        bigint mortgage_amount
        date base_date
        timestamptz valuation_at
        char currency_code
    }
    securities_holding {
        bigint id PK
        bigint account_id FK
        bigint sync_id FK
        bigint applied_terms_id FK
        varchar source_holding_key
        varchar product_code
        varchar product_name
        varchar product_type
        bigint acquisition_amount
        bigint valuation_amount
        date base_date
        varchar asset_class
    }
    securities_transaction {
        bigint id PK
        bigint account_id FK
        bigint sync_id FK
        varchar source_row_key
        varchar external_txn_id
        bigint bank_transaction_id FK
        varchar product_code
        date trans_date
        timestamptz trans_at
        varchar trans_type
        varchar trans_type_detail
        numeric quantity
        varchar quantity_unit
        numeric unit_price
        bigint amount
        bigint settlement_amount
        bigint balance_after
        varchar status
    }
```

## H. 예정 지출·중복 매칭

```mermaid
erDiagram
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
    planned_cashflow {
        bigint id PK
        bigint user_id FK
        bigint payment_account_id FK
        bigint expense_schedule_id FK
        bigint auto_transfer_id FK
        bigint loan_schedule_id FK
        bigint card_bill_id FK
        bigint savings_contract_id FK
        varchar source_kind
        varchar occurrence_key
        date scheduled_date
        date expected_processing_date
        timestamptz processed_at
        timestamptz change_deadline
        bigint amount
        varchar status
        varchar certainty
        varchar source_type
        bigint matched_transaction_id FK
        varchar retry_status
    }
    transaction_match {
        bigint id PK
        bigint bank_transaction_id FK
        bigint other_bank_transaction_id FK
        bigint card_usage_id FK
        bigint card_bill_id FK
        bigint loan_repayment_id FK
        bigint savings_deposit_id FK
        bigint securities_transaction_id FK
        bigint planned_cashflow_id FK
        varchar match_type
        bigint matched_amount
        varchar match_status
        timestamptz matched_at
    }
```

## I. 분석·확정·실행

```mermaid
erDiagram
    users ||--o{ allocation_plan : "user_id"
    bank_transaction ||--o| allocation_plan : "deposit_txn_id"
    analysis_run |o--o| allocation_plan : "confirmed_run_id"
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
    allocation_plan {
        bigint id PK
        bigint user_id FK
        bigint deposit_txn_id FK
        bigint deposit_amount
        bigint principal_amount
        date this_payday
        date next_payday
        varchar status
        bigint confirmed_run_id FK
        jsonb initial_proposal_json
        timestamptz confirmed_at
        timestamptz created_at
        timestamptz updated_at
        integer lock_version
    }
    analysis_run {
        bigint id PK
        bigint plan_id FK
        integer revision
        varchar mode
        bigint parent_run_id FK
        timestamptz data_as_of
        date comparison_end_date
        jsonb input_snapshot_json
        jsonb user_edit_json
        varchar prompt_version
        varchar architecture
        varchar status
        varchar validation_status
        boolean is_current
        timestamptz created_at
        timestamptz completed_at
    }
    ai_analysis {
        bigint id PK
        bigint run_id FK
        varchar agent_type
        integer attempt_no
        varchar model_name
        varchar status
        jsonb result_json
        varchar error_code
        text one_line_reason
        timestamptz created_at
    }
    ai_question {
        bigint id PK
        bigint run_id FK
        bigint plan_id FK
        varchar asked_by
        varchar question_key
        text question_text
        jsonb answer_json
        varchar status
        timestamptz asked_at
        timestamptz answered_at
    }
    allocation_item {
        bigint id PK
        bigint plan_id FK
        bigint payment_account_id FK
        bigint planned_cashflow_id FK
        bigint loan_id FK
        bigint savings_contract_id FK
        bigint securities_account_id FK
        bigint quote_id FK
        varchar category
        varchar purpose
        bigint planned_amount
        bigint reserved_amount
        bigint released_amount
        varchar execution_timing
        date scheduled_date
        varchar status
        text reason
        varchar effect_status
        timestamptz created_at
    }
    allocation_execution {
        bigint id PK
        bigint item_id FK
        varchar execution_kind
        bigint recheck_run_id FK
        bigint quote_id FK
        varchar idempotency_key
        bigint requested_amount
        bigint available_amount_at_check
        bigint executed_amount
        bigint principal_amount
        bigint fee_amount
        bigint settlement_interest_amount
        bigint other_settlement_amount
        varchar status
        bigint mock_transaction_id FK
        varchar mock_result_key
        timestamptz approved_at
        timestamptz checked_at
        timestamptz executed_at
        varchar failure_code
    }
```
