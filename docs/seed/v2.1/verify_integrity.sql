-- Negative tests against the original synthetic v2.1 seed in an isolated database.
-- Expected SQLSTATE: 23514 check violation or 23503 foreign key violation.
-- Never run against shared DEV/PRD. This file is not a migration.
\set ON_ERROR_STOP on
BEGIN;
DO $guard$ BEGIN
  IF current_database() <> 'payday_seed_review' THEN
    RAISE EXCEPTION 'Use an isolated payday_seed_review DB only';
  END IF;
END $guard$;
DO $tests$
DECLARE t record; n bigint;
BEGIN
  FOR t IN SELECT * FROM (VALUES
    ('invalid login id', '23514', $stmt$UPDATE users SET login_id='bad@id' WHERE login_id='P01'$stmt$),
    ('failed sync count', '23514', $stmt$UPDATE finance_sync SET lookup_status='FAILED',result_count=0 WHERE id=(SELECT MIN(id) FROM finance_sync)$stmt$),
    ('mixed planned source', '23514', $stmt$UPDATE planned_cashflow SET source_kind='SAVINGS' WHERE source_kind='AUTO_TRANSFER' AND savings_contract_id IS NOT NULL$stmt$),
    ('estimated inflow', '23514', $stmt$UPDATE planned_cashflow SET direction='IN' WHERE certainty='ESTIMATED'$stmt$),
    ('wrong match target', '23514', $stmt$UPDATE transaction_match SET match_type='DEBIT_CARD' WHERE match_type='CARD_SETTLEMENT'$stmt$),
    ('bad sale status', '23514', $stmt$UPDATE financial_product SET sale_status='ONSALE' WHERE id=(SELECT MIN(id) FROM financial_product)$stmt$),
    ('non-object terms', '23514', $stmt$UPDATE product_terms SET rules_json='[]'::jsonb WHERE id=(SELECT MIN(id) FROM product_terms)$stmt$),
    ('bad disclosure month', '23514', $stmt$UPDATE product_rate_option SET disclosure_month='202613' WHERE id=(SELECT MIN(id) FROM product_rate_option)$stmt$),
    ('wrong contract product', '23503', $stmt$UPDATE savings_contract c SET product_id=(SELECT MIN(p.id) FROM financial_product p WHERE p.id<>c.product_id) WHERE c.id=(SELECT MIN(id) FROM savings_contract)$stmt$),
    ('unknown product with known terms', '23514', $stmt$UPDATE loan SET product_id=NULL WHERE applied_terms_id IS NOT NULL$stmt$),
    ('wrong benefit terms', '23503', $stmt$UPDATE savings_benefit_progress p SET terms_id=(SELECT MIN(t.id) FROM product_terms t WHERE t.id<>p.terms_id) WHERE p.id=(SELECT MIN(id) FROM savings_benefit_progress)$stmt$),
    ('wrong holding score product', '23503', $stmt$UPDATE securities_holding h SET score_evidence_id=(SELECT MIN(e.id) FROM product_score_evidence e WHERE e.product_id<>h.product_id) WHERE h.id=(SELECT MIN(id) FROM securities_holding)$stmt$)
  ) AS tests(name, expected_state, statement_text)
  LOOP
    BEGIN
      EXECUTE t.statement_text;
      GET DIAGNOSTICS n = ROW_COUNT;
      RAISE EXCEPTION 'FAIL: % unexpectedly accepted (% affected rows)', t.name, n;
    EXCEPTION WHEN OTHERS THEN
      IF SQLSTATE <> t.expected_state THEN RAISE; END IF;
      RAISE NOTICE 'PASS: % rejected with %', t.name, SQLSTATE;
    END;
  END LOOP;
END $tests$;
ROLLBACK;
