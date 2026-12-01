# 페이데이 REST API 공통 규칙 (v0.2.0-review)

> [12/01 최종 기획안](https://app.notion.com/p/2026-12-01-4293c9cbb5a480829c85ce07a0053841)의 히스토리 이후 본문, [ERD v2.1 저장 계약](https://github.com/won-payday/backend/blob/develop/docs/erd/v2.1/STORAGE_CONTRACT.md) (#48), [AI v5 계약](https://github.com/won-payday/backend/blob/develop/docs/ai/personas-v5/README.md) (#52) 기준의 검토안. 실제 구현은 #65 및 후속 리뷰에서 확인한다.

## 1. 공통 약속

- 기본 주소 /api/v1, camelCase JSON. 성공 {success:true,data:...,error:null}, 실패 {success:false,data:null,error:{code,message,...}}. Problem은 error 객체의 상세 모델이다. 이전 시트의 RFC 9457 직접 응답 대신 공통 envelope를 사용한다.
- 외부 ID는 불투명 문자열. DB PK와 AI 내부 가명 참조를 그대로 노출하거나 혼용하지 않는다. 원화는 정수 KRW(JS 안전 정수 범위), 금리·비중은 decimal ratio, 현재 구성 점수는 1~6, 날짜는 KST YYYY-MM-DD, 시각은 ISO 오프셋, 미확인은 null. 실제 0/조회 실패/미보유 구분. 비교가 가능한 금융 효과는 동일 종료일·세후 기준이며 불명확한 조건을 확정하지 않는다.
- 금융 계산·검증은 Java, AI는 검증값 기반 전략과 설명, FE는 표시·입력 담당. 실제 기관·실거래 미연동. 원시 LLM 응답, 내부 추론, 비공개 답변, 비밀 토큰과 개인정보를 노출·로그하지 않는다.
- 인증: 고객 JWT Bearer. API-28은 ID(loginId: 영문·숫자 1~10자)+비밀번호만 사용하고 이메일 로그인은 제외한다. 미등록 ID와 틀린 비밀번호는 동일한 401 INVALID_CREDENTIALS와 동일 비용 해시 검증 경로. API-12는 기관 전용 인증으로 고객 토큰 금지. 모든 요청의 소유권/관계는 서버에서 검증한다.
- 멱등 키는 API-02/03/09/11/14/15/17/20/21/22에서 필수. 같은 고객·작업·키·정규화된 요청의 재전송은 기존 결과, 다른 본문 재사용 409. API-30은 별도 키 대신 세션 ID와 적용 요청 지문으로 처리한다.
- 공통 HTTP 400 입력 형식, 401 인증, 403 권한, 404 대상 없음, 409 상태·버전·중복, 422 업무 제약, 500 오류, 503 일시 장애. 202는 접수이며 결과 완료가 아니다. 도메인 오류의 실제 ErrorCode 등록·검증은 후속 구현에서 진행한다.

## 2. 기관 연결과 급여 확인

- BANK/CARD/SECURITIES 세 기관 모두 현재 유효한 동의 및 연결 필요. 비동의·철회·만료·범위 밖은 조회하지 않는다. 최초 설정 완료 후에도 유효성 검사에서 실패하면 CONNECT로 안내한다. API-11은 세 기관 조회 및 필수 계좌·급여 설정·정기지출 확인 후에만 DASHBOARD/completed=true를 반환한다. 고객 목표 점수 설정(API-06)은 폐기되었으며 현재 구성 점수는 API-05에 남는다.
- API-03 최초 조회는 consentIds. 부분 재조회는 retryOfSyncId와 이전 실패 범위 retryScopes를 함께 제출한다. 같은 고객·동의 집합·허용 범위인지 검증한다. SUCCESS/EMPTY 범위를 중복 실행하지 않는다. 신규 접수는 202 QUEUED/RUNNING, 동일 키/본문 재전송은 200 기존 상태. API-04로 완료·실패 범위를 조회한다. retryScopes는 API-04의 실패 범위에 한정하며 API-05 자산 조회의 원천 scope 값은 사용할 수 없다. 최초/재조회 모두 세 기관 consentIds 3개를 전달한다. 기관별 실제 scope 코드, 유효 기간 및 조회 그룹 저장 방식은 확인 필요.
- API-13 creditedDate는 실제 입금 날짜, creditedAt은 필수 키이며 실제 시각 미확인 시 null을 반환한다(P01은 null). 기존 적용 계획이 있으면 existingPlanId로 안내하되, 임시 분석 세션은 API-14로 재사용한다. 미확인 selectableMaxKrw는 null이며 임의로 급여액 전체를 선택 가능액으로 표시하지 않는다.

- 부분 재조회는 이전 syncId를 부모로 연결하고 같은 고객·유효 동의 집합의 최초 조회부터 현재 그룹까지 범위별 최신 결과를 누적한다. SUCCESS/EMPTY는 동의·범위·신선도가 유효한 경우 재사용하고 실패/부분/미확인 범위만 새 조회 결과로 교체한다. 동의 변경·만료 또는 기준 데이터 무효화 시 이전 성공을 인정하지 않는다. API-04는 누적 유효 범위를 반환하고 API-11은 세 기관의 필수 범위 전부 SUCCESS/EMPTY인지 누적 결과로 판단한다. 부모/루트 식별 및 영속화 방식은 구현 합의 필요.

## 3. 임시 분석과 최종 적용

| 구분 | 의미 |
| --- | --- |
| runId | API-14 POST /runs가 생성·재사용한 Session.runId. /runs/{runId}/start·selection·revisions·apply와 조회·취소에 사용. 영구 planId와 별개 |
| planId | API-30이 반환한 영구 Plan.planId. /plans/{planId} 상세·승인·실행에만 사용. REST 불투명 문자열이며 DB 숫자 PK로 가정하지 않음 |
| Session.planVersion / Run.planVersion / Plan.version | 기존 영구 적용 업무 plan_version. 최초 세션은 0, 실제 Plan.version은 최초 1 이상. 안전 재적용 +1, 승인·실행만으로 증가하지 않음. JPA lock_version 아님 |
| revision | 현재 세션의 요청/수정 미리보기 세대. 오래된 요청·응답 방지 |
| factPackVersion | 공통 자료 data_version(자료 확정 전 null). 공통 사실이 바뀌면 증가하고 이전 카드·회의·미리보기 무효화 |
| candidateId / previewId | 현재 세션의 선택 후보 / 검증된 수정 미리보기 식별자 |
| expiresAt | 유효 세션 만료시각. GET은 TTL을 늘리지 않음 |

- API-14(POST /runs)는 고객·본인 SALARY 거래·가용 재원과 세 기관 연결을 검증하여 급여 한 건당 하나의 임시 세션을 생성한다(201), 같은 유효 요청은 재사용(200). 영구 allocation_plan을 생성하지 않는다. 원금 변경은 명시 재분석, 기존 후보 무효화. API-15(POST /runs/{runId}/start)/16/17의 시작·조회·답변은 같은 runId를 유지하고, 최신 revision/data_version을 검증한다.
- Java 검산 공통 자료 → 공통 AI → 세 PREPARE → 세 후보 검증(COMPARE) → 읽기 전용 MEETING(9턴) → COMPLETE/READY. 기본 13회 호출은 추가 질문·계산·재시도가 없는 경우다. 세 후보 전부 동일 버전 VALID 및 9턴 완료 전 API-18/19 차단. 일부 후보만 선택하는 방식은 허용하지 않는다. 회의에서는 금액·조건을 변경하지 않는다.
- 질문은 현재 질문 한 개만 공개한다. OPTION은 optionId만, DIRECT_AMOUNT는 amountKrw만, SKIP은 둘 다 생략한다(null 대체 불가). API-17은 최신 revision/factPackVersion·질문 ID를 확인한다. FACT/GLOBAL 변경은 같은 세션 data_version 증가 및 후보·회의 무효화; LOCAL은 해당 성향 입력만 변경.
- API-19(PUT /runs/{runId}/selection) 선택은 세션만 갱신하고 Session을 반환한다. Select 본문에는 runId를 중복 전송하지 않는다. API-20(POST /runs/{runId}/revisions)은 같은 세션을 사용한다. API-20은 202 RUNNING/impact=null → API-16 폴링으로 비교를 확인하는 제안(프론트 합의 전). 검증된 수정 미리보기는 impact.previewId, 차단이면 executable=false/previewId=null. 최초 선택 원안·미리보기는 세션 안에서만 보존한다.
- API-30(제안)은 salaryId, revision, factPackVersion, expectedPlanVersion, candidateId, source와 PREVIEW일 경우 previewId를 검증한다. 최신 금융 조건을 검증하고 유효 작업 lease가 없는 상태에서 최종 계획/항목 저장과 세션 DELETE를 같은 DB 트랜잭션으로 처리한다. 응답은 실제 영구 planId, version 및 READY_FOR_CONFIRMATION. 적용 후 임시 후보 ID·원안·질문·대화·수정 비교는 조회할 수 없다.
- API-30 응답 유실 시 같은 runId와 원래 요청으로 재전송한다. 최신 계획의 applied_session_id 및 정규화 요청 지문 일치 시 이미 적용된 현재 결과 200을 반환한다. 같은 세션의 다른 요청·버전 변경은 409 APPLY_CONFLICT, 후속 적용으로 대체된 과거 세션은 복원 불가. 만료된 미적용 세션은 404 RUN_NOT_AVAILABLE.
- API-31(제안) 또는 TTL 만료로 미적용 세션을 삭제하고 작업 토큰을 무효화한다. 기존 영구 계획은 그대로 유지한다. 삭제·만료·타 고객 세션은 동일 404 RUN_NOT_AVAILABLE. 유휴 TTL 30분/최대 2시간/청소 60초/작업 lease 180초는 ERD 초기 설정 제안. GET은 AI를 새로 호출하지 않고 만료를 연장하지 않는다. 늦은 응답은 버전·작업 토큰 대조 후 폐기한다. 재시작·다중 WAS 검증은 #65.
- 성공·부분 성공(관측 완료 포함), PENDING, UNKNOWN, 사용 재원 또는 다른 계획의 활성 재원 의존성이 있는 영구 계획은 전체 재적용/삭제 금지. 기존 성공이 없고 안전한 경우에만 승인 무효화·미사용 재원 해제·새 업무 버전 저장. 실패·보류·승인·실행 증빙을 보존한다. 남은 금액에 대한 조건 재확인·재승인은 가능하나 완료액을 유지한 채 구조를 바꾸는 별도 API는 P1이다.

- API-20 동일 고객·runId·멱등 키·정규화 본문은 현재 revision 검증보다 기존 접수 조회를 먼저 수행한다. 동일 요청은 새 revision 없이 기존 접수의 runId/revision과 상태를 202로 반환한다. 다른 본문 409 IDEMPOTENCY_CONFLICT. 만료·삭제된 세션은 404 RUN_NOT_AVAILABLE. GET API-16으로 현재 상태를 확인한다.
- 같은 runId/revision의 세 후보 candidateId는 서로 달라야 한다. Java에서 교차 항목 유일성을 검증하고 중복이면 API-18 정상 응답 금지, API-19에서 하나로 특정할 수 없으면 409 INVALID_CANDIDATE. JSON Schema만으로 ID 유일성을 강제할 수 없다.
- 수정 검증 성공(executable=true)에는 유효 previewId 필수, false/null에는 previewId=null.

## 4. 상태의 의미

| 모델 | 외부 상태 | 의미 |
| --- | --- | --- |
| Run.state | RUNNING / NEEDS_INPUT / NEEDS_CALCULATION / NEEDS_REANALYSIS / READY / BLOCKED / FAILED | READY는 회의 종료 또는 수정 검증 완료. BLOCKED/FAILED는 적용 불가 |
| Run.phase | ANALYZE / PREPARE / COMPARE / MEETING / USER_EDIT / EXECUTION_RECHECK / COMPLETE | COMPARE는 세 후보 검산, MEETING은 9턴 공개 발언 |
| Speech.stage | OPENING / CHALLENGE / REPLY | 첫 입장(90자 이하), 상대 질문·직전 질문 답변(줄바꿈 포함 60~120자, 비어 있지 않은 3~4줄). seq 1~9, 중복 표시 금지 |
| Session.status | DRAFT / SELECTED | 임시 세션 전용 |
| Plan.status | READY_FOR_CONFIRMATION / APPROVED / PARTIALLY_EXECUTED / COMPLETED / BLOCKED / CANCELLED | READY_FOR_CONFIRMATION은 실제 적용 완료; APPROVED는 고객 승인(DB CONFIRMED), 실행 성공 아님 |
| Candidate.validationStatus | PENDING / VALID / INVALID / CONDITIONAL | API-18 정상 응답은 세 성향 각각 VALID 및 selectable=true; 미검증 UI 예시는 별개 |
| Receipt.status | PENDING / SUCCEEDED / PARTIALLY_SUCCEEDED / FAILED / DEFERRED / UNKNOWN | SUCCEEDED=EXECUTED, PARTIALLY_SUCCEEDED=PARTIALLY_EXECUTED, UNKNOWN은 DB 신규 상태가 아닌 결과 미확인 |

역할 enum은 PUDDING / WIBEE / DOOJI(#52의 pudding/wibee/dooji에 대응)로 통일한다. 후보별 신규 배정 합계는 이번 원금과 같다. Line.amountKrw는 신규 배정액, existingFundingKrw는 연결 기존 재원, executionTotalKrw는 실제 실행 총액(KEEP·미확인은 null). 중복 의무·재원, 날짜별 잔액, 상품 한도, 견적 유효성 등은 서버가 검증한다.

## 5. 고객 승인과 실행 전 확인

- API-21은 API-30이 반환한 영구 planId와 현재 planVersion, confirmed=true, confirmedQuotes로 승인한다. runId/revision을 다시 보내지 않는다. API-27 approvalQuotes에서 고객에게 보여준 견적 필요 미실행 항목의 lineId/quoteRef 전부를 confirmedQuotes에 포함한다(견적 필요 항목 없으면 [] 필수). 서버는 고객이 확인한 불변 견적 ID와 최신 견적의 원금·비용·총액·일자·유효조건을 승인 트랜잭션에서 대조하고 다르면 409 QUOTE_CHANGED/422, 승인 미발급. 최신 상세 재조회와 고객 재확인 후 새 키로 승인한다. 신규 승인 201, 같은 키/본문은 200 기존 승인. planVersion은 그대로다. 승인 증빙과 승인 항목 ID는 영구 저장한다.
- API-29와 API-22 URL의 itemId는 API-21 승인 응답 items[].lineId(영구 항목 ID)다. 후보의 임시 lineId를 사용하지 않는다. KEEP은 별도 출금이 아니며 증권계좌 입금은 매수가 아니다.
- API-29는 최신 잔액·금액·승인·계획 버전·일자·견적·재원·미실행액을 확인한다. READY는 양수 요청액이 remainingKrw 및 currentlyExecutableKrw 각각 이하이고 모든 최신 조건이 충족된 경우만 반환한다(형제 값 비교는 Java 업무 검증). 이때만 checkRef, expiresAt, requiresReapproval=false. 금액 초과·미확인 또는 실행 불가는 BLOCKED, 조건 변경으로 재승인 필요하면 NEEDS_REVIEW. 두 상태 모두 토큰과 expiresAt=null. PENDING/UNKNOWN이면 existingExecutionId(확인되면) 또는 API-27 executions의 lineId를 통해 기존 실행 ID를 찾고 API-23으로 확인한다.
- 확인값은 공유 PostgreSQL execution_check에 저장(난수 최소 256비트, SHA-256 지문만 저장; 원문 로그·AI 전달 금지). 한 항목당 하나, 새 발급·승인 무효·계획 변경·취소 시 기존 확인값 폐기. 초기 TTL 5분 제안. API-22 신규 접수에서는 유효 토큰 소비와 PENDING 기록이 같은 트랜잭션이며, 동일 요청 기존 실행 조회가 토큰 소비 검사보다 먼저다.
- 재승인이 필요한 경우 기존 승인 효력을 종료하고 같은 적용 계획의 미실행 잔여액에 대해 새 키로 API-21 승인 후 API-29 재확인한다. 승인이나 견적 변경을 성공한 거래에 소급하지 않는다.

## 실행 실패·중단·재요청 처리 (API-22 / API-23 / API-29)

실행 요청을 접수(PENDING 저장)하는 것과 실제 금융 변경에 성공하는 것은 다릅니다. 백엔드는 접수 기록을 먼저 커밋하고, 금융 실행 성공 상태는 잔액·거래와 함께 커밋합니다. 실패는 금융 실행 롤백이 끝난 후 독립 트랜잭션에서 기록합니다. 서버 중단으로 오래된 PENDING이 남으면 서버가 잠금·최신 상태를 확인해 실패가 확정된 것만 복구합니다. 자동 금융 재실행은 하지 않습니다. 상세: [ERD 실행 복구 규칙](https://github.com/won-payday/backend/blob/develop/docs/erd/v2.1/INTEGRITY_RULES.md#5-실행-실패와-중단-복구-p0-구현-계약).

| 요청 상황 | 응답 | 프론트 처리 |
| --- | --- | --- |
| 새 실행 접수 | 202 + Receipt(PENDING) | 실행 ID와 요청 키 보존, API-23으로 결과 조회 |
| 동일 키·동일 요청 재전송 | 200 + 기존 실행 ID/현재 상태 | PENDING을 포함한 기존 상태 표시. 새 금융 실행 없음 |
| 같은 키에 다른 경로·본문 | 409 IDEMPOTENCY_CONFLICT | 기존 요청의 키·내용을 확인, 변경된 요청으로 재사용 금지 |
| 다른 키라도 같은 항목 실행 중 | 409 EXECUTION_IN_PROGRESS | error.executionId로 본인의 기존 실행 결과 조회. 새 실행 없음 |
| API-29에서 처리 중 또는 결과 미확인 발견 | 200 ExecutionCheck(BLOCKED), checkRef=null | 기존 실행 결과부터 확인. 새 실행 버튼 금지 |
| 결과 확인 불가 | 기존 ID를 확인할 수 있으면 Receipt(UNKNOWN), DB 조회 불가 시 503 | 성공/실패로 단정하지 않고 결과 확인, 다른 키 발급 금지 |
| FAILED / DEFERRED / PARTIALLY_SUCCEEDED 후 재실행 | 새 API-29 확인과 고객 확인 후 새 키로 API-22 | 실패 원인·최신 잔여액/견적·승인 조건 확인. 필요한 재승인 수행 |

동일 키·요청의 200은 기록 조회 성공이지 금융거래 성공이 아닙니다. 요청을 보낸 뒤 응답을 받지 못하여 실행 ID를 모르는 경우 원래 키와 원래 요청으로만 다시 조회/요청합니다. 기존 요청이 확인되면 그대로 반환하며 신규 견적 만료나 버전 변경만으로 기존 결과 조회를 차단하지 않습니다. 키 재사용 여부는 인증 고객·경로·정규화된 요청 본문으로 확인합니다. DB의 실행 키는 전역 고유하며 타 고객이 보유한 키와 충돌해도 타 고객의 실행 ID나 상세를 노출하지 않습니다. GET API-23은 상태를 바꾸지 않으며 서버 복구 작업이 따로 진행됩니다.

## 7. 조회와 Mock 사용

대시보드/캘린더/이력은 급여별 마지막 적용 계획의 현재 버전 및 실제 원천 거래·승인·실행 증빙을 기준으로 한다. 미선택안·미적용 초안을 실제 자산이나 지출에 합치지 않는다. 대시보드는 추가 여유금을 응답에서 제외하며 생활비 합계에도 포함하지 않는다(구현-24). API-27은 plan/latest/selectedRole/executions/approvalQuotes를 제공한다. executions에는 완료·실패/보류·PENDING·UNKNOWN도 포함하며 lineId로 조회한다. 적용 전 original/impact는 세션 조회로만 확인한다.

P01 금융 원천과 독립 검산 기대값은 그대로 유지한다. [합성 성공 계약](examples/contract-success.json)은 구조·상태 예시이지 실제 금융 검산이나 실행 결과가 아니다. [확정 및 미확정 항목](DECISIONS.md).
