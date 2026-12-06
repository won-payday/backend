"""원본 Seed SQL을 최신 v2.1 검토용 스키마와 조회 근거로 투영한다.
2026-12-03: 초기 목적성 확보금 2건을 제거한 원본 SQL을 투영한다. 정상 시연 P03 급여 인상 및 P05 카드 원천 보완을 포함한다.
폐기된 목표 비중, 합성 적금 조회 근거, 승인된 합성 카드 청구의 미납 포함 관계를 정합화한다.
"""
import hashlib
import json
import unicodedata
import pathlib
import re
import sys

root = pathlib.Path(__file__).resolve().parents[1]
source = root / "docs/seed/v2.1/customer/seed_customers.source.sql"
fixture = root / "docs/seed/v2.1/customer/customer_seed.json"
column_list = "payday_shift_rule, target_stable_ratio, target_risk_ratio, updated_at"
value_pattern = re.compile(
    r"('(?:PREVIOUS_BUSINESS_DAY|NEXT_BUSINESS_DAY|CALENDAR_DAY|UNKNOWN)'), "
    r"(?:NULL|\d+(?:\.\d+)?), (?:NULL|\d+(?:\.\d+)?), ('[^']+')\) RETURNING id\)"
)

# 기존 합성 납입 이력에서 확인한 날짜 범위, 이동 건수, 기존 BANK-004 결과 건수.
# 실제 기관 호출이 아니라 검토용 조회 근거만 분리한다.
history_specs = {
    "P01-SYNC-BANK-004": ("2026-01-05", "2026-08-10", 12, 51),
    "P02-SYNC-BANK-004": ("2026-05-11", "2026-08-10", 4, 26),
    "P04-SYNC-BANK-004": ("2026-01-05", "2026-08-05", 8, 30),
}


# 12/02 #20 시연 데이터 보완: 기존 확정 청구와 연결 예정 출금에 근거한 네 건만 명시.
# 금액 일치 자체로 임의 고객의 미납 포함 관계를 추론하는 규칙이 아니다.
included_unpaid_bills = {
    "P01-BILL-202612", "P02-BILL-202612", "P03-BILL-202612", "P04-BILL-202612", "P05-BILL-202612",
}


def replace_once(value, old, new):
    if value.count(old) != 1:
        raise SystemExit("원본 형식이 바뀌었습니다. 투영 규칙을 다시 검토하세요.")
    return value.replace(old, new, 1)


# #123: 원래 금융값을 그대로 둔 합성 표시 전용 정보. 원본 SQL은 보존한다.
display_accounts = {f"P0{i}-B001" for i in range(1, 6)}
display_salary_keys = {f"P0{i}-SAL-{d}" for i in range(1, 6)
                       for d in ("20260825", "20260923", "20261023", "20261125")}
# CompanyMatchToken.of의 순서: Java strip → NFKC → Locale.ROOT 소문자 → ASCII \s+ 압축.
# Java Character.isWhitespace의 경계 공백(비분리 공백 제외)을 명시한다.
JAVA_STRIP_WHITESPACE = "\t\n\v\f\r\x1c\x1d\x1e\x1f \u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2008\u2009\u200a\u2028\u2029\u205f\u3000"


def company_name_token(label):
    normalized = unicodedata.normalize("NFKC", label.strip(JAVA_STRIP_WHITESPACE)).lower()
    normalized = re.sub(r"\s+", " ", normalized, flags=re.ASCII)
    return "company_v1_" + hashlib.sha256(normalized.encode("utf-8")).hexdigest()


def company_token(persona):
    return company_name_token(f"모의회사 {persona}")


# Java PayrollRecommendationReaderTest와 동일한 고정 검산 벡터: Seed SQL 투영 시 확인한다.
if any(company_name_token(label) !=
       "company_v1_8d7301af5dc4fac8d0270cd7814ab4b9b621309e64a921a62b6e7afd6dd4a6bb"
       for label in ("모의회사 P01", "  모의회사   Ｐ０１  ", "\t모의회사 \t  p01\n")):
    raise SystemExit("회사 토큰 Java/Python 정규화 검산 불일치")


