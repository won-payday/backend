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
MODEL = json.loads((ROOT / "docs/erd/v2.1/schema_model.json").read_text(encoding="utf-8"))
MAPPING = json.loads((ROOT / "docs/erd/v2.1/jpa_mapping.json").read_text(encoding="utf-8"))
TABLES = sorted(MODEL)
if len(TABLES) != 39 or sum(len(v["columns"]) for v in MODEL.values()) != 641:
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
        expected = f"DEV:{host}:{port}/{db}"
        if os.getenv("PAYDAY_DEV_SEED_CONFIRM") != expected:
            raise SystemExit("승인된 기존 DEV 대상을 확인하고 PAYDAY_DEV_SEED_CONFIRM=DEV:<host>:<port>/<db>를 설정하세요.")
        # 대상 확인은 변경 권한/인프라 승인과 다르다. 승인된 담당자만 이 경로를 사용한다.
        if operation == "constraints" and os.getenv("PAYDAY_DEV_DDL_CONFIRM") != f"APPROVED:{expected}":
            raise SystemExit("인프라와 합의된 DDL 적용 경로 확인이 필요합니다. 승인 없이 DEV 제약을 변경하지 않습니다.")
    if not shutil.which("psql"):
        raise SystemExit("PostgreSQL psql 클라이언트를 설치하세요.")
    return host, port, db, user


def run_psql(connection, sql, *, show_review_errors=False):
    host, port, db, user = connection
    env = dict(os.environ)
    env.pop("PAYDAY_DEMO_PASSWORD_HASH", None)
    env.pop("PAYDAY_DEV_SEED_CONFIRM", None)
    env.pop("PAYDAY_DEV_DDL_CONFIRM", None)
    env.pop("PAYDAY_DEMO_DB_CONFIRM", None)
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


def begin(connection, operation, read_only=False):
    db = connection[2]
    return "\n".join([
        "\\set ON_ERROR_STOP on",
        "BEGIN READ ONLY;" if read_only else "BEGIN;",
        "SET LOCAL search_path TO public, pg_temp;",
        "SET LOCAL standard_conforming_strings TO on;",
        "SET LOCAL lock_timeout TO '5s';",
        "SET LOCAL statement_timeout TO '120s';",
        require(f"current_database()={literal(db)} AND current_user={literal(connection[3])}", "Wrong database or role"),
        require("current_setting('server_version_num')::integer BETWEEN 170000 AND 179999", "PostgreSQL 17 required"),
        require("NOT pg_is_in_recovery()", "Primary database required"),
        f"SELECT set_config('payday.seed_target', {literal(db)}, true);",
        f"SELECT set_config('payday.seed_operation', {literal(operation)}, true);",
    ]) + "\n"


def lock_all():
    return "LOCK TABLE " + ", ".join("public." + t for t in TABLES) + " IN SHARE ROW EXCLUSIVE MODE;\n"


def empty_tables():
    return "\n".join(require(f"NOT EXISTS (SELECT 1 FROM public.{t})",
                              f"{t}: existing rows; no overwrite") for t in TABLES) + "\n"


def fk_exists(table, source, target_table, dest):
    return (f"EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.convalidated "
            f"AND c.conrelid='public.{table}'::regclass AND c.confrelid='public.{target_table}'::regclass "
            f"AND {key_columns('c.conkey','c.conrelid')}={names(source)} "
            f"AND {key_columns('c.confkey','c.confrelid')}={names(dest)})")


