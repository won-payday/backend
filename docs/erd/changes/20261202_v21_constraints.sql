-- ERD v2.1: 12 composite FKs and 4 partial unique indexes.

-- #13 reviewed supplement; never run directly or automatically on application start.

\set ON_ERROR_STOP on

DO $guard$ BEGIN

  IF current_setting('payday.seed_operation', true) IS DISTINCT FROM 'constraints'

     OR current_setting('payday.seed_target', true) IS DISTINCT FROM current_database() THEN

    RAISE EXCEPTION 'Use the explicitly confirmed #13 initializer';

  END IF;

END $guard$;

DO $fk$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.payday_setting'::regclass AND c.confrelid='public.bank_account'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['user_id','salary_account_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['user_id','id']::text[] AND NOT (c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred)) THEN
    RAISE EXCEPTION 'Unexpected composite FK semantics: fk_v21_01_payday_setting';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.payday_setting'::regclass AND c.confrelid='public.bank_account'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['user_id','salary_account_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['user_id','id']::text[] AND c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred) THEN
    ALTER TABLE public.payday_setting ADD CONSTRAINT fk_v21_01_payday_setting FOREIGN KEY (user_id, salary_account_id) REFERENCES public.bank_account (user_id, id);
  END IF;
END $fk$;

DO $fk$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.payday_setting'::regclass AND c.confrelid='public.bank_account'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['user_id','living_account_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['user_id','id']::text[] AND NOT (c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred)) THEN
    RAISE EXCEPTION 'Unexpected composite FK semantics: fk_v21_02_payday_setting';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.payday_setting'::regclass AND c.confrelid='public.bank_account'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['user_id','living_account_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['user_id','id']::text[] AND c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred) THEN
    ALTER TABLE public.payday_setting ADD CONSTRAINT fk_v21_02_payday_setting FOREIGN KEY (user_id, living_account_id) REFERENCES public.bank_account (user_id, id);
  END IF;
END $fk$;

DO $fk$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.savings_contract'::regclass AND c.confrelid='public.product_terms'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['product_id','applied_terms_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['product_id','id']::text[] AND NOT (c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred)) THEN
    RAISE EXCEPTION 'Unexpected composite FK semantics: fk_v21_03_savings_contract';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.savings_contract'::regclass AND c.confrelid='public.product_terms'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['product_id','applied_terms_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['product_id','id']::text[] AND c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred) THEN
    ALTER TABLE public.savings_contract ADD CONSTRAINT fk_v21_03_savings_contract FOREIGN KEY (product_id, applied_terms_id) REFERENCES public.product_terms (product_id, id);
  END IF;
END $fk$;

DO $fk$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.savings_benefit_progress'::regclass AND c.confrelid='public.savings_contract'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['contract_id','terms_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['id','applied_terms_id']::text[] AND NOT (c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred)) THEN
    RAISE EXCEPTION 'Unexpected composite FK semantics: fk_v21_04_savings_benefit_progress';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.savings_benefit_progress'::regclass AND c.confrelid='public.savings_contract'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['contract_id','terms_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['id','applied_terms_id']::text[] AND c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred) THEN
    ALTER TABLE public.savings_benefit_progress ADD CONSTRAINT fk_v21_04_savings_benefit_progress FOREIGN KEY (contract_id, terms_id) REFERENCES public.savings_contract (id, applied_terms_id);
  END IF;
END $fk$;

DO $fk$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.savings_benefit_progress'::regclass AND c.confrelid='public.savings_benefit'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['terms_id','benefit_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['terms_id','id']::text[] AND NOT (c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred)) THEN
    RAISE EXCEPTION 'Unexpected composite FK semantics: fk_v21_05_savings_benefit_progress';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.savings_benefit_progress'::regclass AND c.confrelid='public.savings_benefit'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['terms_id','benefit_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['terms_id','id']::text[] AND c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred) THEN
    ALTER TABLE public.savings_benefit_progress ADD CONSTRAINT fk_v21_05_savings_benefit_progress FOREIGN KEY (terms_id, benefit_id) REFERENCES public.savings_benefit (terms_id, id);
  END IF;
