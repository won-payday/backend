-- =====================================================================
-- WON Life Planning - DB 초기화 SQL (JPA가 만들지 못하는 것만)
--  * 실행 시점: 앱이 켜질 때 Hibernate(ddl-auto)가 테이블을 만든 "다음"
--    (application.yml: spring.jpa.defer-datasource-initialization=true)
--  * 매번 실행되므로 모든 문장은 여러 번 실행해도 안전하게(IF NOT EXISTS) 씁니다.
--  * 전체 테이블 설계는 docs/erd/schema.sql(참고용), 규칙은 docs/erd/DB_RULES.md
--  * 이 파일에 무언가를 추가하면 docs/erd/schema.sql 도 같은 PR에서 맞춥니다.
-- =====================================================================

-- 1) pgvector 확장: AI 검색(RAG)용 벡터 타입. 확장 설치는 Hibernate가 못 함
--    로컬 DB 이미지는 pgvector/pgvector:pg17 이어야 합니다 (README 참고)
CREATE EXTENSION IF NOT EXISTS vector;

-- 2) 벡터 저장소: Entity가 아니라 Spring AI(PgVectorStore)가 직접 읽고 쓰는 테이블
--    구조는 Spring AI 기본값과 같게 둡니다. 차원(1536)은 임베딩 모델과 반드시 같아야 함
CREATE TABLE IF NOT EXISTS vector_store (
    id        UUID DEFAULT gen_random_uuid() PRIMARY KEY,
    content   TEXT,
    metadata  JSON,
    embedding VECTOR(1536)
);
-- 벡터 전용 인덱스(HNSW)는 JPA @Index로 표현할 수 없음
CREATE INDEX IF NOT EXISTS spring_ai_vector_index
    ON vector_store USING HNSW (embedding vector_cosine_ops);

-- 3) 조건부(WHERE) 인덱스: JPA @Index로 표현할 수 없음
--    해당 Entity가 아직 없으면(테이블이 없으면) 건너뛰고, 다음 실행 때 만듭니다.
DO $$
BEGIN
    -- 분석 회차당 선택된 대안은 1개만
    IF to_regclass('public.alternatives') IS NOT NULL THEN
        CREATE UNIQUE INDEX IF NOT EXISTS uq_alt_selected ON alternatives (run_id) WHERE is_selected;
    END IF;
    -- 사용자당 진행 중(ACTIVE) 실행 계획은 1개만
    IF to_regclass('public.action_plans') IS NOT NULL THEN
        CREATE UNIQUE INDEX IF NOT EXISTS uq_plan_active ON action_plans (user_id) WHERE status = 'ACTIVE';
    END IF;
    -- 판매 중인 상품만 유형별로 빨리 찾기
    IF to_regclass('public.products') IS NOT NULL THEN
        CREATE INDEX IF NOT EXISTS idx_products_type ON products (product_type) WHERE is_active;
    END IF;
END
$$;