def normalize_predicate(expression):
    return (f"regexp_replace(regexp_replace({expression}, "
            "'::(character varying|varchar|text|bpchar)', '', 'g'), '[[:space:]()]', '', 'g')")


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
    checks.append(require("(SELECT count(*) FROM information_schema.columns WHERE table_schema='public')=641",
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
        checks.append(require(
            f"EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='p' AND c.conrelid='public.{table}'::regclass AND {key_columns('c.conkey','c.conrelid')}=ARRAY['id']::text[])",
            f"Missing primary key: {table}"))
        if any(x.startswith("CHECK (") for x in spec.get("constraints", [])):
            checks.append(require(
                f"EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='c' AND c.convalidated AND c.conrelid='public.{table}'::regclass AND c.conname={literal('ck_'+table+'_erd_v21')})",
                f"Missing CHECK: {table}"))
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
    # 일반 인덱스 11개도 이름, 키 순서, 정렬 방향 및 유효 상태를 검사한다.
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
    if ordinary_count != 11:
        raise SystemExit("일반 인덱스 기준이 변경되었습니다. ERD를 검토하세요.")
    if full:
        for item in MAPPING["compositeFksReferenceDdlOnly"]:
            src, ref, dst = re.fullmatch(r"FOREIGN KEY \(([^)]+)\) REFERENCES (\w+) \(([^)]+)\)", item["sql"]).groups()
            checks.append(require(fk_exists(item["table"], columns(src), ref, columns(dst)),
                                  f"Missing composite FK: {item['table']} {src}"))
        for item in MAPPING["partialIndexesReferenceDdlOnly"]:
            name, table, cols, pred = re.fullmatch(r"CREATE UNIQUE INDEX (\w+) ON (\w+) \(([^)]+)\) WHERE (.*);", item["sql"]).groups()
            expected = re.sub(r"[\s()]", "", pred)
            keys = columns(cols)
            checks.append(require(
                f"EXISTS (SELECT 1 FROM pg_index i JOIN pg_class ix ON ix.oid=i.indexrelid "
                f"WHERE i.indrelid='public.{table}'::regclass AND ix.relname={literal(name)} "
                f"AND i.indisunique AND i.indisvalid AND i.indisready AND i.indpred IS NOT NULL "
                f"AND i.indnkeyatts={len(keys)} AND i.indnatts={len(keys)} "
                f"AND {key_columns('i.indkey::smallint[]','i.indrelid')}={names(keys)} "
                f"AND {normalize_predicate('pg_get_expr(i.indpred, i.indrelid)')}={literal(expected)})",
                f"Missing or invalid partial unique index: {name}"))
    return "\n".join(checks) + "\n"


def unwrap_review_sql(relative_path, db):
    """업무 SQL은 유지하고 예상과 다른 외부 트랜잭션/DB 가드는 거부한다."""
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


def verify_seed(connection):
    return unwrap_review_sql("docs/seed/v2.1/verify_seed_counts.sql", connection[2])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=("review", "dev"), required=True)
    parser.add_argument("--action", choices=("inventory", "inspect", "check", "constraints", "seed", "verify"), required=True)
    args = parser.parse_args()
    op = args.action
    connection = target(args.mode, op)
    readonly = op in ("inventory", "inspect", "check", "verify")
    sql = begin(connection, op, readonly)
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
    if not readonly:
        # 행 검사 전에 잠근다. 다른 최초 적재/업무 쓰기와 경합하면 중단한다.
        sql += lock_all() + empty_tables()
    sql += schema_checks(full=op not in ("inspect", "constraints"))
    if op == "constraints":
        sql += (ROOT / "docs/erd/changes/20261202_v21_constraints.sql").read_text(encoding="utf-8")
        sql += schema_checks(full=True)
    elif op == "seed":
        sql += unwrap_review_sql("docs/seed/v1/seed_products.sql", connection[2])
        sql += unwrap_review_sql("docs/seed/v2.1/customer/seed_customers.sql", connection[2])
        sql += verify_seed(connection)
    elif op == "verify":
        sql += verify_seed(connection)
    sql += "\nCOMMIT;\n"
    run_psql(connection, sql, show_review_errors=args.mode == "review")
    print(f"{op}: 명시적으로 확인한 {args.mode} 대상에서 검증 완료.")


if __name__ == "__main__":
    main()
