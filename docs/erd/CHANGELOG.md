# 페이데이 ERD 변경 이력

이 문서는 승인된 DB 설계 기준선의 변경 이력을 기록합니다. 아직 Git에 등록된 승인 ERD는 없습니다.

## 등록 예정

| 버전 | 상태 | 설명 |
| --- | --- | --- |
| v0.1 | 원본 등록 대기 | 2026-11-30 최초 설계 기준선. 실제 원본 확보 후 보존 |
| [v2.0 (제안)](archive/v2.0/README.md) | 리뷰 중 (미승인) | 기존 ERD 18개 기반 34개 테이블 통합, 252개 API 필드 매핑. [변경 상세](archive/v2.0/CHANGELOG.md), [검증 한계](archive/v2.0/VALIDATION.md), [Issue #47](https://github.com/won-payday/backend/issues/47) |

| [v2.1 (제안)](v2.1/README.md) | 리뷰 중 (미승인) | 12/01 최종 기획 및 #52 v5 계약 정합화. 39개 테이블/641개 컬럼, PostgreSQL 임시 분석 세션 및 최종 적용안·승인·실행 분리. 관련 #47/#48/#65. |

12/01 후속 변경: ID 로그인 확정. users.login_id 1컬럼 추가, 고유/형식/필수 조건 적용, 기존 email 선택 정보로 변경. 고객 내부 ID 및 FK 유지. 실제 DB·Seed 변경은 통합 개발에서 진행.

12/01 이전 설계 리뷰 반영: 참고 DDL/사전 중복·정규식 및 FK 순서 복구, 상태/매칭/재분석/동시성·원자성·부분 인덱스 보완. v2.1 상품 식별 FK 3개, 우대실적 약정 FK 1개, 기존 재원 사용·해제 누계 2개 추가(41개/675컬럼), v2.0은 컬럼 수 유지. [반영/보류 근거](v2.1/REVIEW_RESPONSE.md). 기존 Seed 원천값 유지; 새 참조키 매핑 및 통합 구현, 실제 PostgreSQL 검증 필요.

12/01 이전 설계 추가 리뷰 반영: 모의 실행 접수/금융 실행/실패 기록 분리, 장시간 PENDING 복구 및 동일 멱등 키 재요청 규칙. allocation_execution에 accepted_at 및 request_fingerprint 추가, 처리 중 요청 유일 인덱스 및 상태 제약 보완(41개/677컬럼). 기존 Seed 및 고객 금융 값 불변, 실제 Entity·DB 적용 및 통합 테스트 필요.

12/09 거래 자동 분류: bank_transaction·card_usage에 classification_source(VARCHAR(32) NOT NULL DEFAULT 'SOURCE', CHECK SOURCE/RULE/PATTERN/CUSTOMER) 추가(43/668 → 43/670, CHECK 231 → 233조건). 기존 행은 SOURCE, mydata 동기화 digest 제외. 변경 SQL `changes/20261209_classification_source.sql`(재실행 안전, 승인·백업 후 수동 실행).

12/09 거래 자동 분류 문서 보완(스키마 변경 없음): 데이터 사전에 classification_status·classification_source 값의 의미(CANDIDATE는 고객 확인 전이라 계산 미반영 등)를, 계산 계약에 자동 분류 단계(CONFIRMED만 계산 반영, 급여 후보는 고객 확인 필요, 기타 수입 후보는 질문하지 않음)를 추가. 격리 DB에서 seed 분류와 자동 분류 결과를 비교하는 검증 테스트 추가.

## 변경 기록 양식

새 기준선 승인 또는 스키마 변경 시 아래 항목을 작성합니다.

- 버전 / 기준일 / 상태(초안·리뷰 중·승인·폐기)
- 변경 배경 및 근거
- 추가 / 변경 / 삭제된 테이블·컬럼·제약
- 영향 범위(Entity, Repository, DTO, API, AI 계약, fixture, 기존 데이터)
- 필요한 변경 SQL 및 백업·복구·검증 결과
- 관련 Issue / PR / 승인 상태

작은 수정은 Git 이력으로 추적하며 필요할 때만 새 기준선 폴더를 만듭니다. 이 문서 자체의 등록은 ERD 설계 승인이나 실제 스키마 변경을 의미하지 않습니다.

12/01 이전 v5 정합화: 기존 41/677 → 37/611. 영구 분석 테이블 5개 및 분석 FK/목표 설정 제거, living_account_id, 최신 적용 업무 버전, allocation_approval 및 실행 접수 스냅샷·복합 FK. 이전 검토안은 Git 이력 보존. #48 설계 전용, #60/#50/#65 실제 연결 후속. [저장 계약](v2.1/STORAGE_CONTRACT.md).

12/01 이전 임시 저장 결정: 37/611 → 38/628. analysis_session + 최신 적용 식별자/지문. 영구 분석 이력 미저장 유지. [결정](v2.1/SESSION_DECISION.md). 실제 DB 미적용.

12/01 추가 정합화: 38/628 → 39/641. 동의 3컬럼, execution_check 10컬럼, PK/FK 그림 및 v2.0 보관. 실제 DB 미적용.

12/02 #16 추가 제안: 39/641 → 40/650. finance_access_request 1개 테이블, 9개 컬럼, 초기 0행. 실제 DB 적용 및 정책 승인 전 Draft 검토. 기존 금융 원천 515행 유지.

## 2026-12-02 #17/#18 최초 설정 검토안
- `finance_access_request.operation`의 허용 값을 CONSENT/SYNC/EXPENSE/ONBOARDING으로 확장한다. 기관 코드는 CONSENT만 필수이며 나머지는 NULL이다.
- 정기지출 요청의 멱등 해시 및 최초 설정 완료의 현재 조회 그룹·설정 지문을 기존 접수 저장소에 기록한다. 테이블/컬럼/초기 Seed 행 수는 40/650/515 유지. 기존 데이터·독립 기대값 변경 없음.
- Hibernate update가 기존 CHECK 변경을 보장하지 않는다. [기존 CHECK 확장 SQL](changes/20261202_finance_access_request_operation.sql)과 #70 승인 가드를 재사용하는 전용 실행 도구를 추가한다. 이미 생성된 #78 DB에는 #81 배포 전 승인 경로로 적용하며, [업그레이드 절차](v2.1/DB_REVIEW_WORKFLOW.md#81-기존-check-확장)를 따른다. 실제 DEV 미적용.

### 12/02 팀 정기지출 정책 확정 후 #81 추가 변경
- 40/650 → 40/652 (기존 초기 Seed 515행 그대로). expense_schedule의 purpose(LIVING/SAVING_INVESTMENT/DEBT/CARD/OTHER, 기존 행 기본 LIVING) 및 origin_cashflow_id(동일 원천 예정 지급의 고객 수정안 FK·UNIQUE)를 추가한다. 기존 실제 금융 값 및 기대값은 변경하지 않는다.
- 독립적인 신규 고객 입력의 내용 중복 허용. API 요청 멱등은 유지. 원천 연결 수정은 원본 청구·약정·확보금과 구분하며 같은 원천의 납부 의무를 중복 산출하지 않는다.
- [지출 변경 SQL](changes/20261202_expense_schedule_purpose.sql), [기존 CHECK 변경 SQL](changes/20261202_finance_access_request_operation.sql), [적용 절차](v2.1/DB_REVIEW_WORKFLOW.md#81-기존-check-확장). 실제 DEV 변경 미수행.

### 12/02 최종 기획 반영 #17 후속 (정기지출 세부 항목·거래처)
- 40/652 → 40/654, #54 병합 후 41/658 → 41/660 (기존 초기 Seed 515행 그대로). expense_schedule에 item_type(세부 항목, NULL 허용) 및 counterparty_label(받는 분·거래처, NULL 허용)을 추가한다. name은 항목명으로 사용한다. 기존 행은 두 컬럼 NULL로 유지하며 기존 금융 값·독립 기대값은 변경하지 않는다.
- 두 컬럼은 NULL 허용 추가이므로 Hibernate update로 생성된다. 복합 CHECK(`ck_expense_schedule_erd_v21`)는 바꾸지 않으며 세부 항목과 purpose의 일치는 서버에서 검증한다. Hibernate가 만드는 item_type enum 단일 컬럼 CHECK는 [지출 변경 SQL](changes/20261202_expense_schedule_purpose.sql)의 허용 목록에 추가했다(해당 SQL은 두 컬럼을 추가하지 않음). 실제 DEV 적용 미수행.

## 2026-12-02 · #54 급여 이벤트 접수

- 적용 버전 v2.1, 기준일 2026-12-02, 리뷰 중. DEV 미적용. 관련 #54, #85, 운영 적용 #70.
- 급여 이벤트 최초 판정과 본문 충돌을 구분하기 위해 `payroll_event_receipt`와 6개 컬럼을 추가한다. 기존 테이블과 FK 구조를 보존한다. 모델은 41개 테이블·658개 컬럼, 초기 Seed는 515행이다.
- `PayrollEventReceipt` Entity와 `PayrollEventReceiptRepository`를 추가한다. API-12의 중복 접수와 알림 중복 방지에 사용하며, API-13은 급여 조회와 배분 가능액을 제공한다. 금융 원천과 독립 기대값은 변경하지 않는다. [변경 SQL](changes/20261202_payroll_event_receipt.sql)

## 2026-12-07 #70 운영 정합화

#114 머지 후 develop e274b9b 기준 39/641, 단일 FK 110·복합 FK 12, CHECK 조건 224·UNIQUE 49, 명시적 인덱스 13(부분 UNIQUE 2). 실제 모델·Entity·DDL 변경 없음. 날짜별 CI 5/5 및 12/07 담당자 로컬 복원/금융 검산/운영 SQL/백업 fingerprint 일치. [운영 가이드](v2.1/dev-apply/README.md) 및 [산출물 대조](v2.1/dev-apply/SCHEMA_REVIEW.md). 실제 DEV 미적용·공유 데이터 변경 승인 별도.

## 2026-12-07 #140 PWA 알림 검토 후보

기존 39/641 → 42/664. `push_device`, `push_client`, `push_delivery` 신규, 기존 테이블·금융 산식·Seed 값 수정 없음. 초기 신규 테이블 0행. [추가 DDL 검토안](changes/20261207_pwa_push_additive_review.sql), [연동 및 검증 계획](../api/PUSH_IMPLEMENTATION.md). 승인·DEV 적용·실제 기기 검증 별도.

- #154 정합화: #153이 develop 41e4e1c에 머지되어 39/642가 기준선이다. 이전 #154 후보 42/664는 이력으로 보존하고 현재는 42/665, CHECK 231조건(객체 41개), UNIQUE 54개, 단일 FK 114개·복합 FK 12개, 일반 인덱스 13개·부분 UNIQUE INDEX 2개. #153 금융 값과 독립 검산 및 기존 계획의 NULL 의미 보존. 실제 운영 적용 아님.

### 2026-12-07 · #155 (검토)

- `payday_setting.company_display_name` VARCHAR(100) NULL 추가. 기존 42/665 → 42/666. 기존 설정 및 원본 Seed 보존; 표시용 원문은 인증 본인 REST 조회 전용, AI·로그 제외. 별도 승인 SQL 및 검증 필요.

## 2026-12-09 · #197 발표 AI 공유 장부 (검토)

- 42/666 → 43/668. `presentation_ai_ledger(event_id UUID PK, records TEXT NOT NULL)` 추가. 기존 금융 데이터·FK·인덱스·Seed 변경 없음. 실제 운영 적용 및 통합 검증 전 승인 필요.