projected_display_accounts = set()
projected_display_salaries = set()
count = 0
sync_count = dict.fromkeys(history_specs, 0)
moved = {key: set() for key in history_specs}
result = []
projected_bills = set()
for line in source.read_text(encoding="utf-8").splitlines(keepends=True):
    if "INSERT INTO payday_setting (" in line:
        line = replace_once(line, column_list, "payday_shift_rule, updated_at")
        line, replaced = value_pattern.subn(r"\1, \2) RETURNING id)", line)
        if replaced != 1:
            raise SystemExit("payday_setting의 값이 예상 형식과 다릅니다.")
        key = re.search(r"SELECT '(P0[1-5])-SETTING', id FROM inserted;$", line.strip())
        if not key:
            raise SystemExit("합성 설정 식별자 불일치")
        persona = key.group(1)
        line = replace_once(line, f"'MOCK_EMPLOYER_{persona}'", f"'{company_token(persona)}'")
        count += 1
    elif "INSERT INTO bank_account (" in line:
        match = re.search(r"SELECT '(P0[1-5]-B001)', id FROM inserted;$", line.strip())
        if match:
            key = match.group(1)
            if key in projected_display_accounts:
                raise SystemExit("합성 급여계좌 표시 중복")
            mask = "'****4821'" if key == "P01-B001" else "NULL"
            line = replace_once(line, f"'{key}', NULL, '모의 급여 입출금 계좌'",
                                f"'{key}', {mask}, '우리 급여통장'")
            projected_display_accounts.add(key)
    elif "INSERT INTO bank_transaction (" in line:
        match = re.search(r"SELECT '(P0[1-5]-SAL-[0-9]{8})', id FROM inserted;$", line.strip())
        if match:
            key = match.group(1)
            if key not in display_salary_keys or key in projected_display_salaries:
                raise SystemExit("합성 급여처 표시 대상 불일치")
            line = replace_once(line, "'모의 급여', 'SALARY', 'CONFIRMED'",
                                f"'급여: 모의회사 {key[:3]}', 'SALARY', 'CONFIRMED'")
            line = replace_once(line, "cashflow_included) VALUES", "cashflow_included, counterparty_token) VALUES")
            line = replace_once(line, "FALSE, TRUE) RETURNING id)",
                                f"FALSE, TRUE, '{company_token(key[:3])}') RETURNING id)")
            projected_display_salaries.add(key)
    elif "INSERT INTO card_bill (" in line:
        for key in sorted(included_unpaid_bills):
            if f"SELECT '{key}', id FROM inserted;" not in line:
                continue
            if key in projected_bills:
                raise SystemExit("카드 청구 원천 중복")
            line = replace_once(
                line, "unpaid_amount, status, as_of) VALUES",
                "unpaid_amount, status, as_of, unpaid_in_confirmed_amount) VALUES",
            )
            line = replace_once(
                line, "'CONFIRMED', '2026-11-25T12:00:00+09:00') RETURNING id)",
                "'CONFIRMED', '2026-11-25T12:00:00+09:00', TRUE) RETURNING id)",
            )
            projected_bills.add(key)
            break
    elif "INSERT INTO finance_sync (" in line:
        for key, (start, end, n, original_count) in history_specs.items():
            if f"SELECT '{key}', id FROM inserted;" not in line:
                continue
            user = key.split("-")[0]
            original_range = f"'2026-08-25', '2026-11-25', {original_count}, TRUE"
            recent = replace_once(
                line, original_range,
                f"'2026-08-25', '2026-11-25', {original_count - n}, TRUE",
            )
            historical = replace_once(line, original_range, f"'{start}', '{end}', {n}, TRUE")
            historical = replace_once(
                historical, f"'{user}:MOCK_AGGREGATED'", f"'{user}:MOCK_SAVINGS_HISTORY'",
            )
            historical = replace_once(
                historical, f"SELECT '{key}', id FROM inserted;",
                f"SELECT '{key}-HISTORY', id FROM inserted;",
            )
            line = recent + historical
            sync_count[key] += 1
            break
    elif "INSERT INTO savings_deposit (" in line:
        for key, (start, end, n, _) in history_specs.items():
            if f"WHERE k='{key}'" not in line:
                continue
            date = re.search(r", '(\d{4}-\d{2}-\d{2})', '[A-Z_]+',", line)
            logical_id = re.search(r"SELECT '([^']+)', id FROM inserted;", line)
            if not date or not logical_id:
                raise SystemExit("적금 납입 이력의 날짜 또는 식별자를 찾을 수 없습니다.")
            if date.group(1) < "2026-08-25":
                if not start <= date.group(1) <= end or logical_id.group(1) in moved[key]:
                    raise SystemExit("과거 적금 납입 이력이 예상 범위와 다릅니다.")
                line = replace_once(line, f"WHERE k='{key}'", f"WHERE k='{key}-HISTORY'")
                moved[key].add(logical_id.group(1))
            break
    elif "Seed count mismatch" in line:
        line = replace_once(
            line, "count(*) FROM payday_seed_ids) <> 534",
            "count(*) FROM payday_seed_ids) <> 537",
        )
    result.append(line)

