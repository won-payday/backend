# 우리WON 페이데이 ERD v2.1 — 최종 v5 정합화

> 2026-12-07 develop fce563e (#164 포함) 정적 대조 기준: 42개 테이블 / 666개 컬럼. #153 미배분액, #154 알림 3테이블, #156 표시 회사명 컬럼 병합. 정식 설계 승인 및 실제 DEV 적용·FE/모델 통합 검증 별도. [#70 운영 가이드](dev-apply/README.md).

> #153 당시 39/642 → #154 42/665 → #156 42/666. 현재 모델 단일 FK 114개 + 복합 FK 12개, CHECK 231개, UNIQUE 54개, 명시적 인덱스 15개(일반 13, 부분 UNIQUE 2). [PWA 연동](../../api/PUSH_IMPLEMENTATION.md).

## 기준 및 파일

- 최종 기획안 최신 본문 및 담당자 결정, [AI 계약 #52](https://github.com/won-payday/backend/pull/52). 기존 HTML 미대조, 원본 프롬프트 ZIP/입력 MD의 기존 대조는 #52 당시 제공본 기준. 최신 12/04 원문 및 AI 계약 전환은 #24 후속.
- [ERD](ERD.md) · [데이터 사전](DATA_DICTIONARY.md) · [참고 SQL](schema.sql) · [모델 원본](schema_model.json) · [실제 PK/FK 관계 그림](ERD_RELATIONSHIPS.svg) · [저장 흐름도](STORAGE_FLOW.svg).
- [저장 방식 결정](SESSION_DECISION.md) · [저장/적용 계약](STORAGE_CONTRACT.md) · [무결성 및 실행 규칙](INTEGRITY_RULES.md) · [계산 계약](CALCULATION_CONTRACT.md) · [리뷰 내역](REVIEW_RESPONSE.md) · [진단 SQL](INTEGRITY_AUDIT.sql).
- [참고 SQL/사전/ERD 생성기](render_reference.mjs): node docs/erd/v2.1/render_reference.mjs --check. --write는 파일 재생성만 하며 DB에 연결하지 않는다. [이전 금융 API 매핑](../archive/v2.0/MYDATA_MAPPING.md), [ID 로그인](LOGIN_ID.md).

## 핵심 변경

| 영역 | 변경 |
|---|---|
| 분석 중 데이터 | analysis_run / ai_analysis / ai_question / allocation_candidate / ai_meeting_message 영구 테이블 제외. PostgreSQL analysis_session 한 행에 기한부 임시 저장. 공통 자료/질문/미선택안/첫 발표·선택 의견/원안·수정 미리보기는 세션 종료 후 조회 불가. |
| 사용자 설정 | target_stable_ratio, target_risk_ratio, target_asset_score 및 목표 분류표 버전 제거. living_account_id를 payday_setting의 단일 기준으로 사용, 기존 bank_account.is_living_account 제거. 급여/생활비 계좌 소유권 복합 FK. |
| 계획 | 최종 적용 시에만 급여당 하나의 allocation_plan 생성. 동일 적용 요청 재전송만 재사용하며 확정 후 재분석/재적용 금지. 최신 업무 버전, 선택 역할, 적용 데이터 및 정책 버전. 분석/후보 FK 및 과거 원안/수정 JSON 제거. 최신 applied_session_id·apply_request_fingerprint만 적용 재전송 확인에 사용. |
| 항목 | 현재 plan_version과 일치하는 적용 항목만 현재 배분으로 합산. 목적 7종, 출금계좌 및 실행일 계약. 기존 승인·실행 증빙 보존; 신규 재적용은 MVP 제외. |
| 승인 | allocation_approval: 실제 승인 버전과 불변 조건, 무효화 이력. 유효 승인 한 건. |
| 실행 | PENDING/UNKNOWN/성공 계획 덮어쓰기 차단, 접수 시 승인·버전·확인 참조·스냅샷 보존. 계획/버전과 항목·승인 복합 FK, 실행 직전 잠금 후 일치 검증. 기존 3단계 트랜잭션과 실패 복구 유지. |
| 금융 데이터 | 고객 계약/공시/거래/보유 원천 유지. v5 정규화 금리 범위, 위험등급 검증. 현재 구성만 산출, 증권 입금은 매수 아님. |

## 구현 연결 및 데이터 보존

- 기존 고객 원천에서 P01~P05 정상 시연 데이터를 정합화했다. 상품 24행 + 고객 527행 = 551행. 기존 목적성 확보금 삭제; 고객 계좌 잔액 및 예정 원천은 배분 재원과 별개. [시연 데이터](../../seed/v2.1/README.md).
- 상품 약정은 product_terms.rules_json 및 고객 적용 약정 ID를 통해 읽고 공식 출처·조항·버전과 확인 상태를 유지. 적용 금리·절사·중도해지·과세·한도 및 위험등급·거래 상태는 [계산 계약](CALCULATION_CONTRACT.md) 참조. 미확인 주문은 null, 확인된 0건만 [].
- #66의 v2.1 Entity/Repository 매핑 및 #60 최신 Seed는 develop에 병합되었다. #13의 [DB 최초 적용·검증 및 복구 절차](DB_REVIEW_WORKFLOW.md)는 자동 생성과 명시적 보완 제약을 분리하고, 실제 DEV 적용 승인과 별도로 격리 검증한다. #65의 이전 v2.0 통합/AI 조립기는 보존 이력이며 #24에서 최신 AI 입력으로 연결한다. #50 API/Mock/프론트 가이드도 DB 버전·승인·실행 규칙에 맞춰 개정. 문서용 SQL을 실행 리소스에 복사하지 않는다. Flyway 미사용, 공유 DB 초기화 및 자동 삭제 금지. 기존 DB에 적용하려면 백업·참조/기존 거래 확인·변경 SQL 및 복구 검증을 별도 준비한다.
- P0에서는 확정된 급여의 재분석 및 전체 재적용을 금지. 남은 항목 변경 별도 기능은 P1. 실패/보류와 실행 재확인·재승인은 계약대로 처리. 대시보드에서 EXTRA_CASH_RESERVE를 생활비와 별도로 계산하고 최신 기획의 대시보드에서는 표시/합산하지 않는다.
- 현행 정책은 [개발 기준](../../README.md) 및 계산/저장 계약을 참조한다. 과거 승인·검증 기록과 실제 최신 구현을 구분한다.

## 검증

모델·SQL·사전·ERD는 동일 생성기 기준. 현재 42/666과 이전 39개 테이블, 641개 컬럼, 110개 단일 FK + 12개 복합 FK, 224개 CHECK 조건, 49개 UNIQUE, 13개 명시적 인덱스(일반 11, 부분 UNIQUE 2). [최종 날짜별 CI](https://github.com/won-payday/backend/actions/runs/47672906154) 5/5 및 12/07 담당자 로컬 복원 검증 통과. 실제 DEV 적용 미확인.

- 유휴 TTL 30분, 최대 2시간, 청소 60초, 작업 lease 180초는 초기 설정 제안. 실제 구현·검증은 #65. [인프라 설계](https://github.com/won-payday/infra/blob/develop/docs/infrastructure.md).

- F02/F03 동의 범위·약관·만료 3컬럼, execution_check 공유 1회용 확인행 추가. [저장 계약](STORAGE_CONTRACT.md). 약관 효력/전체 동의 이력 정책 후속 확인, 약정 버전 선택은 계산 계약 및 #53/#58 테스트. SVG는 참조 엔티티를 반복 표기한 PK/FK 관계도, 전체 컬럼 및 복합 FK는 데이터 사전·SQL 참조.

## 이전 #16 추가 저장 설계 이력 (12/02, 과거 기준)

기존 #69/초기 적재 기준선(39/641)은 [고정 커밋](https://github.com/won-payday/backend/tree/a506baf1a44334cc69e3fcf3611db122ee8a5aba/docs/erd/v2.1)으로 보존한다. `finance_access_request` 1개 테이블(9개 컬럼)을 추가 제안하여 동의 세대·멱등 키 및 조회 그룹 누적 결과를 금융 원천과 분리한다. 당시 39개 테이블·515행과 승인 상태의 기록이며 현재 정상 시연 551행과 구분한다. [#16 구현 및 승인 경계](../../api/MYDATA_IMPLEMENTATION.md). 실제 DEV는 #70 및 인프라 승인된 변경 계획 전에 이 스키마로 WAS를 기동하지 않는다.

## 12/04 추가 확정 업무 의미

[12/04 확정 계약 및 현재 연동 기준](../../api/DECISIONS.md#1204-확정-계약)을 단일 정책 원문으로 사용한다. #93 머지 코드 API-07은 PREVIOUS_BUSINESS_DAY 고정·생략 허용으로 구현되었다. #96 대문자 ID CHECK도 머지되었다. 공유 DEV 배포 전 실제 서버/DB 지원을 가정하지 않는다.
39개 테이블·640개 컬럼·FK·인덱스 유지. #15에서 login_id CHECK만 대문자 영문·숫자로 강화하고 모델·참고 SQL·데이터 사전·Entity를 동기화했다. 관계 그림 구조와 급여 enum 유지. 기존 공유 DB 변경은 승인된 별도 작업이며 DEV 미변경.

### #91 최종 적용 변경 (#114 머지, 2026-12-06)
39개 테이블 / 641개 컬럼. allocation_plan.applied_source_as_of nullable TIMESTAMPTZ 1개 추가, 기존 allocation_item CHECK 한 조건만 확장(개수 유지). 기존 Seed/독립 금융 기대값 그대로. 기관 예정 납부/적금/증권 이체는 해당 계획 현금흐름 ID와 날짜를 연결하여 KEEP으로 저장한다. 직접 실행은 WAIT/NOW, 추가 상환 KEEP 금지. 기존 행의 기준시각을 추정하여 채우지 않는다. 실제 변경 SQL·승인·검증은 [DB 절차](DB_REVIEW_WORKFLOW.md) 참조.

## #152 (2026-12-07) 추가 변경 검토

39개 테이블 / 642개 컬럼 / CHECK 225조건. `allocation_plan.unallocated_amount` nullable BIGINT 추가; 신규 확정 당시 검증된 미배분액을 기록한다. 기존 NULL은 역사적 응답 유지. 원본 급여·거래·기존 계획 변경 없음. 최신 CI 및 #70 승인 전 실제 적용 금지.

### #154 PWA 병합 이력 (12/07, #153 머지 후)

당시 병합 기준 42/665. #153의 `allocation_plan.unallocated_amount`와 정확한 CHECK 보존. 기존 39/642 스키마에 알림 테이블 3개만 추가하는 [DDL](../changes/20261207_pwa_push_additive_review.sql)과 실제 격리 CI 검증 추가. 기존 39/641 또는 잘못된 #153 CHECK는 적용 대상이 아니다. #70 승인·백업/복원·실기기 검증 전 DEV 미변경.

### #155 급여 설정 재조회

#156 병합으로 #154 기준 42/665에서 42/666으로 변경. `payday_setting.company_display_name` nullable VARCHAR(100) 추가, CHECK/FK 변경 없음. 기존 행과 토큰은 보존하며 회사명을 추정하지 않는다. 실제 DEV 적용은 #70 대상 확인 및 승인 후 별도 SQL 또는 신규 archive를 사용한다.

### #206 발표 운영 상태 (검토 후보)

기존 develop 42/666/231 CHECK → 후보 43개 테이블/670개 컬럼/233 CHECK(통합 CHECK 42개). FK·UNIQUE·인덱스 및 기존 551행 금융 Seed 불변. 신규 `presentation_state` 1테이블/4컬럼, 초기 0행, 단일 행 PK 1 및 JSON 객체 제약. 고객·금융 FK 없음. Entity와 JDBC 전용 쓰기 경계, 참고 모델/DDL/사전/ERD/매핑과 검사 기준을 함께 갱신했다. 운영 승인은 미완료이며 기존 DEV에 자동 DDL/복원하지 않는다. [운영 계약](../../api/PRESENTATION_BROADCAST_IMPLEMENTATION.md), [격리 전용 보완 SQL](../changes/20261209_presentation_state_additive_review.sql).
