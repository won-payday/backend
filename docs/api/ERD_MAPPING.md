# API-ERD 대응표 — v2.1 저장 계약 기준

> [ERD v2.1 데이터 사전](https://github.com/won-payday/backend/blob/develop/docs/erd/v2.1/DATA_DICTIONARY.md), [저장 계약](https://github.com/won-payday/backend/blob/develop/docs/erd/v2.1/STORAGE_CONTRACT.md) 및 [무결성 규칙](https://github.com/won-payday/backend/blob/develop/docs/erd/v2.1/INTEGRITY_RULES.md) 참고. 현재 병합된 ERD는 설계 검토안이며 실제 DB에 적용되었다는 의미가 아니다. 아래는 주로 참조하는 테이블이며 모든 조회·검증 테이블의 완전한 목록은 아니다.

| API ID | 호출 | 주요 테이블/저장 범위 |
| --- | --- | --- |
| API-01 | GET `/api/v1/entry` | `users`, `payday_setting`, `finance_connection` |
| API-02 | POST `/api/v1/consents` | `finance_connection` (동의 범위·약관·만료) |
| API-03 | POST `/api/v1/syncs` | `finance_connection`, `finance_sync`, 기관별 계좌·거래 원천 |
| API-04 | GET `/api/v1/syncs/{syncId}` | `finance_sync` (조회 그룹 식별·복원 저장 방식 추가 확인) |
| API-05 | GET `/api/v1/assets` | `bank_account`, `savings_contract`, `securities_account`, `securities_holding`, `product_score_evidence`, `loan` |
| API-06 | 폐기 | 없음 (고객 목표 점수 설정 제외) |
| API-07 | PUT `/api/v1/settings/payroll` | `payday_setting`, `bank_account` |
| API-08 | GET `/api/v1/expenses` | `expense_schedule`, `auto_transfer`, `bank_transaction`, `card_usage`, `transaction_match` |
| API-09 | PATCH `/api/v1/expenses` | `expense_schedule`, `auto_transfer` |
| API-10 | PUT `/api/v1/transactions/{transactionId}/classification` | `bank_transaction`, `card_usage`, `transaction_match` |
| API-11 | POST `/api/v1/onboarding/complete` | `payday_setting`, `bank_account`, `finance_connection`, `finance_sync`, `expense_schedule` |
| API-12 | POST `/api/v1/internal/payroll-events` | `bank_transaction`, `payday_setting`, `payday_notification` |
| API-13 | GET `/api/v1/salaries/{salaryId}` | `bank_transaction`, `bank_account`, `allocation_plan`, `fund_reservation` |
| API-14 | POST `/api/v1/runs` | `analysis_session`, `bank_transaction`, `bank_account`, `allocation_plan` (기존 계획 확인만) |
| API-15 | POST `/api/v1/runs/{runId}/start` | `analysis_session`, `finance_connection`, 금융 원천·`product_terms` |
| API-16 | GET `/api/v1/runs/{runId}` | `analysis_session` 현재 JSONB (조회만) |
| API-17 | POST `/api/v1/runs/{runId}/questions/{questionId}/answers` | `analysis_session` 질문·구조화 답변 및 버전 |
| API-18 | GET `/api/v1/runs/{runId}/candidates` | `analysis_session` 검증된 세 후보 |
| API-19 | PUT `/api/v1/runs/{runId}/selection` | `analysis_session` 선택 원안 |
| API-20 | POST `/api/v1/runs/{runId}/revisions` | `analysis_session` 수정 미리보기 |
| API-21 | POST `/api/v1/plans/{planId}/approvals` | `allocation_plan`, `allocation_item`, `allocation_approval`, `allocation_item_funding` |
| API-22 | POST `/api/v1/plans/{planId}/items/{itemId}/executions` | `execution_check`, `allocation_execution`, `allocation_approval`, `allocation_item`, `allocation_item_funding`, `loan_repayment_quote` 및 관련 금융 원천 |
| API-23 | GET `/api/v1/executions/{executionId}` | `allocation_execution`, `allocation_item` |
| API-24 | GET `/api/v1/dashboard` | `allocation_plan`, `allocation_item`, `allocation_execution`, `planned_cashflow`, `bank_transaction`, `fund_reservation` |
| API-25 | GET `/api/v1/calendar` | `bank_transaction`, `planned_cashflow`, `allocation_execution` |
| API-26 | GET `/api/v1/plans` | `allocation_plan`, `allocation_execution` |
| API-27 | GET `/api/v1/plans/{planId}` | `allocation_plan`, `allocation_item`, `allocation_approval`, `allocation_execution` |
| API-28 | POST `/api/v1/auth/login` | `users` |
| API-29 | POST `/api/v1/plans/{planId}/items/{itemId}/execution-check` | `execution_check`, `allocation_approval`, `allocation_item`, `allocation_item_funding`, `loan_repayment_quote`, `bank_account`, `allocation_execution` |
| API-30 | POST `/api/v1/runs/{runId}/apply` | `analysis_session`, `allocation_plan`, `allocation_item`, `allocation_item_funding`, `allocation_approval`, `allocation_execution` (원자적 저장·삭제) |
| API-31 | DELETE `/api/v1/runs/{runId}` | `analysis_session` (미적용 세션 삭제) |

## 분석과 영구 저장의 경계

| 시점 | 저장 대상 |
| --- | --- |
| API-14~20 분석·선택·비교 | analysis_session 현재 상태만 갱신. 과거 분석 이력 및 영구 계획 생성 없음 |
| API-30 최종 적용 (제안) | allocation_plan과 현재 allocation_item/재원 저장 + analysis_session 삭제를 한 트랜잭션으로 수행. 실패 시 둘 다 롤백 |
| API-21 승인 | 현재 plan_version에 대한 allocation_approval 및 증빙. 승인으로 업무 버전 증가하지 않음 |
| API-29 확인 / API-22 접수 | execution_check에 만료 있는 토큰 지문 및 조건. 토큰 소비·PENDING 접수 원자 처리 |
| API-22 금융 실행 / API-23 조회 | 금융 변경과 성공 상태 함께 커밋, 실패 롤백 뒤 독립 트랜잭션 기록. GET은 조회만 |
| API-31 취소 (제안) / TTL 만료 | analysis_session 삭제. 기존 적용·승인·실행 불변 |

- API-14/15/19/20의 runId는 analysis_session ID이고 경로는 /runs 전용이다. API-30이 반환하는 영구 planId로만 /plans 승인·실행·상세 조회를 한다. 두 REST ID는 불투명 문자열로 다룬다.
- factPackVersion은 data_version, revision은 현재 요청/미리보기 세대, Plan.version/planVersion은 업무 plan_version. DB 낙관적 락 lock_version과 혼동하지 않는다.
- 적용 응답 유실은 최신 applied_session_id/apply_request_fingerprint로 대조. 기존 완료 거래나 다른 계획의 재원 의존성이 있는 경우 전체 재적용 금지. 과거 승인·실행 증빙은 보존하되 현재 배분 합계에는 현재 버전 항목만 포함한다.
- API-13은 실제 입금 날짜를 creditedDate로 반환하며 creditedAt은 필수 키다. 원천에 입금 시각이 없으면 null을 반환한다(임의 시각 생성 금지).
- API-02는 consent_scopes, terms_version, consent_expires_at 등 현재 유효 동의를 검증한다. 기관별 세부 scope 코드와 약관 기간·감사 이력 및 syncId 그룹 저장 방식은 구현 전 확인한다.
- API-21은 API-27의 approvalQuotes를 통해 고객이 확인한 lineId/quoteRef를 최신 견적·조건과 대조하고 승인 증빙에 불변 견적 근거를 남긴다. API-29는 checkRef 원문을 영구 저장하지 않는다. DB에는 지문과 서버 내부 확인 참조를 저장하며 API-22 접수의 check_ref는 내부 증빙 참조다. API-22/23은 accepted_at, request_fingerprint, 상태 및 사유를 사용한다. 타 고객 실행 정보는 노출하지 않는다.

실제 Entity/Repository, DDL, 서비스 트랜잭션은 #65 및 후속 작업 범위. 이번 PR은 API 대응 문서만 수정한다.