output = "".join(result)
if count != 5 or "target_stable_ratio" in output or "target_risk_ratio" in output:
    raise SystemExit("기존 설정 5건의 목표 비중 컬럼 투영 결과가 일치하지 않습니다.")

# 최신 JSON의 조회 근거, 납입 참조 및 결과 건수가 SQL 투영과 일치하는지 확인한다.
tables = json.loads(fixture.read_text(encoding="utf-8"))["tables"]
if projected_display_accounts != display_accounts or projected_display_salaries != display_salary_keys:
    raise SystemExit("합성 계좌/급여처 표시 SQL 투영 대상 불일치")
for row in tables["bank_account"]:
    if row["_key"] in display_accounts:
        expected_mask = "****4821" if row["_key"] == "P01-B001" else None
        if row["product_name"] != "우리 급여통장" or row["account_number_masked"] != expected_mask:
            raise SystemExit("합성 계좌 표시 JSON/SQL 불일치")
for row in tables["bank_transaction"]:
    if row["_key"] in display_salary_keys:
        if (row["category"] != "SALARY" or row["memo_masked"] != f"급여: 모의회사 {row['_key'][:3]}"
                or row["counterparty_token"] != company_token(row["_key"][:3])):
            raise SystemExit("합성 급여처 표시 JSON/SQL 불일치")
for row in tables["payday_setting"]:
    if row["company_match_token"] != company_token(row["_key"][:3]):
        raise SystemExit("합성 급여 설정 회사 토큰 JSON/SQL 불일치")
if projected_bills != included_unpaid_bills:
    raise SystemExit("카드 청구 SQL 투영 대상 불일치")
bills = {row["_key"]: row for row in tables["card_bill"]}
if {key for key, row in bills.items() if row.get("unpaid_in_confirmed_amount") is not None} != included_unpaid_bills:
    raise SystemExit("미납 포함 관계 명시 대상 불일치")
for key in sorted(included_unpaid_bills):
    bill = bills[key]
    linked = [row for row in tables["planned_cashflow"] if row.get("card_bill_id") == key]
    if len(linked) != 1:
        raise SystemExit("카드 청구 예정 출금 연결 불일치")
    flow = linked[0]
    if (bill.get("unpaid_in_confirmed_amount") is not True
            or bill["status"] != "CONFIRMED" or bill["paid_amount"] != 0
            or bill["unpaid_amount"] != bill["confirmed_amount"]
            or bill["principal_amount"] + bill["fee_amount"] != bill["confirmed_amount"]
            or flow["amount"] != bill["confirmed_amount"]
            or flow["user_id"] != bill["user_id"]
            or flow["payment_account_id"] != bill["settlement_account_id"]
            or flow["expected_processing_date"] != bill["payment_due_date"]
            or flow["source_kind"] != "CARD" or flow["direction"] != "OUT"
            or flow["status"] != "SCHEDULED" or flow["certainty"] != "CONFIRMED"):
        raise SystemExit("기존 합성 카드 청구·예정 출금 근거 불일치")
# 취소일은 JSON 원천과 원본/생성 SQL이 정확히 일치해야 한다.
canceled_rows = [row for row in tables["card_usage"] if row["_key"].startswith("P05-BILL-")
                 and row["_key"].endswith("-CANCEL")]
