# DB 생성·변경 기준

> 작성: 박은비 (DB 담당) · 2026-11-25 · 관련: [참고용 DDL `schema.sql`](schema.sql), [DB 설계서](db-design.md)

이 문서는 "테이블을 어떻게 만들고, 바꿀 때 무엇을 해야 하나"에 팀원 누구에게 물어도 같은 답이 나오게 하려는 기준입니다. 규칙마다 이유를 함께 적었습니다.

## 1. 테이블은 무엇으로 만드나

| 기준 | 이유 |
| --- | --- |
| 테이블은 **JPA Entity**로 만든다. 앱이 켜질 때 Hibernate가 Entity를 보고 테이블을 만들거나 칸을 추가한다(`ddl-auto`). Flyway는 쓰지 않는다 | 팀 결정. 개발 중 테이블이 자주 바뀌어 SQL 파일을 따로 관리하지 않아도 된다 |
| JPA가 만들지 못하는 것만 **`src/main/resources/db/init/init.sql`**에 둔다: pgvector 확장, AI용 `vector_store` 테이블과 벡터 인덱스, WHERE가 붙은 조건부 인덱스 | 확장 설치·벡터 전용 인덱스(HNSW)·조건부 인덱스는 Entity 어노테이션으로 표현할 수 없다 |

`init.sql`은 Hibernate가 테이블을 만든 **다음에** 매번 실행된다(`application.yml`의 `defer-datasource-initialization: true`, `spring.sql.init`). 그래서 모든 문장을 여러 번 실행해도 안전하게(`IF NOT EXISTS`) 쓰고, 조건부 인덱스는 테이블이 있을 때만 만든다.

## 2. 설계 기준 문서는 어디에 두고, 무엇이 기준인가

| 기준 | 이유 |
| --- | --- |
| 설계 문서는 **`docs/erd/`** 한 폴더에 둔다: 참고용 DDL(`schema.sql`), DB 설계서(`db-design.md`), ERD 그림(`images/`), 이 문서 | README·AGENTS.md가 이미 `docs/erd/`를 기준 폴더로 정해 두었다 |
| `schema.sql`은 **실행하지 않는 참고용 DDL**이다. 전체 테이블을 한눈에 보는 설계 기준이다 | 실제 테이블은 Entity가 만든다. 원래 Flyway 위치(`db/migration`)에 있으면 실행 파일로 오해하기 쉬워 옮겼다 |
| 설계 문서와 Entity가 다르면 **설계 문서가 기준**이고 Entity를 맞춘다 | 기준이 둘이면 어느 쪽이 맞는지 아무도 모른다 |
| Entity, `schema.sql`, ERD는 **같은 PR**에서 함께 고친다 | 따로 고치면 하나가 반드시 뒤처진다 (AGENTS.md 4번) |

## 3. 이름과 타입

| 항목 | 기준 | 이유 |
| --- | --- | --- |
| 테이블 이름 | 복수형 snake\_case(`assets`). Entity에 `@Table(name = "assets")` 명시 | PostgreSQL 관례. 클래스명(`Asset`)과 테이블명이 다르다 |
| 컬럼 이름 | snake\_case(`user_id`). 자바 필드는 camelCase(`userId`)로 쓰면 Spring이 자동 변환하므로 `@Column(name)`은 필요할 때만 | 참고용 DDL 이름과 그대로 맞는다 |
| PK | `id` BIGINT 자동 증가 (`Long id`, `@GeneratedValue(strategy = GenerationType.IDENTITY)`) | DDL의 `GENERATED ALWAYS AS IDENTITY`와 같다 |
| FK | `대상테이블단수_id`(`user_id`), 연관관계는 `@ManyToOne(fetch = FetchType.LAZY)` 기본 | 이름만 보고 무엇을 가리키는지 알 수 있다. 필요 없는 조회를 막는다 |
| 금액 | 원 단위 정수: DB BIGINT, 자바 `long`/`Long`. 금리·비율만 `BigDecimal` + `precision`/`scale` | 소수점 오차가 없다 (AGENTS.md 2번) |
| 시각·날짜 | 시각은 TIMESTAMPTZ(`OffsetDateTime`), 날짜는 DATE(`LocalDate`) | 서버 시간대와 상관없이 같은 시각으로 저장된다 |
| 상태값 | `@Enumerated(EnumType.STRING)` + 자바 enum. ORDINAL(숫자) 금지 | DB에서 바로 읽히고, Hibernate가 허용값 CHECK를 만든다. 숫자로 두면 enum 순서를 바꿀 때 데이터가 깨진다 |
| 값 범위 검사 | DDL의 CHECK(예: `amount >= 0`)는 Entity에 `@Check`로 옮긴다 | 잘못된 값이 DB에 들어가지 않게 |
| 일반 인덱스·UNIQUE | `@Table(indexes = ..., uniqueConstraints = ...)` | 대부분의 인덱스는 Entity로 충분하다 |
| JSONB | `@JdbcTypeCode(SqlTypes.JSON)` + `@Column(columnDefinition = "jsonb")` | 분석 스냅샷·상품 원본 저장용 |
| 공통 컬럼 | 모든 테이블에 `created_at`, `updated_at` (공통 `BaseTimeEntity` 상속) | 같은 것을 테이블마다 다르게 만들지 않게 |
| 삭제 | 회원은 `deleted_at`으로 소프트 삭제 | 탈퇴해도 분석 기록 연결이 깨지지 않게 |