END $fk$;

DO $fk$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.loan'::regclass AND c.confrelid='public.product_terms'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['product_id','applied_terms_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['product_id','id']::text[] AND NOT (c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred)) THEN
    RAISE EXCEPTION 'Unexpected composite FK semantics: fk_v21_06_loan';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.loan'::regclass AND c.confrelid='public.product_terms'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['product_id','applied_terms_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['product_id','id']::text[] AND c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred) THEN
    ALTER TABLE public.loan ADD CONSTRAINT fk_v21_06_loan FOREIGN KEY (product_id, applied_terms_id) REFERENCES public.product_terms (product_id, id);
  END IF;
END $fk$;

DO $fk$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.securities_holding'::regclass AND c.confrelid='public.product_terms'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['product_id','applied_terms_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['product_id','id']::text[] AND NOT (c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred)) THEN
    RAISE EXCEPTION 'Unexpected composite FK semantics: fk_v21_07_securities_holding';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.securities_holding'::regclass AND c.confrelid='public.product_terms'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['product_id','applied_terms_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['product_id','id']::text[] AND c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred) THEN
    ALTER TABLE public.securities_holding ADD CONSTRAINT fk_v21_07_securities_holding FOREIGN KEY (product_id, applied_terms_id) REFERENCES public.product_terms (product_id, id);
  END IF;
END $fk$;

DO $fk$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.securities_holding'::regclass AND c.confrelid='public.product_score_evidence'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['product_id','score_evidence_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['product_id','id']::text[] AND NOT (c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred)) THEN
    RAISE EXCEPTION 'Unexpected composite FK semantics: fk_v21_08_securities_holding';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.securities_holding'::regclass AND c.confrelid='public.product_score_evidence'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['product_id','score_evidence_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['product_id','id']::text[] AND c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred) THEN
    ALTER TABLE public.securities_holding ADD CONSTRAINT fk_v21_08_securities_holding FOREIGN KEY (product_id, score_evidence_id) REFERENCES public.product_score_evidence (product_id, id);
  END IF;
END $fk$;

DO $fk$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.allocation_execution'::regclass AND c.confrelid='public.allocation_item'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','item_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','id']::text[] AND NOT (c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred)) THEN
    RAISE EXCEPTION 'Unexpected composite FK semantics: fk_v21_09_allocation_execution';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.allocation_execution'::regclass AND c.confrelid='public.allocation_item'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','item_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','id']::text[] AND c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred) THEN
    ALTER TABLE public.allocation_execution ADD CONSTRAINT fk_v21_09_allocation_execution FOREIGN KEY (plan_id, plan_version, item_id) REFERENCES public.allocation_item (plan_id, plan_version, id);
  END IF;
END $fk$;

DO $fk$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.allocation_execution'::regclass AND c.confrelid='public.allocation_approval'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','approval_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','id']::text[] AND NOT (c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred)) THEN
    RAISE EXCEPTION 'Unexpected composite FK semantics: fk_v21_10_allocation_execution';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.allocation_execution'::regclass AND c.confrelid='public.allocation_approval'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','approval_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','id']::text[] AND c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred) THEN
    ALTER TABLE public.allocation_execution ADD CONSTRAINT fk_v21_10_allocation_execution FOREIGN KEY (plan_id, plan_version, approval_id) REFERENCES public.allocation_approval (plan_id, plan_version, id);
  END IF;
END $fk$;

DO $fk$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.execution_check'::regclass AND c.confrelid='public.allocation_item'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','item_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','id']::text[] AND NOT (c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred)) THEN
    RAISE EXCEPTION 'Unexpected composite FK semantics: fk_v21_11_execution_check';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.execution_check'::regclass AND c.confrelid='public.allocation_item'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','item_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','id']::text[] AND c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred) THEN
    ALTER TABLE public.execution_check ADD CONSTRAINT fk_v21_11_execution_check FOREIGN KEY (plan_id, plan_version, item_id) REFERENCES public.allocation_item (plan_id, plan_version, id);
  END IF;
END $fk$;

