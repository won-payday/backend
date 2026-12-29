# Backend Engineering · 설계와 구현 근거

[백엔드 README](../../README.md) · [개발 기준](../README.md) · [트러블슈팅 사례](CASE_STUDIES.md)

> 기준일 2026-12-12. 개발 코드 [47cd4e3](https://github.com/won-payday/backend/tree/47cd4e3ebc339ab3cc8d18709e0812732d5797e8), 발표용 main [c5018e5](https://github.com/won-payday/backend/tree/c5018e5db2eb1c68d68de899b78287a43333141b). 기술적 의사결정과 그 증거의 탐색용 문서입니다. 기존 명세와 승인 절차를 대체하지 않습니다. 현재 운영 환경을 직접 측정하지 않았습니다.

## 1. 책임 분리

![소프트웨어 아키텍처](../architecture/payday-software-overview.svg)

| 계층 | 책임 | 코드·계약 |
| --- | --- | --- |
| REST/인증 | API 계약, 고객 소유권, 유효 동의, 실패 응답 | [API 규칙](../api/API_RULES.md), [인증 계약](../api/BROWSER_SESSION.md), [OpenAPI](../api/openapi.yaml) |
| 금융 업무 | 급여 재원, 생활비, 약정 의무, 대출·저축·투자 계산 | [계산 계약](../erd/v2.1/CALCULATION_CONTRACT.md), [급여 잔여 계산](../../src/main/java/com/won/payday/payday/service/SalaryRemainingCalculator.java), [AI 서비스 패키지](../../src/main/java/com/won/payday/ai/service/) |
| AI | 검증된 사실을 바탕으로 후보 생성·설명, JSON 및 금융 조건 검증, 질문/CALC 재개 | [오케스트레이션](../../src/main/java/com/won/payday/ai/service/AnalysisWorkflow.java), [모델 Gateway](../../src/main/java/com/won/payday/ai/service/V5ModelGateway.java), [호출 계약](../ai/personas-v5/ORCHESTRATION.md) |
| 저장 | 기한부 분석 상태와 영구 계획·승인·실행 증빙 분리 | [저장 계약](../erd/v2.1/STORAGE_CONTRACT.md), [AnalysisRunStore](../../src/main/java/com/won/payday/ai/service/AnalysisRunStore.java) |
| 실행 | 확인·접수·원장 반영·실패/미확정 처리, 모의 거래 | [실행 계약](../api/EXECUTION_IMPLEMENTATION.md), [MockExecutionService](../../src/main/java/com/won/payday/execution/service/MockExecutionService.java), [MockExecutionLedger](../../src/main/java/com/won/payday/execution/service/MockExecutionLedger.java) |

### 요청과 저장의 실제 경로

```mermaid
flowchart LR
    CLIENT[React client] --> HTTP[Controller / 인증 주체]
    HTTP --> SERVICE[도메인 서비스]
    SERVICE --> DB[(PostgreSQL)]
    DB --> FIN[Java 금융 준비 및 검산]
    FIN --> AI[V5ModelGateway / LlmClient]
    AI --> VALID[WireGuard / CandidateVerifier]
    FIN --> VALID
    VALID --> SESSION[(analysis_session)]
    SESSION --> APPLY[최종 적용 / 승인]
    APPLY --> EXEC[모의 실행]
    EXEC --> DB
    DB --> QUERY[대시보드 / 이력]
    QUERY --> CLIENT
```

- 최초 조회·분석: [AnalysisRunStore](../../src/main/java/com/won/payday/ai/service/AnalysisRunStore.java)가 본인 급여·자료 버전·작업권을 확인하고 세션을 관리한다. [AnalysisWorkflow](../../src/main/java/com/won/payday/ai/service/AnalysisWorkflow.java)는 금융 사실을 공급받아 모델 호출·검산·체크포인트를 오케스트레이션한다. 일반 조회와 모델 호출은 구분되며 GET이 모델을 호출하는 것은 아니다.
- 적용·실행: [AnalysisFinalizationService](../../src/main/java/com/won/payday/ai/service/AnalysisFinalizationService.java)의 재검산 결과만 영구 계획으로 저장한다. [ApprovalExecutionController](../../src/main/java/com/won/payday/execution/controller/ApprovalExecutionController.java)와 [MockExecutionController](../../src/main/java/com/won/payday/execution/controller/MockExecutionController.java)는 인증된 고객의 승인·확인·실행·조회 요청을 각각 서비스로 위임한다.
- 이 흐름은 논리적 아키텍처다. 모델 응답은 DB 원장이나 승인 권한을 갖지 않으며 실제 모델 활성·배포 토폴로지는 별도 확인한다.

## 2. 핵심 금융 불변식

- **재원:** 이번 급여의 검증된 잔여액과 현재 잔액·출금 가능액의 제한을 반영해 선택 상한을 정한다. 이전 계좌 잔액·별도 소득·미배분 원금·만기금은 추가 배분 재원으로 합치지 않는다.
- **필수액:** 생활비와 약정 원리금·적금 자동납입·증권 정기이체를 중복 없이 우선 확보한다. 자동 처리분은 KEEP이며 수동 거래 실행을 금지한다.
- **검산:** 원화는 정수, 비율과 정밀 계산은 BigDecimal을 사용한다. 미확인 값과 확인된 0을 구분한다. 후보의 합계와 날짜·잔액·약정 조건을 Java에서 다시 검사한다.
- **예시(P01 독립 기대값, 12/07 정책):** 입금 320만 원 - 귀속 출금 10만 원 = 잔여 310만 원. 필수 205만 원, 선택 310만 원이면 추가 배분 105만 원. 300만 원 선택이면 추가 95만 원, 미배분 10만 원. 별도 입금 10만 원을 급여에 더하지 않는다.
- **검증 원천:** [독립 fixture](../../src/test/resources/fixtures/verification/v2.1/selected-principal-remaining-expected.json)는 LLM에 전송하지 않는다. #163의 JPA와 날짜별 회귀는 해당 코드 SHA의 검증이며 새 데이터/모델의 결과를 대신하지 않는다.

## 3. AI의 계산 경계와 상태 제어

![AI 처리 흐름](../architecture/payday-ai-workflow.svg)

공통 분석은 Java가 선계산한 server_fact_pack을 사용한다. 정상 완료 FACT_PACK_ACK는 현재 요청과 서버 원본에 결합하고, 원본 전체를 모델이 다시 만들어 권위 있는 금융 사실로 삼지 않는다. 각 역할의 PREPARE에서 질문/CALC가 필요하면 검증된 서버 계산으로 재개한다. 세 후보 검산·첫 발표 완료 뒤 선택할 수 있으며, 동일 조합의 후속 의견은 재사용한다.

- 기본 7회, 최대 19회는 추가 질문/CALC/재시도/수정 비교 등을 제외한 목표 계약이다. 실제 전송 횟수·지연은 별도 계측한다.
- [검증 계약](../ai/personas-v5/VALIDATION.md)과 [실모델 하네스](../ai/LIVE_AI_REPORT.md)를 구분한다. READY, ORIGINAL_EXECUTION, COMPARE_FIXTURE, FULL은 별도 검증 범위이며 미실행 항목을 PASS에 합산하지 않는다.
- 공급자 변경은 [LLM 분리 설계](../architecture/LLM_PORTABILITY.md)와 승인된 모델·호출 한도에 따른다. 내부망 LLM은 전환 설계이며 완료 기능이 아니다.
- [#150](https://github.com/won-payday/backend/pull/150)은 develop 미병합 Draft. [#243](https://github.com/won-payday/backend/pull/243)의 main 백포트에는 공개 발언·설명 검토 등이 포함된다. 두 브랜치의 실모델 성과를 합쳐 최종 FULL 성공으로 표시하지 않는다.

### 검증 단계별 책임

| 단계 | Java 서버가 확인하는 것 | 실패 시 경계 |
| --- | --- | --- |
| 모델 요청 조립 | 현재 runId·dataVersion, 서버 사실 및 허용 근거 | 불일치 요청 차단 |
| 구조 계약 | [V5ModelGateway](../../src/main/java/com/won/payday/ai/service/V5ModelGateway.java)의 단계별 응답 및 FACT_PACK_ACK 검증 | 현재 요청과 무관한 ACK/잘못된 응답은 수용하지 않음 |
| 금융 의미 | [AnalysisCandidateVerifier](../../src/main/java/com/won/payday/ai/service/AnalysisCandidateVerifier.java)의 필수금, 허용 옵션·원금 합계·금융 재계산 대조 | 형식이 맞아도 금융 의미가 틀리면 후보 거절 |
| 질문·CALC | [V5Continuation](../../src/main/java/com/won/payday/ai/service/V5Continuation.java)의 대상·시나리오·근거 범위 확인, Java 계산 | 임의 계산 수용 금지; 역할별 체크포인트로 재개 |
| 공개·최종 적용 | 세 후보 VALID 및 첫 발표 완료, 적용 직전 원천/버전/합계 재검산 | 잘못된 후보는 회의·적용 차단 |

예를 들어, 같은 JSON 구조라도 선택 원금을 초과하거나 필수 상환액을 누락한 PLAN은 공개하지 않는다. 모델에는 전략·비교·설명 권한만 있고 금융 사실 및 원장 변경 권한은 없다. [AnalysisWorkflowTest](../../src/test/java/com/won/payday/ai/service/AnalysisWorkflowTest.java)의 `manipulatedPlanNeverStartsMeeting`, `noMeetingWithInvalidCandidate` 및 `correctsOnlyRejectedRole`이 대표적인 회귀 근거다. 실제 공급자 출력 성공을 뜻하는 것은 아니다.

## 4. 데이터베이스와 모의 거래

Entity/JPA 관리 방식과 PostgreSQL 실제 카탈로그를 대조한다. 기존 CHECK 정의 변경, 복합 FK, 부분 UNIQUE 등의 제약은 자동 갱신만으로 안전하게 처리할 수 없으므로 명시적 변경 SQL과 격리 DB 검증으로 보완한다. Flyway를 사용하지 않으며 참고 DDL 전체를 공유 DB에 실행하지 않는다.

[최종 제출본](../FINAL_DELIVERY.md)의 42개 테이블·666개 컬럼 등은 해당 제출 시점의 문서 기준이다. [ERD](../erd/README.md), [데이터 사전](../erd/v2.1/DATA_DICTIONARY.md), [DB 검증](../erd/v2.1/DB_REVIEW_WORKFLOW.md)을 실제 대상 Entity·카탈로그와 대조해야 한다.

```mermaid
flowchart LR
    A["승인 및 실행 전 확인"] --> B["TX1: 소유권·버전·요청 지문·PENDING 접수"]
    B --> C["TX2: 재검증·행 잠금·모의 원장과 잔액 갱신"]
    C --> D["확정 결과 조회"]
    C --> E["롤백·별도 실패 기록"]
    B --> F["결과 미확정 시 기존 ID 재조회"]
    F --> D
```

실행 응답의 PENDING/UNKNOWN은 성공이나 실패를 추정할 근거가 아니다. 같은 요청의 멱등 키와 기존 실행 ID로 상태를 확인한다. 실행 완료된 계획은 단순 덮어쓰지 않는다. 증권은 예수금 입금만 모의 처리하며 실제 매수하지 않는다.

### 저장 생명주기와 제약

| 데이터 | 저장 범위 | 정합성 근거 |
| --- | --- | --- |
| 분석 임시 상태 | `analysis_session`: 고객·급여 거래, 버전, JSONB, 작업권, 만료 | [AnalysisSession](../../src/main/java/com/won/payday/ai/domain/AnalysisSession.java)의 버전 및 제약; 적용·취소·만료 시 삭제 |
| 최종 적용 | `allocation_plan`/`allocation_item`: 급여·선택 원금·미배분액·현재 항목 | 급여별 최종 적용 1건, 계획·항목 합계와 소유권 연결 |
| 고객 승인 | `allocation_approval`: 계획 버전별 승인 증빙 | 현재 유효 승인·버전·금융 조건 재검증 |
| 실행 전 확인 | `execution_check`: 일회용 확인 스냅샷·토큰 해시 | 원문 토큰 미저장, 수명 및 소비 검증 |
| 실행 결과 | `allocation_execution`: 접수/실행 상태, 키 해시·요청 지문·거래 연결 | [AllocationExecution](../../src/main/java/com/won/payday/execution/domain/AllocationExecution.java)의 제약, 성공 거래·금액 대조 |

정확한 FK·UNIQUE·CHECK는 [ERD](../erd/v2.1/ERD.md)와 [데이터 사전](../erd/v2.1/DATA_DICTIONARY.md), 적용 여부는 실제 PostgreSQL 카탈로그를 참고한다. 위 표는 승인 스키마 변경 제안이 아니다.

### 멱등성: 응답을 잃은 실행 요청

[실행 컨트롤러](../../src/main/java/com/won/payday/execution/controller/MockExecutionController.java)와 [실행 서비스](../../src/main/java/com/won/payday/execution/service/MockExecutionService.java)에서 확인한 API-22/23 예시다. 아래 ID·키·금액은 설명용이며 실제 로그인/유효 확인이 필요한 경로다.

```http
POST /api/v1/plans/{planId}/items/{itemId}/executions
Idempotency-Key: example-request-001
Content-Type: application/json

{"approvalId":"example-approval","planVersion":1,"checkRef":"example-check","requestedKrw":40000,"confirmed":true}
```

| 상황 | 응답/처리 | 모의 원장 영향 |
| --- | --- | --- |
| 최초 유효 요청 | 202, 접수 당시 PENDING 영수증과 executionId | 접수 한 건; 금융 단계 별도 처리 |
| 동일 키·동일 본문 재전송 | 200, 동일 executionId의 현재 상태 | 새 실행 없음; 이미 소비/만료된 확인값보다 기존 요청 조회 우선 |
| 동일 키·다른 본문/계획/항목 | 409 IDEMPOTENCY_CONFLICT | 새 실행 없음 |
| 다른 키로 같은 PENDING 항목 실행 | 409 EXECUTION_IN_PROGRESS, 본인 기존 executionId | 새 실행 없음 |
| 응답 유실/결과 미확정 | GET /api/v1/executions/{executionId} 또는 최초 키·본문 재전송 | 재출금하지 않음; PENDING/UNKNOWN을 성공·실패로 추정하지 않음 |

서버는 키를 SHA-256으로 저장하고, 인증 고객·planRef·lineRef·승인 ID·계획 버전·확인값 해시·요청 금액 등을 묶은 요청 지문을 비교한다. DB의 UNIQUE와 고객/계획/행 잠금이 경쟁 상태를 방어한다. 키만 바꿔 재시도하는 방식은 금지한다. 다른 고객 키 충돌은 내부 실행 정보를 반환하지 않는다. 성공한 최초 요청 4만원을 동일하게 N번 재전송해도 추가 원장 반영은 0원이라는 것이 이 예시의 불변식이다(실제 측정값 아님).

### 트랜잭션과 롤백 경계

| 경계 | 실제 메서드 | 변경·실패 결과 |
| --- | --- | --- |
| 적용 | `AnalysisFinalizationService.apply` (@Transactional) | 고객/계좌 잠금, 최신 검산, 계획/항목 저장 + 세션 삭제를 한 트랜잭션에 처리. 실패 시 모두 롤백 |
| 승인/확인 | `ApprovalExecutionService.approve/check` (@Transactional) | 현재 버전·소유권·조건 확인; 승인 및 확인 증빙 저장 |
| TX1 접수 | `MockExecutionService.execute → accept` | 확인행 잠금/소비 + PENDING 저장을 함께 커밋. 실패 시 둘 다 롤백 |
| TX2 금융 반영 | `process → perform → MockExecutionLedger.transfer` | 재검증·은행 출금·대상 기관 거래/잔액·항목/실행 상태·원천 갱신을 하나로 커밋. 중간 예외면 전부 롤백 |
| 실패 기록 | `finishFailure` | TX2 롤백 확정 후 별도 TX로 FAILED/DEFERRED. 성공 흔적 또는 커밋 결과 미확정이면 실패로 추정하지 않음 |
| 조회/복구 | `result/recoverExpired` | 조회는 읽기 전용 REPEATABLE_READ, 복구는 다시 잠금 및 성공 흔적 검사. 만료 PENDING을 새 금융 실행으로 재실행하지 않음 |

[ApprovalExecutionService](../../src/main/java/com/won/payday/execution/service/ApprovalExecutionService.java), [MockExecutionLedger](../../src/main/java/com/won/payday/execution/service/MockExecutionLedger.java), [실행 계약](../api/EXECUTION_IMPLEMENTATION.md) 참고. `MockExecutionService.tx`는 TransactionTemplate의 REQUIRES_NEW, 30초 timeout 및 쓰기 시 2초 lock_timeout을 설정한다. 접수 결과 202는 여전히 접수 영수증이며, 금융 결과는 조회로 확정한다. TX2가 실패해도 TX1에서 커밋한 접수 증빙은 남는다. 단일 모의 PostgreSQL의 원자성이지 외부 금융기관 분산 트랜잭션/정확히 한 번 전송 보장은 아니다.

## 5. 관리자 실시간 조회와 운영 경계

[AdminRealtimeService](../../src/main/java/com/won/payday/admin/service/AdminRealtimeService.java)는 WAS별 PostgreSQL 전용 LISTEN 연결과 트랜잭션 afterCommit 변경 신호를 사용한다. SSE에는 금융 결과나 고객 목록 원문을 전달하지 않고, 관리자는 기존 인증된 GET으로 상태를 다시 조회한다. 업무 트랜잭션 실패는 성공 신호가 아니며 유실과 장애는 정합 조회로 복구한다. [#221](https://github.com/won-payday/backend/pull/221)·[FE #295](https://github.com/won-payday/frontend/pull/295)·[Infra #33](https://github.com/won-payday/infra/pull/33)의 코드와 실제 Gateway 적용은 각각 구분한다.

## 6. 검증 레이어와 문서 지도

| 검증 수준 | 대표 근거 | 의미 |
| --- | --- | --- |
| 단위/계약 | [AI 테스트](../../src/test/java/com/won/payday/ai/), [검산 fixture](../../src/test/resources/fixtures/verification/v2.1/) | 형식·산식·경계 조건 |
| 격리 PostgreSQL/HTTP | [MockMydataPostgresIntegrationTest](../../src/test/java/com/won/payday/mydata/MockMydataPostgresIntegrationTest.java), [#192 CI](https://github.com/won-payday/backend/actions/runs/48014248992) | 합성 데이터의 실제 DB·API 경로 |
| 실제 공급자 | [실모델 보고서 절차](../ai/LIVE_AI_REPORT.md), [#175](https://github.com/won-payday/backend/pull/175), [#150](https://github.com/won-payday/backend/pull/150) | 특정 SHA·모델·검증 범위에 한정 |
| 배포/통합 | [CI 범위](../ci/CI_SCOPE.md), [Infra](https://github.com/won-payday/infra) | 별도 승인·환경별 증빙 필요 |

API 계약과 산출물은 [API 명세](../api/README.md)·[FE 연동](../api/FRONTEND_GUIDE.md)·[ERD](../erd/README.md)·[Seed](../seed/v2.1/README.md)·[최종 인수 기록](../FINAL_DELIVERY.md)에서 관리한다. 최신 실제 Swagger, 팀 내부 산출물의 최종 승인, 공유 DB 실측 및 배포 digest는 별도 확인한다.

## 7. API와 테스트 집계

> 2026-12-29 정적 재집계. develop [983f354](https://github.com/won-payday/backend/tree/983f354d93a1d771764dd430bf7ee11d939c4f27), main [c5018e5](https://github.com/won-payday/backend/tree/c5018e5db2eb1c68d68de899b78287a43333141b). 수치의 기준을 고정해 이후 코드 변경과 혼용하지 않는다.

### OpenAPI: 43개 operation

[OpenAPI 3.1 원본](../api/openapi.yaml)은 JSON 형식으로 직렬화되어 있다. `paths` 하위 HTTP method 항목 하나를 operation 하나로 계산하고, 첫 번째 tag로 분류한다. 스키마 115개는 별도 수치다. API-06(폐기), 관리용 추가 Controller 경로 및 실제 실행 시 Swagger 차이는 이 계약 집계에 포함하지 않는다.

| tag | operation | API ID |
| --- | ---: | --- |
| Auth | 6 | 01, 28, 33, 39, 40, 44 |
| MyData | 6 | 02–04, 41–43 |
| Setup | 7 | 05, 07–11, 38 |
| Internal | 1 | 12 (모의 기관 전용) |
| Payday | 1 | 13 |
| Allocation | 11 | 14–21, 30–32 |
| Execution | 3 | 22, 23, 29 |
| Dashboard | 4 | 24–27 |
| Push | 4 | 34–37 |
| **합계** | **43** | |

```bash
git show 983f354:docs/api/openapi.yaml | python3 -c '
import json, sys, collections
doc = json.load(sys.stdin)
methods = {"get","post","put","patch","delete","options","head","trace"}
ops = [v for p in doc["paths"].values() for k,v in p.items() if k in methods]
print(len(ops), len(doc["components"]["schemas"]))
print(collections.Counter(o["tags"][0] for o in ops))
'
```

API 원본·상태: [API 목록](../api/README.md), [프론트 연동 가이드](../api/FRONTEND_GUIDE.md), [Swagger 가이드](../api/SWAGGER_GUIDE.md). API 카탈로그 수는 실제 서버의 모든 Controller나 활성 환경 검증 수와 같지 않다.

### Java 테스트 선언: 543개 (develop)

| 기준 브랜치 스냅샷 | Java 테스트 경로 파일 수 | `@Test` 문구 수 |
| --- | ---: | ---: |
| develop 983f354 | 118 (테스트 선언 포함 108) | **543** |
| main c5018e5 | 134 | **630** |

```bash
# Git Bash / macOS / Linux: 기준 커밋의 소스만 검색
for sha in 983f354 c5018e5; do
  git ls-tree -r --name-only "$sha" -- src/test/java | grep -c '\.java

  git grep -h -o -E '@Test([^[:alnum:]_]|$)' "$sha" -- src/test/java | wc -l
done
```

이 수치는 `src/test/java`의 `.java` 파일에 포함된 단순 `@Test` 선언의 정적 집계다. 547이라는 수치의 당시 기준 commit·집계 산출물을 확인하지 못했으므로 최신 기준 수치로 사용하지 않는다. 테스트 메서드 안의 반복 시나리오·날짜 matrix·Python/JS 검사·조건부 skip·실모델 별도 실행은 다른 지표다. 실제 실행 건수·성공·실패·skip은 해당 커밋의 Gradle XML/HTML 결과와 CI를 확인한다.

```bash
./gradlew test
# build/test-results/test/TEST-*.xml
# build/reports/tests/test/index.html
```

대표 검증 메서드:

| 영역 | 실제 테스트 / 시나리오 |
| --- | --- |
| 급여 상한 | [SalaryRemainingCalculatorTest](../../src/test/java/com/won/payday/payday/service/SalaryRemainingCalculatorTest.java) `p01CandidateUses310Not320WithoutChangingOldFixture`: 320만원 입금, 10만원 귀속 지출, 최대 310만원; 다른 소득 제외 |
| AI 응답 | [V5WireContractTest](../../src/test/java/com/won/payday/ai/contract/V5WireContractTest.java) `recalculatedPlan`: 범위 검사와 서버 재계산은 별개; `factPackAckRequiresCurrentRequestAndAuthoritativeFacts` |
| 후보 공개 | [AnalysisWorkflowTest](../../src/test/java/com/won/payday/ai/service/AnalysisWorkflowTest.java) `manipulatedPlanNeverStartsMeeting`: 원금 부풀리기·의무 누락·중복·타 계좌·허위 근거 차단 |
| 승인·멱등 | [MockMydataPostgresIntegrationTest](../../src/test/java/com/won/payday/mydata/MockMydataPostgresIntegrationTest.java) `approvalAndExecutionCheckAreBoundToCurrentPlan`, `appliesCurrentPreview`, `requestedOpinionStorage` |
| 실제 DB 금융 반영 | [DemoDatePostgresIntegrationTest](../../src/test/java/com/won/payday/mydata/DemoDatePostgresIntegrationTest.java) `datedP01CommittedExecutionRefreshAndReconnect` 및 [#118 날짜별 CI](https://github.com/won-payday/backend/actions/runs/47631307957): 모의 원장 반영·중복·복구 근거 |
| 독립 금융 회귀 | [MockMydataPostgresIntegrationTest](../../src/test/java/com/won/payday/mydata/MockMydataPostgresIntegrationTest.java) `selectedPrincipalFinancialPreparationMatchesIndependentFixture`: P01~P05 별도 기대값 대조 |

이 문서 변경에서는 GitHub 코드 객체를 조회하여 정적 집계했으며 로컬 Gradle은 실행하지 못했다. [CI](https://github.com/won-payday/backend/actions)와 [사례별 기존 검증 이력](CASE_STUDIES.md)을 별도로 확인한다.

## 8. 기여 근거

팀 프로젝트의 구현·리뷰 성과이며, 다음은 GitHub PR 작성자가 [cheiwonlee (이채원)](https://github.com/cheiwonlee)이고 변경 파일 및 병합 대상이 확인된 대표 이력이다. PR 작성/변경 근거가 개인의 단독 저작 또는 모든 줄의 개인 작성 사실을 뜻하지 않는다.

| 기여 영역 | PR 및 확인된 변경 파일/근거 |
| --- | --- |
| 초기 DB·복구 검증 | [#69](https://github.com/won-payday/backend/pull/69) (develop 병합), [BE-01](CASE_STUDIES.md#be-01-db-제약seed백업-복원-검증) |
| AI CALC 및 중단 복구 | [#105](https://github.com/won-payday/backend/pull/105) (develop 병합): AnalysisWorkflow.java, V5Continuation.java, AnalysisWorkflowTest.java |
| 세 후보 검산 및 공개 조건 | [#111](https://github.com/won-payday/backend/pull/111) (develop 병합): AnalysisWorkflow.java, AnalysisWorkflowTest.java |
| 멱등 모의 실행·원장 갱신 | [#118](https://github.com/won-payday/backend/pull/118) (develop 병합): MockExecutionService.java, MockExecutionLedger.java, MockExecutionRecovery.java, MockExecutionController.java |
| 금융 원금·미배분 회귀 | [#163](https://github.com/won-payday/backend/pull/163) (develop 병합): MockMydataPostgresIntegrationTest.java 및 [BE-02](CASE_STUDIES.md#be-02-이미-일부-사용한-급여의-배분-가능액) |
| 대시보드 회귀·승인/KEEP | [#192](https://github.com/won-payday/backend/pull/192) (develop 병합): MockMydataPostgresIntegrationTest.java, [BE-05](CASE_STUDIES.md#be-05-배분-승인-이후-대시보드-500-원인-조사) |
| 검산 근거 기반 AI 설명 보완 | [#150](https://github.com/won-payday/backend/pull/150) (develop 오픈 Draft) / [#243](https://github.com/won-payday/backend/pull/243) (main 병합): AnalysisCandidateVerifier.java, AnalysisWorkflow.java 등. 브랜치별 별도 구현/검증 |

README의 팀별 기여 구분은 유지한다. 전체 PR은 [작성자별 PR 목록](https://github.com/won-payday/backend/pulls?q=is%3Apr+author%3Acheiwonlee)을 확인하며, 최신 병합 상태와 실제 배포 여부는 별개다.

[트러블슈팅 사례 →](CASE_STUDIES.md)
