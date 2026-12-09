"""기존 빈 DEV DB의 명시적 최초 적재 및 격리 검증 도구 (#13).
앱 시작 자동 실행, 전체 초기화, PRD 실행은 지원하지 않는다.
원본 검토 SQL의 금융 데이터는 보존하고 외부 트랜잭션/DB 가드만 투영한다.
상품과 고객 Seed 및 검증을 하나의 트랜잭션으로 처리한다.
"""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
REVIEW_DB = "payday_seed_review"
LOOPBACK_HOSTS = ("127.0.0.1", "localhost", "::1")
MODEL = json.loads((ROOT / "docs/erd/v2.1/schema_model.json").read_text(encoding="utf-8"))
MAPPING = json.loads((ROOT / "docs/erd/v2.1/jpa_mapping.json").read_text(encoding="utf-8"))
TABLES = sorted(MODEL)
if len(TABLES) != 43 or sum(len(v["columns"]) for v in MODEL.values()) != 668:
    raise SystemExit("ERD가 변경되었으므로 초기 적재 도구를 먼저 검토하세요.")


def literal(value):
    return "'" + value.replace("'", "''") + "'"


def names(values):
    return "ARRAY[" + ",".join(literal(v) for v in values) + "]::text[]"


def columns(value):
    return [v.strip() for v in value.split(",")]


def key_columns(key, relation):
    return (f"(SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest({key}) "
            f"WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a "
            f"ON a.attrelid={relation} AND a.attnum=k.num)")


def require(condition, label):
    return f"DO $verify$ BEGIN IF ({condition}) IS NOT TRUE THEN RAISE EXCEPTION {literal(label)}; END IF; END $verify$;"


def dev_identity():
    """인프라가 독립적으로 확인한 대상 식별값. 실제 승인 자체를 대체하지 않는다."""
    system_id = os.getenv("PAYDAY_DEV_SYSTEM_IDENTIFIER", "")
    database_oid = os.getenv("PAYDAY_DEV_DATABASE_OID", "")
    if (not re.fullmatch(r"-?[0-9]{1,19}", system_id)
            or not -(2**63) <= int(system_id) < 2**63 or int(system_id) == 0
            or not re.fullmatch(r"[0-9]{1,10}", database_oid)
            or not 0 < int(database_oid) < 2**32):
        raise SystemExit("인프라가 사전 확인한 DEV 클러스터 식별자와 DB OID가 필요합니다.")
    return str(int(system_id)), str(int(database_oid))


def target(mode, operation=None):
    host = os.getenv("PGHOST", "")
    port = os.getenv("PGPORT", "5432")
    db = os.getenv("PGDATABASE", "")
    user = os.getenv("PGUSER", "")
    if (not re.fullmatch(r"[A-Za-z0-9.:-]+", host)
            or not re.fullmatch(r"[0-9]{1,5}", port) or not 1 <= int(port) <= 65535
            or not re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9_-]{0,62}", db)
            or not re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9_-]{0,62}", user)):
        raise SystemExit("PGHOST, PGPORT, PGDATABASE, PGUSER를 명시하세요. URI/복수 호스트는 허용하지 않습니다.")
    if any(os.getenv(x) for x in ("PGSERVICE", "PGSERVICEFILE", "PGHOSTADDR")):
        raise SystemExit("연결 덮어쓰기는 허용하지 않습니다. 승인된 명시적 접속 설정을 사용하세요.")
    if mode == "review":
        if db != REVIEW_DB or host not in ("127.0.0.1", "localhost"):
            raise SystemExit("review 모드는 로컬 격리 검토 DB만 허용합니다.")
    else:
        if db == REVIEW_DB or re.search(r"prod|prd|production", host + "/" + db, re.I):
            raise SystemExit("DEV 모드는 review DB 및 이름상 운영 대상을 거절합니다.")
        if host not in LOOPBACK_HOSTS and os.getenv("PGSSLMODE") != "verify-full":
            raise SystemExit("원격 DEV는 PGSSLMODE=verify-full 및 승인된 CA가 필요합니다.")
        expected = f"DEV:{host}:{port}/{db}"
        if os.getenv("PAYDAY_DEV_SEED_CONFIRM") != expected:
            raise SystemExit("승인된 기존 DEV 대상을 확인하고 PAYDAY_DEV_SEED_CONFIRM=DEV:<host>:<port>/<db>를 설정하세요.")
        # inventory만 완전한 READ ONLY. 그 외에는 파서 비교용 TEMP DDL을 사용한다.
        # 독립 식별값, TEMP/DDL 승인 및 권한 확인 전에는 연결조차 하지 않는다.
        if operation != "inventory":
            dev_identity()
            if os.getenv("PAYDAY_DEV_DDL_CONFIRM") != f"APPROVED:{expected}":
                raise SystemExit("인프라와 합의된 TEMP/DDL 및 작업 적용 경로 확인이 필요합니다.")
    if not shutil.which("psql"):
        raise SystemExit("PostgreSQL psql 클라이언트를 설치하세요.")
    return host, port, db, user


