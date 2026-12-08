# API-ERD 대응표 — v2.1 저장 계약 기준

> 2026-12-03 · API v0.3.0-review 목표 계약. 최신 단계별 기능 명세 및 #88 ERD 기준. 기존 구현(9a7edcf)과 차이가 있으며 API-32는 신규 미구현, API-15/16/18/19의 클릭형 회의 전환 필요. 실제 서버/DEV 연동 완료를 의미하지 않습니다. [ERD 데이터 사전](../erd/v2.1/DATA_DICTIONARY.md), [저장 계약](../erd/v2.1/STORAGE_CONTRACT.md).

| API ID | 호출 | 주요 테이블/저장 범위 |
| --- | --- | --- |
| API-01 | GET `/api/v1/entry` | `users`, `payday_setting`, `finance_connection` |
| API-02 | POST `/api/v1/consents` | `finance_connection`, `finance_access_request` |
| API-03 | POST `/api/v1/syncs` | `finance_connection`, `finance_sync`, `bank_account`, `card`, `securities_account` |
| API-04 | GET `/api/v1/syncs/{syncId}` | `finance_sync` |
| API-05 | GET `/api/v1/assets` | `bank_account`, `savings_contract`, `securities_account`, `securities_holding`, `product_score_evidence`, `loan`, `payday_setting`, `bank_transaction`, `transaction_match` (추천 조회 전용) |
| API-07 | PUT `/api/v1/settings/payroll` | `payday_setting`, `bank_account` |
| API-08 | GET `/api/v1/expenses` | `expense_schedule`, `planned_cashflow`, `auto_transfer`, `loan_schedule`, `card_bill`, `bank_transaction`, `card_usage`, `transaction_match` |
| API-09 | PATCH `/api/v1/expenses` | `expense_schedule`, `planned_cashflow`, `analysis_session` |
| API-10 | PUT `/api/v1/transactions/{transactionId}/classification` | `bank_transaction`, `card_usage`, `transaction_match` |
| API-11 | POST `/api/v1/onboarding/complete` | `payday_setting`, `bank_account`, `finance_connection`, `expense_schedule` |
| API-12 | POST `/api/v1/internal/payroll-events` | `bank_transaction`, `payday_setting`, `payday_notification`, `payroll_event_receipt` |
| API-13 | GET `/api/v1/salaries/{salaryId}` | `bank_transaction`, `bank_account`, `allocation_plan` |
| API-14 | POST `/api/v1/runs` | `analysis_session`, `allocation_plan`, `bank_transaction`, `bank_account`, `finance_connection` |
| API-15 | POST `/api/v1/runs/{runId}/start` | `analysis_session`, `finance_sync`, `product_terms`, `planned_cashflow`, `bank_transaction`, `card_bill`, `loan_schedule`, `auto_transfer` |
| API-16 | GET `/api/v1/runs/{runId}` | `analysis_session` |
| API-17 | POST `/api/v1/runs/{runId}/questions/{questionId}/answers` | `analysis_session` |
| API-18 | GET `/api/v1/runs/{runId}/candidates` | `analysis_session` |
| API-19 | PUT `/api/v1/runs/{runId}/selection` | `analysis_session` |
| API-20 | POST `/api/v1/runs/{runId}/revisions` | `analysis_session` |
| API-21 | POST `/api/v1/plans/{planId}/approvals` | `allocation_plan`, `allocation_item`, `allocation_approval`, `loan_repayment_quote` |
| API-22 | POST `/api/v1/plans/{planId}/items/{itemId}/executions` | `execution_check`, `allocation_plan`, `allocation_item`, `allocation_approval`, `allocation_execution`, `loan_repayment_quote`, `bank_account`, `bank_transaction` |
| API-23 | GET `/api/v1/executions/{executionId}` | `allocation_execution`, `allocation_item` |
| API-24 | GET `/api/v1/dashboard` | `allocation_plan`, `allocation_item`, `allocation_execution`, `planned_cashflow`, `bank_transaction` |
| API-25 | GET `/api/v1/calendar` | `bank_transaction`, `planned_cashflow`, `allocation_execution` |
| API-26 | GET `/api/v1/plans` | `allocation_plan`, `allocation_item`, `allocation_execution` |
| API-27 | GET `/api/v1/plans/{planId}` | `allocation_plan`, `allocation_item`, `allocation_execution`, `allocation_approval`, `loan_repayment_quote` |
| API-28 | POST `/api/v1/auth/login` | `users` |
| API-29 | POST `/api/v1/plans/{planId}/items/{itemId}/execution-check` | `execution_check`, `allocation_plan`, `allocation_item`, `allocation_approval`, `loan_repayment_quote`, `bank_account`, `allocation_execution` |
| API-30 | POST `/api/v1/runs/{runId}/apply` | `analysis_session`, `allocation_plan`, `allocation_item` |
| API-31 | DELETE `/api/v1/runs/{runId}` | `analysis_session` |
| API-32 | POST `/api/v1/runs/{runId}/opinions` | `analysis_session` |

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
- 적용 응답 유실은 최신 applied_session_id/apply_request_fingerprint로 대조. 같은 급여 최종 적용 후 재적용 금지. 과거 승인·실행 증빙은 보존하되 현재 배분 합계에는 현재 버전 항목만 포함한다.
- API-13은 실제 입금 날짜를 creditedDate로 반환하며 creditedAt은 필수 키다. 원천에 입금 시각이 없으면 null을 반환한다(임의 시각 생성 금지).
- API-02는 consent_scopes, terms_version, consent_expires_at 등 현재 유효 동의를 검증한다. 기관별 세부 scope 코드와 약관 기간·감사 이력 및 syncId 그룹 저장 방식은 구현 전 확인한다.
- API-21은 API-27의 approvalQuotes를 통해 고객이 확인한 lineId/quoteRef를 최신 견적·조건과 대조하고 승인 증빙에 불변 견적 근거를 남긴다. API-29는 checkRef 원문을 영구 저장하지 않는다. DB에는 지문과 서버 내부 확인 참조를 저장하며 API-22 접수의 check_ref는 내부 증빙 참조다. API-22/23은 accepted_at, request_fingerprint, 상태 및 사유를 사용한다. 타 고객 실행 정보는 노출하지 않는다.

