-- Read-only verification for PR #60 v1.1 clean local review database.
\set ON_ERROR_STOP on
BEGIN READ ONLY;
DO $guard$ BEGIN IF current_database() <> 'payday_seed_review' THEN RAISE EXCEPTION 'Use payday_seed_review only'; END IF; END $guard$;
WITH counts AS (
SELECT 'auto_transfer' AS table_name, 2::bigint AS expected, COUNT(*) AS actual FROM public.auto_transfer
UNION ALL
SELECT 'bank_account' AS table_name, 6::bigint AS expected, COUNT(*) AS actual FROM public.bank_account
UNION ALL
SELECT 'bank_transaction' AS table_name, 106::bigint AS expected, COUNT(*) AS actual FROM public.bank_transaction
UNION ALL
SELECT 'card' AS table_name, 5::bigint AS expected, COUNT(*) AS actual FROM public.card
UNION ALL
SELECT 'card_bill' AS table_name, 16::bigint AS expected, COUNT(*) AS actual FROM public.card_bill
UNION ALL
SELECT 'card_bill_line' AS table_name, 48::bigint AS expected, COUNT(*) AS actual FROM public.card_bill_line
UNION ALL
SELECT 'card_usage' AS table_name, 64::bigint AS expected, COUNT(*) AS actual FROM public.card_usage
UNION ALL
SELECT 'expense_schedule' AS table_name, 15::bigint AS expected, COUNT(*) AS actual FROM public.expense_schedule
UNION ALL
SELECT 'finance_sync' AS table_name, 75::bigint AS expected, COUNT(*) AS actual FROM public.finance_sync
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
SELECT 'payday_setting' AS table_name, 5::bigint AS expected, COUNT(*) AS actual FROM public.payday_setting
UNION ALL
SELECT 'planned_cashflow' AS table_name, 23::bigint AS expected, COUNT(*) AS actual FROM public.planned_cashflow
UNION ALL
SELECT 'product_code' AS table_name, 8::bigint AS expected, COUNT(*) AS actual FROM public.product_code
UNION ALL
SELECT 'product_rate_option' AS table_name, 2::bigint AS expected, COUNT(*) AS actual FROM public.product_rate_option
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
SELECT 'securities_account' AS table_name, 1::bigint AS expected, COUNT(*) AS actual FROM public.securities_account
UNION ALL
SELECT 'securities_holding' AS table_name, 2::bigint AS expected, COUNT(*) AS actual FROM public.securities_holding
UNION ALL
SELECT 'securities_transaction' AS table_name, 1::bigint AS expected, COUNT(*) AS actual FROM public.securities_transaction
UNION ALL
SELECT 'transaction_match' AS table_name, 33::bigint AS expected, COUNT(*) AS actual FROM public.transaction_match
UNION ALL
SELECT 'users' AS table_name, 5::bigint AS expected, COUNT(*) AS actual FROM public.users
)
SELECT table_name, expected, actual, CASE WHEN expected=actual THEN 'PASS' ELSE 'FAIL' END AS result FROM counts ORDER BY table_name;
SELECT COUNT(*) AS synthetic_customers FROM public.users WHERE email IN ('p01@example.invalid','p02@example.invalid','p03@example.invalid','p04@example.invalid','p05@example.invalid');
SELECT a.source_account_key, a.balance, a.withdrawable_amount FROM public.bank_account a JOIN public.users u ON u.id=a.user_id WHERE u.email='p01@example.invalid' ORDER BY a.source_account_key;
SELECT q.quote_key,q.execution_date,q.principal_amount,q.prepayment_fee_amount,q.total_debit_amount,q.quote_valid_until FROM public.loan_repayment_quote q JOIN public.loan l ON l.id=q.loan_id JOIN public.users u ON u.id=l.user_id WHERE u.email='p01@example.invalid' ORDER BY q.quote_key;
COMMIT;
-- Check all 28 result rows are PASS, synthetic_customers=5; P01 balances 3450000/5350000; Q001/Q002/Q003. This is not a JPA or LLM test.
