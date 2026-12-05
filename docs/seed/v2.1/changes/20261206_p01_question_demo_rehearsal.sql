-- #109: prior normal synthetic seed -> P01 question demo proposal.
-- LOCAL review rehearsal ONLY. Always ROLLBACK. Never execute on shared DEV/PRD.
-- For a blank approved DEV use latest initial seed. For already seeded DEV, #70 must
-- independently confirm target, backup/restore, write stop, full old-state and absence
-- of dependent evidence; an approved dedicated application path is separate.
BEGIN;
DO $$
BEGIN
    IF current_database() <> 'payday_seed_review' THEN
        RAISE EXCEPTION 'Local seed review DB only';
    END IF;
END $$;
LOCK TABLE users, bank_account, bank_transaction, finance_connection, finance_access_request,
    analysis_session, allocation_plan, payday_notification, transaction_match IN SHARE ROW EXCLUSIVE MODE;
CREATE TEMP TABLE p01_question_demo_expected (
    source_row_key varchar(128) PRIMARY KEY, trans_date date NOT NULL,
    direction varchar(32) NOT NULL, category varchar(32) NOT NULL,
    old_amount bigint NOT NULL, old_balance bigint NOT NULL,
    new_amount bigint NOT NULL, new_balance bigint NOT NULL
) ON COMMIT DROP;
INSERT INTO p01_question_demo_expected VALUES
    ('P01-SAL-20260825', DATE '2026-08-25', 'IN', 'SALARY', 3200000, 3450000, 3200000, 3450000),
    ('P01-202609-RENT', DATE '2026-08-26', 'OUT', 'FIXED_LIVING', 650000, 2800000, 650000, 2800000),
    ('P01-202609-TEL', DATE '2026-08-27', 'OUT', 'FIXED_LIVING', 100000, 2700000, 100000, 2700000),
    ('P01-202609-VAR', DATE '2026-08-28', 'OUT', 'VARIABLE_INCLUDED', 200000, 2500000, 100000, 2600000),
    ('P01-202609-TRANSFER', DATE '2026-08-31', 'OUT', 'TRANSFER_DUPLICATE', 850000, 1650000, 850000, 1750000),
    ('P01-202609-FREE', DATE '2026-09-07', 'OUT', 'FIXED_SAVING', 300000, 1350000, 300000, 1450000),
    ('P01-202609-WON', DATE '2026-09-10', 'OUT', 'FIXED_SAVING', 300000, 1050000, 300000, 1150000),
    ('P01-202609-LOAN', DATE '2026-09-15', 'OUT', 'FIXED_DEBT', 500000, 550000, 500000, 650000),
    ('P01-202609-CARD', DATE '2026-09-21', 'OUT', 'FIXED_LIVING', 300000, 250000, 300000, 350000),
    ('P01-SAL-20260923', DATE '2026-09-23', 'IN', 'SALARY', 3200000, 3450000, 3200000, 3550000),
    ('P01-202610-RENT', DATE '2026-09-25', 'OUT', 'FIXED_LIVING', 650000, 2800000, 650000, 2900000),
    ('P01-202610-TEL', DATE '2026-09-28', 'OUT', 'FIXED_LIVING', 100000, 2700000, 100000, 2800000),
    ('P01-202610-VAR', DATE '2026-09-29', 'OUT', 'VARIABLE_INCLUDED', 200000, 2500000, 200000, 2600000),
    ('P01-202610-TRANSFER', DATE '2026-09-30', 'OUT', 'TRANSFER_DUPLICATE', 850000, 1650000, 850000, 1750000),
    ('P01-202610-FREE', DATE '2026-10-05', 'OUT', 'FIXED_SAVING', 300000, 1350000, 300000, 1450000),
    ('P01-202610-WON', DATE '2026-10-12', 'OUT', 'FIXED_SAVING', 300000, 1050000, 300000, 1150000),
    ('P01-202610-LOAN', DATE '2026-10-15', 'OUT', 'FIXED_DEBT', 500000, 550000, 500000, 650000),
    ('P01-202610-CARD', DATE '2026-10-20', 'OUT', 'FIXED_LIVING', 300000, 250000, 300000, 350000),
    ('P01-SAL-20261023', DATE '2026-10-23', 'IN', 'SALARY', 3200000, 3450000, 3200000, 3550000),
    ('P01-202611-RENT', DATE '2026-10-26', 'OUT', 'FIXED_LIVING', 650000, 2800000, 650000, 2900000),
    ('P01-202611-TEL', DATE '2026-10-27', 'OUT', 'FIXED_LIVING', 100000, 2700000, 100000, 2800000),
    ('P01-202611-VAR', DATE '2026-10-28', 'OUT', 'VARIABLE_INCLUDED', 200000, 2500000, 300000, 2500000),
    ('P01-202611-TRANSFER', DATE '2026-10-30', 'OUT', 'TRANSFER_DUPLICATE', 850000, 1650000, 850000, 1650000),
    ('P01-202611-FREE', DATE '2026-11-05', 'OUT', 'FIXED_SAVING', 300000, 1350000, 300000, 1350000),
    ('P01-202611-WON', DATE '2026-11-10', 'OUT', 'FIXED_SAVING', 300000, 1050000, 300000, 1050000),
    ('P01-202611-LOAN', DATE '2026-11-16', 'OUT', 'FIXED_DEBT', 500000, 550000, 500000, 550000),
    ('P01-202611-CARD', DATE '2026-11-20', 'OUT', 'FIXED_LIVING', 300000, 250000, 300000, 250000),
    ('P01-SAL-20261125', DATE '2026-11-25', 'IN', 'SALARY', 3200000, 3450000, 3200000, 3450000),
    ('P01-BONUS-20261125', DATE '2026-11-25', 'IN', 'OTHER_INCOME', 100000, 3550000, 100000, 3550000),
    ('P01-EXCLUDED-20261125', DATE '2026-11-25', 'OUT', 'VARIABLE_EXCLUDED', 100000, 3450000, 100000, 3450000);
