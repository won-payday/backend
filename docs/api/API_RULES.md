# 페이데이 REST API 공통 규칙 (v0.2.0-review)

## 기준 문서
- 최신 노션 기획안(2026-12-01 11:17) 및 이후 명시적 팀 결정이 최우선. 아직 개정되지 않은 단계별 기능 명세·기존 API 가안은 이전 식별자·경로를 참고하기 위한 자료이며, 기획과 충돌하면 최신 기획을 적용한다.
- 고객의 목표 구성 점수 직접 설정은 첫 이용 기능(API-06, P0)이며 현재 점수와 구분한다. 목표 미설정은 임의값으로 대체하지 않는다.
- 금융 효과의 비교는 동일 종료일·세후 기준으로 수행한다. 세전·미확인 결과는 근거/중간값으로 구분하며 확정 비교에 혼용하지 않는다.

## 공통 약속
- /api/v1, camelCase JSON, 기존 공통 응답 유지: 성공 {success:true,data:...,error:null}, 실패 {success:false,data:null,error:{code,message,...}}. Problem은 error 객체의 상세 모델이다. 기존 시트 RFC 9457 직접 응답 대신 팀 공통 envelope 적용. traceId/retryable/최신 버전 등의 부가 필드는 구현 제안. 202는 접수이지 금융 실행 성공 아님.
- ID는 고객용 불투명 문자열(내부 BIGINT/가명 AI 토큰과 서버에서 매핑). 원화 정수 KRW, 범위 JS 안전 정수, 금리·비중 소수(decimal ratio), 점수 1~6, 날짜 YYYY-MM-DD KST, 시각 ISO 오프셋, 모르는 값 null. 조회 성공 0건과 실패 구분. 금융 계산/검증은 백엔드, AI는 해석/판단/설명, FE는 표시만.
- 고객 로그인은 ID(`loginId`, 영문·숫자 1~10자)와 비밀번호만 사용한다. 이메일 로그인은 지원하지 않는다. DB `users.login_id`로 조회하고 비밀번호 해시 확인 후 내부 `users.id`를 인증 주체로 사용한다. 고객 JWT bearer, 로그인만 예외. 모의 기관 이벤트는 기관 전용 인증. 고객 ID는 인증에서 식별하며 모든 리소스의 소유권·관계 검증. 내부 AI 원문·개인 답변·원천 식별값·비밀값 노출 금지. 실제 기관·실거래 미연동.
- Idempotency-Key 필수 표시 요청은 고객/작업/키/본문을 결합해 중복 방지. 동일 요청은 기존 결과, 다른 본문 재사용 409. 승인/실행은 DB 잠금·원자 처리, 완료 금액을 다시 실행하지 않음. 이전 요청 결과를 먼저 조회하고 같은 키 재시도. GET 부작용 없음.
- 공통 HTTP 400 형식/401 인증/403 권한/404 대상 없음/409 상태·버전·중복/422 업무 제약/500 오류/503 일시 장애. 세부 코드 구현 필요. 새 도메인 코드를 기존 실제 ErrorCode에 등록하지 않은 상태다.

## 실행 실패·중단·재요청 처리 (API-22 / API-23 / API-29)

