-- Read-only diagnostic queries; except the explicitly marked overlap report, zero rows is expected.
-- Review DB only. Never run reference DDL against DEV/PRD.
SELECT f.id, f.matched_transaction_id FROM planned_cashflow f
WHERE f.matched_transaction_id IS DISTINCT FROM (
  SELECT CASE WHEN COUNT(*) = 1 AND SUM(m.matched_amount) = f.amount
    THEN MIN(m.bank_transaction_id) ELSE NULL END
  FROM transaction_match m
  WHERE m.planned_cashflow_id=f.id AND m.match_type='SCHEDULE_PAYMENT' AND m.match_status='CONFIRMED'
);
SELECT terms_id, bonus_group_code FROM savings_benefit WHERE bonus_group_code IS NOT NULL
GROUP BY terms_id, bonus_group_code HAVING COUNT(DISTINCT group_bonus_cap)>1;
SELECT terms_id FROM savings_benefit GROUP BY terms_id HAVING COUNT(DISTINCT total_bonus_cap)>1;
SELECT id FROM savings_benefit WHERE group_bonus_cap > total_bonus_cap;
-- Overlap is diagnostic only, not a zero-row invariant: public and contract snapshots may coexist.
-- Compare applicable versions of the same source/contract context before concluding that there is ambiguity.
SELECT a.id AS first_terms_id,b.id AS second_terms_id,a.product_id FROM product_terms a JOIN product_terms b ON a.product_id=b.product_id AND a.id<b.id
WHERE daterange(a.effective_from,a.effective_to,'[]') && daterange(b.effective_from,b.effective_to,'[]');
SELECT i.id FROM allocation_item i LEFT JOIN allocation_item_funding f ON f.item_id=i.id
GROUP BY i.id HAVING i.execution_total_amount IS NOT NULL
AND i.execution_total_amount <> i.planned_amount + COALESCE(SUM(f.amount),0);
SELECT r.id FROM fund_reservation r JOIN allocation_item_funding f ON f.reservation_id=r.id
GROUP BY r.id HAVING SUM(f.amount-f.consumed_amount-f.released_amount)>r.remaining_amount;

-- Current plan totals and active approval/version consistency (zero rows expected).
SELECT p.id FROM allocation_plan p LEFT JOIN allocation_item i ON i.plan_id=p.id AND i.plan_version=p.plan_version
GROUP BY p.id HAVING COALESCE(SUM(i.planned_amount),0) <> p.principal_amount;
SELECT a.id FROM allocation_approval a JOIN allocation_plan p ON p.id=a.plan_id
WHERE a.revoked_at IS NULL AND (a.plan_version<>p.plan_version OR p.confirmed_at IS DISTINCT FROM a.approved_at OR p.status NOT IN ('CONFIRMED','PARTIALLY_EXECUTED','COMPLETED'));
SELECT p.id FROM allocation_plan p WHERE p.status IN ('CONFIRMED','PARTIALLY_EXECUTED','COMPLETED') AND NOT EXISTS (SELECT 1 FROM allocation_approval a WHERE a.plan_id=p.id AND a.plan_version=p.plan_version AND a.revoked_at IS NULL);
SELECT e.id FROM allocation_execution e JOIN allocation_plan p ON p.id=e.plan_id JOIN allocation_approval a ON a.id=e.approval_id WHERE e.status='PENDING' AND (e.plan_version<>p.plan_version OR a.revoked_at IS NOT NULL);