## 4. 바꾸고 싶을 때의 순서

1. **이슈**: 템플릿으로 만들고 라벨 `db`, WBS 4.2 핵심 기능 개발(백엔드). 어느 테이블의 무엇을 왜 바꾸는지 적는다.
2. **설계 먼저**: `schema.sql`과 ERD(`db-design.md`, 그림)를 고친다. 테이블 추가·관계 변경 같은 큰 변경은 DB 담당(박은비)에게 먼저 공유한다.
3. **Entity 수정**: 3장 기준대로 고친다.
4. **로컬 확인**: 앱을 실행하고 DBeaver로 테이블·칸이 생겼는지 본다.
5. **PR**: 제목 `db: 요약 (#이슈)`. Entity·`schema.sql`·ERD를 한 PR에.
6. **자동 반영이 안 되는 변경**(컬럼 이름 변경·삭제·타입 변경·NOT NULL 추가)이면 추가로:
   - Slack에 "로컬 DB 초기화 필요"를 공유한다. 초기화는 DBeaver에서 `DROP SCHEMA public CASCADE; CREATE SCHEMA public;` 실행 후 앱 재시작.
   - 배포 DB용 SQL을 `docs/erd/changes/YYYYMMDD_설명.sql`로 남기고, 배포 담당이 배포 전에 실행한다.
7. **12/2(M2) 이후**에는 테이블 구조를 크게 바꾸지 않는다 (팀 규칙: M2 이후 큰 리팩터링 금지).

`ddl-auto: update`는 없는 테이블·칸을 **만들기만** 한다. 이름을 바꾸면 새 칸이 하나 더 생기고 옛 칸은 그대로 남기 때문에 6번이 필요하다.

## 5. 환경별 설정

| 환경 | 설정 | 이유 |
| --- | --- | --- |
| 로컬 | `ddl-auto: update` | 개발 중 Entity가 자주 바뀐다 |
| 테스트 | `ddl-auto: create-drop` (DB를 쓰는 테스트를 만들 때 적용) | 테스트마다 깨끗한 DB에서 시작한다 |
| 배포 | 발표(12/10)까지 `update` 유지 | 보통 운영은 `validate`(검사만)로 두지만, 그러면 변경마다 사람이 SQL을 직접 실행해야 해서 프로젝트 일정상 부담이 크다 |
| 로컬 DB 이미지 | `pgvector/pgvector:pg17` (README) | `postgres:17`에는 pgvector가 없어 `init.sql`의 `CREATE EXTENSION vector`가 실패한다. 나머지는 같은 PostgreSQL 17 |
| 배포 DB | pgvector를 쓸 수 있는 PostgreSQL이어야 한다 (인프라 담당 확인) | 확장이 없으면 RAG 기능이 동작하지 않는다 |

## 6. PR 체크 (DB 변경이 있을 때)

- [ ] Entity와 참고용 DDL(`docs/erd/schema.sql`)·ERD를 함께 고쳤다
- [ ] 컬럼 이름 변경·삭제·타입 변경이 있으면 Slack에 공유하고 `docs/erd/changes/`에 SQL을 남겼다
- [ ] JPA가 못 만드는 것(확장, 벡터·조건부 인덱스)을 추가했다면 `init.sql`에 `IF NOT EXISTS`로 넣었다

> PR 템플릿의 "DB 스키마 변경: Flyway 마이그레이션 파일로 추가했습니다" 항목은 위 내용으로 바꾸자고 팀에 제안할 예정이다 (템플릿은 `.github` 저장소).
