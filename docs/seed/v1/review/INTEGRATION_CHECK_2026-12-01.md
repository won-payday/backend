# 2026-12-01 통합 계약 대조 및 로컬 실행 기록 (PR #60)

## 대상 및 상태

- ERD #48: `2197b624f7ae956f2a2bf4eaedd4e4fe1c9fb0ec` / REST #50: `6a8d39a463d4975ba104789398aaedfe3ecb8687` / AI #52: `367c08a59fffc608580add2bf31bf3a6c01c9527` / Seed #60: `cd84cf9b4091aefc7603dac677fbafd05ca2ac17`. 모두 리뷰 중이며 develop은 18801ab, 금융 도메인 Entity/Repository 미확인. 정본 PR/공유 환경은 변경하지 않음.
- 작성자가 제공한 Windows CMD 로그에서 JDK 21.0.13.1, Wrapper 8.14.3, Docker postgres:17 및 개인 payday_seed_review DB 확인. gradlew.bat test와 build 둘 다 BUILD SUCCESSFUL. DDL 34개 테이블, 상품 SQL, 고객 SQL 3개 COMMIT. 고객 SQL INSERT 0 1 492회(임시 매핑 10 + 고객 관련 482). 상품 COUNT 직접 조회 5. 로그에 git rev-parse 없음: PR 브랜치 전환은 확인되지만 정확한 실행 SHA는 직접 입증되지 않음. 개인정보·PC 경로·전체 로그는 저장하지 않음.
- GitHub Actions: 기존 cd84cf9의 PR 규칙 검사 및 CI completed/success. 본 문서 커밋 이후 CI는 새 실행 결과 확인 필요.

## Seed ↔ DDL / 데이터 사전 전수 대조 (정적)

| 항목 | 검사 수 | 오류 |
|---|---:|---:|
| 상품/고객 레코드 | 506 (28개 고유 테이블) | 0 |
| 컬럼·타입 | 6958 | 0 |
| NOT NULL (기본값 없는 컬럼) | 3712 | 0 |
| FK | 1041 | 0 |
| UNIQUE | 378 | 0 |
| 적용 행 CHECK 평가 | 1817 | 0 |
| 데이터 사전 명시 Enum | 1101 | 0 |

단순 타입/길이/참조/상태 및 CHECK 표현식의 정적 평가이며 PostgreSQL 엔진 테스트는 작성자 로그에 별도로 근거. SQL 적재 완료와 모든 테이블 재조회는 구분. [verify_seed_counts.sql](../verify_seed_counts.sql)은 조회 전용으로 28개 기대 건수 및 P01 잔액·견적을 확인. 이 SQL 자체는 아직 작성자 DB에서 실행되지 않음.

## AI 계약 전수 대조 범위

| 역할 | Schema 최상위 required 수 | 완전한 입력 fixture | 원천/남은 작업 |
|---|---:|---:|---|
| CASHFLOW | 38 | 0 | bank_transaction/card_bill/card_usage/transaction_match/planned_cashflow + 급여주기·forecastPolicy. 카드 청구/미청구 및 중복 연결, historyCycles와 원천 ID 조립 |
| LOAN | 32 | 8 | 기존 P01 고객 입력 1 + 독립 대출 fixture 7, required/type/enum/범위 등 제한적 정적 검사 오류 0. 실제 조회/실행은 후속 |
| SAVING_INVESTMENT | 40 | 0 | savings_contract/deposit/benefit/progress, securities_account/holding, payday_setting + 약정 JSON; 적용 약정 버전, fundClass/수익률·정책, assetScope·suitability nullable/UNKNOWN 정책 확인 |
| SUPERVISOR | 34 | 0 | 전문 AI의 실제 결과 및 수정/재분석 상태, budget·후보 ID 조립 |

58개 scenario input/expected ID 1:1, 중복 없음, 실제 LLM 결과 58건 NOT_RUN. 독립 기대값 운영 입력으로 보내지 않음. 모든 역할의 완성된 DTO나 실제 응답이 검증되었다는 의미가 아님.

## P0 연동 결정 요청

| 항목 | 확인 결과 | 조치 |
|---|---|---|
| P01 기존 확보금 | profiles.existingReservations에 250000, DB에는 allocation_item/plan 기존 행 없음. 급여 3200000 - 생활 1250000 - 필수대출 500000 - 신규 적금 50000 = 1400000, 대출 fixture와 일치 | 이전 확보금의 persisted source 또는 명시적인 모의 snapshot provider를 확정. 25만원을 신규 월급에서 다시 차감하지 않음 |
| 예정 대출 | P01/P03 loan_schedule 원리금 null, planned_cashflow 총액 각각 500000/700000 | 총액으로 필수 납부 확보, unknown 세부값 추정/중복 집계 금지 |
| 견적 | Q001~Q003의 quoteValidUntil 11/25 23:59:59 KST, Q002/3 실행일 12/1 | replay clock과 실제 실행일 구분, 실행일/원금별 재조회 후 승인. stale/partial/missing 실행 금지 |
| 출처 연결 | P01 sourceIds 5개 참조 발생 중 직접 DB 논리키 미해결: MOCK-SCENARIO-C(대출 1, 견적 3), P01-RES-SAVE(확보금 1) | provenance용 가명과 DB ID를 구분하여 lookup registry/adapter; 원천 없이 DB 참조라고 간주 금지 |
| 상태 경계 | DEBT↔LOAN, SCHEDULED↔PLANNED, PAID↔COMPLETED; Mapper 보존, REST 부분납부/취소는 UNKNOWN + domainStatus projection | Controller가 내부 상태/금액을 보존해 계약 확정, AI 추정을 성공·확정으로 승격 금지 |
| 감사 시각 | BaseTimeEntity allocation_plan, CreatedTimeEntity 4개, UpdatedTimeEntity payday_setting, 나머지 28개 미상속 | 실제 Entity 구현과 OffsetDateTime/TIMESTAMPTZ round-trip 및 Hibernate 스키마 검증 |
| 투자 정책 | I03 투자성향 정책 미확정 | 팀 결정 후 fixture/계약 갱신 |

실제 금융 계산/전략은 MVP LLM 담당. 정적 데이터 검사는 별도 금융 계산 엔진이 아님. 팀의 리뷰 승인 및 실제 Repository/DTO/LLM/실행 테스트 전 PR #60 Draft 유지. 공유 DEV/PRD 임의 적재 금지.

## 팀별 다음 검증

DB 담당: #48 Entity/Repository, 확보금 원천. 입출금/저축투자 담당: DTO 조립. 대출 담당: 금액·날짜·유효기간 재조회. 총괄 AI 담당: 전문 결과와 검산 58개. 인프라 담당: 공유 DEV용 Seed 적용 방식 협의. 개인 로컬 검증용 SQL은 공유 DB에 그대로 실행하지 않음.
