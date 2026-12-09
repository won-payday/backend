-- 최신 v2.1 참고 스키마 / 합성 검토 DB 전용. 금융 값은 유지하고 조회 근거 3건을 추가한다.
\set ON_ERROR_STOP on
BEGIN READ ONLY;
DO $guard$ BEGIN IF current_database() <> 'payday_seed_review' THEN RAISE EXCEPTION 'Use payday_seed_review only'; END IF; END $guard$;
WITH counts AS (
SELECT 'presentation_ai_ledger' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.presentation_ai_ledger
UNION ALL
SELECT 'allocation_approval' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.allocation_approval
UNION ALL
SELECT 'allocation_execution' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.allocation_execution
UNION ALL
SELECT 'allocation_item' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.allocation_item
UNION ALL
SELECT 'allocation_plan' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.allocation_plan
UNION ALL
SELECT 'analysis_session' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.analysis_session
UNION ALL
SELECT 'auto_transfer' AS table_name, 2::bigint AS expected, COUNT(*) AS actual FROM public.auto_transfer
UNION ALL
SELECT 'bank_account' AS table_name, 6::bigint AS expected, COUNT(*) AS actual FROM public.bank_account
UNION ALL
SELECT 'bank_transaction' AS table_name, 106::bigint AS expected, COUNT(*) AS actual FROM public.bank_transaction
UNION ALL
SELECT 'card' AS table_name, 5::bigint AS expected, COUNT(*) AS actual FROM public.card
UNION ALL
SELECT 'card_bill' AS table_name, 20::bigint AS expected, COUNT(*) AS actual FROM public.card_bill
UNION ALL
SELECT 'card_bill_line' AS table_name, 60::bigint AS expected, COUNT(*) AS actual FROM public.card_bill_line
UNION ALL
SELECT 'card_usage' AS table_name, 80::bigint AS expected, COUNT(*) AS actual FROM public.card_usage
UNION ALL
SELECT 'execution_check' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.execution_check
UNION ALL
SELECT 'expense_schedule' AS table_name, 15::bigint AS expected, COUNT(*) AS actual FROM public.expense_schedule
UNION ALL
SELECT 'finance_access_request' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.finance_access_request
UNION ALL
SELECT 'finance_connection' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.finance_connection
UNION ALL
SELECT 'finance_sync' AS table_name, 78::bigint AS expected, COUNT(*) AS actual FROM public.finance_sync
UNION ALL
SELECT 'financial_product' AS table_name, 5::bigint AS expected, COUNT(*) AS actual FROM public.financial_product
UNION ALL
SELECT 'loan' AS table_name, 2::bigint AS expected, COUNT(*) AS actual FROM public.loan
UNION ALL
SELECT 'loan_repayment' AS table_name, 6::bigint AS expected, COUNT(*) AS actual FROM public.loan_repayment
UNION ALL
SELECT 'loan_repayment_quote' AS table_name, 3::bigint AS expected, COUNT(*) AS actual FROM public.loan_repayment_quote
UNION ALL
SELECT 'loan_schedule' AS table_name, 8::bigint AS expected, COUNT(*) AS actual FROM public.loan_schedule
UNION ALL
SELECT 'push_device' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.push_device
UNION ALL
SELECT 'push_client' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.push_client
UNION ALL
SELECT 'push_delivery' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.push_delivery
UNION ALL
SELECT 'payday_notification' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.payday_notification
UNION ALL
SELECT 'payday_setting' AS table_name, 5::bigint AS expected, COUNT(*) AS actual FROM public.payday_setting
UNION ALL
SELECT 'payroll_event_receipt' AS table_name, 0::bigint AS expected, COUNT(*) AS actual FROM public.payroll_event_receipt
UNION ALL
SELECT 'planned_cashflow' AS table_name, 24::bigint AS expected, COUNT(*) AS actual FROM public.planned_cashflow
UNION ALL
SELECT 'product_code' AS table_name, 8::bigint AS expected, COUNT(*) AS actual FROM public.product_code
UNION ALL
SELECT 'product_rate_option' AS table_name, 2::bigint AS expected, COUNT(*) AS actual FROM public.product_rate_option
UNION ALL
SELECT 'product_score_evidence' AS table_name, 2::bigint AS expected, COUNT(*) AS actual FROM public.product_score_evidence
UNION ALL
SELECT 'product_terms' AS table_name, 9::bigint AS expected, COUNT(*) AS actual FROM public.product_terms
UNION ALL
SELECT 'savings_benefit' AS table_name, 8::bigint AS expected, COUNT(*) AS actual FROM public.savings_benefit
UNION ALL
SELECT 'savings_benefit_progress' AS table_name, 8::bigint AS expected, COUNT(*) AS actual FROM public.savings_benefit_progress
UNION ALL
SELECT 'savings_contract' AS table_name, 4::bigint AS expected, COUNT(*) AS actual FROM public.savings_contract
UNION ALL
SELECT 'savings_deposit' AS table_name, 36::bigint AS expected, COUNT(*) AS actual FROM public.savings_deposit
UNION ALL
SELECT 'securities_account' AS table_name, 5::bigint AS expected, COUNT(*) AS actual FROM public.securities_account
UNION ALL
SELECT 'securities_holding' AS table_name, 2::bigint AS expected, COUNT(*) AS actual FROM public.securities_holding
UNION ALL
SELECT 'securities_transaction' AS table_name, 1::bigint AS expected, COUNT(*) AS actual FROM public.securities_transaction
UNION ALL
SELECT 'transaction_match' AS table_name, 36::bigint AS expected, COUNT(*) AS actual FROM public.transaction_match
UNION ALL
SELECT 'users' AS table_name, 5::bigint AS expected, COUNT(*) AS actual FROM public.users
) SELECT table_name, expected, actual, CASE WHEN expected=actual THEN 'PASS' ELSE 'FAIL' END AS result FROM counts ORDER BY table_name;
DO $verify$
BEGIN
  IF (SELECT COUNT(*) FROM public.presentation_ai_ledger) <> 0 THEN RAISE EXCEPTION 'presentation_ai_ledger: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.allocation_approval) <> 0 THEN RAISE EXCEPTION 'allocation_approval: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.allocation_execution) <> 0 THEN RAISE EXCEPTION 'allocation_execution: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.allocation_item) <> 0 THEN RAISE EXCEPTION 'allocation_item: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.allocation_plan) <> 0 THEN RAISE EXCEPTION 'allocation_plan: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.analysis_session) <> 0 THEN RAISE EXCEPTION 'analysis_session: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.auto_transfer) <> 2 THEN RAISE EXCEPTION 'auto_transfer: expected 2 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.bank_account) <> 6 THEN RAISE EXCEPTION 'bank_account: expected 6 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.bank_transaction) <> 106 THEN RAISE EXCEPTION 'bank_transaction: expected 106 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.card) <> 5 THEN RAISE EXCEPTION 'card: expected 5 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.card_bill) <> 20 THEN RAISE EXCEPTION 'card_bill: expected 20 rows'; END IF;
  -- 기존 시연의 12월 확정 청구 다섯 건만 미납 포함 관계를 명시한다.
  IF (SELECT count(*) FROM card_bill b WHERE b.unpaid_in_confirmed_amount IS NOT NULL) <> 5
     OR (SELECT count(*) FROM card_bill b JOIN users u ON u.id=b.user_id
           JOIN planned_cashflow f ON f.card_bill_id=b.id AND f.user_id=b.user_id
          WHERE b.source_bill_key=u.login_id || '-BILL-202612'
            AND u.login_id IN ('P01','P02','P03','P04','P05')
            AND b.institution_code='MOCK:WOORI_CARD' AND b.status='CONFIRMED'
            AND b.unpaid_in_confirmed_amount IS TRUE AND b.paid_amount=0
            AND b.confirmed_amount=b.unpaid_amount AND b.confirmed_amount=b.principal_amount+b.fee_amount
            AND f.source_kind='CARD' AND f.direction='OUT' AND f.status='SCHEDULED' AND f.certainty='CONFIRMED'
            AND f.payment_account_id=b.settlement_account_id AND f.expected_processing_date=b.payment_due_date
            AND f.amount=b.confirmed_amount) <> 5
  THEN RAISE EXCEPTION 'Demo card bill inclusion mismatch'; END IF;
  IF (SELECT COUNT(*) FROM public.card_bill_line) <> 60 THEN RAISE EXCEPTION 'card_bill_line: expected 60 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.card_usage) <> 80 THEN RAISE EXCEPTION 'card_usage: expected 80 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.execution_check) <> 0 THEN RAISE EXCEPTION 'execution_check: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.expense_schedule) <> 15 THEN RAISE EXCEPTION 'expense_schedule: expected 15 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.finance_access_request) <> 0 THEN RAISE EXCEPTION 'finance_access_request: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.finance_connection) <> 0 THEN RAISE EXCEPTION 'finance_connection: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.finance_sync) <> 78 THEN RAISE EXCEPTION 'finance_sync: expected 78 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.financial_product) <> 5 THEN RAISE EXCEPTION 'financial_product: expected 5 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.loan) <> 2 THEN RAISE EXCEPTION 'loan: expected 2 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.loan_repayment) <> 6 THEN RAISE EXCEPTION 'loan_repayment: expected 6 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.loan_repayment_quote) <> 3 THEN RAISE EXCEPTION 'loan_repayment_quote: expected 3 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.loan_schedule) <> 8 THEN RAISE EXCEPTION 'loan_schedule: expected 8 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.push_device) <> 0 THEN RAISE EXCEPTION 'push_device: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.push_client) <> 0 THEN RAISE EXCEPTION 'push_client: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.push_delivery) <> 0 THEN RAISE EXCEPTION 'push_delivery: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.payday_notification) <> 0 THEN RAISE EXCEPTION 'payday_notification: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.payday_setting) <> 5 THEN RAISE EXCEPTION 'payday_setting: expected 5 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.payroll_event_receipt) <> 0 THEN RAISE EXCEPTION 'payroll_event_receipt: expected 0 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.planned_cashflow) <> 24 THEN RAISE EXCEPTION 'planned_cashflow: expected 24 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.product_code) <> 8 THEN RAISE EXCEPTION 'product_code: expected 8 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.product_rate_option) <> 2 THEN RAISE EXCEPTION 'product_rate_option: expected 2 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.product_score_evidence) <> 2 THEN RAISE EXCEPTION 'product_score_evidence: expected 2 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.product_terms) <> 9 THEN RAISE EXCEPTION 'product_terms: expected 9 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.savings_benefit) <> 8 THEN RAISE EXCEPTION 'savings_benefit: expected 8 rows'; END IF;
  -- 한 모의 약정만 회당 30만원을 명시한다. 공식 상품과 나머지 조건은 미확인 null 유지.
  IF (SELECT count(*) FROM savings_benefit WHERE minimum_eligible_amount IS NOT NULL) <> 1
     OR (SELECT count(*) FROM savings_benefit b JOIN product_terms t ON t.id=b.terms_id
          WHERE t.terms_version='MOCK-CONTRACT-20260105' AND t.rules_json->>'source'='MOCK_CONTRACT'
            AND b.condition_code='AUTO_TRANSFER_11' AND b.minimum_eligible_amount=300000
            AND b.threshold_count=11 AND b.bonus_rate=0.002 AND b.maturity_required IS TRUE
            AND b.verification_status='UNKNOWN' AND b.source_clause LIKE '%시연 전용 모의 가정%') <> 1
  THEN RAISE EXCEPTION 'Synthetic auto-transfer recognition minimum mismatch'; END IF;
  IF (SELECT count(*) FROM savings_contract s JOIN savings_benefit b ON b.terms_id=s.applied_terms_id
          JOIN savings_benefit_progress p ON p.benefit_id=b.id AND p.contract_id=s.id AND p.terms_id=s.applied_terms_id
         WHERE s.source_account_key IN ('P01-S-FREE','P04-S-FREE') AND s.planned_monthly_amount=300000
           AND b.condition_code='AUTO_TRANSFER_11' AND b.minimum_eligible_amount=300000
           AND p.recognized_count=10 AND p.status='CONDITIONAL' AND p.source_type='MOCK') <> 2
  THEN RAISE EXCEPTION 'Synthetic recognition contract/progress mismatch'; END IF;
  IF (SELECT COUNT(*) FROM public.savings_benefit_progress) <> 8 THEN RAISE EXCEPTION 'savings_benefit_progress: expected 8 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.savings_contract) <> 4 THEN RAISE EXCEPTION 'savings_contract: expected 4 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.savings_deposit) <> 36 THEN RAISE EXCEPTION 'savings_deposit: expected 36 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.securities_account) <> 5 THEN RAISE EXCEPTION 'securities_account: expected 5 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.securities_holding) <> 2 THEN RAISE EXCEPTION 'securities_holding: expected 2 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.securities_transaction) <> 1 THEN RAISE EXCEPTION 'securities_transaction: expected 1 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.transaction_match) <> 36 THEN RAISE EXCEPTION 'transaction_match: expected 36 rows'; END IF;
  IF (SELECT COUNT(*) FROM public.users) <> 5 THEN RAISE EXCEPTION 'users: expected 5 rows'; END IF;
  IF (SELECT count(*) FROM users WHERE login_id IN ('P01','P02','P03','P04','P05') AND password_hash='!MOCK_FIXTURE_LOGIN_DISABLED!') <> 5 THEN RAISE EXCEPTION 'Fixture login ids mismatch'; END IF;
  IF to_regclass('public.fund_reservation') IS NOT NULL OR to_regclass('public.allocation_item_funding') IS NOT NULL THEN RAISE EXCEPTION 'Removed funding tables must not exist'; END IF;
  IF EXISTS (SELECT 1 FROM payday_setting WHERE living_account_id IS NOT NULL OR salary_notification_enabled IS NOT NULL) THEN RAISE EXCEPTION 'Unconfirmed customer settings invented'; END IF;
  IF EXISTS (SELECT 1 FROM finance_connection WHERE status='CONNECTED' OR consent_scopes IS NOT NULL OR consent_expires_at IS NOT NULL OR terms_version IS NOT NULL) THEN RAISE EXCEPTION 'Unconfirmed consent invented'; END IF;
  IF (SELECT count(*) FROM securities_holding h JOIN product_score_evidence e ON h.score_evidence_id=e.id WHERE e.internal_score=7-e.official_risk_grade AND h.risk_grade=e.official_risk_grade AND e.policy_version='PAYDAY_SCORE_20261201_REVIEW') <> 2 THEN RAISE EXCEPTION 'Fund score evidence mismatch'; END IF;
  IF EXISTS (SELECT 1 FROM finance_connection) THEN RAISE EXCEPTION 'Demo consent must be completed through onboarding'; END IF;
  IF EXISTS (SELECT 1 FROM savings_contract c JOIN product_terms x ON c.applied_terms_id=x.id WHERE c.product_id IS DISTINCT FROM x.product_id) THEN RAISE EXCEPTION 'savings_contract.applied_terms_id product mismatch'; END IF;
  IF EXISTS (SELECT 1 FROM loan c JOIN product_terms x ON c.applied_terms_id=x.id WHERE c.product_id IS DISTINCT FROM x.product_id) THEN RAISE EXCEPTION 'loan.applied_terms_id product mismatch'; END IF;
  IF EXISTS (SELECT 1 FROM securities_holding c JOIN product_terms x ON c.applied_terms_id=x.id WHERE c.product_id IS DISTINCT FROM x.product_id) THEN RAISE EXCEPTION 'securities_holding.applied_terms_id product mismatch'; END IF;
  IF EXISTS (SELECT 1 FROM securities_holding c JOIN product_score_evidence x ON c.score_evidence_id=x.id WHERE c.product_id IS DISTINCT FROM x.product_id) THEN RAISE EXCEPTION 'securities_holding.score_evidence_id product mismatch'; END IF;
  IF EXISTS (SELECT 1 FROM savings_benefit_progress p JOIN savings_contract c ON c.id=p.contract_id JOIN savings_benefit b ON b.id=p.benefit_id WHERE p.terms_id IS DISTINCT FROM c.applied_terms_id OR p.terms_id IS DISTINCT FROM b.terms_id) THEN RAISE EXCEPTION 'benefit terms mismatch'; END IF;
  IF EXISTS (SELECT 1 FROM savings_deposit d JOIN savings_contract c ON c.id=d.contract_id LEFT JOIN finance_sync s ON s.id=d.sync_id WHERE s.id IS NULL OR s.user_id IS DISTINCT FROM c.user_id OR s.range_start IS NULL OR s.range_end IS NULL OR d.transaction_date NOT BETWEEN s.range_start AND s.range_end) THEN RAISE EXCEPTION 'Savings deposit lookup range or owner mismatch'; END IF;
  IF EXISTS (SELECT 1 FROM finance_sync s WHERE s.endpoint_code='BANK-004' AND s.lookup_status='SUCCESS' AND s.result_count IS DISTINCT FROM ((SELECT count(*) FROM bank_transaction b WHERE b.sync_id=s.id) + (SELECT count(*) FROM savings_deposit d WHERE d.sync_id=s.id))) THEN RAISE EXCEPTION 'BANK-004 lookup result count mismatch'; END IF;
  IF (SELECT count(*) FROM finance_sync WHERE scope_key LIKE '%:MOCK_SAVINGS_HISTORY' AND source_system='MOCK_MYDATA' AND endpoint_code='BANK-004') <> 3 OR (SELECT count(*) FROM savings_deposit d JOIN finance_sync s ON s.id=d.sync_id WHERE s.scope_key LIKE '%:MOCK_SAVINGS_HISTORY') <> 24 THEN RAISE EXCEPTION 'Historical savings lookup coverage mismatch'; END IF;
  IF EXISTS (SELECT 1 FROM finance_sync WHERE lookup_status <> 'SUCCESS' OR all_pages_fetched IS DISTINCT FROM true OR result_count IS NULL) THEN RAISE EXCEPTION 'Normal demo source coverage incomplete'; END IF;
END $verify$;
SELECT u.login_id,a.source_account_key,a.balance,a.withdrawable_amount FROM bank_account a JOIN users u ON u.id=a.user_id WHERE u.login_id='P01' ORDER BY a.source_account_key;
SELECT e.evidence_key,e.official_risk_grade,e.internal_score,e.source_as_of,e.source_url FROM product_score_evidence e ORDER BY e.evidence_key;
COMMIT;