def run_psql(connection, sql, *, show_review_errors=False):
    host, port, db, user = connection
    env = dict(os.environ)
    env.pop("PAYDAY_DEMO_PASSWORD_HASH", None)
    for persona in ("P01", "P02", "P03", "P04", "P05"):
        env.pop(f"PAYDAY_DEMO_PASSWORD_HASH_{persona}", None)
    env.pop("PAYDAY_DEV_SEED_CONFIRM", None)
    env.pop("PAYDAY_DEV_DDL_CONFIRM", None)
    env.pop("PAYDAY_DEMO_DB_CONFIRM", None)
    env.pop("PAYDAY_DEMO_SEED_DATE_CONFIRM", None)
    env.pop("PAYDAY_DEV_SYSTEM_IDENTIFIER", None)
    env.pop("PAYDAY_DEV_DATABASE_OID", None)
    # verify-full 원격 접속이 GSS 우선 협상으로 TLS를 우회하지 않도록 한다.
    if host not in LOOPBACK_HOSTS:
        env["PGGSSENCMODE"] = "disable"
    env["PGCLIENTENCODING"] = "UTF8"
    try:
        result = subprocess.run(
            ["psql", "-X", "-w", "-q", "-v", "ON_ERROR_STOP=1",
             "-h", host, "-p", port, "-d", db, "-U", user, "-f", "-"],
            input=sql, text=True, encoding="utf-8", env=env,
            capture_output=True, timeout=180, check=False,
        )
    except (OSError, subprocess.TimeoutExpired):
        raise SystemExit("작업 결과를 확인하지 못했습니다. 재시도하기 전에 실제 대상 상태를 확인하세요.")
    if result.returncode:
        if show_review_errors:
            # 격리 합성 검토 DB 전용이며 계정 활성화에는 사용하지 않는다.
            print(result.stderr)
        raise SystemExit("작업이 거절되었거나 결과를 확인하지 못했습니다. 대상·스키마·권한·초기 데이터 상태를 확인하세요. 무조건 재시도하지 마세요.")
    return result.stdout


def begin(connection, operation, read_only=False, *, mode="review"):
    db = connection[2]
    statements = [
        "\\set ON_ERROR_STOP on",
        "BEGIN READ ONLY;" if read_only else "BEGIN;",
        "SET LOCAL search_path TO pg_catalog, public, pg_temp;",
        "SET LOCAL standard_conforming_strings TO on;",
        "SET LOCAL lock_timeout TO '5s';",
        "SET LOCAL statement_timeout TO '120s';",
        require(f"current_database()={literal(db)} AND current_user={literal(connection[3])}", "Wrong database or role"),
        require("current_setting('server_version_num')::integer BETWEEN 170000 AND 179999", "PostgreSQL 17 required"),
        require("NOT pg_is_in_recovery()", "Primary database required"),
    ]
    if mode == "dev" and operation != "inventory":
        system_id, database_oid = dev_identity()
        # pg_control_system()의 실행 권한이 없거나 승인 대상과 다르면 실패한다.
        statements.append(require(
            f"(SELECT system_identifier::text FROM pg_catalog.pg_control_system())={literal(system_id)}"
            f" AND (SELECT oid::text FROM pg_catalog.pg_database WHERE datname=current_database())={literal(database_oid)}",
            "Approved DEV database identity mismatch"))
    statements.extend([
        f"SELECT set_config('payday.seed_target', {literal(db)}, true);",
        f"SELECT set_config('payday.seed_operation', {literal(operation)}, true);",
    ])
    return "\n".join(statements) + "\n"