DO $fk$ BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.execution_check'::regclass AND c.confrelid='public.allocation_approval'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','approval_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','id']::text[] AND NOT (c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred)) THEN
    RAISE EXCEPTION 'Unexpected composite FK semantics: fk_v21_12_execution_check';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.contype='f' AND c.conrelid='public.execution_check'::regclass AND c.confrelid='public.allocation_approval'::regclass AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','approval_id']::text[] AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(c.confkey) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.num)=ARRAY['plan_id','plan_version','id']::text[] AND c.convalidated AND c.confdeltype='a' AND c.confupdtype='a' AND c.confmatchtype='s' AND NOT c.condeferrable AND NOT c.condeferred) THEN
    ALTER TABLE public.execution_check ADD CONSTRAINT fk_v21_12_execution_check FOREIGN KEY (plan_id, plan_version, approval_id) REFERENCES public.allocation_approval (plan_id, plan_version, id);
  END IF;
END $fk$;

CREATE TEMP TABLE payday_v21_pred_probe (LIKE public.allocation_execution) ON COMMIT DROP;
CREATE UNIQUE INDEX payday_v21_pred_probe_idx ON pg_temp.payday_v21_pred_probe (item_id) WHERE execution_kind = 'MOCK_APPROVED' AND status = 'PENDING';
DO $idx$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_index i JOIN pg_class ix ON ix.oid=i.indexrelid JOIN pg_index e ON e.indexrelid='pg_temp.payday_v21_pred_probe_idx'::regclass JOIN pg_class ex ON ex.oid=e.indexrelid WHERE i.indrelid='public.allocation_execution'::regclass AND ix.relname='ux_execution_pending_item' AND i.indisunique AND i.indisvalid AND i.indisready AND i.indpred IS NOT NULL AND i.indnkeyatts=1 AND i.indnatts=1 AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(i.indkey::smallint[]) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=i.indrelid AND a.attnum=k.num)=ARRAY['item_id']::text[] AND NOT i.indnullsnotdistinct AND ix.relam=ex.relam AND i.indclass=e.indclass AND i.indcollation=e.indcollation AND i.indoption=e.indoption AND pg_get_expr(i.indpred,i.indrelid)=pg_get_expr(e.indpred,e.indrelid)) THEN
    IF to_regclass('public.ux_execution_pending_item') IS NOT NULL THEN
      RAISE EXCEPTION 'Unexpected partial unique index definition: ux_execution_pending_item';
    END IF;
    CREATE UNIQUE INDEX ux_execution_pending_item ON public.allocation_execution (item_id) WHERE execution_kind = 'MOCK_APPROVED' AND status = 'PENDING';
  END IF;
END $idx$;
DROP TABLE pg_temp.payday_v21_pred_probe;

CREATE TEMP TABLE payday_v21_pred_probe (LIKE public.allocation_item_funding) ON COMMIT DROP;
CREATE UNIQUE INDEX payday_v21_pred_probe_idx ON pg_temp.payday_v21_pred_probe (item_id, reservation_id) WHERE reservation_id IS NOT NULL;
DO $idx$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_index i JOIN pg_class ix ON ix.oid=i.indexrelid JOIN pg_index e ON e.indexrelid='pg_temp.payday_v21_pred_probe_idx'::regclass JOIN pg_class ex ON ex.oid=e.indexrelid WHERE i.indrelid='public.allocation_item_funding'::regclass AND ix.relname='ux_funding_reservation' AND i.indisunique AND i.indisvalid AND i.indisready AND i.indpred IS NOT NULL AND i.indnkeyatts=2 AND i.indnatts=2 AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(i.indkey::smallint[]) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=i.indrelid AND a.attnum=k.num)=ARRAY['item_id','reservation_id']::text[] AND NOT i.indnullsnotdistinct AND ix.relam=ex.relam AND i.indclass=e.indclass AND i.indcollation=e.indcollation AND i.indoption=e.indoption AND pg_get_expr(i.indpred,i.indrelid)=pg_get_expr(e.indpred,e.indrelid)) THEN
    IF to_regclass('public.ux_funding_reservation') IS NOT NULL THEN
      RAISE EXCEPTION 'Unexpected partial unique index definition: ux_funding_reservation';
    END IF;
    CREATE UNIQUE INDEX ux_funding_reservation ON public.allocation_item_funding (item_id, reservation_id) WHERE reservation_id IS NOT NULL;
  END IF;
