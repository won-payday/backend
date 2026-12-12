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

[트러블슈팅 사례 →](CASE_STUDIES.md)