def lock_all():
    return "LOCK TABLE " + ", ".join("public." + t for t in TABLES) + " IN SHARE ROW EXCLUSIVE MODE;\n"


def empty_tables():
    return "\n".join(require(f"NOT EXISTS (SELECT 1 FROM public.{t})",
                              f"{t}: existing rows; no overwrite") for t in TABLES) + "\n"


def fk_exists(table, source, target_table, dest):
    # 동일 키의 잘못된 FK가 올바른 FK와 동시에 존재해도 통과시키지 않는다.
    same_keys = (f"c.contype='f' AND c.conrelid='public.{table}'::regclass "
                 f"AND c.confrelid='public.{target_table}'::regclass "
                 f"AND {key_columns('c.conkey','c.conrelid')}={names(source)} "
                 f"AND {key_columns('c.confkey','c.confrelid')}={names(dest)}")
    semantics = ("c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' "
                 "AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred")
    return (f"EXISTS (SELECT 1 FROM pg_constraint c WHERE {same_keys} AND {semantics}) "
            f"AND NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE {same_keys} AND NOT ({semantics}))")


def check_expression(table, checks):
    """실제 PostgreSQL 파서로 모델 CHECK 및 dump/restore 왕복 정의를 엄격히 대조한다."""
    expression = " AND ".join(x.removeprefix("CHECK ") for x in checks)
    name = "ck_" + table + "_erd_v21"
    # pg_dump가 사용하는 PostgreSQL의 CHECK 출력/재파싱에서 명시적 캐스트 등의
    # 표기가 달라질 수 있다. 원본과 모델을 같은 파서에 한 번 더 통과시킨 정의만
    # 허용한다. 문자열에서 조건/캐스트를 제거하거나 CHECK 이름만 검사하지 않는다.
    # public DDL 변경 없이 TEMP probe에서만 실행하고 잘못된 상태/정의는 거절한다.
    return f"""CREATE TEMP TABLE payday_v21_check_probe (LIKE public.{table}) ON COMMIT DROP;
ALTER TABLE pg_temp.payday_v21_check_probe ADD CONSTRAINT payday_v21_expected CHECK ({expression});
DO $check_roundtrip$
DECLARE actual_def text; expected_def text; actual_raw text; expected_raw text;
        actual_normalized text; expected_normalized text;
BEGIN
  SELECT pg_get_constraintdef(c.oid, false), pg_get_expr(c.conbin,c.conrelid)
    INTO actual_def, actual_raw
  FROM pg_constraint c WHERE c.contype='c' AND c.convalidated AND NOT c.connoinherit
    AND c.conrelid='public.{table}'::regclass AND c.conname={literal(name)};
  SELECT pg_get_constraintdef(e.oid, false), pg_get_expr(e.conbin,e.conrelid)
    INTO STRICT expected_def, expected_raw
  FROM pg_constraint e WHERE e.conrelid='pg_temp.payday_v21_check_probe'::regclass
    AND e.conname='payday_v21_expected';
  IF actual_def IS NULL OR actual_raw IS NULL THEN
    RAISE EXCEPTION {literal(f"Missing or invalid CHECK: {table}")};
  END IF;
  IF actual_raw IS DISTINCT FROM expected_raw THEN
    EXECUTE 'ALTER TABLE pg_temp.payday_v21_check_probe ADD CONSTRAINT payday_v21_actual_roundtrip ' || actual_def;
    EXECUTE 'ALTER TABLE pg_temp.payday_v21_check_probe ADD CONSTRAINT payday_v21_expected_roundtrip ' || expected_def;
    SELECT pg_get_constraintdef(c.oid, true) INTO STRICT actual_normalized
      FROM pg_constraint c WHERE c.conrelid='pg_temp.payday_v21_check_probe'::regclass
        AND c.conname='payday_v21_actual_roundtrip';
    SELECT pg_get_constraintdef(c.oid, true) INTO STRICT expected_normalized
      FROM pg_constraint c WHERE c.conrelid='pg_temp.payday_v21_check_probe'::regclass
        AND c.conname='payday_v21_expected_roundtrip';
    IF actual_normalized IS DISTINCT FROM expected_normalized THEN
      RAISE EXCEPTION {literal(f"Missing or invalid CHECK: {table}")};
    END IF;
  END IF;
END $check_roundtrip$;
DROP TABLE pg_temp.payday_v21_check_probe;"""