END $idx$;
DROP TABLE pg_temp.payday_v21_pred_probe;

CREATE TEMP TABLE payday_v21_pred_probe (LIKE public.allocation_item_funding) ON COMMIT DROP;
CREATE UNIQUE INDEX payday_v21_pred_probe_idx ON pg_temp.payday_v21_pred_probe (item_id, source_item_id) WHERE source_item_id IS NOT NULL;
DO $idx$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_index i JOIN pg_class ix ON ix.oid=i.indexrelid JOIN pg_index e ON e.indexrelid='pg_temp.payday_v21_pred_probe_idx'::regclass JOIN pg_class ex ON ex.oid=e.indexrelid WHERE i.indrelid='public.allocation_item_funding'::regclass AND ix.relname='ux_funding_source_item' AND i.indisunique AND i.indisvalid AND i.indisready AND i.indpred IS NOT NULL AND i.indnkeyatts=2 AND i.indnatts=2 AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(i.indkey::smallint[]) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=i.indrelid AND a.attnum=k.num)=ARRAY['item_id','source_item_id']::text[] AND NOT i.indnullsnotdistinct AND ix.relam=ex.relam AND i.indclass=e.indclass AND i.indcollation=e.indcollation AND i.indoption=e.indoption AND pg_get_expr(i.indpred,i.indrelid)=pg_get_expr(e.indpred,e.indrelid)) THEN
    IF to_regclass('public.ux_funding_source_item') IS NOT NULL THEN
      RAISE EXCEPTION 'Unexpected partial unique index definition: ux_funding_source_item';
    END IF;
    CREATE UNIQUE INDEX ux_funding_source_item ON public.allocation_item_funding (item_id, source_item_id) WHERE source_item_id IS NOT NULL;
  END IF;
END $idx$;
DROP TABLE pg_temp.payday_v21_pred_probe;

CREATE TEMP TABLE payday_v21_pred_probe (LIKE public.allocation_approval) ON COMMIT DROP;
CREATE UNIQUE INDEX payday_v21_pred_probe_idx ON pg_temp.payday_v21_pred_probe (plan_id) WHERE revoked_at IS NULL;
DO $idx$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_index i JOIN pg_class ix ON ix.oid=i.indexrelid JOIN pg_index e ON e.indexrelid='pg_temp.payday_v21_pred_probe_idx'::regclass JOIN pg_class ex ON ex.oid=e.indexrelid WHERE i.indrelid='public.allocation_approval'::regclass AND ix.relname='ux_approval_active_plan' AND i.indisunique AND i.indisvalid AND i.indisready AND i.indpred IS NOT NULL AND i.indnkeyatts=1 AND i.indnatts=1 AND (SELECT array_agg(a.attname::text ORDER BY k.ord) FROM unnest(i.indkey::smallint[]) WITH ORDINALITY AS k(num,ord) JOIN pg_attribute a ON a.attrelid=i.indrelid AND a.attnum=k.num)=ARRAY['plan_id']::text[] AND NOT i.indnullsnotdistinct AND ix.relam=ex.relam AND i.indclass=e.indclass AND i.indcollation=e.indcollation AND i.indoption=e.indoption AND pg_get_expr(i.indpred,i.indrelid)=pg_get_expr(e.indpred,e.indrelid)) THEN
    IF to_regclass('public.ux_approval_active_plan') IS NOT NULL THEN
      RAISE EXCEPTION 'Unexpected partial unique index definition: ux_approval_active_plan';
    END IF;
    CREATE UNIQUE INDEX ux_approval_active_plan ON public.allocation_approval (plan_id) WHERE revoked_at IS NULL;
  END IF;
END $idx$;
DROP TABLE pg_temp.payday_v21_pred_probe;
