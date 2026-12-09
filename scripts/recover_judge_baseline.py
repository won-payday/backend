#!/usr/bin/env python3
"""Generate a reviewed, single-owner judge baseline recovery transaction. Never connects to DB."""
import argparse
import hashlib
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / "src/main/resources/mock"
DATE = "2026-12-10"
SOURCE = DATE + "T03:00:00+09:00"
PERSONAS = ("P01", "P02", "P03", "P04")


def literal(value):
    return "'" + value.replace("'", "''") + "'"


def load(persona, root=ROOT):
    directory = root / "signup/judge-precredit"
    manifest = json.loads((directory / "manifest.json").read_bytes())
    if (manifest["format"] != 1 or manifest["approved"] is not True
            or manifest["date"] != DATE or set(manifest["sha256"]) != set(PERSONAS)):
        raise ValueError("unapproved manifest")
    raw = (directory / (persona + ".json")).read_bytes()
    if hashlib.sha256(raw).hexdigest() != manifest["sha256"][persona]:
        raise ValueError("catalog hash mismatch")
    catalog = json.loads(raw)
    if (catalog["approved"] is not False or catalog["date"] != DATE
            or catalog["sourceAsOf"] != SOURCE
            or catalog["version"] != f"2026-12-demo-date-{DATE}-pre-credit-{persona.lower()}"):
        raise ValueError("catalog mismatch")
    sources = []
    for filename in ("student-pending-deposits.json", "pending-deposits.json", "judge-pending-deposits.json"):
        sources += json.loads((root / "payroll" / filename).read_bytes())["deposits"]
    matching = [p for p in sources if p["date"] == DATE and p["persona"] == persona]
    if len(matching) != 1 or matching[0]["sourceAsOf"] != DATE + "T06:00:00+09:00":
        raise ValueError("payroll source mismatch")
    p = matching[0]
    if (p["accountRef"] != persona + "-B001" or p["company"] != "모의회사 " + persona
            or not re.fullmatch(r"company_v1_[0-9a-f]{64}", p["companyToken"])):
        raise ValueError("payroll identity mismatch")
    return catalog, p