def partial_index_check(name, table, keys, predicate):
    """문자열 편집 없이 실제 PostgreSQL 파서의 조건, 키 및 인덱스 속성을 비교한다."""
    condition = (
        f"EXISTS (SELECT 1 FROM pg_index i JOIN pg_class ix ON ix.oid=i.indexrelid "
        f"JOIN pg_index e ON e.indexrelid='pg_temp.payday_v21_pred_probe_idx'::regclass "
        f"JOIN pg_class ex ON ex.oid=e.indexrelid "
        f"WHERE i.indrelid='public.{table}'::regclass AND ix.relname={literal(name)} "
        f"AND i.indisunique AND i.indisvalid AND i.indisready AND i.indpred IS NOT NULL "
        f"AND NOT i.indnullsnotdistinct AND i.indnkeyatts={len(keys)} AND i.indnatts={len(keys)} "
        f"AND {key_columns('i.indkey::smallint[]','i.indrelid')}={names(keys)} "
        f"AND ix.relam=ex.relam AND i.indclass=e.indclass AND i.indcollation=e.indcollation AND i.indoption=e.indoption "
        f"AND pg_get_expr(i.indpred,i.indrelid)=pg_get_expr(e.indpred,e.indrelid))")
    return f"""CREATE TEMP TABLE payday_v21_pred_probe (LIKE public.{table}) ON COMMIT DROP;
CREATE UNIQUE INDEX payday_v21_pred_probe_idx ON pg_temp.payday_v21_pred_probe ({", ".join(keys)}) WHERE {predicate};
{require(condition, f"Missing or invalid partial unique index: {name}")}
DROP TABLE pg_temp.payday_v21_pred_probe;"""


