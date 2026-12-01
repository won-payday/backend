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

## PR #50 리뷰 보완 계약 (2026-12-01)

- API-03/04: 최초 조회는 `consentIds`, 부분 재조회는 이전 `retryOfSyncId` + 실패한 `retryScopes`를 함께 전달한다. 새 재조회에는 새 멱등 키, 동일 키/본문 재전송은 기존 접수 결과를 반환한다. 202는 접수이며 API-04로 완료를 확인한다.
- API-13: `creditedDate`는 실제 입금 날짜, `creditedAt`은 실제 시각이 확인된 경우만 반환한다. P01의 시각은 미확인(null).
- API-17: OPTION은 optionId만, DIRECT_AMOUNT는 amountKrw만, SKIP은 둘 다 생략. 잘못된 조합은 400.
- API-20: 기존 201 Impact 대신 202 Run + 폴링은 **프론트 합의 전 제안**이다.
- API-21/22/29: 승인 항목의 `lineId`가 URL의 `itemId`이다. 임시 후보 lineId는 실행할 수 없다. READY만 만료시각 있는 확인 토큰을 발급한다. 재승인 필요 또는 차단이면 토큰 null. 변경된 조건은 기존 성공 금액을 보존하고 미실행 잔여액에 대해서만 재승인한다.
- API-22: 다른 키로 동일 항목을 실행하는 중이면 409 EXECUTION_IN_PROGRESS와 본인 `error.executionId`를 반환한다. API-23으로 상태를 확인하고 중복 실행하지 않는다.
- API-28: 미등록 ID와 비밀번호 불일치의 응답은 동일 401 INVALID_CREDENTIALS; 동일 비용의 해시 검증 경로를 사용한다.
- API-12: 모의 기관 서버 전용. 프론트에서 호출하지 않는다.
- 합성 `contract-demo-*` 예시는 API 응답 구조와 상태 전이 확인용이다. P01 금융 검증 및 실제 시연 결과가 아니며 P01 미검증 예시와 혼용하지 않는다.
