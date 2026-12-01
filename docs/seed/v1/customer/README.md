> **최신 ERD v2.1용 고객 Seed:** [v2.1 가이드](../../v2.1/README.md). 아래 원본은 v1.1 재현용이며 금융 원천과 기존 검산 데이터는 변경하지 않았습니다.

# 고객별 합성 금융 데이터 v1.1 (BE #3 / #53 / #58)

- ERD PR #48 2197b624f7ae956f2a2bf4eaedd4e4fe1c9fb0ec 및 AI PR #52 리뷰 기준. 모든 고객 정보 합성, 실제 개인정보/비밀번호/키 없음. example.invalid 이메일과 로그인 비활성 sentinel hash. 상품 master 공식 출처와 모의 고객 계약 분리.
- customer_seed.json: 482행, 25개 테이블. profiles는 서비스 입력/기존 확보금/선호도(정규 테이블 아님); _key 및 FK 문자열은 논리키. KRW 정수, DECIMAL_RATIO, KST. 4개 모의 적용약정 별도. P01/WON 만기 2027-05-11, S05 180일은 별개 사례. 증권 보유 평가·매입·분류 합성, 순수 예수금과 평가액 별개. 적금 10회 인정은 모의 판정, 실제 인정 미확인.
- 5명 모두 3개 완료 급여 주기 및 11/25 현재 거래. P01은 검산 시트 기준 급여 320만, 생활비125만, 대출50만, 적금60만, 본인 이동85만, 급여계좌345만, 기타535만, 금융자산2320만(급여 포함), 대출8500만. 과거 적금 11/7건 전체, 카드 4청구월(현재 확정 미납 포함)·취소, 정기 상환 3건·예정, Q001~Q003. P02 대출 조회 성공 0건; P03 급여200만·필수 생활비140만+대출70만(희망 저축5만 별도); P04 우대조건 직전; P05 대출 실패·카드 부분 조회/청구 실패·증권 미연결. P02~P05 나머지 수치와 일정, 카드 승인·청구·취소, 대출 원리금 분해, 거래일·기초잔액 등 신규 합성 가정. 미래 원리금 분해와 실은행 견적은 미확인 null. 대출 lifetime 전체 이력 없음. 증권 기간 시작 예수금999,000원+합성 이자1,000원. 카드 결제 20일 휴일 이월, 마감 24일 전월(모의). 승인과 청구 출금 중복 금지, 본인 계좌 이동 통합 소비/순현금흐름 제외. Q004~Q006은 테스트 전용.
- mydata_projections.json: MYDATA_MAPPING.md 15개 영역 선별 필드 투영, 실제 API 응답/완전 provider schema 아님. 메타 mock wrapper, 코드표·필수값 미확인 null/생략, 가명 ID만. 실제 DTO/인증 검증 별도. BANK-004 투영은 적금 전체 납입을 포함해 공통 조회 메타 기간과 다를 수 있으며 실제 호출 단위별 완전한 응답을 뜻하지 않음.
- customer_debt_input.json: P01 이전 debt-input에 상환·예정 지출 연결. 독립 기대값 미포함. 기존 테스트 fixture는 변경 없음. 미래 원리금 분해 null, 총 50만 plannedCashflows에서 확인, 중복 합산 금지.
- seed_customers.sql: 별도 개인 PostgreSQL 17 DB 이름 payday_seed_review만 허용. PR #48 schema.sql, seed_products.sql 먼저. 기존 고객/모의 약정 중복은 오류/롤백. 기존 상품 code를 사용해 내부 PK 연결, RETURNING id. 본 SQL이 Q001~Q003 포함하므로 별도 seed_repayment_quotes.sql 중복 실행 금지. 로그인 테스트용 사용자 아님. 
- 재현이 필요한 경우에만 아래 명령을 저장소 루트에서 실행합니다. 기존 데이터가 없는 별도 개인 검토 DB `payday_seed_review`가 준비되어 있어야 합니다. 현재 archive/v2.0 DDL은 당시 커밋과 동일하지 않으므로 원본 커밋을 고정합니다. v2.1 DDL과 혼용하지 않습니다.

```bash
git fetch origin 2197b624f7ae956f2a2bf4eaedd4e4fe1c9fb0ec &&
ddl="$(mktemp)" &&
git show 2197b624f7ae956f2a2bf4eaedd4e4fe1c9fb0ec:docs/erd/v2.0/schema.sql > "$ddl" &&
psql -d payday_seed_review -v ON_ERROR_STOP=1 -f "$ddl" &&
psql -d payday_seed_review -v ON_ERROR_STOP=1 -f docs/seed/v1/seed_products.sql &&
psql -d payday_seed_review -v ON_ERROR_STOP=1 -f docs/seed/v1/customer/seed_customers.sql &&
psql -d payday_seed_review -v ON_ERROR_STOP=1 -f docs/seed/v1/verify_seed_counts.sql
```

실패하면 중단하고 원인을 확인합니다. 임시 DDL 파일은 확인 후 삭제하세요. 기존 DB를 삭제하거나 덮어쓰지 않습니다. 최신 v2.1에서는 이 고객 SQL을 실행하지 않습니다.
- validation.json: 열·타입·필수·FK·단순 enum·unique·잔액/납입/청구/견적 합계 정적 검사. 모든 SQL CHECK나 실제 실행을 증명하지 않음. PostgreSQL/Repository/LLM/CI/실제 provider DTO NOT_RUN. 기대값은 별도 테스트 fixtures 및 검산 시트에서만 사용.

- v1.1: 고객 Enum 167개 값 정규화, 약정 JSON에 기존 검증 상세 보존. 상품 Seed v1.1의 정규 코드와 연계. 공식 약정 및 금융 값 변경 없음. 실제 SQL 실행 NOT_RUN.

## 최신 확인 (2026-12-01)

작성자 제공 로그에서 DDL/상품/고객 SQL COMMIT과 상품 5건 확인. 고객 482건 INSERT 및 10개 임시 매핑 성공 로그. 위의 과거 NOT_RUN 기록은 최초 생성 시점 상태이며 최신 로컬 증빙은 [통합 계약 대조](../review/INTEGRATION_CHECK_2026-12-01.md)를 기준으로 한다. 전체 테이블 직접 조회는 [verify_seed_counts.sql](../verify_seed_counts.sql), Repository/실제 DTO/LLM은 별도 검증. 기존 확보금 25만원은 profiles에만 있으므로 DB 원천 확정 필요. 기존 테스트 대출 입력은 v1.1 정규화 반영, 기대값 미변경.