def schema_checks(full):
    checks = []
    actual_tables = "(SELECT array_agg(table_name::text ORDER BY table_name::text COLLATE \"C\") FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE')"
    checks.append(require(actual_tables + "=" + names(TABLES), "Unexpected public table set; verify schema"))
    # 컬럼 타입, NULL, IDENTITY 및 명시적 DB DEFAULT를 전수 대조한다.
    values = []
    for table in TABLES:
        for col in MODEL[table]["columns"]:
            definition = col["sql"]
            data_type = definition.split(" ", 1)[0]
            expected_type = {"BIGINT":"bigint", "INTEGER":"integer", "SMALLINT":"smallint",
                             "BOOLEAN":"boolean", "DATE":"date", "TIMESTAMPTZ":"timestamp with time zone",
                             "TEXT":"text", "JSONB":"jsonb", "UUID":"uuid"}.get(data_type)
            if expected_type is None:
                expected_type = re.sub(r"^(VARCHAR|CHAR|NUMERIC)", lambda x: {
                    "VARCHAR":"character varying", "CHAR":"character", "NUMERIC":"numeric"
                }[x.group(1)], data_type)
            identity = "IDENTITY" in definition
            default = definition.split(" DEFAULT ", 1)[1] if " DEFAULT " in definition and not identity else None
            values.append("(" + ",".join([
                literal(table), literal(col["name"]), literal(expected_type),
                "true" if col["required"] else "false", "true" if identity else "false",
                literal(default) if default is not None else "NULL",
            ]) + ")")
    checks.append(require("(SELECT count(*) FROM information_schema.columns WHERE table_schema='public')=668",
                          "Unexpected column count"))
    checks.append("""DO $columns$
DECLARE r record; actual record; d text;
BEGIN
  FOR r IN SELECT * FROM (VALUES
""" + ",\n".join(values) + """
  ) AS expected(t,c,typ,required,identity,def)
  LOOP
    SELECT format_type(a.atttypid,a.atttypmod) AS typ, a.attnotnull AS required,
           a.attidentity <> '' AS identity, pg_get_expr(d.adbin,d.adrelid) AS def
      INTO actual
      FROM pg_attribute a
      JOIN pg_class t ON t.oid=a.attrelid
      JOIN pg_namespace n ON n.oid=t.relnamespace
      LEFT JOIN pg_attrdef d ON d.adrelid=a.attrelid AND d.adnum=a.attnum
      WHERE n.nspname='public' AND t.relname=r.t AND a.attname=r.c
        AND a.attnum>0 AND NOT a.attisdropped;
    IF NOT FOUND OR actual.typ IS DISTINCT FROM r.typ
       OR actual.required IS DISTINCT FROM r.required OR actual.identity IS DISTINCT FROM r.identity THEN
      RAISE EXCEPTION 'Column mismatch: %.%', r.t,r.c;
    END IF;
    IF r.def IS NOT NULL THEN
      d := regexp_replace(actual.def, '::(character varying|varchar|bigint|integer|smallint)', '', 'g');
      IF r.def='CURRENT_TIMESTAMP' THEN
        IF d IS NULL OR upper(d) NOT IN ('CURRENT_TIMESTAMP','NOW()') THEN
          RAISE EXCEPTION 'Default mismatch: %.%',r.t,r.c;
        END IF;
      ELSIF d IS DISTINCT FROM r.def THEN
        RAISE EXCEPTION 'Default mismatch: %.%',r.t,r.c;
      END IF;
    END IF;
  END LOOP;
END $columns$;""")
    for table in TABLES:
        spec = MODEL[table]
        primary_keys = [col['name'] for col in spec['columns'] if 'PRIMARY KEY' in col['sql']]
        if len(primary_keys) != 1:
            raise ValueError(f'Unexpected primary key declaration: {table}')
        checks.append(require(
            f"EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='p' AND c.conrelid='public.{table}'::regclass AND {key_columns('c.conkey','c.conrelid')}={names(primary_keys)})",
            f"Missing primary key: {table}"))
        expected_checks = [x for x in spec.get("constraints", []) if x.startswith("CHECK (")]
        if expected_checks:
            checks.append(check_expression(table, expected_checks))
        for col in spec["columns"]:
            if col.get("references"):
                checks.append(require(fk_exists(table, [col["name"]], col["references"], ["id"]),
                                      f"Missing FK: {table}.{col['name']}"))
        for constraint in spec.get("constraints", []):
            unique = re.fullmatch(r"UNIQUE \(([^)]+)\)", constraint)
            if unique:
                checks.append(require(
                    f"EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype IN ('u','p') AND c.conrelid='public.{table}'::regclass AND {key_columns('c.conkey','c.conrelid')}={names(columns(unique[1]))})",
                    f"Missing unique key: {table} {unique[1]}"))
    # 일반 인덱스 13개도 이름, 키 순서, 정렬 방향 및 유효 상태를 검사한다.
    ordinary_count = 0
    for table in TABLES:
        for definition in MODEL[table].get("indexes", []):
            match = re.fullmatch(r"CREATE INDEX (\w+) ON (\w+) \(([^)]+)\);", definition)
            if not match:
                continue
            name, rel, key_spec = match.groups()
            keys = columns(key_spec)
            direction = [1 if key.endswith(" DESC") else 0 for key in keys]
            keys = [key.removesuffix(" DESC") for key in keys]
            if rel != table:
                raise SystemExit("일반 인덱스 모델의 테이블이 일치하지 않습니다.")
            flags = "ARRAY[" + ",".join(str(v) for v in direction) + "]::integer[]"
            checks.append(require(
                f"EXISTS (SELECT 1 FROM pg_index i JOIN pg_class ix ON ix.oid=i.indexrelid "
                f"JOIN pg_am am ON am.oid=ix.relam WHERE i.indrelid='public.{table}'::regclass "
                f"AND ix.relname={literal(name)} AND am.amname='btree' "
                f"AND NOT i.indisunique AND i.indisvalid AND i.indisready AND i.indpred IS NULL "
                f"AND i.indnkeyatts={len(keys)} AND i.indnatts={len(keys)} "
                f"AND {key_columns('i.indkey::smallint[]','i.indrelid')}={names(keys)} "
                f"AND ARRAY(SELECT (v::integer & 1) FROM unnest(i.indoption::smallint[]) AS u(v))={flags})",
                f"Missing or invalid ordinary index: {name}"))
            ordinary_count += 1
    if ordinary_count != 13:
        raise SystemExit("일반 인덱스 기준이 변경되었습니다. ERD를 검토하세요.")
    if full:
        for item in MAPPING["compositeFksReferenceDdlOnly"]:
            src, ref, dst = re.fullmatch(r"FOREIGN KEY \(([^)]+)\) REFERENCES (\w+) \(([^)]+)\)", item["sql"]).groups()
            checks.append(require(fk_exists(item["table"], columns(src), ref, columns(dst)),
                                  f"Missing composite FK: {item['table']} {src}"))
        for item in MAPPING["partialIndexesReferenceDdlOnly"]:
            name, table, cols, pred = re.fullmatch(r"CREATE UNIQUE INDEX (\w+) ON (\w+) \(([^)]+)\) WHERE (.*);", item["sql"]).groups()
            checks.append(partial_index_check(name, table, columns(cols), pred))
    return "\n".join(checks) + "\n"