DO $$
DECLARE
    owner_id bigint;
    account_key bigint;
    updated integer;
BEGIN
    SELECT u.id, a.id INTO STRICT owner_id, account_key
    FROM users u JOIN bank_account a ON a.user_id=u.id
    WHERE u.login_id='P01' AND a.source_account_key='P01-B001'
      AND a.institution_code='0010001' AND a.balance=3450000
      AND a.withdrawable_amount=3450000
      AND a.balance_as_of=TIMESTAMPTZ '2026-11-25 12:00:00+09';
    IF EXISTS (SELECT 1 FROM finance_connection WHERE user_id=owner_id)
        OR EXISTS (SELECT 1 FROM finance_access_request WHERE user_id=owner_id)
        OR EXISTS (SELECT 1 FROM analysis_session WHERE user_id=owner_id)
        OR EXISTS (SELECT 1 FROM allocation_plan WHERE user_id=owner_id)
        OR EXISTS (SELECT 1 FROM payday_notification WHERE user_id=owner_id) THEN
        RAISE EXCEPTION 'P01 has dependent state: stop, no update';
    END IF;
    IF (SELECT count(*) FROM bank_transaction WHERE account_id=account_key) <> 30
        OR (SELECT count(*) FROM p01_question_demo_expected e JOIN bank_transaction t
            ON t.account_id=account_key AND t.source_row_key=e.source_row_key
            AND t.trans_date=e.trans_date AND t.direction=e.direction AND t.category=e.category
            AND t.amount=e.old_amount AND t.balance_after=e.old_balance
            AND t.dedup_status='CONFIRMED' AND t.classification_status='CONFIRMED') <> 30
        OR EXISTS (SELECT 1 FROM bank_transaction t JOIN p01_question_demo_expected e
            ON t.source_row_key=e.source_row_key AND t.account_id=account_key
            JOIN transaction_match m ON m.bank_transaction_id=t.id OR m.other_bank_transaction_id=t.id
            WHERE e.old_amount<>e.new_amount) THEN
        RAISE EXCEPTION 'Original P01 ledger or linked amount mismatch';
    END IF;
    UPDATE bank_transaction t SET amount=e.new_amount, balance_after=e.new_balance
    FROM p01_question_demo_expected e
    WHERE t.account_id=account_key AND t.source_row_key=e.source_row_key
        AND (e.old_amount<>e.new_amount OR e.old_balance<>e.new_balance);
    GET DIAGNOSTICS updated = ROW_COUNT;
    IF updated<>19 OR (SELECT count(*) FROM bank_transaction t JOIN p01_question_demo_expected e
        ON t.account_id=account_key AND t.source_row_key=e.source_row_key
        AND t.amount=e.new_amount AND t.balance_after=e.new_balance)<>30 THEN
        RAISE EXCEPTION 'P01 new ledger mismatch';
    END IF;
    RAISE NOTICE 'Review-only: 19 P01 rows verified; transaction will roll back';
END $$;
ROLLBACK;
