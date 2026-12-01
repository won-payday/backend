"""Project #60's original v2.1 review SQL onto the latest v2.1 schema.
Only the two removed target ratio columns/values are omitted. No source/financial
values or independent expectations are rewritten. Output is stdout for an isolated DB.
"""
import pathlib
import re
import sys

source = pathlib.Path("docs/seed/v2.1/customer/seed_customers.sql")
column_list = "payday_shift_rule, target_stable_ratio, target_risk_ratio, updated_at"
value_pattern = re.compile(
    r"('(?:PREVIOUS_BUSINESS_DAY|NEXT_BUSINESS_DAY|CALENDAR_DAY|UNKNOWN)'), "
    r"(?:NULL|\d+(?:\.\d+)?), (?:NULL|\d+(?:\.\d+)?), ('[^']+')\) RETURNING id\)"
)
count = 0
result = []
for line in source.read_text(encoding="utf-8").splitlines(keepends=True):
    if "INSERT INTO payday_setting (" in line:
        if line.count(column_list) != 1:
            raise SystemExit("Unexpected payday_setting columns; review source before projection")
        line = line.replace(column_list, "payday_shift_rule, updated_at", 1)
        line, replaced = value_pattern.subn(r"\1, \2) RETURNING id)", line)
        if replaced != 1:
            raise SystemExit("Unexpected payday_setting values; review source before projection")
        count += 1
    result.append(line)
output = "".join(result)
if count != 5 or "target_stable_ratio" in output or "target_risk_ratio" in output:
    raise SystemExit("Projection did not match the five original settings")
sys.stdout.write(output)