def unwrap_review_sql(relative_path, db, *, sql=None):
    """업무 SQL은 유지하고 예상과 다른 외부 트랜잭션/DB 가드는 거부한다."""
    if sql is None:
        sql = (ROOT / relative_path).read_text(encoding="utf-8")
    lines = sql.splitlines()
    starts = [i for i, l in enumerate(lines) if l.strip() in ("BEGIN;", "BEGIN READ ONLY;")]
    ends = [i for i, l in enumerate(lines) if l.strip() == "COMMIT;"]
    guard = [i for i, l in enumerate(lines)
             if l.startswith("DO $guard$ BEGIN IF current_database() <> 'payday_seed_review' THEN RAISE EXCEPTION ")]
    if len(starts) != 1 or len(ends) != 1 or len(guard) != 1 or not starts[0] < guard[0] < ends[0]:
        raise SystemExit(f"{relative_path}의 트랜잭션/DB 가드가 예상과 다릅니다. 직접 검토하세요.")
    lines[guard[0]] = lines[guard[0]].replace("'payday_seed_review'", literal(db), 1)
    return "\n".join(l for i, l in enumerate(lines) if i not in (starts[0], ends[0])) + "\n"


def verify_seed(connection, pre_credit=False):
    sql = unwrap_review_sql("docs/seed/v2.1/verify_seed_counts.sql", connection[2])
    if pre_credit:
        # 기존 표준 초기 검증은 그대로 유지하고 전용 자료에서만 정확히 한 행의 차이를 검증한다.
        for old, new in (
            ("'bank_transaction' AS table_name, 106::bigint", "'bank_transaction' AS table_name, 105::bigint"),
            ("FROM public.bank_transaction) <> 106", "FROM public.bank_transaction) <> 105"),
            ("bank_transaction: expected 106 rows", "bank_transaction: expected 105 rows"),
        ):
            if sql.count(old) != 1:
                raise SystemExit("Pre-credit verifier baseline changed")
            sql = sql.replace(old, new)
    return sql


def pending_deposit(demo_date, persona):
    if persona is True:
        persona = "P02"  # 기존 시연 스크립트 호출 호환
    manifest = json.loads((ROOT / "src/main/resources/mock/payroll/pending-deposits.json").read_text(encoding="utf-8"))
    matches = [d for d in manifest["deposits"] if d["persona"] == persona and d["date"] == demo_date]
    if manifest["version"] != 1 or len(matches) != 1:
        raise SystemExit("승인된 입금 전 자료 조합이 아닙니다.")
    return matches[0]


