# 우리WON 페이데이 API 명세

> 2026-11-30 · v0.1.0 · **리뷰 초안, 미승인 / 미구현 계약**. 최신 승인된 REST API 기준선은 아직 없다. ERD v2.0 PR #48 및 AI 프롬프트 v3 참고. 기존 Life Planning 명세는 archive 참고용.

## 파일
- [openapi.yaml](openapi.yaml): 단일 OpenAPI 3.1 설계 원본 (24 operations, 78 schemas), 요청/응답 예시, 인증/오류/상태 정의.
- [API_RULES.md](API_RULES.md): 공통 계약, 상태 전이, 실행/멱등성, 검증.
- [SWAGGER_GUIDE.md](SWAGGER_GUIDE.md): 설계 문서와 실제 Swagger의 차이, 로컬/DEV 접근 확인.
- [CHANGELOG.md](CHANGELOG.md): 변경 이력.

## API 목록 (모두 MVP 후보, 리뷰 필요)
| ID | Method | 경로 | 기능 | 주 응답 | ERD 참고 테이블 |
| --- | --- | --- | --- | --- | --- |
| API-01 | POST | `/api/v1/auth/login` | 모의 고객 로그인 | 200 | users |
| API-02 | GET | `/api/v1/members/me` | 현재 고객 및 초기 설정 여부 | 200 | users, payday_setting |
| API-03 | GET | `/api/v1/mydata/status` | 금융정보 조회 상태 | 200 | finance_sync |
| API-04 | POST | `/api/v1/mydata/sync` | 모의 금융정보 조회 및 선택 연결 | 200 | finance_sync, bank_account, bank_transaction, card, loan, savings_contract, securities_account |
| API-05 | GET | `/api/v1/accounts` | 입출금 계좌 선택 목록 | 200 | bank_account, finance_sync |
| API-06 | GET | `/api/v1/payday/settings` | 급여 설정 조회 | 200 | payday_setting |
| API-07 | PUT | `/api/v1/payday/settings` | 급여 계좌 및 장기 목표 비중 저장 | 200 | payday_setting, bank_account |
| API-08 | GET | `/api/v1/expenses` | 등록·탐지된 지출 일정 조회 | 200 | expense_schedule, auto_transfer, card_bill |
| API-09 | POST | `/api/v1/expenses` | 정기·일회 지출 일정 등록 | 201 | expense_schedule |
| API-10 | PUT | `/api/v1/expenses/{expenseId}` | 지출 일정 수정·비활성화 | 200 | expense_schedule |
| API-11 | GET | `/api/v1/payday/deposits` | 급여 입금 후보 및 배분 가능 여부 조회 | 200 | bank_transaction, payday_setting, allocation_plan |
| API-12 | POST | `/api/v1/payday/deposits/{transactionId}/classification` | 모호한 실제 입금 성격 고객 확인 | 200 | bank_transaction, allocation_plan |
| API-13 | POST | `/api/v1/allocations` | 이번 월급 배분 분석 시작 | 202 | allocation_plan, analysis_run, bank_transaction |
| API-14 | GET | `/api/v1/allocations/{allocationId}` | 배분 계획·진행 상태·질문·결과 조회 | 200 | allocation_plan, analysis_run, ai_analysis, ai_question, allocation_item, allocation_execution |
| API-15 | POST | `/api/v1/allocations/{allocationId}/answers` | AI 질문 답변 또는 스킵 후 재분석 | 202 | ai_question, analysis_run, allocation_plan |
| API-16 | PATCH | `/api/v1/allocations/{allocationId}` | 이번 배분안 수정 및 효과 재분석 | 202 | allocation_plan, analysis_run, ai_analysis |
| API-17 | POST | `/api/v1/allocations/{allocationId}/retry` | 분석 실패·보류 후 재시도 | 202 | allocation_plan, analysis_run |
| API-18 | POST | `/api/v1/allocations/{allocationId}/confirm` | 최신 배분안 고객 확정 | 200 | allocation_plan, analysis_run, allocation_item |
| API-19 | GET | `/api/v1/allocations` | 확정 급여 배분 이력 | 200 | allocation_plan, allocation_item, allocation_execution |
| API-20 | POST | `/api/v1/allocation-items/{itemId}/execution-check` | 모의 실행 전 금액·가용액·견적 재확인 | 200 | allocation_item, allocation_execution, loan_repayment_quote, analysis_run, bank_account |
| API-21 | POST | `/api/v1/allocation-items/{itemId}/execute` | 고객 승인 후 모의 거래 실행 | 200 | allocation_item, allocation_execution, bank_account, loan_repayment, savings_deposit, bank_transaction |
| API-22 | GET | `/api/v1/allocation-items/{itemId}/executions` | 항목별 실제 모의 실행·관측 기록 | 200 | allocation_execution, allocation_item |
| API-23 | GET | `/api/v1/dashboard` | 생활비 전망·자산 비중·미실행 항목 요약 | 200 | allocation_plan, allocation_item, allocation_execution, planned_cashflow, finance_sync, securities_holding |
| API-24 | GET | `/api/v1/calendar` | 금융 캘린더 조회 | 200 | planned_cashflow, allocation_plan, allocation_item, bank_transaction |

## 선행 개발 순서
1. ERD #48과 계약 리뷰, 데이터 범위·비동기 분석·실행 정책 합의.
2. FE는 승인된 YAML로 TypeScript DTO 및 MSW; BE는 인증/공통 오류, 금융정보 조회 및 설정.
3. 배분 시작 → 조회 → 질문/수정 → 확정 → 실행 전 검토 → 승인/모의 실행 → 이력/대시보드.
4. 실제 /v3/api-docs, MockMvc 및 FE 테스트, 합성 데이터 검산 fixture와 대조.
5. DEV Gateway의 Swagger 경로는 Infra 담당과 확인.

## 결정 필요
- 비동기 202+폴링(서버 작업 복구 포함) vs 동기, AI 구조는 외부 계약과 독립.
- 급여일 이후 이미 사용된 월급의 가용원금 정책, 세 주기 미완전 조회 처리, 자산 포함 범위와 비중 단위.
- 선택 연결 상태의 지속 방식, 급여일 29~31일/휴일 이월 정책, 모의 푸시 범위.
- 원금과 날짜 수정 범위, 신규 대상 추가/확정 후 취소·해제, 비거래 항목 완료 정책, 실제 모의 잔액/납입/상환 갱신 정책.
- 투자 방향만 배분(개별 매매 제외 제안), 금융사 견적 미확인 시 보류, 도메인 오류 코드, JWT 만료/로그인 방식.
- DB 컬럼이 없는 UI 요구 및 API 명세의 enum 정규화(예정 지출/출처/확실성/지출수단, 조회 scope의 BANK 등)는 DTO 매핑 제안; DB 스키마를 임의 변경하지 않는다.

GitHub를 상세 명세의 원본으로, Notion을 목록·결정·링크로 관리한다. 신규 Notion URL은 Git에 넣지 않는다. 문서 검토/승인 이후 변경은 Issue/PR로 계약·코드·테스트·변경 이력과 함께 갱신한다.
