# 우리WON 페이데이 — DB 생성·변경 기준

> 최초 작성: 박은비 (2026-11-25) · 페이데이 전환 개정: 2026-11-30 (#30, #31)
> ERD v0.1 원본 · 팀 피드백 · DB 보완안 (Notion 원본 링크는 후속 등록 예정; [등록 목록](../README.md#원본-링크-등록-체크리스트-후속-작업) 참조)

## 1. 기본 원칙

- PostgreSQL 17, Spring Data JPA Entity 기반 테이블 관리. Flyway 미사용.
- 금융 계산·검증은 MVP에서 Java 백엔드가 담당하며 AI는 검증된 사실에 기반한 전략 판단·설명을 담당한다. DB는 상품·약정·고객 계약·거래·배분 및 실행 데이터와 근거를 제공한다.
- 실제 상품 공시/약정과 모의 고객 금융 데이터의 출처 및 확인 상태를 구분한다. 미확인 값은 NULL 및 UNKNOWN으로 표현한다.
- 금융 계산은 기존 독립 기대값으로 검증한다. RAG/pgvector는 후속 개선으로 보류한다. 기존 PostgreSQL 이미지 및 런타임 이름을 유지한다.

## 2. 생성 및 초기화

- 로컬에서는 Hibernate `ddl-auto: update`로 Entity 정의를 반영한다. 참고용 DDL은 자동 실행하지 않는다.
- JPA로 표현할 수 없는 v2.1 복합 FK 12개·부분 UNIQUE INDEX 2개는 #13 [보완 SQL](changes/20261202_v21_constraints.sql)로 관리한다. [DB 최초 적용/검증 및 복구 절차](v2.1/DB_REVIEW_WORKFLOW.md)에 따라 실제 대상/권한·백업·재실행 안전성을 확인하고 인프라 승인 경로 없이 직접 DDL을 실행하지 않는다. 기존 일반 인덱스 11개 및 Hibernate 실제 스키마 대조를 별도 검증한다.
- 기존 pgvector, vector_store, HNSW 및 이전 기획용 조건부 인덱스와 SQL 자동 초기화 설정은 제외한다. 현재 v2.1의 부분 UNIQUE INDEX 2개는 무결성에 필요한 별도 보완 대상으로 구분한다.
- Seed/Fixture는 모의 데이터만 포함하고 참조용 DDL과 구분한다. 시연 정답을 LLM 입력으로 고정하지 않는다.

## 3. 설계 문서

- 최신 승인 버전 및 파일 구성은 [ERD 관리 README](README.md)를 기준으로 확인합니다. 실제 승인된 버전이 없거나 문서가 누락되면 담당자에게 확인합니다.
- 주요 설계 기준선만 버전 폴더로 보존하고 사소한 수정은 Git commit/PR로 추적합니다. [CHANGELOG.md](CHANGELOG.md)에 상태, 변경 사유, 영향 범위, Issue/PR을 기록합니다.
- 각 기준선은 Mermaid ERD.md와 DATA_DICTIONARY.md를 필수로 관리합니다. 참고용 PostgreSQL schema.sql은 권장, 모의 seed.sql과 이미지/DBML 원본은 선택입니다. 데이터 사전에는 타입·PK/FK·NULL·DEFAULT·제약·인덱스·관계·업무 의미·단위·상태·출처·기준일·갱신 시점을 정의합니다.
- 최초 설계 확정은 문서 PR로 먼저 진행할 수 있습니다. 구현 이후 실제 스키마 변경은 ERD·데이터 사전·Entity 및 관련 DTO/API/AI 계약/fixture를 동일 PR에서 맞춥니다. 참고 DDL이 존재하면 함께 수정합니다.
- 승인된 설계가 구현 목표이며 실제 DB 매핑은 Entity가 담당합니다. 불일치가 발견되면 담당자에게 보고하고 임의로 테이블/컬럼을 추가하지 않습니다.
- 이전 Life Planning DB v0.4 및 관련 자료는 [archive](../archive/life-planning/README.md)에 보존하며 현행 설계 또는 실행 파일로 사용하지 않습니다.

## 4. 이름 및 타입

| 항목 | 기준 |
| --- | --- |
| 테이블 | 단수형 snake_case 기본(예: bank_account), 기존 users 유지 제안. ERD 확정 시 합의 |
| 컬럼 | snake_case, Java camelCase, 필요한 경우 명시적 @Column/@Table |
| PK | BIGINT / Long, IDENTITY 기본. 1:1 공유 PK 등은 설계에 따름 |
| FK | 대상 식별자_id, @ManyToOne(fetch = FetchType.LAZY) 기본 |
| 원화 금액 | BIGINT / Long. 음수 허용 여부는 의미에 따라 구분 |
| 금리·비중 | NUMERIC / BigDecimal, 비율 단위 제안: 3.2%=0.032, 0.2%p=0.002, 40%=0.40. DB·DTO·LLM 동일 단위 합의 후 적용 |
| 상품/기관 코드 | VARCHAR / String, 앞자리 0 보존 |
| 좌수·기준가격 | NUMERIC / BigDecimal |
| 날짜·시각 | DATE / LocalDate, TIMESTAMPTZ / OffsetDateTime |
| 상태 | EnumType.STRING, 미확인과 0/false 구분 |
| JSONB | @JdbcTypeCode(SqlTypes.JSON), 원본/약정 및 최종 적용·승인·실행 근거, 기한부 analysis_session 최소 상태만 저장; 영구 분석 이력 금지 |
| 공통 컬럼 | 일반 Auditing 대상: 두 컬럼이 모두 있으면 BaseTimeEntity, 생성만 CreatedTimeEntity, 수정만 UpdatedTimeEntity, 없으면 미상속. analysis_session은 업무 시각 직접 관리 예외 |
| 제약 | @Table uniqueConstraints/indexes, @Check 등 사용; 실제 DB 제약 생성 확인 |

공통 시간 매핑은 최신 ERD v2.1의 각 테이블에 존재하는 컬럼에 맞춘다. `analysis_session`은 일반 감사용 시각이 아니라 세션 유효성의 업무 시각을 함께 관리하므로 예외로 둔다. 서비스가 DB 기준 현재시각으로 created_at(생성 시 고정), updated_at, expires_at, absolute_expires_at 및 work_expires_at을 검증하고 필요한 변경을 짧은 트랜잭션/조건 갱신(CAS)으로 처리한다. GET/폴링은 시각·TTL을 변경하지 않으며, 생성·상태 변경·만료/작업권 정책은 [저장 계약](v2.1/STORAGE_CONTRACT.md) 및 후속 #21/#22 구현에서 검증한다. Auditing은 UTC 시각을 사용하고 KST 업무일과 분리한다. 업무 버전과 JPA 낙관적 잠금 버전은 분리한다. 상태값은 EnumType.STRING으로 저장하며 REST/AI 변환은 FinanceEnumMapper 경계에서 수행한다. [JPA 매핑 명세](v2.1/JPA_IMPLEMENTATION.md).

## 5. 데이터 무결성

- 동일 급여 거래별 최종 선택·적용 계획 한 건 유지(고객/원본 거래 식별자 범위에 맞는 UNIQUE). 완료 거래가 있는 계획 단순 덮어쓰기 금지. 중간 분석·질문·후보·회의·미리보기는 PostgreSQL analysis_session 한 행에 임시 저장하고 적용·취소·만료 시 삭제한다. [저장 계약](v2.1/STORAGE_CONTRACT.md). 실제 Entity·FK 및 변경 SQL은 #48 후속 리뷰·승인 후 적용한다.
- 동일 원본 금융 거래 중복 적재 금지(출처·계좌·원본 ID 기준; 원본 ID 미제공 시 별도 식별 정책 필요).
- 거래 분류와 소비/현금흐름 반영 여부를 구분하며 카드 사용·카드대금 및 본인 계좌 이동의 중복 집계를 막는다.
- 계획액, 기존 확보액, 실제 실행액, 미실행액을 구분하고 부분 실행을 기록한다. 고객의 승인 및 실제 실행 결과를 보존한다.
- 상품 마스터·적용 약정·고객 계약을 분리하고 금리/조건 출처와 기준시점을 관리한다.
- AI에는 역할별 필요한 데이터만 전달하며 개인정보 마스킹 및 로그 노출 방지를 적용한다.
- LLM의 자체 검산은 독립 검증이 아니다. 기존 독립 기대값으로 Java 금융 계산을 검증한다.

## 6. 변경 절차

1. Issue에 변경 대상·사유를 작성하고 DB 담당자 및 관련 개발자와 공유한다.
2. ERD/데이터 사전을 먼저 수정하고 참고용 DDL이 있으면 함께 수정한다. 최초 설계 확정은 문서 PR로 분리할 수 있다.
3. Entity/Repository/DTO 및 관련 API·Fixture를 함께 수정한다.
4. 로컬 PostgreSQL에서 테이블, 컬럼, 제약조건, 기존 데이터 영향을 확인한다.
5. `db: 요약 (#이슈)` PR에서 관련 자료와 검증 결과를 함께 리뷰한다.
6. 컬럼명 변경·삭제·타입 변경·NOT NULL 추가는 사전 공유하고 필요한 적용 SQL을 `docs/erd/changes/YYYYMMDD_description.sql`에 기록한다. 기존 데이터 백업 및 적용 검증 후 담당자가 실행한다.
7. 12/2 오전 개발 완료 이후 큰 구조 변경은 팀과 협의한다.

`ddl-auto: update`는 스키마를 갱신하지만 이름 변경, 삭제, 데이터 변환 등 모든 변경을 안전하게 처리하는 마이그레이션 도구가 아니다. DB 전체 초기화는 연결 대상 확인 및 필요한 모의 데이터 백업/복원 절차를 갖춘 개인 로컬 DB에서만 허용한다. 공유 DEV 및 배포 DB에서 전체 초기화 금지. #13은 빈 DB 최초 적용에만 사용한다. #70의 합성 DEV 운영 방향은 별도 [대상·보존·승인 절차](v2.1/dev-apply/README.md)에 따르며 사용 동의가 전체 초기화 또는 데이터 삭제 승인을 뜻하지 않는다. 기존 데이터가 있는 DB는 Hibernate 기동 전 읽기 전용 조사, 영향/백업 및 별도 승인된 변경 SQL·복구 계획을 마련한다.

## 7. 환경별 관리

| 환경 | 기준 |
| --- | --- |
| 개인 로컬 | update, postgres:17 유지 |
| 테스트 전용 DB | create-drop 제안(공유 DB 사용 금지) |
| 공유 DEV | update, 변경 사전 공유 및 데이터 보존 |
| 배포 | 현재 설정 유지. 스키마 안정화 후 승인된 SQL 적용 및 validate 전환 제안 |

프로필 설정의 실제 변경 및 배포 정책은 인프라 담당과 합의 후 별도 PR에서 적용한다.

## 8. PR 체크

- [ ] 최신 승인 ERD 확인, Entity·ERD·데이터 사전·참고용 DDL(있는 경우) 일치
- [ ] README 승인 버전 및 CHANGELOG 변경 사유·관련 PR 확인
- [ ] 관련 API 및 AI DTO, 금액·금리·비중 단위 확인
- [ ] 중복 방지·부분 실행·데이터 출처 및 개인정보 확인
- [ ] 기존 데이터 영향 및 필요한 변경 SQL 공유
- [ ] 로컬/테스트 DB 검증 및 실제 결과 기록

테이블명, 비율 단위 및 배포 validate 전환은 팀 확정 전 제안이다. 영구 분석 이력 미저장 및 PostgreSQL 임시 세션은 최신 확정 결정이며 실제 구현은 #65 후속.