def demo_date_checks(demo_date, pre_credit=False):
    as_of = literal(demo_date + "T06:00:00+09:00") + "::timestamptz"
    expires = literal(demo_date + "T23:59:59+09:00") + "::timestamptz"
    date = literal(demo_date) + "::date"
    nominal = int(demo_date[-2:])
    # 12/06 is Sunday: the nominal 6th is credited on Friday 12/04.
    salary_date = literal("2026-12-04" if demo_date == "2026-12-06" else demo_date) + "::date"
    pre_checks = []
    if pre_credit:
        plan = pending_deposit(demo_date, pre_credit)
        account = literal(plan["accountRef"])
        persona = literal(plan["persona"])
        scope = literal(plan["sourceScope"])
        before = plan["beforeBalanceKrw"]
        withdrawable = plan["beforeWithdrawableKrw"]
        count = plan["beforeSourceCount"]
        refs = plan["priorSalaryRefs"]
        if any(type(v) is not int or v < 0 for v in (before, withdrawable, count)) or not refs:
            raise SystemExit("Invalid pending deposit numeric/history data")
        pre_checks = [
            require(f"(SELECT count(*) FROM bank_account a JOIN users u ON u.id=a.user_id "
                    f"WHERE u.login_id={persona} AND u.email=lower({persona})||'@example.invalid' "
                    f"AND a.source_account_key={account} AND a.balance={before} AND a.withdrawable_amount={withdrawable})=1",
                    "Pre-credit balance mismatch"),
            require(f"(SELECT count(*) FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id "
                    f"JOIN users u ON u.id=a.user_id WHERE u.login_id={persona} AND t.category='SALARY')={len(refs)}",
                    "Pre-credit salary history mismatch"),
            require(f"NOT EXISTS (SELECT 1 FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id "
                    f"JOIN users u ON u.id=a.user_id WHERE u.login_id={persona} AND t.trans_date>={date})",
                    "Pre-credit already posted"),
            require(f"(SELECT count(*) FROM finance_sync WHERE scope_key={scope} "
                    f"AND endpoint_code='BANK-004' AND result_count={count})=1", "Pre-credit source count mismatch"),
        ]
    return "\n".join([
        require(f"(SELECT count(*) FROM finance_sync WHERE requested_at={as_of} AND data_as_of={as_of})=78",
                "Demo source timestamp mismatch"),
        require(f"(SELECT count(*) FROM payday_setting WHERE payday_day_of_month={nominal} AND payday_shift_rule='PREVIOUS_BUSINESS_DAY')=5",
                "Demo payroll setting mismatch"),
        require(f"(SELECT count(*) FROM bank_transaction WHERE category='SALARY' AND trans_date={salary_date})={4 if pre_credit else 5}",
                "Demo payroll date mismatch"),
        require(f"(SELECT count(*) FROM loan_repayment_quote WHERE quote_as_of={as_of} AND quote_valid_until={expires} AND execution_date>={date} AND quote_source='MOCK_BANK' AND verification_status='MOCK_CONFIRMED')=3",
                "Demo quote validity mismatch"),
        require(f"(SELECT count(*) FROM planned_cashflow WHERE expected_processing_date>={date} AND status='SCHEDULED')=24",
                "Demo planned flow dates mismatch"),
    ] + pre_checks) + "\n"