실제 Entity/Repository, DDL, 서비스 트랜잭션은 #65 및 후속 작업 범위. 이번 PR은 API 대응 문서만 수정한다.

API-32의 의견 상태/발언/후보는 기존 analysis_session의 현재 자료 버전 내 임시 데이터로 저장한다. 새 DB 테이블은 추가하지 않는다. 기존 목적성 확보금 테이블 2종은 제거된 상태로 참조하지 않는다.

## #140 PWA 알림 후보 (실제 운영 미검증)

| API ID | 호출 | 주요 테이블 |
|---|---|---|
| API-34 | GET `/api/v1/push/config` | 런타임 설정만 조회 |
| API-35 | PUT `/api/v1/push/subscriptions` | `push_device`, `payday_setting` |
| API-36 | DELETE `/api/v1/push/subscriptions/{deviceId}` | `push_device`, `push_client` |
| API-37 | POST `/api/v1/notifications/heartbeat` | `payday_notification`, `payday_setting`, `push_device`, `push_client`, `push_delivery` |

- API-38 GET `/api/v1/settings/payroll`: payday_setting(인증 고객 소유 행, 표시 회사명 포함), bank_account(소유 계좌 참조). 금융 원천/설정 완료 상태를 요구하지 않으며 쓰기 없음. API-07 PUT은 기존 검증 유지, 표시 회사명 추가 저장.

## #169 약관 계약 대응 (API 번호 제안)

| API | 경로 | 저장 구조 |
| --- | --- | --- |
| API-41 | GET `/api/v1/consents/documents` | 서버 원문 카탈로그(공통 문서, DB 신규 테이블 없음) |
| API-42 | POST `/api/v1/consents/service-terms` | `finance_access_request`의 CONSENT / SERVICE_TERMS 원문 스냅샷·접수 증빙; 실제 금융기관 아님 |
| API-43 | GET `/api/v1/consents/status` | `finance_access_request`, `finance_connection` 현재 효력 조회 |

기존 API-02 신규 ON의 기관별 동의 증빙 원문·해시 역시 `finance_access_request`에 저장한다. 스키마 변경 없음. [약관 계약](TERMS_CONTRACT.md) 참조.

## #196 API-44 (검토 후보)

기존 users의 고객 ID 및 현재 비밀번호 해시 확인만 수행하며 신규 고객/금융 쓰기 없음. 초대 자격의 HMAC 지문, 소비/철회 상태, 행사별 시도량은 금융 ERD와 분리된 승인된 영속 장부에 저장. [인증 운영 계약](DEMO_INVITE_IMPLEMENTATION.md). 물리 DB 변경 없음.

### #205 운영자 콘솔 (검토 후보)

물리 스키마/Entity 변경 없음. 사용자·접속·설정 현황은 users, payday_setting, finance_access_request, push_device, push_client 조회. 지급은 기존 #132 금융 원장/조회 증빙/급여 이벤트/알림 트랜잭션을 재사용. 승인 배정·서명 미리보기는 별도 런타임 설정 및 HMAC, 원장/이벤트 고유 참조로 멱등. push_delivery와 payday_notification을 읽어 앱 ACK·OS 공급자 수락·미확인 구분. 관리자 동작의 개별 요청 배치 기록은 운영 로그와 기존 급여 증빙을 사용하며 별도 영구 배치 감사 테이블은 미구현.

### #206 익명 발표 운영 상태
`presentation_state` 1테이블 4컬럼, 금융/고객 FK 없음. 공개 익명 heartbeat와 운영자 미리보기/확인/현황의 기한부 단일 행사 상태만 저장. 학생 로컬 금융 상태, JWT, 고객 연결, PWA 외부 구독 정보는 저장하지 않는다. 독립 API 문서 및 ERD 변경 검토를 참조.
