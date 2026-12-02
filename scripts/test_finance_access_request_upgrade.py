"""격리 CI 전용: #78 CHECK에서 #81로 확장, 기존 행 보존/재실행/잘못된 입력 거부."""
import os

from dev_seed_v21 import begin, require, run_psql, target
from expand_finance_access_request_operation import CHANGE_SQL, build_sql

CONSTRAINT = "ck_finance_access_request_erd_v21"
# #78 develop 7f53b9d의 FinanceAccessRequest.@Check 정의.
OLD_CHECK = """(operation IN ('CONSENT','SYNC')) AND
    ((operation='CONSENT' AND institution_code IS NOT NULL) OR (operation='SYNC' AND institution_code IS NULL)) AND
    (request_key_hash ~ '^[0-9a-f]{64}$') AND
    (request_fingerprint ~ '^[0-9a-f]{64}$') AND
    (jsonb_typeof(payload_json) = 'object')"""


def main():
    conn = target("review", "check")
    if conn[:3] != ("127.0.0.1", "5432", "payday_seed_review") or os.getenv("PAYDAY_DEMO_DB_CONFIRM") != conn[2]:
        raise SystemExit("격리 JPA Seed CI 전용 테스트입니다.")
    header = begin(conn, "check")

    def execute(sql):
        return run_psql(conn, header + sql + "\nCOMMIT;\n", show_review_errors=True)

    def read(sql):
        return run_psql(conn, header + sql + "\nROLLBACK;\n", show_review_errors=True)

    def reject(sql):
        try:
            run_psql(conn, sql, show_review_errors=True)
        except SystemExit:
            return
        raise AssertionError("실패해야 할 변경 SQL이 성공했습니다.")

    def catalog():
        return read("SELECT oid, convalidated, pg_get_expr(conbin,conrelid) FROM pg_constraint "
                    "WHERE conrelid='public.finance_access_request'::regclass "
                    "AND conname='ck_finance_access_request_erd_v21';")

    def apply():
        run_psql(conn, build_sql(conn, "review"), show_review_errors=True)

    execute(require("current_database()='payday_seed_review' AND (SELECT count(*) FROM public.users)=5 "
                    "AND NOT EXISTS (SELECT 1 FROM public.finance_access_request)", "Expected isolated seeded database"))
    fresh = catalog()
    apply()
    assert catalog() == fresh
    reject("BEGIN;\n" + CHANGE_SQL.read_text(encoding="utf-8") + "\nCOMMIT;")
    execute(f"ALTER TABLE public.finance_access_request DROP CONSTRAINT {CONSTRAINT};"
            f"ALTER TABLE public.finance_access_request ADD CONSTRAINT {CONSTRAINT} CHECK (true);")
    unexpected = catalog()
    reject(build_sql(conn, "review"))
    assert catalog() == unexpected

    # 실제 PostgreSQL의 기존 CHECK와 기존 동의/조회 행을 재현한다. 음수 ID는 시퀀스를 변경하지 않는다.
    execute(f"ALTER TABLE public.finance_access_request DROP CONSTRAINT {CONSTRAINT};"
            f"ALTER TABLE public.finance_access_request ADD CONSTRAINT {CONSTRAINT} CHECK ({OLD_CHECK});" + """
        INSERT INTO public.finance_access_request
          (id,user_id,operation,institution_code,request_key_hash,request_fingerprint,request_ref,payload_json,created_at)
        SELECT v.id,u.id,v.operation,v.institution,repeat(v.hash,64),repeat('a',64),
            v.ref::uuid,'{"upgradeTest":true}'::jsonb,clock_timestamp()
        FROM public.users u CROSS JOIN (VALUES
            (-8101,'CONSENT','0010001','b','00000000-0000-0000-0000-000000008101'),
            (-8102,'SYNC',NULL,'c','00000000-0000-0000-0000-000000008102')
        ) v(id,operation,institution,hash,ref)
        WHERE u.login_id='P01';
        DO $verify$ BEGIN
          IF (SELECT count(*) FROM public.finance_access_request) <> 2 THEN RAISE EXCEPTION 'missing old receipts'; END IF;
        END $verify$;
    """)
    digest = """SELECT count(*), md5(jsonb_agg(to_jsonb(x) ORDER BY id)::text)
                FROM public.finance_access_request x;"""
    old_rows = read(digest)
    old_catalog = catalog()
    reject(header + """
        INSERT INTO public.finance_access_request
            (id,user_id,operation,request_key_hash,request_fingerprint,request_ref,payload_json,created_at)
        SELECT -8103,id,'EXPENSE',repeat('d',64),repeat('a',64),gen_random_uuid(),'{}'::jsonb,clock_timestamp()
        FROM public.users WHERE login_id='P01';
        COMMIT;
    """)
    assert catalog() == old_catalog and read(digest) == old_rows
    apply()
    assert read(digest) == old_rows
    upgraded = catalog()
    assert upgraded != old_catalog
    apply()
    assert catalog() == upgraded and read(digest) == old_rows

    # 신규 유형의 유효 입력은 허용되고 기관/해시/JSON/유형 제한은 유지된다.
    read("""
        INSERT INTO public.finance_access_request
            (id,user_id,operation,request_key_hash,request_fingerprint,request_ref,payload_json,created_at)
        SELECT v.id,u.id,v.operation,repeat(v.hash,64),repeat('a',64),gen_random_uuid(),'{}'::jsonb,clock_timestamp()
        FROM public.users u CROSS JOIN (VALUES (-8103,'EXPENSE','d'),(-8104,'ONBOARDING','e')) v(id,operation,hash)
        WHERE u.login_id='P01';
        DO $verify$ BEGIN
          IF (SELECT count(*) FROM public.finance_access_request) <> 4 THEN RAISE EXCEPTION 'missing upgraded receipts'; END IF;
        END $verify$;
        DO $invalid$
        DECLARE v record; owner_id bigint;
        BEGIN
          SELECT id INTO STRICT owner_id FROM public.users WHERE login_id='P01';
          FOR v IN SELECT * FROM (VALUES
            ('EXPENSE','0010001',repeat('f',64),repeat('a',64),'{}'),
            ('ONBOARDING','0010001',repeat('f',64),repeat('a',64),'{}'),
            ('CONSENT',NULL,repeat('f',64),repeat('a',64),'{}'),
            ('SYNC','0010001',repeat('f',64),repeat('a',64),'{}'),
            ('INVALID',NULL,repeat('f',64),repeat('a',64),'{}'),
            ('EXPENSE',NULL,'bad',repeat('a',64),'{}'),
            ('ONBOARDING',NULL,repeat('f',64),'bad','{}'),
            ('EXPENSE',NULL,repeat('f',64),repeat('a',64),'[]')
          ) r(operation,institution,key_hash,fingerprint,payload)
          LOOP
            BEGIN
              INSERT INTO public.finance_access_request
                (id,user_id,operation,institution_code,request_key_hash,request_fingerprint,request_ref,payload_json,created_at)
              VALUES (-8105,owner_id,v.operation,v.institution,v.key_hash,v.fingerprint,gen_random_uuid(),v.payload::jsonb,clock_timestamp());
              RAISE EXCEPTION 'Invalid receipt was accepted: %',v.operation;
            EXCEPTION WHEN check_violation THEN
              NULL;
            END;
          END LOOP;
        END $invalid$;
    """)
    assert read(digest) == old_rows
    # 격리 CI에서 만든 두 증빙만 제거한다. 실제 변경 SQL에는 삭제 없음.
    execute("""
        DELETE FROM public.finance_access_request
        WHERE id IN (-8101,-8102) AND payload_json='{"upgradeTest":true}'::jsonb;
        DO $verify$ BEGIN
          IF EXISTS (SELECT 1 FROM public.finance_access_request) THEN RAISE EXCEPTION 'unexpected test residue'; END IF;
        END $verify$;
    """)
    print("기존 CHECK 거부, 확장 적용, 기존 2행 보존, 재실행, 신규 유형 및 잘못된 유형 차단 검증 완료.")


if __name__ == "__main__":
    main()