def dated_customer_sql(demo_date, db, pre_credit=False):
    # Only deterministic, repository-pinned input; do not pass database secrets to Node.
    node = shutil.which("node")
    if not node:
        raise SystemExit("시연 날짜 변형 생성에는 Node.js 22가 필요합니다.")
    env = {"PATH": os.environ.get("PATH", ""), "LANG": "C.UTF-8"}
    # Windows Node needs SystemRoot for its CSPRNG provider. Keep the child
    # environment minimal so PostgreSQL credentials are never inherited.
    if os.name == "nt" and os.environ.get("SystemRoot"):
        env["SYSTEMROOT"] = os.environ["SystemRoot"]
    try:
        result = subprocess.run(
            [node, str(ROOT / "scripts/project_demo_date_v21.mjs"), demo_date, "--sql"] + (["--pre-credit-persona", "P02" if pre_credit is True else pre_credit] if pre_credit else []),
            text=True, encoding="utf-8", env=env,
            capture_output=True, timeout=30, check=True,
        )
    except (OSError, subprocess.SubprocessError):
        raise SystemExit("시연 원천 생성/검산 실패. 원본 버전 및 대상 날짜를 확인하세요.")
    return unwrap_review_sql("generated demo-date SQL", db, sql=result.stdout)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=("review", "dev"), required=True)
    parser.add_argument("--action", choices=("inventory", "inspect", "check", "constraints", "seed", "verify"), required=True)
    parser.add_argument("--demo-date", choices=("2026-12-06", "2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10"),
                        help="별도 합성 시연 초기 적재용 날짜; 기존 데이터 덮어쓰기 금지")
    parser.add_argument("--pre-credit-p02", action="store_true", help="전용 P02 입금 전 초기 자료")
    parser.add_argument("--pre-credit-persona", help="승인된 별도 입금 전 자료 고객 키")
    args = parser.parse_args()
    op = args.action
    if args.pre_credit_p02 and args.pre_credit_persona:
        parser.error("choose one pre-credit variant")
    pre_credit = "P02" if args.pre_credit_p02 else args.pre_credit_persona
    if pre_credit and (not args.demo_date or op not in ("seed", "verify")):
        parser.error("pre-credit requires --demo-date and seed/verify")
    if pre_credit:
        pending_deposit(args.demo_date, pre_credit)
    if pre_credit and args.mode == "dev" and os.getenv("PAYDAY_DEMO_PRE_CREDIT_CONFIRM") != pre_credit + ":" + args.demo_date:
        raise SystemExit("별도 입금 전 자료 적용 확인값 필요")
    if args.demo_date and op not in ("seed", "verify"):
        parser.error("--demo-date is only supported for seed/verify")
    if args.demo_date and args.mode == "dev" and os.getenv("PAYDAY_DEMO_SEED_DATE_CONFIRM") != args.demo_date:
        raise SystemExit("시연 날짜를 독립 확인하고 PAYDAY_DEMO_SEED_DATE_CONFIRM을 설정하세요.")
    connection = target(args.mode, op)
    # TEMP 파서 검증은 READ ONLY 트랜잭션에서 실행할 수 없다.
    # inventory만 READ ONLY, inspect/check/verify는 public 읽기 및 TEMP DDL 후 ROLLBACK.
    mutating = op in ("constraints", "seed")
    sql = begin(connection, op, read_only=op == "inventory", mode=args.mode)
    if op == "inventory":
        # 기존 스키마도 조사할 수 있도록 최신 스키마 검사와 분리한다. 개인정보/행 본문은 읽지 않는다.
        sql += """SELECT table_name FROM information_schema.tables
WHERE table_schema='public' AND table_type='BASE TABLE' ORDER BY table_name;
SELECT table_name, column_name, data_type, is_nullable FROM information_schema.columns
WHERE table_schema='public' ORDER BY table_name, ordinal_position;
SELECT format('SELECT %L AS table_name, count(*) AS row_count FROM %I.%I;',
              table_name, table_schema, table_name)
FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'
ORDER BY table_name
\\gexec
COMMIT;
"""
        print(run_psql(connection, sql))
        return
    if mutating:
        # 행 검사 전에 잠근다. 다른 최초 적재/업무 쓰기와 경합하면 중단한다.
        sql += lock_all() + empty_tables()
    sql += schema_checks(full=op not in ("inspect", "constraints"))
    if op == "constraints":
        sql += (ROOT / "docs/erd/changes/20261202_v21_constraints.sql").read_text(encoding="utf-8")
        sql += schema_checks(full=True)
    elif op == "seed":
        sql += unwrap_review_sql("docs/seed/v1/seed_products.sql", connection[2])
        if args.demo_date:
            sql += dated_customer_sql(args.demo_date, connection[2], pre_credit)
        else:
            sql += unwrap_review_sql("docs/seed/v2.1/customer/seed_customers.sql", connection[2])
        sql += verify_seed(connection, pre_credit)
    elif op == "verify":
        sql += verify_seed(connection, pre_credit)
    if args.demo_date:
        sql += demo_date_checks(args.demo_date, pre_credit)
    sql += "\nCOMMIT;\n" if mutating else "\nROLLBACK;\n"
    run_psql(connection, sql, show_review_errors=args.mode == "review")
    print(f"{op}: 명시적으로 확인한 {args.mode} 대상에서 검증 완료.")


if __name__ == "__main__":
    main()
