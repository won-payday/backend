-- v2.1에서는 실행 금지: Q001~Q003은 고객 Seed SQL에 이미 포함되어 있습니다. v1.1 단독 견적 재현 전용입니다.
-- Review DB only. Requires an existing synthetic P01 loan; never creates or edits the loan.
-- psql -v ON_ERROR_STOP=1 -v demo_user_id=<synthetic users.id> -f seed_repayment_quotes.sql
\set ON_ERROR_STOP on
BEGIN;
DO $guard$ BEGIN IF current_database() <> 'payday_seed_review' THEN RAISE EXCEPTION 'Use dedicated payday_seed_review database only'; END IF; END $guard$;
SELECT set_config('payday.seed_user_id', :'demo_user_id', true);
LOCK TABLE loan, loan_repayment_quote IN SHARE ROW EXCLUSIVE MODE;
DO $seed$
DECLARE lid bigint; n integer;
BEGIN
 SELECT count(*), min(id) INTO n,lid FROM loan WHERE user_id=current_setting('payday.seed_user_id')::bigint AND user_id IN (SELECT id FROM users WHERE email='p01@example.invalid' AND password_hash='!MOCK_FIXTURE_LOGIN_DISABLED!') AND source_account_key='P01-L001' AND original_loan_amount=100000000 AND original_loan_date=DATE '2025-12-01' AND remaining_principal=85000000 AND interest_rate=0.045 AND prepayment_fee_rate=0.0073 AND exemption_remaining_amount=0 AND next_exemption_date=DATE '2026-12-01';
 IF n<>1 THEN RAISE EXCEPTION 'Expected one exact synthetic P01 loan; abort'; END IF;
 IF EXISTS (SELECT 1 FROM loan_repayment_quote WHERE loan_id=lid AND quote_key IN ('Q001','Q002','Q003')) THEN
   RAISE EXCEPTION 'Quote keys already exist; inspect existing rows, no overwrite';
 END IF;
 INSERT INTO loan_repayment_quote (loan_id,quote_key,execution_date,principal_amount,prepayment_fee_amount,accrued_interest_amount,settlement_interest_amount,other_settlement_amount,total_debit_amount,comparison_end_date,comparison_interest_amount,quote_as_of,quote_valid_until,quote_source,verification_status,assumptions_json)
 SELECT lid,v.quote_key,v.execution_date::date,v.principal_amount,v.prepayment_fee_amount,v.accrued_interest_amount::bigint,v.settlement_interest_amount,v.other_settlement_amount,v.total_debit_amount,v.comparison_end_date::date,v.comparison_interest_amount::bigint,v.quote_as_of::timestamptz,v.quote_valid_until::timestamptz,v.quote_source,v.verification_status,v.assumptions_json
 FROM (VALUES
('Q001', '2026-11-25', 1000000, 4909, NULL, 0, 0, 1004909, NULL, NULL, '2026-11-25T12:00:00+09:00', '2026-11-25T23:59:59+09:00', 'MOCK_BANK', 'MOCK_CONFIRMED', '{"description":"기존 연구의 4,909원 설명용 근사치를 모의은행 견적 입력값으로 고정; 실제 회차별 은행 견적 아님","test_only":false,"execution_recheck_required":true,"source_ids":["MOCK-SCENARIO-C","Q001"]}'::jsonb),
('Q002', '2026-12-01', 1000000, 0, NULL, 0, 0, 1000000, NULL, NULL, '2026-11-25T12:00:00+09:00', '2026-11-25T23:59:59+09:00', 'MOCK_BANK', 'MOCK_CONFIRMED', '{"description":"12/1 면제 한도 1천만원 갱신 성공 및 별도 정산 0원 가정; 실행일 재조회 필요","test_only":false,"execution_recheck_required":true,"source_ids":["MOCK-SCENARIO-C","Q002"]}'::jsonb),
('Q003', '2026-12-01', 500000, 0, NULL, 0, 0, 500000, NULL, NULL, '2026-11-25T12:00:00+09:00', '2026-11-25T23:59:59+09:00', 'MOCK_BANK', 'MOCK_CONFIRMED', '{"description":"통합 시연 B의 50만원 상환, 동일 갱신·정산 가정","test_only":false,"execution_recheck_required":true,"source_ids":["MOCK-SCENARIO-C","Q003"]}'::jsonb)
 ) AS v(quote_key,execution_date,principal_amount,prepayment_fee_amount,accrued_interest_amount,settlement_interest_amount,other_settlement_amount,total_debit_amount,comparison_end_date,comparison_interest_amount,quote_as_of,quote_valid_until,quote_source,verification_status,assumptions_json);
END $seed$;
COMMIT;
