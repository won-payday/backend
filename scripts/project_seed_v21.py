"""원본 Seed SQL을 최신 v2.1 검토용 스키마와 조회 근거로 투영한다.
원본 SQL과 금융 금액·날짜·독립 기대값은 보존한다.
폐기된 목표 비중 두 컬럼과 합성 적금 이력의 조회 근거만 정합화한다.
"""
import json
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


def replace_once(value, old, new):
    if value.count(old) != 1:
        raise SystemExit("원본 형식이 바뀌었습니다. 투영 규칙을 다시 검토하세요.")
    return value.replace(old, new, 1)


count = 0
sync_count = dict.fromkeys(history_specs, 0)
moved = {key: set() for key in history_specs}
result = []
for line in source.read_text(encoding="utf-8").splitlines(keepends=True):
    if "INSERT INTO payday_setting (" in line:
        line = replace_once(line, column_list, "payday_shift_rule, updated_at")
        line, replaced = value_pattern.subn(r"\1, \2) RETURNING id)", line)
        if replaced != 1:
            raise SystemExit("payday_setting의 값이 예상 형식과 다릅니다.")
        count += 1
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
            line, "count(*) FROM payday_seed_ids) <> 498",
            "count(*) FROM payday_seed_ids) <> 501",
        )
    result.append(line)

output = "".join(result)
if count != 5 or "target_stable_ratio" in output or "target_risk_ratio" in output:
    raise SystemExit("기존 설정 5건의 목표 비중 컬럼 투영 결과가 일치하지 않습니다.")

# 최신 JSON의 조회 근거, 납입 참조 및 결과 건수가 SQL 투영과 일치하는지 확인한다.
tables = json.loads(fixture.read_text(encoding="utf-8"))["tables"]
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

sys.stdout.write("-- GENERATED by scripts/project_seed_v21.py from seed_customers.source.sql; do not edit.\n" + output)