실행 요청을 접수(PENDING 저장)하는 것과 실제 금융 변경에 성공하는 것은 다릅니다. 백엔드는 접수 기록을 먼저 커밋하고, 금융 실행 성공 상태는 잔액·거래와 함께 커밋합니다. 실패는 금융 실행 롤백이 끝난 후 독립 트랜잭션에서 기록합니다. 서버 중단으로 오래된 PENDING이 남으면 서버가 잠금·최신 상태를 확인해 실패가 확정된 것만 복구합니다. 자동 금융 재실행은 하지 않습니다. 상세: [ERD 실행 복구 규칙](https://github.com/won-payday/backend/blob/dc3c19a2613165631873a2a9aff285d9e721f646/docs/erd/v2.1/INTEGRITY_RULES.md#5-실행-실패와-중단-복구-p0-구현-계약).

| 요청 상황 | 응답 | 프론트 처리 |
| --- | --- | --- |
| 새 실행 접수 | 202 + Receipt(PENDING) | 실행 ID와 요청 키 보존, API-23으로 결과 조회 |
| 동일 키·동일 요청 재전송 | 200 + 기존 실행 ID/현재 상태 | PENDING을 포함한 기존 상태 표시. 새 금융 실행 없음 |
| 같은 키에 다른 경로·본문 | 409 IDEMPOTENCY_CONFLICT | 기존 요청의 키·내용을 확인, 변경된 요청으로 재사용 금지 |
| 다른 키라도 같은 항목 실행 중 | 409 EXECUTION_IN_PROGRESS | 본인의 기존 executionId로 결과 조회. 새 실행 없음 |
| API-29에서 처리 중 또는 결과 미확인 발견 | 200 ExecutionCheck(BLOCKED), checkRef=null | 기존 실행 결과부터 확인. 새 실행 버튼 금지 |
| 결과 확인 불가 | 기존 ID를 확인할 수 있으면 Receipt(UNKNOWN), DB 조회 불가 시 503 | 성공/실패로 단정하지 않고 결과 확인, 다른 키 발급 금지 |
| FAILED / DEFERRED / PARTIALLY_SUCCEEDED 후 재실행 | 새 API-29 확인과 고객 확인 후 새 키로 API-22 | 실패 원인·최신 잔여액/견적·승인 조건 확인. 필요한 재승인 수행 |

동일 키·요청의 200은 기록 조회 성공이지 금융거래 성공이 아닙니다. 요청을 보낸 뒤 응답을 받지 못하여 실행 ID를 모르는 경우 원래 키와 원래 요청으로만 다시 조회/요청합니다. 기존 요청이 확인되면 그대로 반환하며 신규 견적 만료나 버전 변경만으로 기존 결과 조회를 차단하지 않습니다. 키 재사용 여부는 인증 고객·경로·정규화된 요청 본문으로 확인합니다. DB의 실행 키는 전역 고유하며 타 고객이 보유한 키와 충돌해도 타 고객의 실행 ID나 상세를 노출하지 않습니다. GET API-23은 상태를 바꾸지 않으며 서버 복구 작업이 따로 진행됩니다.

## 분석과 계획 상태
| 종류 | 외부 상태 | DB/업무 의미 |
|---|---|---|
| Run.state | RUNNING / NEEDS_INPUT / NEEDS_CALCULATION / NEEDS_REANALYSIS / READY / BLOCKED / FAILED | READY는 최종 비교 또는 수정 검증 결과 준비; DB SUCCESS와 매핑하되 현재/검증 상태 별도 |
| Run.phase | ANALYZE / PREPARE / RESPOND / FINALIZE / COMPARE / USER_EDIT / EXECUTION_RECHECK / COMPLETE | COMPARE는 백엔드 검증. 기본 10회 모델 호출은 화면 발언 수와 별개 |
| Plan.status | DRAFT / SELECTED / APPROVED / PARTIALLY_EXECUTED / COMPLETED / BLOCKED / CANCELLED | SELECTED는 selected_candidate_id 기반 파생 상태, APPROVED=CONFIRMED. 상세 DB 상태와 변환 |
| Candidate | PENDING/VALID/INVALID/CONDITIONAL + selectable | 동일 plan/run/revision/factPackVersion 및 VALID 최종 후보만 선택; 부분 성공 허용 정책 미확정 |
| Receipt.status | PENDING / SUCCEEDED / PARTIALLY_SUCCEEDED / FAILED / DEFERRED / UNKNOWN | SUCCEEDED=EXECUTED, PARTIALLY_SUCCEEDED=PARTIALLY_EXECUTED(요청 금액 대비), UNKNOWN은 결과 확인 전 파생 상태 |

- planVersion은 allocation_plan.lock_version, revision은 분석 실행 번호, factPackVersion은 공통 자료 버전. 모델 응답 수치·근거·권한·snapshot/version 검사. 현재 질문 한 개만 노출. GLOBAL/FACT는 공통 자료 갱신 및 새 run; LOCAL은 해당 역할·시나리오에만 적용. 질문/계산 제한·재시도는 팀 확인.
- GET run은 폴링. 응답 currentRunId가 바뀌면 새 ID로 전환. isCurrent=false 응답은 공개 가능한 상태/현재 ID만; 오래된 안 선택 불가. 권장 1~2초(프론트 구현 제안, 확정 아님). 중단 후 결과 조회/재시도; 장시간 처리 복구 정책 논의.
- 최초 선택 원안 보존, 다른 후보 재선택은 정책 확정 전 보류. 수정 POST 202 → run 조회 → impact. executable=false/null인 경우 승인 금지. approved plan의 원안/완료 실행 기록 보존. 장기 목표 자동 변경 금지.
- 후보별 신규 배정액 합계=이번 원금. Line.amountKrw는 신규 배정액, existingFundingKrw는 해당 원천에서 연결된 기존 확보금, executionTotalKrw는 실제 이체·납입·상환 총액(KEEP·미확인 null). 중복 의무/재원, 날짜별 잔액, 상품 한도, 견적 유효성, 고객 조건, 점수, 계산 근거를 백엔드에서 검증한다. KEEP은 거래 없음.
- 실행 전 API-29: 승인 ID/버전/금액·견적·현재 잔액/기존 완료 검토. READY일 때만 checkRef. 실행 POST는 최신 승인/확인 토큰 대조 후 재검증. 변경 시 재확인/재승인, 성공 거래 재실행 금지, 부분 성공의 나머지만 검토. checkRef 저장 및 유효시간/재승인 범위 정책 미확정. 증권계좌 입금은 매수 아님.
- 대시보드와 캘린더는 선택·승인된 계획과 실제 실행 및 원천 거래만 사용. 미선택 후보 미반영. 승인 자체를 실행 완료로 계산하지 않음. 금액 없는 화면 null.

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