if len(canceled_rows) != 4:
    raise SystemExit("P05 취소 원천 건수 불일치")
for row in canceled_rows:
    lines = [line for line in output.splitlines() if f"SELECT '{row['_key']}', id FROM inserted;" in line]
    expected = f"'{row['approval_date']}', '{row['canceled_date']}', {row['amount']}, 'CANCELLED'"
    if (len(lines) != 1 or "approval_date, canceled_date, amount, status" not in lines[0]
            or expected not in lines[0] or row["status"] != "CANCELLED"
            or row["consumption_included"] is not False or not lines[0].endswith(f"SELECT '{row['_key']}', id FROM inserted;")):
        raise SystemExit("P05 취소일 JSON/SQL 불일치")
syncs = {row["_key"]: row for row in tables["finance_sync"]}
deposits = tables["savings_deposit"]
bank_transactions = tables["bank_transaction"]
for key, (start, end, n, original_count) in history_specs.items():
    history_key = f"{key}-HISTORY"
    recent = syncs[key]
    historical = syncs[history_key]
    expected_ids = {row["_key"] for row in deposits if row["sync_id"] == history_key}
    if (sync_count[key] != 1 or len(moved[key]) != n or moved[key] != expected_ids
            or (historical["range_start"], historical["range_end"], historical["result_count"]) != (start, end, n)
            or recent["result_count"] != original_count - n
            or historical["source_system"] != "MOCK_MYDATA"
            or historical["scope_key"] != key.split("-")[0] + ":MOCK_SAVINGS_HISTORY"):
        raise SystemExit("과거 적금 조회 근거의 JSON과 SQL이 일치하지 않습니다.")
for row in deposits:
    sync = syncs[row["sync_id"]]
    if not sync["range_start"] <= row["transaction_date"] <= sync["range_end"]:
        raise SystemExit("적금 납입일이 조회 범위와 일치하지 않습니다.")
for key, sync in syncs.items():
    if sync["endpoint_code"] == "BANK-004" and sync["lookup_status"] == "SUCCESS":
        actual = sum(row["sync_id"] == key for row in deposits + bank_transactions)
        if actual != sync["result_count"]:
            raise SystemExit("BANK-004 조회 결과 건수가 일치하지 않습니다.")

# #109 P01의 변경된 원천·잔액을 포함한 전체 급여계좌 원장 재생 및 생성 SQL과의 일치 검사.
# 독립 금융 기대값을 실행용 Seed/LLM 입력으로 읽지 않는다.
p01_rows = [row for row in bank_transactions if row["account_id"] == "P01-B001"]
opening = json.loads(fixture.read_text(encoding="utf-8"))["bankOpeningBalances"]["P01-B001"]
balance = opening
variable_history = []
for row in p01_rows:
    balance += row["amount"] if row["direction"] == "IN" else -row["amount"]
    if balance < 0 or balance != row["balance_after"]:
        raise SystemExit("P01 급여계좌 거래 잔액 재생 불일치: " + row["_key"])
    if row["_key"] in {"P01-202609-VAR", "P01-202610-VAR", "P01-202611-VAR"}:
        variable_history.append(row["amount"])
    lines = [line for line in output.splitlines() if "INSERT INTO bank_transaction (" in line
             and line.endswith(f"SELECT '{row['_key']}', id FROM inserted;")]
    expected = f"'{row['direction']}', {row['amount']}, {row['balance_after']},"
    if len(lines) != 1 or expected not in lines[0]:
        raise SystemExit("P01 급여계좌 JSON/SQL 금액·잔액 불일치: " + row["_key"])
p01_account = next(row for row in tables["bank_account"] if row["_key"] == "P01-B001")
if (variable_history != [100000, 200000, 300000] or balance != p01_account["balance"]
        or p01_account["withdrawable_amount"] != balance):
    raise SystemExit("P01 시연 관측액 또는 현재 잔액 불일치")

sys.stdout.write("-- GENERATED by scripts/project_seed_v21.py from seed_customers.source.sql; do not edit.\n" + output)
