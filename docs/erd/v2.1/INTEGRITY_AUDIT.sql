-- Read-only diagnostic queries; except the explicitly marked diagnostic reports, zero rows is expected.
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
WITH whole AS (
  SELECT terms_id, MIN(total_bonus_cap) AS cap FROM savings_benefit
  GROUP BY terms_id HAVING COUNT(DISTINCT total_bonus_cap)=1
), groups AS (
  SELECT terms_id, bonus_group_code, MAX(group_bonus_cap) AS cap
  FROM savings_benefit WHERE bonus_group_code IS NOT NULL
  GROUP BY terms_id, bonus_group_code HAVING MAX(group_bonus_cap) IS NOT NULL
)
SELECT g.terms_id,g.bonus_group_code,g.cap AS group_cap,w.cap AS total_cap
FROM groups g JOIN whole w ON w.terms_id=g.terms_id WHERE g.cap>w.cap;
-- Diagnostic only: known group cap, no confirmed total cap; never substitute zero.
SELECT g.terms_id,g.bonus_group_code FROM savings_benefit g
WHERE g.group_bonus_cap IS NOT NULL AND g.bonus_group_code IS NOT NULL
AND NOT EXISTS (SELECT 1 FROM savings_benefit t WHERE t.terms_id=g.terms_id AND t.total_bonus_cap IS NOT NULL)
GROUP BY g.terms_id,g.bonus_group_code;
-- Overlap is diagnostic only, not a zero-row invariant: public and contract snapshots may coexist.
-- Compare applicable versions of the same source/contract context before concluding that there is ambiguity.
SELECT a.id AS first_terms_id,b.id AS second_terms_id,a.product_id FROM product_terms a JOIN product_terms b ON a.product_id=b.product_id AND a.id<b.id
WHERE daterange(a.effective_from,a.effective_to,'[]') && daterange(b.effective_from,b.effective_to,'[]');
SELECT i.id FROM allocation_item i JOIN allocation_plan p ON p.id=i.plan_id AND p.plan_version=i.plan_version LEFT JOIN allocation_item_funding f ON f.item_id=i.id
GROUP BY i.id HAVING i.execution_total_amount IS NOT NULL
AND i.execution_total_amount <> i.planned_amount + COALESCE(SUM(f.amount),0);
SELECT r.id FROM fund_reservation r JOIN allocation_item_funding f ON f.reservation_id=r.id
GROUP BY r.id HAVING SUM(f.amount-f.consumed_amount-f.released_amount)>r.remaining_amount;
SELECT r.id FROM fund_reservation r JOIN allocation_item_funding f ON f.reservation_id=r.id
WHERE r.remaining_amount IS NULL GROUP BY r.id HAVING SUM(f.amount-f.consumed_amount-f.released_amount)>0;

-- Current plan totals and active approval/version consistency (zero rows expected).
SELECT p.id FROM allocation_plan p LEFT JOIN allocation_item i ON i.plan_id=p.id AND i.plan_version=p.plan_version
GROUP BY p.id HAVING COALESCE(SUM(i.planned_amount),0) <> p.principal_amount;
SELECT a.id FROM allocation_approval a JOIN allocation_plan p ON p.id=a.plan_id
WHERE a.revoked_at IS NULL AND (a.plan_version<>p.plan_version OR p.confirmed_at IS DISTINCT FROM a.approved_at OR p.status NOT IN ('CONFIRMED','PARTIALLY_EXECUTED','COMPLETED'));
SELECT p.id FROM allocation_plan p WHERE p.status IN ('CONFIRMED','PARTIALLY_EXECUTED','COMPLETED') AND NOT EXISTS (SELECT 1 FROM allocation_approval a WHERE a.plan_id=p.id AND a.plan_version=p.plan_version AND a.revoked_at IS NULL);
SELECT e.id FROM allocation_execution e JOIN allocation_plan p ON p.id=e.plan_id JOIN allocation_approval a ON a.id=e.approval_id WHERE e.status='PENDING' AND (e.plan_version<>p.plan_version OR a.revoked_at IS NOT NULL);

-- Diagnostic only: expired rows awaiting scheduled cleanup.
SELECT id,expires_at FROM analysis_session WHERE expires_at<=CURRENT_TIMESTAMP;
-- Session ownership and confirmed salary must match.
SELECT s.id FROM analysis_session s JOIN bank_transaction t ON t.id=s.deposit_txn_id JOIN bank_account a ON a.id=t.account_id
WHERE a.user_id<>s.user_id OR t.direction<>'IN' OR t.category<>'SALARY' OR t.classification_status<>'CONFIRMED' OR t.dedup_status<>'CONFIRMED' OR s.principal_amount>t.amount;

-- Diagnostic only: expired effective consent / checks awaiting cleanup.
SELECT id FROM finance_connection WHERE status='CONNECTED' AND consent_expires_at<=CURRENT_TIMESTAMP;
SELECT id FROM execution_check WHERE expires_at<=CURRENT_TIMESTAMP;
-- Zero rows: confirmation must match latest plan and approval.
SELECT x.id FROM execution_check x JOIN allocation_plan p ON p.id=x.plan_id JOIN allocation_approval a ON a.id=x.approval_id WHERE x.plan_version<>p.plan_version OR a.revoked_at IS NOT NULL;
