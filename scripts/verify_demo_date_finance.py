"""Independently calculate money from persisted, isolated dated synthetic data.

No generator imports, no production connection, no changes. Reviewer-confirmed
loan figures and independent Decimal arithmetic; deposit interest is a separate
provisional calculation, not an official quote or team-approved oracle.
"""
import datetime as dt
from decimal import Decimal, ROUND_HALF_UP, ROUND_DOWN
import os
import subprocess
import sys

EXPECTED = {
    "2026-12-06": (4922, 986, 48698, 52594),
    "2026-12-07": (4916, 863, 48842, 52749),
    "2026-12-08": (4909, 740, 48842, 52749),
    "2026-12-09": (4909, 740, 48780, 52683),
    "2026-12-10": (4909, 740, 48821, 52727),
}
DAY = sys.argv[1] if len(sys.argv) == 2 else ""
if DAY not in EXPECTED:
    raise SystemExit("approved review date required")
if os.getenv("PGDATABASE") != "payday_seed_review" or os.getenv("PGHOST") not in ("127.0.0.1", "localhost"):
    raise SystemExit("isolated review database required")
if any(os.getenv(x) for x in ("PGSERVICE", "PGSERVICEFILE", "PGHOSTADDR")):
    raise SystemExit("explicit review target required")

def query(sql):
    return subprocess.check_output(
        ["psql", "-X", "-w", "-At", "-F", "|", "-v", "ON_ERROR_STOP=1",
         "-c", sql], encoding="utf-8").strip().splitlines()

def single(sql):
    result = query(sql)
    if len(result) != 1:
        raise AssertionError("expected one persisted row")
    return result[0].split("|")

assert single("SELECT current_database(), current_setting('server_version_num')::int / 10000") == ["payday_seed_review", "17"]
today = dt.date.fromisoformat(DAY)
loan = single("""
SELECT l.fee_rate_reference_date,l.next_exemption_date,l.prepayment_fee_rate,l.interest_rate,
       q.principal_amount,q.prepayment_fee_amount,q.total_debit_amount,q.execution_date
FROM loan l JOIN loan_repayment_quote q ON q.loan_id=l.id
WHERE l.source_account_key='P01-L001' AND q.quote_key='Q001'
""")
start, reset = map(dt.date.fromisoformat, loan[:2])
end = start.replace(year=start.year+3)
principal = Decimal(loan[4])
fee = (principal*Decimal(loan[2])*Decimal((end-today).days)/Decimal((end-start).days)).quantize(Decimal(1),rounding=ROUND_HALF_UP)
wait = (principal*Decimal(loan[3])*Decimal((reset-today).days)/Decimal(365)).quantize(Decimal(1),rounding=ROUND_HALF_UP)
assert dt.date.fromisoformat(loan[7]) == today
assert (fee,wait) == EXPECTED[DAY][:2]
assert fee == Decimal(loan[5]) and principal+fee == Decimal(loan[6])
later = single("""
SELECT q.execution_date,q.principal_amount,q.prepayment_fee_amount,q.total_debit_amount
FROM loan_repayment_quote q JOIN loan l ON l.id=q.loan_id
WHERE l.source_account_key='P01-L001' AND q.quote_key='Q002'
""")
assert later == [reset.isoformat(),"1000000","0","1000000"]
won = single("""
SELECT maturity_date,applied_base_rate,monthly_deposit_limit
FROM savings_contract WHERE source_account_key='P01-S-WON'
""")
won_days = (dt.date.fromisoformat(won[0])-today).days
won_interest = (Decimal(200000)*Decimal(won[1])*won_days/365).quantize(Decimal(1),rounding=ROUND_DOWN)
expected_won = (166, 2910) if DAY == "2026-12-06" else (168, 2945)
assert (won_days, won_interest) == expected_won
free = single("""
SELECT s.maturity_date,s.applied_base_rate
FROM savings_contract s WHERE s.source_account_key='P01-S-FREE'
""")
# Source statuses vary; use actual paid dates and amounts, no generated report.
deposits = query("""
SELECT d.transaction_date,d.amount FROM savings_deposit d JOIN savings_contract s ON s.id=d.contract_id
WHERE s.source_account_key='P01-S-FREE' ORDER BY d.transaction_date,d.id
""")
planned = single("""
SELECT f.expected_processing_date,f.amount FROM planned_cashflow f
JOIN savings_contract s ON s.id=f.savings_contract_id
WHERE s.source_account_key='P01-S-FREE' AND f.source_kind='AUTO_TRANSFER' AND f.status='SCHEDULED'
""")
assert len(deposits)==11 and Decimal(planned[1])==300000
maturity=dt.date.fromisoformat(free[0])
weighted=Decimal(0)
for entry in [x.split("|") for x in deposits]+[planned]:
    paid=dt.date.fromisoformat(entry[0])
    assert paid < maturity
    weighted += Decimal(entry[1])*Decimal((maturity-paid).days)
base = (weighted*Decimal(free[1])/365).quantize(Decimal(1),rounding=ROUND_DOWN)
bonus = (weighted*(Decimal(free[1])+Decimal("0.002"))/365).quantize(Decimal(1),rounding=ROUND_DOWN)
assert (base,bonus)==EXPECTED[DAY][2:]
print(f"{DAY}: immediate fee={fee}, waiting interest={wait}, WON 200000 interest={won_interest}, FREE base={base}, conditional bonus included={bonus}")