def generate(owner, login, persona, database, register=False, root=ROOT):
    if not isinstance(owner, int) or not 0 < owner < 2**63:
        raise ValueError("invalid owner")
    if not re.fullmatch(r"J9[A-F0-9]{8}", login) or persona not in PERSONAS:
        raise ValueError("invalid judge identity")
    if not re.fullmatch(r"[a-zA-Z0-9_]{1,63}", database):
        raise ValueError("invalid database")
    if not register and database != "payday_seed_review":
        raise ValueError("dry run requires isolated payday_seed_review database")
    catalog, p = load(persona, root)
    prefix = f"SG{owner}-"
    account = literal(prefix + p["accountRef"])
    prior = "ARRAY[" + ",".join(literal(prefix + x) for x in sorted(p["priorSalaryRefs"])) + "]::text[]"
    # Only the repository-pinned approved pack is replayed. No master insertion or updates.
    master = catalog["master"]
    plan = catalog["plans"][persona]
    for line in master:
        if not line.startswith("INSERT INTO pg_temp.signup_seed_ids SELECT ") or not line.endswith(";"):
            raise ValueError("unexpected master statement")
    for line in plan:
        if not line.startswith("WITH inserted AS (INSERT INTO public.") or not line.endswith(";"):
            raise ValueError("unexpected plan statement")
    statements = "\n".join("        " + line.replace("__SIGNUP_OWNER__", str(owner))
                           + "\n        GET DIAGNOSTICS affected=ROW_COUNT;"
                           + "\n        IF affected<>1 THEN RAISE EXCEPTION 'catalog row mismatch'; END IF;"
                           for line in master + plan)
    # Nested exception blocks roll back all staged customer writes, including the restore probe.
    # PL/pgSQL variables retain the staged JSON value; allocated sequence IDs are not reused.
    sql = f"""\\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout='3s';
SET LOCAL statement_timeout='120s';
SET LOCAL standard_conforming_strings=on;
DO $judge_recover$
DECLARE
    owner_id constant bigint := {owner};
    u public.users%ROWTYPE;
    before_state jsonb;
    staged_state jsonb;
    graph_entry record;
    affected bigint;
    v_account_id bigint;
    restored_generation bigint;
    probe_id uuid := gen_random_uuid();
BEGIN
    IF current_database()<>{literal(database)}
       OR pg_is_in_recovery()
       OR (clock_timestamp() AT TIME ZONE 'Asia/Seoul')::date<>DATE '{DATE}'
       OR NOT payday_reset.fences_ready()
       THEN RAISE EXCEPTION 'wrong database, date, primary or fence'; END IF;
    PERFORM payday_reset.lock_owner(owner_id);
    SELECT * INTO STRICT u FROM public.users WHERE id=owner_id;
    IF u.login_id<>{literal(login)} OR u.name<>{literal("심사위원%02d" % (PERSONAS.index(persona)+1))}
       OR u.created_at<TIMESTAMPTZ '{SOURCE}'
       OR u.created_at>=TIMESTAMPTZ '2026-12-11T00:00:00+09:00'
       OR u.password_hash !~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{{53}}$'
       OR EXISTS(SELECT 1 FROM payday_reset.baseline b WHERE b.owner_id=u.id)
       OR (SELECT count(*) FROM public.bank_account b WHERE b.user_id=u.id
           AND b.institution_code='0010001' AND b.source_account_key ~ ('^SG'||u.id||'-P0[1-5]-B001$'))<>1
       OR NOT EXISTS(SELECT 1 FROM public.bank_account b WHERE b.user_id=u.id
           AND b.institution_code='0010001' AND b.source_account_key={account})
       OR NOT EXISTS(SELECT 1 FROM public.product_terms t
           WHERE t.terms_version LIKE '%-PRECREDIT-V1-20261210' AND t.rules_json->>'source'='MOCK_CONTRACT'
             AND (EXISTS(SELECT 1 FROM public.loan l WHERE l.user_id=u.id AND l.applied_terms_id=t.id)
               OR EXISTS(SELECT 1 FROM public.savings_contract s WHERE s.user_id=u.id AND s.applied_terms_id=t.id)))
       THEN RAISE EXCEPTION 'judge identity, source or baseline mismatch'; END IF;
    IF EXISTS(SELECT 1 FROM public.analysis_session a WHERE a.user_id=u.id
        AND (a.status='RUNNING' OR a.work_token IS NOT NULL OR jsonb_path_exists(a.session_data,'$.** ? (@.status == "RUNNING" || @.state == "RUNNING" || @.status == "PENDING" || @.state == "PENDING")')))
       OR EXISTS(SELECT 1 FROM public.allocation_execution e JOIN public.allocation_plan p ON p.id=e.plan_id
          WHERE p.user_id=u.id AND e.status IN ('PENDING','DEFERRED'))
       OR EXISTS(SELECT 1 FROM public.push_delivery d JOIN public.push_device p ON p.id=d.device_id
          WHERE p.user_id=u.id AND d.state IN ('CLAIMED','SENDING','UNKNOWN'))
       THEN RAISE EXCEPTION 'customer work unresolved'; END IF;
    before_state:=payday_reset.snapshot(owner_id);
    PERFORM payday_reset.assert_no_external_references(before_state);
    BEGIN
        UPDATE public.expense_schedule SET origin_cashflow_id=NULL
            WHERE user_id=owner_id AND origin_cashflow_id IS NOT NULL;
        FOR graph_entry IN SELECT * FROM payday_reset.graph() ORDER BY ord DESC LOOP
            EXECUTE format('DELETE FROM public.%I x WHERE %s',graph_entry.table_name,graph_entry.predicate) USING owner_id;
            GET DIAGNOSTICS affected=ROW_COUNT;
            IF affected<>jsonb_array_length(before_state->graph_entry.table_name)
                THEN RAISE EXCEPTION 'stage deletion mismatch'; END IF;
        END LOOP;
        CREATE TEMP TABLE signup_seed_ids(k text PRIMARY KEY,id bigint NOT NULL) ON COMMIT DROP;
        INSERT INTO pg_temp.signup_seed_ids VALUES ({literal(persona)},owner_id);
{statements}
        IF (SELECT count(*) FROM pg_temp.signup_seed_ids)<>{1+len(master)+len(plan)}
            THEN RAISE EXCEPTION 'catalog stage count mismatch'; END IF;
        SELECT b.id INTO STRICT v_account_id FROM public.bank_account b
            WHERE b.user_id=owner_id AND b.institution_code='0010001' AND b.source_account_key={account}
              AND b.balance={int(p["beforeBalanceKrw"])} AND b.withdrawable_amount={int(p["beforeWithdrawableKrw"])}
              AND b.balance_as_of=TIMESTAMPTZ '{SOURCE}';
        IF (SELECT array_agg(t.source_row_key::text ORDER BY t.source_row_key)
            FROM public.bank_transaction t WHERE t.account_id=v_account_id AND t.direction='IN'
              AND t.category='SALARY' AND t.counterparty_token={literal(p["companyToken"])}) IS DISTINCT FROM {prior}
           OR EXISTS(SELECT 1 FROM public.bank_transaction t JOIN public.bank_account b ON b.id=t.account_id
              WHERE b.user_id=owner_id AND (t.trans_date>=DATE '{DATE}'
                 OR t.source_row_key IN ({literal(prefix+p["withheldRef"])},{literal(prefix+p["depositRef"])})))
           OR (SELECT count(*) FROM public.finance_sync f WHERE f.user_id=owner_id AND f.endpoint_code='BANK-004'
                AND f.source_system='MOCK_MYDATA' AND f.scope_key={literal(p["sourceScope"])}
                AND f.data_as_of=TIMESTAMPTZ '{SOURCE}' AND f.requested_at=f.data_as_of
                AND f.result_count={int(p["beforeSourceCount"])} AND f.range_end>=DATE '{DATE}')<>1
           THEN RAISE EXCEPTION 'approved payroll proof mismatch'; END IF;
        UPDATE public.payday_setting s SET company_display_name={literal(p["company"])}, living_account_id=s.salary_account_id
            WHERE s.user_id=owner_id AND s.salary_account_id=v_account_id
              AND s.company_match_token={literal(p["companyToken"])} AND s.payday_day_of_month=10
              AND s.payday_shift_rule='PREVIOUS_BUSINESS_DAY'
              AND s.living_account_id IS NULL AND s.salary_notification_enabled IS NULL;
        GET DIAGNOSTICS affected=ROW_COUNT;
        IF affected<>1 THEN RAISE EXCEPTION 'initial payroll setting mismatch'; END IF;
        staged_state:=payday_reset.snapshot(owner_id);
        IF jsonb_array_length(staged_state->'finance_access_request')<>0
           OR jsonb_array_length(staged_state->'analysis_session')<>0
           OR jsonb_array_length(staged_state->'allocation_plan')<>0
           OR jsonb_array_length(staged_state->'push_device')<>0
           THEN RAISE EXCEPTION 'initial state not pristine'; END IF;
        RAISE SQLSTATE 'PZ248';
    EXCEPTION WHEN SQLSTATE 'PZ248' THEN
        NULL;
    END;
    IF staged_state IS NULL OR payday_reset.snapshot(owner_id) IS DISTINCT FROM before_state
        THEN RAISE EXCEPTION 'staging rollback mismatch'; END IF;
    PERFORM payday_reset.assert_graph(owner_id,staged_state);
    INSERT INTO payday_reset.baseline(owner_id,login_id,user_created_at,business_date,catalog_version,schema_hash,snapshot)
        VALUES(u.id,u.login_id,u.created_at,DATE '{DATE}',{literal(catalog["version"])},
            payday_reset.schema_hash(),staged_state);
    IF payday_reset.eligibility(owner_id,DATE '{DATE}')<>'READY'
        THEN RAISE EXCEPTION 'baseline not eligible'; END IF;
    BEGIN
        restored_generation:=payday_reset.restore_one(owner_id,0,DATE '{DATE}',probe_id);
        IF restored_generation<>1 OR payday_reset.snapshot(owner_id) IS DISTINCT FROM staged_state
            THEN RAISE EXCEPTION 'restore probe mismatch'; END IF;
        RAISE SQLSTATE 'PZ249';
    EXCEPTION WHEN SQLSTATE 'PZ249' THEN
        NULL;
    END;
    IF restored_generation IS DISTINCT FROM 1::bigint
       OR payday_reset.snapshot(owner_id) IS DISTINCT FROM before_state
       OR payday_reset.current_generation(owner_id)<>0
       OR EXISTS(SELECT 1 FROM payday_reset.journal j WHERE j.operation_id=probe_id)
       OR NOT EXISTS(SELECT 1 FROM public.users x WHERE x.id=u.id AND x.login_id=u.login_id
            AND x.created_at=u.created_at AND x.password_hash=u.password_hash)
       THEN RAISE EXCEPTION 'restore rollback or identity mismatch'; END IF;
    RAISE NOTICE 'JUDGE_BASELINE_RECOVERY_VERIFIED';
END
$judge_recover$;
"""
    return sql + ("COMMIT;\n" if register else "ROLLBACK;\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--owner", required=True, type=int)
    parser.add_argument("--login", required=True)
    parser.add_argument("--persona", required=True, choices=PERSONAS)
    parser.add_argument("--database", default="payday_seed_review")
    parser.add_argument("--register", action="store_true")
    parser.add_argument("--confirm", default="")
    args = parser.parse_args()
    if args.register and args.confirm != "BACKUP_AND_FENCE_VERIFIED":
        parser.error("registration requires explicit reviewed backup/fence confirmation")
    if args.register and args.database == "payday_seed_review":
        parser.error("use rollback-only review in isolated DB")
    print(generate(args.owner, args.login, args.persona, args.database, args.register), end="")


if __name__ == "__main__":
    main()
