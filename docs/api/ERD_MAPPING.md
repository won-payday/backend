# API-ERD 대응표 (검토안)

| ID | 호출 | ERD v2.1 참고 테이블 |
|---|---|---|
| API-01 | GET /api/v1/entry | `users`, `payday_setting`, `finance_connection` |
| API-02 | POST /api/v1/consents | `finance_connection` |
| API-03 | POST /api/v1/syncs | `finance_connection`, `finance_sync`, `bank_account`, `card`, `securities_account` |
| API-04 | GET /api/v1/syncs/{syncId} | `finance_sync` |
| API-05 | GET /api/v1/assets | `bank_account`, `savings_contract`, `securities_account`, `securities_holding`, `product_score_evidence`, `loan`, `payday_setting` |
| API-06 | PUT /api/v1/settings/asset-goal | `payday_setting` |
| API-07 | PUT /api/v1/settings/payroll | `payday_setting`, `bank_account` |
| API-08 | GET /api/v1/expenses | `expense_schedule`, `auto_transfer`, `bank_transaction`, `card_usage`, `transaction_match` |
| API-09 | PATCH /api/v1/expenses | `expense_schedule`, `auto_transfer` |
| API-10 | PUT /api/v1/transactions/{transactionId}/classification | `bank_transaction`, `card_usage`, `transaction_match` |
| API-11 | POST /api/v1/onboarding/complete | `payday_setting`, `bank_account`, `finance_connection`, `expense_schedule` |
| API-12 | POST /api/v1/internal/payroll-events | `bank_transaction`, `payday_setting`, `payday_notification` |
| API-13 | GET /api/v1/salaries/{salaryId} | `bank_transaction`, `bank_account`, `allocation_plan`, `fund_reservation` |
| API-14 | POST /api/v1/plans | `allocation_plan`, `bank_transaction`, `bank_account` |
| API-15 | POST /api/v1/plans/{planId}/runs | `analysis_run`, `allocation_plan`, `finance_sync`, `product_terms` |
| API-16 | GET /api/v1/runs/{runId} | `analysis_run`, `ai_analysis`, `ai_question`, `ai_meeting_message` |
| API-17 | POST /api/v1/runs/{runId}/questions/{questionId}/answers | `ai_question`, `analysis_run`, `ai_analysis` |
| API-18 | GET /api/v1/runs/{runId}/candidates | `allocation_candidate`, `analysis_run` |
| API-19 | PUT /api/v1/plans/{planId}/selection | `allocation_plan`, `allocation_candidate`, `analysis_run` |
| API-20 | POST /api/v1/plans/{planId}/revisions | `allocation_plan`, `analysis_run`, `ai_analysis` |
| API-21 | POST /api/v1/plans/{planId}/approvals | `allocation_plan`, `analysis_run`, `allocation_item`, `allocation_item_funding` |
| API-22 | POST /api/v1/plans/{planId}/items/{itemId}/executions | `allocation_item`, `allocation_item_funding`, `allocation_execution`, `loan_repayment_quote` |
| API-23 | GET /api/v1/executions/{executionId} | `allocation_execution`, `allocation_item` |
| API-24 | GET /api/v1/dashboard | `allocation_plan`, `allocation_item`, `allocation_execution`, `planned_cashflow`, `bank_transaction`, `fund_reservation` |
| API-25 | GET /api/v1/calendar | `bank_transaction`, `planned_cashflow`, `allocation_execution` |
| API-26 | GET /api/v1/plans | `allocation_plan`, `analysis_run`, `allocation_execution` |
| API-27 | GET /api/v1/plans/{planId} | `allocation_plan`, `allocation_item`, `analysis_run`, `allocation_execution` |
| API-28 | POST /api/v1/auth/login | `users` |
| API-29 | POST /api/v1/plans/{planId}/items/{itemId}/execution-check | `allocation_item`, `allocation_item_funding`, `analysis_run`, `loan_repayment_quote`, `bank_account`, `allocation_execution` |

신규 저장 구조가 필요한 동의·sync·로그인·온보딩·승인/확인·멱등 키 등은 [DECISIONS.md](DECISIONS.md) 참고. 테이블을 실제 수정하지 않음.

API-22/23은 allocation_execution의 접수 시각(accepted_at), 요청 해시(request_fingerprint), 상태 및 사유를 사용한다. API-29는 해당 항목의 처리 중 실행도 확인한다. [최신 실행 복구 규칙](https://github.com/won-payday/backend/blob/dc3c19a2613165631873a2a9aff285d9e721f646/docs/erd/v2.1/INTEGRITY_RULES.md#5-실행-실패와-중단-복구-p0-구현-계약). 내부 DB 필드는 REST 요청/응답에 직접 노출하지 않는다. 실제 서비스 및 Entity 반영은 후속.
